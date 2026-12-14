"""End-to-end API tests against a local file served over HTTP."""

import functools
import http.server
import subprocess
import threading
import time
import zipfile
from io import BytesIO
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from app.main import app
from app.store import infos


@pytest.fixture(scope="module")
def fixture_server(tmp_path_factory):
    root = tmp_path_factory.mktemp("media")
    subprocess.run([
        "ffmpeg", "-loglevel", "error", "-y",
        "-f", "lavfi", "-i", "testsrc=size=640x360:rate=25",
        "-f", "lavfi", "-i", "sine=frequency=440",
        "-t", "2", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest",
        str(root / "clip.mp4"),
    ], check=True)
    subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-f", "lavfi", "-i", "testsrc=size=320x240",
                    "-frames:v", "1", str(root / "a.jpg")], check=True)
    handler = functools.partial(http.server.SimpleHTTPRequestHandler, directory=str(root))
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    yield f"http://127.0.0.1:{server.server_address[1]}"
    server.shutdown()


@pytest.fixture(scope="module")
def client():
    with TestClient(app) as c:
        yield c


def wait_job(client, job_id, timeout=30):
    deadline = time.time() + timeout
    while time.time() < deadline:
        state = client.get(f"/api/jobs/{job_id}").json()
        if state["status"] in ("ready", "error"):
            return state
        time.sleep(0.2)
    raise AssertionError("job timed out")


def test_home_and_security_headers(client):
    res = client.get("/")
    assert res.status_code == 200
    assert "Klipzu" in res.text
    assert "default-src 'self'" in res.headers["content-security-policy"]
    assert res.headers["x-frame-options"] == "DENY"
    assert client.get("/share?text=hi").status_code == 200
    assert client.get("/manifest.webmanifest").status_code == 200
    assert client.get("/healthz").json()["ok"] is True


def test_bad_input(client):
    assert client.post("/api/info", json={"url": "just words"}).status_code == 400
    assert client.post("/api/info", json={}).status_code == 422
    assert client.post("/api/jobs", json={"id": "nope1234", "type": "video"}).status_code == 410
    assert client.post("/api/jobs", json={"id": "../../etc", "type": "video"}).status_code == 422
    assert client.get("/api/jobs/doesnotexist").status_code == 404


def test_video_and_mp3(client, fixture_server):
    info = client.post("/api/info", json={"url": f"look {fixture_server}/clip.mp4 !"}).json()
    assert info["kind"] == "video" and info["audio"]

    job = client.post("/api/jobs", json={"id": info["id"], "type": "video"}).json()
    state = wait_job(client, job["id"])
    assert state["status"] == "ready", state
    res = client.get(f"/api/jobs/{job['id']}/file")
    assert res.status_code == 200 and res.content[4:8] == b"ftyp"
    # faststart: the index (moov) comes before the media data, so phones
    # start playing and seek smoothly.
    assert res.content.find(b"moov") < res.content.find(b"mdat")
    assert "attachment" in res.headers["content-disposition"]

    job = client.post("/api/jobs", json={"id": info["id"], "type": "audio"}).json()
    state = wait_job(client, job["id"])
    assert state["status"] == "ready", state
    assert state["filename"].endswith(".mp3")
    data = client.get(f"/api/jobs/{job['id']}/file").content
    assert data[:3] == b"ID3" or data[:2] == b"\xff\xfb"

    # Asking for the same download again reuses the finished file.
    first = client.post("/api/jobs", json={"id": info["id"], "type": "audio"}).json()
    assert first["id"] == job["id"] and first["status"] == "ready"

    # Lookups are cached, so asking again is instant and returns the same id.
    again = client.post("/api/info", json={"url": f"{fixture_server}/clip.mp4"}).json()
    assert again["id"] == info["id"]


def test_photos_zip_and_single(client, fixture_server):
    info = client.post("/api/info", json={"url": f"{fixture_server}/clip.mp4?photos"}).json()
    entry = infos.get(info["id"])
    entry.media.images = [{"url": f"{fixture_server}/a.jpg"}, {"url": f"{fixture_server}/a.jpg"}]
    entry.media.has_video = False

    job = client.post("/api/jobs", json={"id": info["id"], "type": "images"}).json()
    state = wait_job(client, job["id"])
    assert state["status"] == "ready", state
    zf = zipfile.ZipFile(BytesIO(client.get(f"/api/jobs/{job['id']}/file").content))
    assert zf.namelist() == ["photo-01.jpg", "photo-02.jpg"]

    job = client.post("/api/jobs", json={"id": info["id"], "type": "images", "index": 1}).json()
    state = wait_job(client, job["id"])
    assert state["filename"].endswith("(2).jpg")

    img = client.get(f"/api/media/{info['id']}/image/0")
    assert img.status_code == 200 and img.headers["content-type"] == "image/jpeg"
    assert client.get(f"/api/media/{info['id']}/image/9").status_code == 404


def test_missing_file_errors_cleanly(client, fixture_server):
    res = client.post("/api/info", json={"url": f"{fixture_server}/missing.mp4"})
    assert res.status_code in (422, 502)
    assert "error" in res.json() and "Traceback" not in res.text


def test_short_videos_start_downloading_early(client, fixture_server):
    from app import main
    info = client.post("/api/info", json={"url": f"{fixture_server}/clip.mp4?prefetch"}).json()
    entry = infos.get(info["id"])
    entry.media.duration = 2
    main._prefetch(entry)
    started = main.jobs.find(entry.id, "video", None, None)
    assert started is not None
    # Tapping Download picks up the download that's already running.
    job = client.post("/api/jobs", json={"id": info["id"], "type": "video"}).json()
    assert job["id"] == started.id
    assert wait_job(client, job["id"])["status"] == "ready"
