# Clean primary Python installation and inference

The run used macOS 15.6.1 arm64 and the system Python 3.9.6. APP was the fresh code archive of 49fe2cb77758616c9cf798c552558d4715f1e843 identified in environment.json. EV was this evidence directory and TMP was a newly created temporary directory. The repository's worker virtual environment and the user's Python site were excluded. This case exercised CPU YOLO on the packaged bus photograph. The live Gemma workflow has its own environment record.

```sh
/usr/bin/python3 -m venv "$TMP/venv"
PY="$TMP/venv/bin/python"
"$PY" -m pip --disable-pip-version-check --retries 1 --timeout 20 install --index-url https://pypi.org/simple torch==2.8.0 torchvision==0.23.0 numpy==1.26.4 ultralytics==8.4.155 opencv-python-headless==4.10.0.84
"$PY" -m pip check
"$PY" -m pip freeze --all
"$PY" -I "$EV/check.py" --source "$APP" --output "$EV/initial-inference.json"
```

The initial sandbox attempt could not resolve the torch package, as recorded in initial-sandbox-pip.log. The network-approved install used PyPI, including cached wheel downloads, and completed. primary-install.log records dependency resolution. installed-packages.txt records the fresh environment before any additional test tooling. The loaded OpenCV native binary matched the headless wheel RECORD and the native binary from the full workflow environment. The CLI and Python model paths were local.
