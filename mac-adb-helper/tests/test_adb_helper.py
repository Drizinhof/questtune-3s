import json
import shlex
import subprocess
import threading
import unittest
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import adb_helper  # noqa: E402


class FakeAdbRunner:
    def __init__(self, connected: bool = True):
        self.connected = connected
        self.commands = []
        self.props = {
            "ro.product.model": "Quest 3S",
            "ro.build.version.release": "14",
            "ro.build.version.sdk": "34",
            "debug.oculus.textureWidth": "1680",
            "debug.oculus.textureHeight": "1760",
            "debug.oculus.refreshRate": "",
        }
        self.disconnect_on_setprop = False

    def __call__(self, args, timeout):
        self.commands.append(list(args))
        if args[1:] == ["devices", "-l"]:
            if not self.connected:
                return subprocess.CompletedProcess(args, 0, "List of devices attached\n\n", "")
            return subprocess.CompletedProcess(
                args,
                0,
                "List of devices attached\nQ3S-SERIAL-01\tdevice product:panther model:Quest_3S\n",
                "",
            )
        if not self.connected:
            return subprocess.CompletedProcess(args, 1, "", "error: no devices/emulators found")

        if "getprop" in args:
            prop = args[-1]
            return subprocess.CompletedProcess(args, 0, self.props.get(prop, "") + "\n", "")

        if "setprop" in args:
            if self.disconnect_on_setprop:
                self.connected = False
                return subprocess.CompletedProcess(args, 1, "", "error: device offline")
            _, prop, val = shlex.split(" ".join(args[args.index("shell") + 1:]))
            self.props[prop] = val
            return subprocess.CompletedProcess(args, 0, "", "")

        if "reverse" in args:
            return subprocess.CompletedProcess(args, 0, "", "")

        return subprocess.CompletedProcess(args, 1, "", "unsupported fake command")


class AdbHelperTests(unittest.TestCase):
    def test_never_calls_kill_server(self):
        runner = FakeAdbRunner(connected=True)
        client = adb_helper.AdbClient(adb_binary="adb", runner=runner)
        caps = client.capabilities_payload()
        self.assertTrue(caps["device_connected"])
        self.assertTrue(caps["adb_server_reused"])
        self.assertEqual("Quest 3S", caps["device_model"])
        for cmd in runner.commands:
            self.assertNotIn("kill-server", cmd)

        with self.assertRaises(adb_helper.AdbCommandError):
            client._run_adb(["kill-server"])

    def test_set_prop_readback_and_restore_empty(self):
        runner = FakeAdbRunner(connected=True)
        client = adb_helper.AdbClient(adb_binary="adb", runner=runner)

        self.assertIsNone(client.get_prop("debug.oculus.refreshRate"))
        confirmed = client.set_prop("debug.oculus.refreshRate", "90")
        self.assertEqual("90", confirmed)

        restored = client.set_prop("debug.oculus.refreshRate", "")
        self.assertIsNone(restored)

    def test_rejects_disallowed_property_and_unsafe_value(self):
        runner = FakeAdbRunner(connected=True)
        client = adb_helper.AdbClient(adb_binary="adb", runner=runner)
        with self.assertRaises(adb_helper.AdbCommandError):
            client.set_prop("persist.sys.arbitrary", "1")
        with self.assertRaises(adb_helper.AdbCommandError):
            client.set_prop("debug.oculus.refreshRate", "90; rm -rf /")

    def test_http_endpoints_handle_disconnect_mid_write(self):
        runner = FakeAdbRunner(connected=True)
        client = adb_helper.AdbClient(adb_binary="adb", runner=runner)
        server = ThreadingHTTPServer(("127.0.0.1", 0), adb_helper.build_handler(client, 8765))
        port = server.server_address[1]
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            with urllib.request.urlopen(f"http://127.0.0.1:{port}/api/v1/capabilities") as resp:
                data = json.loads(resp.read().decode("utf-8"))
                self.assertTrue(data["device_connected"])
                self.assertFalse(data["controls"]["debug.oculus.cpuLevel"]["confirmed_on_firmware"])

            runner.disconnect_on_setprop = True
            req = urllib.request.Request(
                f"http://127.0.0.1:{port}/api/v1/prop",
                data=json.dumps({"name": "debug.oculus.textureWidth", "value": "1848"}).encode("utf-8"),
                headers={"Content-Type": "application/json"},
                method="POST",
            )
            with self.assertRaises(urllib.error.HTTPError) as ctx:
                urllib.request.urlopen(req)
            self.assertEqual(503, ctx.exception.code)
            err_body = json.loads(ctx.exception.read().decode("utf-8"))
            self.assertEqual("DEVICE_DISCONNECTED", err_body["error_code"])
        finally:
            server.shutdown()
            server.server_close()


if __name__ == "__main__":
    unittest.main()
