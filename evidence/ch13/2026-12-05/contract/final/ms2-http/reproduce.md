From the tested application revision recorded in ../provenance.json, run the following commands. Set APP to the absolute path to that checkout, PY to the worker Python executable with requests and the model dependencies, and RUN to a new writable directory. This test starts its own loopback worker and Java service, creates an embedded H2 file and stops both processes afterwards.

```sh
mvn -f "$APP/backend/pom.xml" -DskipTests package
"$PY" evidence/ch13/2026-12-05/contract/final/ms2-http/replay.py --source "$APP" --out "$RUN"
```

The archived run used a clean git archive and cached Maven dependencies with -o. The test uploads the tracked dashboard image to a bound vehicle as a Driver, requests the MS2 worker mode, compares the Reviewer API result with the stored file and reads the same result after a backend restart.
