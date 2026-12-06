"""Stream two real H.264 uploads into an isolated packaged installation and check the 500 MiB limit."""
import argparse
import hashlib
import http.client
import json
import os
from pathlib import Path
import secrets
import shutil
import socket
import struct
import subprocess
import tempfile
import time

ROOT = Path(__file__).resolve().parents[2]
LIMIT = 524_288_000


def digest(path):
    with path.open('rb') as source:
        checksum = hashlib.sha256()
        for chunk in iter(lambda: source.read(1024 * 1024), b''):
            checksum.update(chunk)
        return checksum.hexdigest()


def api(port, path, data=None, token=None):
    headers = {'Content-Type': 'application/json'}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    connection = http.client.HTTPConnection('127.0.0.1', port, timeout=30)
    try:
        connection.request('POST' if data is not None else 'GET', '/api/' + path,
                           None if data is None else json.dumps(data).encode(), headers)
        response = connection.getresponse()
        body = response.read()
        if response.status != 200:
            raise RuntimeError(f'{path} returned HTTP {response.status}')
        return json.loads(body)
    finally:
        connection.close()


def upload(port, token, media):
    boundary = 'DriveScopeMediaBoundary2026'
    prefix = (f'--{boundary}\r\nContent-Disposition: form-data; name="capturedAt"\r\n\r\n'
              f'2026-01-03T09:08:07Z\r\n--{boundary}\r\nContent-Disposition: form-data; name="sourceId"\r\n\r\n'
              f'generated-h264-boundary-fixture\r\n--{boundary}\r\nContent-Disposition: form-data; name="file"; '
              f'filename="boundary.mp4"\r\nContent-Type: video/mp4\r\n\r\n').encode('ascii')
    suffix = f'\r\n--{boundary}--\r\n'.encode('ascii')
    connection = http.client.HTTPConnection('127.0.0.1', port, timeout=180)
    size = media.stat().st_size
    sent = 0
    try:
        connection.putrequest('POST', '/api/assets/upload')
        connection.putheader('Content-Type', 'multipart/form-data; boundary=' + boundary)
        connection.putheader('Authorization', 'Bearer ' + token)
        connection.putheader('Content-Length', str(len(prefix) + size + len(suffix)))
        connection.endheaders()
        connection.send(prefix)
        with media.open('rb') as source:
            for chunk in iter(lambda: source.read(1024 * 1024), b''):
                connection.send(chunk)
                sent += len(chunk)
        connection.send(suffix)
        response = connection.getresponse()
        return response.status, json.loads(response.read()), sent
    finally:
        connection.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jar', type=Path, default=ROOT/'backend/target/drivescope-backend-0.1.0.jar')
    parser.add_argument('--json-out', type=Path)
    args = parser.parse_args()
    source_jar = args.jar.resolve(strict=True)
    with tempfile.TemporaryDirectory(prefix='drivescope-size-boundary-') as temporary:
        work = Path(temporary)
        jar = work/'drivescope.jar'
        shutil.copyfile(source_jar, jar)
        storage = work/'storage'
        jvm_tmp = work/'jvm-tmp'
        jvm_tmp.mkdir()
        clip = work/'tiny.mp4'
        subprocess.run(['ffmpeg', '-nostdin', '-v', 'error', '-f', 'lavfi', '-i', 'color=black:s=32x32:r=2',
                        '-frames:v', '2', '-c:v', 'libx264', '-threads', '1', str(clip)], check=True)
        encoded = clip.read_bytes()
        with socket.socket() as available:
            available.bind(('127.0.0.1', 0))
            port = available.getsockname()[1]
        env = {**os.environ, 'DRIVESCOPE_STORAGE_ROOT': str(storage),
               'DRIVESCOPE_WORKER_TOKEN': secrets.token_urlsafe(24),
               'SPRING_DATASOURCE_URL': 'jdbc:h2:file:' + str(work/'db')}
        command = ['java', '-Djava.io.tmpdir=' + str(jvm_tmp), '-jar', str(jar), '--server.port=' + str(port)]
        with (work/'backend.log').open('w') as log:
            process = subprocess.Popen(command, cwd=work, env=env, stdout=log, stderr=subprocess.STDOUT)
            try:
                deadline = time.monotonic() + 90
                while True:
                    if process.poll() is not None or time.monotonic() >= deadline:
                        raise RuntimeError('Backend failed readiness check')
                    try:
                        token = api(port, 'auth/login', {'username': 'researcher', 'password': '12345'})['token']
                        break
                    except (ConnectionError, OSError, RuntimeError):
                        time.sleep(.25)
                rows = []
                for size in (LIMIT, LIMIT + 1):
                    # A top-level ISO BMFF free box holds valid padding after the encoded samples.
                    media = work/'boundary.mp4'
                    with media.open('wb') as output:
                        output.write(encoded)
                        output.write(struct.pack('>I4s', size - len(encoded), b'free'))
                        output.truncate(size)
                    source_digest = digest(media)
                    before = len(api(port, 'assets', token=token))
                    started = time.monotonic()
                    status, body, sent = upload(port, token, media)
                    after = len(api(port, 'assets', token=token))
                    retained = list(storage.glob('uploads/**/original.mp4'))
                    row = dict(fileBytes=size, transmittedFileBytes=sent, sha256=source_digest, http=status,
                               state=body.get('state'), code=body.get('code'), assetDelta=after-before,
                               retainedBlobs=len(retained), elapsedSeconds=round(time.monotonic()-started, 3))
                    assert sent == size, row
                    if size == LIMIT:
                        assert (status, body.get('state'), body.get('code')) == (200, 'ACCEPTED', 'VALID'), row
                        assert body['sizeBytes'] == size and after == before + 1 and len(retained) == 1, row
                        row['storedSha256'] = digest(retained[0])
                        assert row['storedSha256'] == source_digest, row
                    else:
                        assert status in (400, 413) and (body.get('state'), body.get('code')) == ('REJECTED','SIZE_LIMIT'), row
                        assert after == before and len(retained) == 1, row
                    rows.append(row)
                record = dict(requirement='3.1.2', transport='HTTP/1.1 multipart over loopback',
                              codec='H.264', frames=2, width=32, height=32, jarSha256=digest(jar), cases=rows)
                report = json.dumps(record, indent=2) + '\n'
                if args.json_out:
                    args.json_out.write_text(report)
                print(report, end='')
            finally:
                process.terminate()
                try:
                    process.wait(timeout=15)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()


if __name__ == '__main__':
    main()
