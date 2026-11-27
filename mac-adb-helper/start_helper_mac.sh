#!/usr/bin/env bash
set -euo pipefail

# Inicia o auxiliar local do QuestTune 3S no Mac Intel sem encerrar o servidor ADB oficial.
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PORT="${QUESTTUNE_PORT:-8765}"
BIND="${QUESTTUNE_BIND:-127.0.0.1}"

echo "Verificando dispositivos no servidor ADB oficial (sem kill-server)..."
adb devices -l

echo "Iniciando auxiliar em http://${BIND}:${PORT} com adb reverse..."
exec python3 "${SCRIPT_DIR}/adb_helper.py" --bind "${BIND}" --port "${PORT}" --adb-reverse "$@"
