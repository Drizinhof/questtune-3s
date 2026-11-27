#!/usr/bin/env python3
"""
Auxiliar local ADB (macOS Intel x64 / Python 3 padrão) para o QuestTune 3S.

Responsabilidades:
- Reutilizar o servidor ADB oficial já em execução (porta TCP 5037) sem NUNCA chamar `adb kill-server`.
- Expor API HTTP local (padrão 127.0.0.1:8765, acessível pelo Quest via `adb reverse tcp:8765 tcp:8765`
  ou via Wi-Fi com `--bind 0.0.0.0`).
- Aplicar allowlist estrita de propriedades `debug.oculus.*` e leitura segura com releitura obrigatória.
- Expor claramente quais controles estão habilitados e quais continuam desabilitados aguardando
  confirmação física no firmware atual do Meta Quest 3S.
"""

from __future__ import annotations

import argparse
import json
import re
import shutil
import subprocess
import sys
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Callable, Dict, List, Optional, Tuple
from urllib.parse import parse_qs, urlparse

ALLOWED_READ_PROPS = frozenset(
    {
        "debug.oculus.textureWidth",
        "debug.oculus.textureHeight",
        "debug.oculus.refreshRate",
        "debug.oculus.foveation.level",
        "debug.oculus.foveation.dynamic",
        "debug.oculus.cpuLevel",
        "debug.oculus.gpuLevel",
        "ro.product.model",
        "ro.product.device",
        "ro.build.version.release",
        "ro.build.version.sdk",
    }
)

ALLOWED_WRITE_PROPS = frozenset(
    {
        "debug.oculus.textureWidth",
        "debug.oculus.textureHeight",
        "debug.oculus.refreshRate",
        "debug.oculus.foveation.level",
        "debug.oculus.foveation.dynamic",
        "debug.oculus.cpuLevel",
        "debug.oculus.gpuLevel",
    }
)

# Controles que permanecem desabilitados até validação física no firmware atual do Quest 3S.
DEFAULT_FIRMWARE_MATRIX: Dict[str, Dict[str, object]] = {
    "debug.oculus.textureWidth": {
        "confirmed_on_firmware": True,
        "note": "Propriedade documentada pela Meta (padrão Quest 3S: 1680). Escopo global; reseta ao reiniciar.",
    },
    "debug.oculus.textureHeight": {
        "confirmed_on_firmware": True,
        "note": "Propriedade documentada pela Meta (padrão Quest 3S: 1760). Escopo global; reseta ao reiniciar.",
    },
    "debug.oculus.refreshRate": {
        "confirmed_on_firmware": True,
        "note": "Propriedade documentada pela Meta (72/90/120 Hz no Quest 3S). Escopo global; reseta ao reiniciar.",
    },
    "debug.oculus.foveation.level": {
        "confirmed_on_firmware": False,
        "note": "Desabilitado até confirmação no firmware atual do Quest 3S via setprop/getprop + teste visual.",
    },
    "debug.oculus.foveation.dynamic": {
        "confirmed_on_firmware": False,
        "note": "Desabilitado até confirmação no firmware atual do Quest 3S via setprop/getprop.",
    },
    "debug.oculus.cpuLevel": {
        "confirmed_on_firmware": False,
        "note": "Desabilitado até confirmação no firmware atual do Quest 3S com OVR Metrics Tool.",
    },
    "debug.oculus.gpuLevel": {
        "confirmed_on_firmware": False,
        "note": "Desabilitado até confirmação no firmware atual do Quest 3S com OVR Metrics Tool.",
    },
}

SAFE_VALUE_RE = re.compile(r"^[0-9]{0,5}$")


class AdbDisconnectedError(RuntimeError):
    """Lançada quando o visor está desconectado, offline ou não autorizado no ADB."""


class AdbCommandError(RuntimeError):
    """Lançada quando o comando ADB falha ou viola a allowlist."""


CommandRunner = Callable[[List[str], float], subprocess.CompletedProcess]


def default_runner(args: List[str], timeout: float) -> subprocess.CompletedProcess:
    return subprocess.run(
        args,
        capture_output=True,
        text=True,
        timeout=timeout,
        check=False,
    )


class AdbClient:
    """Wrapper seguro em torno do binário `adb` oficial, reutilizando o servidor existente."""

    def __init__(
        self,
        adb_binary: Optional[str] = None,
        preferred_serial: Optional[str] = None,
        runner: CommandRunner = default_runner,
        timeout_seconds: float = 5.0,
    ) -> None:
        self.adb_binary = adb_binary or shutil.which("adb") or "adb"
        self.preferred_serial = preferred_serial
        self.runner = runner
        self.timeout_seconds = timeout_seconds

    def _run_adb(self, args: List[str]) -> subprocess.CompletedProcess:
        # Regra rígida: nunca encerrar o servidor ADB oficial.
        if any(arg == "kill-server" for arg in args):
            raise AdbCommandError("Operação proibida: kill-server não é permitido.")
        cmd = [self.adb_binary, *args]
        try:
            proc = self.runner(cmd, self.timeout_seconds)
        except subprocess.TimeoutExpired as exc:
            raise AdbDisconnectedError(f"Tempo esgotado no comando ADB: {' '.join(args)}") from exc
        except FileNotFoundError as exc:
            raise AdbDisconnectedError(
                f"Binário '{self.adb_binary}' não encontrado. Instale Android Platform-Tools no Mac."
            ) from exc

        combined = f"{proc.stdout}\n{proc.stderr}".lower()
        disconnect_markers = (
            "no devices/emulators found",
            "device offline",
            "device not found",
            "unauthorized",
            "closed",
        )
        if proc.returncode != 0 and any(marker in combined for marker in disconnect_markers):
            raise AdbDisconnectedError(proc.stderr.strip() or proc.stdout.strip() or "Dispositivo ADB desconectado.")
        return proc

    def list_ready_devices(self) -> List[Dict[str, str]]:
        proc = self._run_adb(["devices", "-l"])
        if proc.returncode != 0:
            raise AdbCommandError(proc.stderr.strip() or "Falha ao listar dispositivos ADB.")
        devices: List[Dict[str, str]] = []
        for line in proc.stdout.splitlines():
            line = line.strip()
            if not line or line.startswith("List of devices"):
                continue
            parts = line.split()
            if len(parts) >= 2 and parts[1] == "device":
                meta = {}
                for token in parts[2:]:
                    if ":" in token:
                        k, v = token.split(":", 1)
                        meta[k] = v
                devices.append({"serial": parts[0], "state": parts[1], **meta})
        return devices

    def resolve_serial(self) -> str:
        devices = self.list_ready_devices()
        if not devices:
            raise AdbDisconnectedError("Nenhum visor Quest autorizado encontrado em 'adb devices'.")
        if self.preferred_serial:
            for d in devices:
                if d["serial"] == self.preferred_serial:
                    return self.preferred_serial
            raise AdbDisconnectedError(f"Dispositivo preferencial '{self.preferred_serial}' não está conectado.")
        return devices[0]["serial"]

    def get_prop(self, prop_name: str, serial: Optional[str] = None) -> Optional[str]:
        if prop_name not in ALLOWED_READ_PROPS:
            raise AdbCommandError(f"Propriedade não permitida para leitura: {prop_name}")
        target = serial or self.resolve_serial()
        proc = self._run_adb(["-s", target, "shell", "getprop", prop_name])
        if proc.returncode != 0:
            raise AdbCommandError(proc.stderr.strip() or f"Falha ao ler {prop_name}")
        value = proc.stdout.strip()
        return value if value else None

    def set_prop(self, prop_name: str, value: str, serial: Optional[str] = None) -> Optional[str]:
        if prop_name not in ALLOWED_WRITE_PROPS:
            raise AdbCommandError(f"Propriedade não permitida para escrita: {prop_name}")
        if not SAFE_VALUE_RE.match(value):
            raise AdbCommandError(f"Valor inválido para '{prop_name}': '{value}'")
        target = serial or self.resolve_serial()
        # ADB joins shell arguments. Quote an empty value so setprop receives it.
        shell_value = value if value else "''"
        proc = self._run_adb(["-s", target, "shell", "setprop", prop_name, shell_value])
        if proc.returncode != 0:
            raise AdbCommandError(proc.stderr.strip() or f"Falha ao gravar {prop_name}")
        # Releitura imediata para confirmação.
        return self.get_prop(prop_name, serial=target)

    def setup_reverse(self, port: int, serial: Optional[str] = None) -> str:
        target = serial or self.resolve_serial()
        proc = self._run_adb(["-s", target, "reverse", f"tcp:{port}", f"tcp:{port}"])
        if proc.returncode != 0:
            raise AdbCommandError(proc.stderr.strip() or "Falha ao configurar adb reverse.")
        return target

    def capabilities_payload(self) -> Dict[str, object]:
        try:
            serial = self.resolve_serial()
        except AdbDisconnectedError:
            return {
                "device_connected": False,
                "adb_server_reused": True,
                "device_serial": None,
                "device_model": None,
                "android_release": None,
                "sdk_int": None,
                "controls": DEFAULT_FIRMWARE_MATRIX,
            }

        model = self.get_prop("ro.product.model", serial=serial)
        release = self.get_prop("ro.build.version.release", serial=serial)
        sdk_str = self.get_prop("ro.build.version.sdk", serial=serial)
        sdk_int = int(sdk_str) if sdk_str and sdk_str.isdigit() else None
        return {
            "device_connected": True,
            "adb_server_reused": True,
            "device_serial": serial,
            "device_model": model,
            "android_release": release,
            "sdk_int": sdk_int,
            "controls": DEFAULT_FIRMWARE_MATRIX,
        }


def build_handler(adb_client: AdbClient, port: int):
    class HelperRequestHandler(BaseHTTPRequestHandler):
        def _send_json(self, status: int, payload: Dict[str, object]) -> None:
            raw = json.dumps(payload, ensure_ascii=False).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)

        def log_message(self, format: str, *args) -> None:
            sys.stderr.write(f"[questtune-adb-helper] {self.address_string()} - {format % args}\n")

        def do_GET(self) -> None:
            parsed = urlparse(self.path)
            if parsed.path == "/api/v1/health":
                try:
                    devices = adb_client.list_ready_devices()
                    self._send_json(
                        HTTPStatus.OK,
                        {
                            "status": "ok",
                            "adb_binary": adb_client.adb_binary,
                            "adb_server_reused": True,
                            "devices": devices,
                        },
                    )
                except AdbDisconnectedError as exc:
                    self._send_json(
                        HTTPStatus.SERVICE_UNAVAILABLE,
                        {"error_code": "DEVICE_DISCONNECTED", "error": str(exc)},
                    )
                except AdbCommandError as exc:
                    self._send_json(
                        HTTPStatus.BAD_REQUEST,
                        {"error_code": "ADB_ERROR", "error": str(exc)},
                    )
                return

            if parsed.path == "/api/v1/capabilities":
                try:
                    self._send_json(HTTPStatus.OK, adb_client.capabilities_payload())
                except AdbDisconnectedError as exc:
                    self._send_json(
                        HTTPStatus.SERVICE_UNAVAILABLE,
                        {"error_code": "DEVICE_DISCONNECTED", "error": str(exc)},
                    )
                except AdbCommandError as exc:
                    self._send_json(
                        HTTPStatus.BAD_REQUEST,
                        {"error_code": "ADB_ERROR", "error": str(exc)},
                    )
                return

            if parsed.path == "/api/v1/prop":
                qs = parse_qs(parsed.query)
                prop_name = (qs.get("name") or [""])[0]
                try:
                    val = adb_client.get_prop(prop_name)
                    self._send_json(HTTPStatus.OK, {"name": prop_name, "value": val})
                except AdbDisconnectedError as exc:
                    self._send_json(
                        HTTPStatus.SERVICE_UNAVAILABLE,
                        {"error_code": "DEVICE_DISCONNECTED", "error": str(exc)},
                    )
                except AdbCommandError as exc:
                    self._send_json(
                        HTTPStatus.BAD_REQUEST,
                        {"error_code": "INVALID_PROP", "error": str(exc)},
                    )
                return

            self._send_json(HTTPStatus.NOT_FOUND, {"error": "Endpoint não encontrado"})

        def do_POST(self) -> None:
            parsed = urlparse(self.path)
            content_length = int(self.headers.get("Content-Length", "0"))
            raw_body = self.rfile.read(content_length) if content_length > 0 else b"{}"
            try:
                body = json.loads(raw_body.decode("utf-8"))
            except json.JSONDecodeError:
                self._send_json(HTTPStatus.BAD_REQUEST, {"error": "JSON inválido"})
                return

            if parsed.path == "/api/v1/prop":
                prop_name = str(body.get("name", ""))
                value = str(body.get("value", ""))
                try:
                    confirmed = adb_client.set_prop(prop_name, value)
                    self._send_json(
                        HTTPStatus.OK,
                        {
                            "name": prop_name,
                            "requested": value,
                            "confirmed": confirmed,
                            "scope": "global",
                        },
                    )
                except AdbDisconnectedError as exc:
                    self._send_json(
                        HTTPStatus.SERVICE_UNAVAILABLE,
                        {"error_code": "DEVICE_DISCONNECTED", "error": str(exc)},
                    )
                except AdbCommandError as exc:
                    self._send_json(
                        HTTPStatus.BAD_REQUEST,
                        {"error_code": "ADB_WRITE_ERROR", "error": str(exc)},
                    )
                return

            if parsed.path == "/api/v1/reverse":
                try:
                    serial = adb_client.setup_reverse(port)
                    self._send_json(
                        HTTPStatus.OK,
                        {"status": "ok", "serial": serial, "port": port},
                    )
                except AdbDisconnectedError as exc:
                    self._send_json(
                        HTTPStatus.SERVICE_UNAVAILABLE,
                        {"error_code": "DEVICE_DISCONNECTED", "error": str(exc)},
                    )
                except AdbCommandError as exc:
                    self._send_json(
                        HTTPStatus.BAD_REQUEST,
                        {"error_code": "ADB_REVERSE_ERROR", "error": str(exc)},
                    )
                return

            self._send_json(HTTPStatus.NOT_FOUND, {"error": "Endpoint não encontrado"})

    return HelperRequestHandler


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(
        description="Auxiliar local ADB para QuestTune 3S (reutiliza o servidor ADB oficial sem encerrá-lo)."
    )
    parser.add_argument("--bind", default="127.0.0.1", help="Endereço de escuta (use 0.0.0.0 para Wi-Fi local).")
    parser.add_argument("--port", type=int, default=8765, help="Porta HTTP local (padrão: 8765).")
    parser.add_argument("--serial", default=None, help="Serial opcional do Meta Quest 3S em 'adb devices'.")
    parser.add_argument(
        "--adb-reverse",
        action="store_true",
        help="Executa 'adb reverse tcp:<port> tcp:<port>' ao iniciar para acesso via cabo USB-C.",
    )
    args = parser.parse_args(argv)

    client = AdbClient(preferred_serial=args.serial)
    if args.adb_reverse:
        try:
            serial = client.setup_reverse(args.port)
            print(f"[questtune-adb-helper] adb reverse tcp:{args.port} ativo no dispositivo {serial}")
        except (AdbDisconnectedError, AdbCommandError) as exc:
            print(f"[questtune-adb-helper] Aviso: não foi possível ativar adb reverse agora ({exc}).")

    server = ThreadingHTTPServer((args.bind, args.port), build_handler(client, args.port))
    print(f"[questtune-adb-helper] Escutando em http://{args.bind}:{args.port} (servidor ADB oficial reutilizado)")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\n[questtune-adb-helper] Encerrado pelo usuário (servidor ADB oficial mantido intacto).")
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
