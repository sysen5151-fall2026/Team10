"""Drive the local browser, worker, Gemma, review form and H2 process restart.

Run with Python 3.9+ and websocket-client. Supply the worker interpreter separately.
A packaged backend, installed frontend dependencies and an existing local Ollama
with gemma3:4b are required. All job data and the Chrome profile are temporary.
"""
import argparse
import base64
from contextlib import ExitStack
import datetime as dt
import hashlib
import json
import os
from pathlib import Path
import secrets
import shutil
import socket
import subprocess
import tempfile
import time
import urllib.request

ROOT = Path(__file__).resolve().parents[2]
LOOPBACK = "http://127.0.0.1"
CLOCK = time.monotonic


def utc():
    return dt.datetime.now(dt.timezone.utc).isoformat()


def get(url):
    with urllib.request.urlopen(url, timeout=4) as response:
        return response.read()


def wait_for(operation, description, timeout=45):
    start = CLOCK()
    last = None
    while CLOCK() - start < timeout:
        try:
            value = operation()
            if value:
                return value
        except (OSError, ValueError, KeyError) as exc:
            last = exc
        time.sleep(0.25)
    raise AssertionError(f"Timed out waiting for {description} ({last})")


def wait_for_driver_job(browser, asset_name, existing_ids):
    """Locate this upload once, then track its execution independently of result quality."""
    def submitted():
        error = browser.js("document.querySelector('main > p.error')?.innerText")
        if error:
            raise AssertionError(f"Analysis submission failed: {error}")
        matches = [j["id"] for j in browser.api("jobs")
                   if j["id"] not in existing_ids and j["assetName"] == asset_name]
        if len(matches) > 1:
            raise AssertionError(f"Multiple new jobs for {asset_name}")
        return matches[0] if matches else None

    job_id = wait_for(submitted, f"new job for {asset_name}", 30)

    def completed():
        job = browser.api("jobs/" + job_id)
        if job.get("id") != job_id or job.get("assetName") != asset_name:
            raise AssertionError(f"Unexpected job returned for {job_id} ({asset_name})")
        status = job.get("status")
        if status in ("QUEUED", "PROCESSING"):
            return None
        if status != "COMPLETED":
            raise AssertionError(f"Job {job_id} ended with {status}: {job.get('errorMessage')}")
        return job

    return wait_for(completed, f"job {job_id} completion", 400)


class Browser:
    def __init__(self, debug, site):
        import websocket

        tabs = json.loads(wait_for(lambda: get(debug + "/json"), "Chrome debugger"))
        self.ws = websocket.create_connection(next(t for t in tabs if t["type"] == "page")["webSocketDebuggerUrl"],
                                              suppress_origin=True, timeout=20)
        self.site, self.seq, self.requests = site, 0, []
        for name in ("Page", "Runtime", "Network", "DOM"):
            self.call(name + ".enable")

    def call(self, method, params=None):
        self.seq += 1
        self.ws.send(json.dumps(dict(id=self.seq, method=method, params=params or {})))
        while True:
            msg = json.loads(self.ws.recv())
            if msg.get("method") == "Network.responseReceived":
                resp = msg["params"]["response"]
                if resp["url"].startswith(self.site + "/api/"):
                    headers = {k.lower(): v for k, v in resp["headers"].items()}
                    self.requests.append(dict(utc=utc(), path=resp["url"][len(self.site):], status=resp["status"],
                                              requestId=headers.get("x-request-id")))
            if msg.get("id") == self.seq:
                if "error" in msg:
                    raise RuntimeError(msg["error"])
                return msg["result"]

    def js(self, expression):
        value = self.call("Runtime.evaluate", dict(expression=expression, awaitPromise=True, returnByValue=True))
        if "exceptionDetails" in value:
            raise RuntimeError(value["exceptionDetails"].get("exception", {}).get("description", expression))
        return value["result"].get("value")

    def wait(self, expression, timeout=45):
        return wait_for(lambda: self.js(expression), expression, timeout)

    def nav(self, path, selector):
        self.call("Page.navigate", dict(url=self.site + path))
        self.wait("location.pathname===" + json.dumps(path) + " && !!document.querySelector(" + json.dumps(selector) + ")")

    def api(self, path):
        # Read back persisted evidence with the active browser role. Never log a session token.
        return self.js("(async()=>{ const r=await fetch('/api/'+" + json.dumps(path) +
                       ",{headers:{Authorization:'Bearer '+localStorage.getItem('token')}});"
                       "if(!r.ok)throw Error('HTTP '+r.status);return r.json()})()")

    def shot(self, path):
        path.write_bytes(base64.b64decode(self.call("Page.captureScreenshot", dict(format="png"))["data"]))

    def login(self, role):
        self.nav("/login", ".signin-submit")
        self.js(f"document.querySelectorAll('.demo-role-grid button')[{['driver','enterprise','researcher','reviewer','admin'].index(role)}].click()")
        self.js("document.querySelector('.signin-submit').click()")
        self.wait("location.pathname==='/app' && !!document.querySelector('[aria-label=\"Sign out\"]')")
        actual = self.api("auth/me")["role"]
        assert actual == role.upper(), actual


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--worker-python", required=True, type=Path)
    parser.add_argument("--input", required=True, type=Path)
    parser.add_argument("--correction", required=True, help="Independent annotation for the selected fixture")
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--port-base", type=int, default=18381, help="First of four private loopback ports")
    parser.add_argument("--chrome", default=shutil.which("google-chrome") or "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome")
    args = parser.parse_args()
    output, media = args.output.resolve(), args.input.resolve()
    output.mkdir(parents=True, exist_ok=True)
    if (output / "run.json").exists():
        raise SystemExit("Choose a new evidence directory to preserve the previous run")
    record = dict(test="CH13-LIVE-01", startedUtc=utc(), steps=[], processes=[],
                  commit=subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip())
    record["trackedSourceDelta"] = subprocess.check_output(
        ["git", "diff", "--stat", "HEAD", "--", "backend/src", "worker", "frontend", "scripts"],
        cwd=ROOT, text=True).strip()
    start = CLOCK()

    def save():
        (output / "run.json").write_text(json.dumps(record, indent=2) + "\n")

    def passed(step, actual):
        record["steps"].append(dict(name=step, utc=utc(), elapsedSinceStartSeconds=round(CLOCK()-start, 3),
                                    result="PASS", actual=actual))
        save()

    browser = None
    try:
        with tempfile.TemporaryDirectory(prefix="ch13-live-") as tmp, ExitStack() as cleanup:
            state = Path(tmp)
            ports = tuple(range(args.port_base, args.port_base + 4))
            for port in ports:
                with socket.socket() as sock:
                    sock.bind(("127.0.0.1", port))
            api, worker, site, debug = [f"{LOOPBACK}:{p}" for p in ports]
            env = dict(os.environ, DRIVESCOPE_WORKER_TOKEN=secrets.token_urlsafe(32), DRIVESCOPE_WORKER_PORT=str(ports[1]),
                       SPRING_SECURITY_USER_PASSWORD=secrets.token_urlsafe(32),
                       DRIVESCOPE_STORAGE_ROOT=str(state/"storage"), DRIVESCOPE_API_URL=api,
                       DRIVESCOPE_LLM_PROVIDER="ollama", DRIVESCOPE_LLM_MODEL="gemma3:4b", DEBUG="false")
            local_config = ROOT/".local/llm.json"
            if local_config.exists():
                cfg = json.loads(local_config.read_text())
                assert cfg.get("provider") == "ollama" and cfg.get("enabled") and cfg.get("model") == "gemma3:4b"
            python = args.worker_python.absolute()
            info = subprocess.check_output([str(python), "-c",
                "import sys,cv2,json; img=cv2.imread(sys.argv[1]); print(json.dumps(list(img.shape[:2])))", str(media)], text=True)
            height, width = json.loads(info)
            model_info = json.loads(get(LOOPBACK+":11434/api/tags"))
            model = next(m for m in model_info["models"] if m["name"] == "gemma3:4b")
            record.update(input=dict(name=media.name, sha256=hashlib.sha256(media.read_bytes()).hexdigest(),
                                     bytes=media.stat().st_size, width=width, height=height, stillFrames=1),
                          gemma=model, ollama=json.loads(get(LOOPBACK+":11434/api/version")),
                          yoloSha256=hashlib.sha256((ROOT/"worker/models/yolov8n.pt").read_bytes()).hexdigest())

            def stop(process):
                if process.poll() is None:
                    process.terminate()
                    try:
                        process.wait(timeout=15)
                    except subprocess.TimeoutExpired:
                        process.kill()
                        process.wait()

            def launch(name, command, cwd, health=None):
                log = cleanup.enter_context((output/(name+".log")).open("w"))
                proc = subprocess.Popen(command, cwd=cwd, env=env, stdout=log, stderr=subprocess.STDOUT)
                cleanup.callback(stop, proc)
                record["processes"].append(dict(name=name, command=command, cwd=str(cwd), pid=proc.pid, utc=utc()))
                save()
                if health:
                    def ready():
                        if proc.poll() is not None:
                            raise RuntimeError(f"{name} exited with {proc.returncode}; see {name}.log")
                        return get(health)
                    wait_for(ready, name, 90)
                return proc

            jar = state/"drivescope-backend.jar"
            shutil.copyfile(ROOT/"backend/target/drivescope-backend-0.1.0.jar", jar)
            record["jarSha256"] = hashlib.sha256(jar.read_bytes()).hexdigest()
            command = ["java", "-jar", str(jar), "--server.port="+str(ports[0]), "--drivescope.worker-url="+worker,
                       "--spring.datasource.url=jdbc:h2:file:"+str(state/"db")+";DB_CLOSE_ON_EXIT=FALSE"]
            launch("worker", [str(python), str(ROOT/"worker/server.py")], ROOT, worker+"/health")
            backend = launch("backend", command, state, api+"/api/health")
            launch("vite", [str(ROOT/"frontend/node_modules/.bin/vite"), "--host", "127.0.0.1",
                            "--strictPort", "--port", str(ports[2])], ROOT/"frontend", site)
            launch("chrome", [args.chrome, "--headless=new", "--disable-background-networking", "--no-first-run",
                              "--no-default-browser-check", "--no-proxy-server", "--user-data-dir="+str(state/"chrome"),
                              "--window-size=1400,1100", "--remote-debugging-port="+str(ports[3]), "about:blank"], state)
            browser = Browser(debug, site)
            cleanup.callback(browser.ws.close)
            from release_fixture import publish
            record["release"]=publish(api+"/api","yolo-llm","yolov8n-sha256:"+record["yoloSha256"])
            browser.login("driver")
            browser.nav("/app/analysis", "form input[type=file]")
            browser.wait("document.querySelector('main form select')?.options.length > 0")
            vehicle = browser.js("""(()=>{const s=document.querySelector('main form select');
                s.selectedIndex=0;s.dispatchEvent(new Event('change',{bubbles:true}));return {vehicleId:s.value,text:s.selectedOptions[0].text}})()""")
            passed("Driver sign-in and vehicle selection", vehicle)
            root = browser.call("DOM.getDocument")["root"]["nodeId"]
            file_node = browser.call("DOM.querySelector", dict(nodeId=root, selector="input[type=file]"))["nodeId"]
            browser.call("DOM.setFileInputFiles", dict(nodeId=file_node, files=[str(media)]))
            existing_ids = {job["id"] for job in browser.api("jobs")}
            browser.js("""const pipe=document.querySelectorAll('main form select')[1];pipe.value='yolo-llm';
                pipe.dispatchEvent(new Event('change',{bubbles:true}));document.querySelector('main form button.primary').click()""")
            job = wait_for_driver_job(browser, media.name, existing_ids)
            record["jobId"], record["assetId"] = job["id"], job["assetId"]
            driver_result = json.loads(job["resultJson"])
            (output/"driver-result.json").write_text(json.dumps(driver_result, indent=2))
            assert driver_result["inputSha256"] == record["input"]["sha256"]
            assert driver_result["llm"]["status"] == "COMPLETED", driver_result["llm"]
            assert driver_result["llm"]["verificationStatus"] == "UNVERIFIED"
            assert not {"rawAnswer","answer","rawResponse"}.intersection(driver_result["llm"])
            browser.wait("/unverified|review required|awaiting.*review/i.test(document.querySelector('.job-grid').innerText)")
            driver_text = browser.js("document.querySelector('.job-grid').innerText")
            (output/"driver-visible.txt").write_text(driver_text)
            assert "pending" not in driver_text.lower() and "Rule-based visual attention" in driver_text
            browser.shot(output/"driver.png")
            asset = next(a for a in browser.api("assets") if a["id"] == job["assetId"])
            assert asset["vehicleId"] == vehicle["vehicleId"]
            passed("Bound upload, real inference and quarantined Driver result", dict(jobId=job["id"],status=job["status"],
                   analysisOutcome=job["analysisOutcome"],detectionCounts=driver_result["detectionCounts"],fileBytes=asset["sizeBytes"]))
            browser.js("document.querySelector('[aria-label=\"Sign out\"]').click()")
            browser.wait("location.pathname==='/login'")
            browser.login("reviewer")
            browser.nav("/app/review-workbench", ".review-queue")
            browser.wait("!!document.querySelector('.correction-panel textarea')")
            review = next(c for c in browser.api("reviews") if c["jobId"] == job["id"])
            record["reviewId"] = review["id"]
            raw = json.loads(browser.api("jobs/"+job["id"])["resultJson"])
            (output/"reviewer-original.json").write_text(json.dumps(raw, indent=2))
            assert raw["llm"]["provider"] == "ollama" and raw["llm"]["model"] == model["name"]
            assert raw["llm"]["rawResponse"] and raw["llm"]["rawAnswer"]["summary"]
            assert raw["processedFrames"] == 1 and raw["detections"]
            passed("Reviewer reads retained local provider response", dict(reviewId=review["id"], model=model["name"],
                   llmSeconds=raw["llm"]["elapsedSeconds"],yoloSeconds=raw["elapsedSeconds"]))
            browser.js("const el=document.querySelector('.correction-panel textarea');el.value="+json.dumps(args.correction)+
                       ";el.dispatchEvent(new Event('input',{bubbles:true}))")
            browser.js("document.querySelector('.correction-panel button').click()")
            browser.wait("document.body.innerText.includes('Internal corrected annotation saved')")
            saved = next(c for c in browser.api("reviews") if c["id"] == review["id"])
            assert saved["correctedSummary"] == args.correction and saved["reviewerId"]
            passed("Independent correction via Reviewer form", args.correction)
            stop(backend)
            restarted = launch("backend-restart", command, state, api+"/api/health")
            assert restarted.pid != backend.pid
            browser.nav("/app/review-workbench", ".review-queue")
            browser.wait("document.querySelector('.correction-panel textarea')?.value === "+json.dumps(args.correction))
            after = json.loads(browser.api("jobs/"+job["id"])["resultJson"])
            reread = next(c for c in browser.api("reviews") if c["id"] == review["id"])
            assert after == raw and reread == saved
            (output/"review-after-restart.json").write_text(json.dumps(reread, indent=2))
            browser.js("document.querySelector('.correction-panel').scrollIntoView({block:'center'})")
            browser.shot(output/"review-after-restart.png")
            passed("Fresh Java process reads identical original and saved correction", dict(jobId=job["id"], reviewId=review["id"]))
            record["result"] = "PASS"
    except Exception as exc:
        record.update(result="FAIL", error=f"{type(exc).__name__}: {exc}")
        raise
    finally:
        if browser:
            (output/"browser-requests.json").write_text(json.dumps(browser.requests, indent=2))
        record.update(endedUtc=utc(), seconds=round(CLOCK()-start, 3))
        save()
        print(record.get("result"), output/"run.json", flush=True)


if __name__ == "__main__":
    main()
