#!/bin/bash
set -euo pipefail

dir="$(cd "$(dirname "$0")" && pwd)"
helper="$dir/mac-adb-helper/adb_helper.py"
device_port=8765
mac_port=18765

fail() {
    printf '\n%s\n' "$1" >&2
    if [[ -t 0 ]]; then read -r -p 'Pressione Enter para fechar. ' _ || true; fi
    exit 1
}

adb_bin="${QUESTTUNE_ADB:-}"
if [[ -z "$adb_bin" ]]; then
    for candidate in "$dir/platform-tools/adb" "$dir/../../quest-tools/platform-tools/adb" "$HOME/Library/Android/sdk/platform-tools/adb"; do
        if [[ -x "$candidate" ]]; then adb_bin="$candidate"; break; fi
    done
fi
if [[ -z "$adb_bin" ]]; then adb_bin="$(command -v adb || true)"; fi
[[ -x "$adb_bin" ]] || fail 'ADB ausente. Coloque a pasta platform-tools do Google ao lado deste atalho.'
command -v python3 >/dev/null || fail 'Python 3.9 ou mais recente é necessário.'
export PATH="$(cd "$(dirname "$adb_bin")" && pwd):$PATH"

devices="$("$adb_bin" devices)" || fail 'Não foi possível iniciar o ADB.'
ready="$(printf '%s\n' "$devices" | awk '$2=="device" {print $1}')"
[[ -n "$ready" ]] || fail 'Conecte o Quest por cabo USB de dados. No visor, aceite Allow USB debugging e abra o atalho de novo.'
[[ "$ready" != *$'\n'* ]] || fail 'Mais de um dispositivo conectado. Deixe apenas o Quest ligado ao Mac.'
model="$("$adb_bin" -s "$ready" shell getprop ro.product.model | tr -d '\r')"
[[ "$model" == 'Quest 3S' ]] || fail "Conecte um Quest 3S. Dispositivo encontrado: $model."

forwarded=0
helper_pid=
cleanup() {
    if [[ -n "$helper_pid" ]]; then kill "$helper_pid" 2>/dev/null || true; fi
    if [[ "$forwarded" == 1 ]]; then
        "$adb_bin" -s "$ready" reverse --remove "tcp:$device_port" >/dev/null 2>&1 || true
    fi
}
trap cleanup EXIT
trap 'exit 0' INT TERM HUP

python3 "$helper" --bind 127.0.0.1 --port "$mac_port" --serial "$ready" &
helper_pid=$!
for ((attempt=0; attempt<20; attempt++)); do
    kill -0 "$helper_pid" 2>/dev/null || fail 'O auxiliar não iniciou. Feche outra janela do QuestTune e tente novamente.'
    if curl -fsS --max-time 1 "http://127.0.0.1:$mac_port/api/v1/health" >/dev/null 2>&1; then break; fi
    sleep 0.25
done
[[ "$attempt" -lt 20 ]] || fail 'O auxiliar não respondeu. Reconecte o Quest e tente novamente.'

"$adb_bin" -s "$ready" reverse --no-rebind "tcp:$device_port" "tcp:$mac_port" >/dev/null ||
    fail 'Já existe uma conexão nessa porta do Quest. Feche o outro auxiliar antes de tentar de novo.'
forwarded=1
if ! "$adb_bin" -s "$ready" shell am start -S -n com.questtune.quest3s/.MainActivity >/dev/null; then
    printf '\nAbra o QuestTune em Library → Unknown Sources.\n'
fi
printf '\nQuest conectado. O QuestTune abriu no visor. Se precisar reconectar no app, toque em Conectar USB → Salvar e testar.\nMantenha este Terminal aberto e o cabo conectado. Para encerrar, pressione Ctrl+C.\n'
wait "$helper_pid"
