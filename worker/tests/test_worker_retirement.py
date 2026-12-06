import json
import os
import re
import secrets
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import unittest
import urllib.error
import urllib.request
import urllib.parse
from contextlib import contextmanager
from pathlib import Path

SERVER = Path(__file__).resolve().parents[1] / "server.py"


@contextmanager
def running_worker(storage, token, credentials=None):
    env = dict(os.environ, DRIVESCOPE_STORAGE_ROOT=str(storage), DRIVESCOPE_WORKER_TOKEN=token,
               DRIVESCOPE_WORKER_PORT="0", DRIVESCOPE_LLM_CONFIG_FILE=str(storage / "fixture-llm.json"))
    for provider in ("ARK", "OPENAI", "QWEN", "NVIDIA"):
        env.pop(provider + "_API_KEY", None)
    env.update(credentials or {})
    with tempfile.NamedTemporaryFile() as log:
        process = subprocess.Popen([sys.executable, str(SERVER)], env=env, stdout=log, stderr=subprocess.STDOUT)
        try:
            deadline = time.monotonic() + 60
            while time.monotonic() < deadline:
                output = Path(log.name).read_text(errors="replace")
                ready = re.search(r"YOLO worker ready on (http://127\.0\.0\.1:\d+)", output)
                if ready:
                    yield ready.group(1)
                    return
                if process.poll() is not None:
                    raise AssertionError("Worker exited during startup: " + output[-2000:])
                time.sleep(.1)
            raise AssertionError("Worker startup timed out")
        finally:
            process.terminate()
            try:
                process.wait(timeout=5)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()


def request(url, token, path, body=None):
    payload = None if body is None else json.dumps(body).encode()
    query = urllib.request.Request(url + path, data=payload,
                                   headers={"Content-Type": "application/json", "X-Worker-Token": token})
    try:
        with urllib.request.urlopen(query, timeout=15) as result:
            return result.status, json.load(result)
    except urllib.error.HTTPError as error:
        with error:
            return error.code, json.load(error)


class WorkerRetirementTests(unittest.TestCase):
    def test_only_provider_source_ids_are_published_at_startup_and_after_configuration_changes(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            config = root / "fixture-llm.json"
            key = secrets.token_urlsafe(32)
            config.write_text(json.dumps({"provider": "ark", "model": "fixture", "enabled": False, "apiKey": key}))
            registry = root / ".provider-credentials.json"
            sources = {p.upper() + "_API_KEY": secrets.token_urlsafe(24) for p in ("openai", "qwen", "ark", "nvidia")}
            expected = {"openai:environment", "qwen:environment", "ark:environment", "nvidia:environment"}
            with running_worker(root, key, sources) as url:
                self.assertEqual(set(json.loads(registry.read_text())), expected | {"ark:saved-config"})
                status, _ = request(url, key, "/llm/config", {"provider": "ollama", "model": "fixture", "enabled": False})
                self.assertEqual(status, 200)
                self.assertEqual(set(json.loads(registry.read_text())), expected)
                (root / ".retired").touch()
            with running_worker(root, key) as url:
                self.assert_revoked(url, key)
                self.assertEqual(set(json.loads(registry.read_text())), expected)

    def test_invalid_saved_configuration_invalidates_prior_provider_inventory(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / ".provider-credentials.json").write_text("[]")
            (root / "fixture-llm.json").write_text("invalid JSON")
            with self.assertRaisesRegex(AssertionError, "Worker exited during startup"):
                with running_worker(root, secrets.token_urlsafe(32)):
                    self.fail("Worker accepted unreadable credential configuration")
            self.assertFalse((root / ".provider-credentials.json").exists())

    def test_old_service_token_loses_every_protected_route_and_stays_revoked_after_restart(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            token = secrets.token_urlsafe(32)
            with running_worker(root, token) as url:
                self.assertEqual(request(url, token, "/runtime/yolov8n")[0], 200)
                self.assertEqual(request(url, token, "/infer", {})[0], 422)
                (root / ".retired").touch()
                self.assert_revoked(url, token)
            with running_worker(root, token) as url:
                self.assert_revoked(url, token)

    @unittest.skipUnless(shutil.which("javac") and shutil.which("java"), "Java/Python lock interoperability needs the JDK")
    def test_backend_exclusive_lock_waits_for_worker_http_requests_to_drain(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            source = root / "LeaseProbe.java"
            source.write_text("""
                import java.nio.channels.*;
                import java.nio.file.*;
                public class LeaseProbe {
                    public static void main(String[] args) throws Exception {
                        Path root = Path.of(args[1]);
                        try (var ch = FileChannel.open(root.resolve(".worker-access.lock"),
                                StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
                            if (args[0].equals("probe")) {
                                try (var lock = ch.tryLock()) {
                                    System.out.println(lock == null ? "busy" : "idle");
                                }
                                return;
                            }
                            System.out.println("waiting");
                            try (var lock = ch.lock()) {
                                Files.writeString(root.resolve(".retired"), "test retirement receipt");
                            }
                        }
                    }
                }
            """)
            subprocess.run(["javac", str(source)], check=True, timeout=30)
            java = ["java", "-cp", str(root), "LeaseProbe"]
            def probe():
                return subprocess.check_output([*java, "probe", str(root)], text=True, timeout=5).strip()

            token = secrets.token_urlsafe(32)
            with running_worker(root, token) as url:
                addr = urllib.parse.urlsplit(url)
                with socket.create_connection((addr.hostname, addr.port), timeout=5) as slow:
                    # Keep an authenticated write in flight. Invalid JSON prevents any provider configuration change.
                    header = (f"POST /llm/config HTTP/1.0\r\nX-Worker-Token: {token}\r\n"
                              "Content-Length: 2\r\nConnection: close\r\n\r\n")
                    slow.sendall(header.encode() + b"!")
                    for _ in range(20):
                        if probe() == "busy":
                            break
                        time.sleep(.05)
                    else:
                        self.fail("Java obtained an exclusive lock during a worker request")
                    self.assertEqual(request(url, token, "/runtime/yolov8n")[0], 200)
                    self.assertEqual(probe(), "busy", "A second completed request must not release the first request's lock")
                    with subprocess.Popen([*java, "retire", str(root)], stdout=subprocess.PIPE, text=True) as retire:
                        try:
                            self.assertEqual(retire.stdout.readline().strip(), "waiting")
                            self.assertIsNone(retire.poll())
                            self.assertFalse((root / ".retired").exists())
                            slow.sendall(b"!")
                            with slow.makefile("rb") as response:
                                self.assertIn(b"400", response.readline())
                            self.assertEqual(retire.wait(timeout=5), 0)
                        finally:
                            if retire.poll() is None:
                                retire.kill()
                    self.assertTrue((root / ".retired").exists())
                    self.assert_revoked(url, token)

    def assert_revoked(self, url, token):
        for path, body in [("/runtime/yolov8n", None), ("/llm/status", None),
                           ("/llm/config", {}), ("/infer", {})]:
            with self.subTest(path=path):
                self.assertEqual(request(url, token, path, body)[0], 403)
        self.assertEqual(request(url, token, "/health"), (200, {"status": "RETIRED"}))
