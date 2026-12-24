"""Klipzu web server: JSON API + the installable web app."""

from __future__ import annotations

import asyncio
import contextlib
import logging
import shutil
import time
from pathlib import Path
from typing import Literal
from urllib.parse import urlsplit

import httpx
from fastapi import FastAPI, HTTPException, Request
from fastapi.responses import FileResponse, JSONResponse, Response
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel, Field
from starlette.concurrency import run_in_threadpool
from yt_dlp import version as yt_dlp_version

from . import __version__, extractor, media, urls
from .config import settings
from .extractor import FriendlyError
from .ratelimit import client_ip, limiter
from .store import Job, infos, jobs, new_id

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
log = logging.getLogger("klipzu")

WEB_DIR = Path(__file__).resolve().parent.parent / "web"

# Lookups are the slow part (seconds each). Cap how many run at once so a
# burst of requests can't starve downloads on a small box.
_lookup_slots = asyncio.Semaphore(4)
_http: httpx.Client | None = None


async def _janitor() -> None:
    while True:
        await asyncio.sleep(60)
        try:
            infos.sweep()
            jobs.sweep()
            limiter.sweep()
        except Exception:  # noqa: BLE001
            log.exception("cleanup failed")


@contextlib.asynccontextmanager
async def lifespan(_: FastAPI):
    global _http
    settings.work_dir.mkdir(parents=True, exist_ok=True)
    _http = httpx.Client(timeout=15, follow_redirects=True, limits=httpx.Limits(max_connections=20))
    task = asyncio.create_task(_janitor())
    log.info("Klipzu %s ready (work dir %s)", __version__, settings.work_dir)
    for tool in ("ffmpeg", "deno"):
        if not shutil.which(tool):
            log.error("%s is not installed: downloads will fail. Deploy with the Dockerfile.", tool)
    try:
        yield
    finally:
        task.cancel()
        _http.close()
        jobs.shutdown()


app = FastAPI(title="Klipzu", version=__version__, lifespan=lifespan, docs_url=None, redoc_url=None,
              openapi_url=None)


# --------------------------------------------------------------------------
# Security headers on every response

CSP = "; ".join([
    "default-src 'self'",
    "img-src 'self' data: blob:",
    "media-src 'self' blob:",
    "style-src 'self'",
    "script-src 'self'",
    "connect-src 'self'",
    "manifest-src 'self'",
    "worker-src 'self'",
    "object-src 'none'",
    "base-uri 'none'",
    "frame-ancestors 'none'",
    "form-action 'self'",
])


@app.middleware("http")
async def security_headers(request: Request, call_next):
    response: Response = await call_next(request)
    h = response.headers
    h.setdefault("Content-Security-Policy", CSP)
    h.setdefault("X-Content-Type-Options", "nosniff")
    h.setdefault("Referrer-Policy", "no-referrer")
    h.setdefault("X-Frame-Options", "DENY")
    h.setdefault("Permissions-Policy", "camera=(), microphone=(), geolocation=(), payment=()")
    h.setdefault("Cross-Origin-Opener-Policy", "same-origin")
    if request.url.scheme == "https" or request.headers.get("x-forwarded-proto") == "https":
        h.setdefault("Strict-Transport-Security", "max-age=31536000; includeSubDomains")
    path = request.url.path
    if path.startswith("/api/"):
        h.setdefault("Cache-Control", "no-store")
    elif path in ("/", "/share", "/sw.js", "/manifest.webmanifest") or path.endswith(".html"):
        h["Cache-Control"] = "no-cache"
    elif path.startswith("/icons/"):
        h["Cache-Control"] = "public, max-age=86400"
    elif path.startswith("/assets/"):
        # Revalidate every time: tiny files, and old code must never linger.
        h["Cache-Control"] = "no-cache"
    return response


@app.exception_handler(FriendlyError)
async def friendly_handler(_: Request, exc: FriendlyError):
    return JSONResponse({"error": exc.message}, status_code=exc.status)


def _rate_limit(request: Request) -> None:
    wait = limiter.hit(client_ip(request))
    if wait:
        raise HTTPException(429, detail=f"Slow down a little. Try again in {int(wait)} seconds.",
                            headers={"Retry-After": str(int(wait))})


@app.exception_handler(HTTPException)
async def http_handler(_: Request, exc: HTTPException):
    return JSONResponse({"error": exc.detail}, status_code=exc.status_code, headers=exc.headers)


# --------------------------------------------------------------------------
# API


class InfoRequest(BaseModel):
    url: str = Field(min_length=1, max_length=4000)


class JobRequest(BaseModel):
    id: str = Field(min_length=4, max_length=40, pattern=r"^[A-Za-z0-9_-]+$")
    type: Literal["video", "audio", "images"]
    quality: int | None = Field(default=None, ge=144, le=4320)
    index: int | None = Field(default=None, ge=0, le=100)


def _entry_payload(entry) -> dict:
    m = entry.media
    return {
        "id": entry.id,
        "platform": entry.platform,
        "platform_name": (urls.PLATFORM_NAMES[entry.platform] if entry.platform != "other"
                          else urls.site_name(urlsplit(entry.url).hostname or "") or "Link"),
        "url": entry.url,
        "title": m.title,
        "uploader": m.uploader,
        "duration": m.duration,
        "kind": m.kind,
        "thumbnail": f"/api/media/{entry.id}/thumb" if m.thumbnail else None,
        "video": {"qualities": m.qualities} if m.has_video else None,
        "audio": m.has_audio,
        "images": [
            {"index": i, "src": f"/api/media/{entry.id}/image/{i}", "width": img.get("width"),
             "height": img.get("height")}
            for i, img in enumerate(m.images)
        ],
    }


@app.get("/healthz")
async def healthz():
    return {
        "ok": True,
        "version": __version__,
        "active_jobs": jobs.active_count(),
        # Quick way to see if a deploy is missing a tool Klipzu needs.
        "tools": {name: bool(shutil.which(name)) for name in ("ffmpeg", "ffprobe", "deno")},
        "yt_dlp": yt_dlp_version.__version__,
    }


@app.post("/api/info")
async def api_info(body: InfoRequest, request: Request):
    try:
        url, platform = urls.normalize(body.url, allow_any_host=settings.allow_any_host)
        if platform == "other" and not settings.allow_any_host:
            # DNS lookup is blocking, so do it off the event loop.
            await run_in_threadpool(urls.normalize, url, check_dns=True)
    except urls.InvalidLink as exc:
        raise FriendlyError(str(exc), 400) from None

    cached = infos.get_by_url(url)
    if cached:
        return _entry_payload(cached)

    _rate_limit(request)
    started = time.perf_counter()
    async with _lookup_slots:
        try:
            info = await asyncio.wait_for(run_in_threadpool(extractor.lookup, url), settings.extract_timeout_s)
        except asyncio.TimeoutError:
            raise FriendlyError("The platform took too long to answer. Try again.", 504) from None
    entry = infos.put(url, platform, info)
    log.info("lookup %s %s in %.1fs", platform, entry.media.kind, time.perf_counter() - started)
    _prefetch(entry)
    return _entry_payload(entry)


PREFETCH_MAX_DURATION_S = 5 * 60


def _prefetch(entry) -> None:
    """Start downloading short videos in best quality right away, while the
    person is still looking at the preview. When they tap Download it's
    usually already done."""
    m = entry.media
    if not m.has_video or not m.duration or m.duration > PREFETCH_MAX_DURATION_S:
        return
    if jobs.active_count() >= settings.max_concurrent_jobs:
        return  # don't let speculative work delay real downloads
    if jobs.find(entry.id, "video", None, None):
        return
    try:
        jobs.submit(Job(id=new_id(), entry=entry, kind="video"))
    except FriendlyError:
        pass


@app.post("/api/jobs", status_code=201)
async def api_create_job(body: JobRequest, request: Request):
    entry = infos.get(body.id)
    if not entry:
        raise FriendlyError("That link expired. Paste it again.", 410)
    m = entry.media
    if body.type == "video" and not m.has_video:
        raise FriendlyError("This post has no video. Try MP3 or photos.", 400)
    if body.type == "audio" and not m.has_audio:
        raise FriendlyError("This post has no audio.", 400)
    if body.type == "images" and not m.images:
        raise FriendlyError("This post has no photos.", 400)
    max_height = body.quality if body.type == "video" else None
    index = body.index if body.type == "images" else None
    existing = jobs.find(entry.id, body.type, max_height, index)
    if existing:
        return existing.public()
    _rate_limit(request)

    job = jobs.submit(Job(id=new_id(), entry=entry, kind=body.type, max_height=max_height, index=index))
    return job.public()


@app.get("/api/jobs/{job_id}")
async def api_job(job_id: str):
    job = jobs.get(job_id)
    if not job:
        raise FriendlyError("That download expired. Start it again.", 404)
    return job.public()


@app.get("/api/jobs/{job_id}/file")
async def api_job_file(job_id: str):
    job = jobs.get(job_id)
    if not job or job.status != "ready" or not job.path or not job.path.exists():
        raise FriendlyError("That file isn't ready or has expired.", 404)
    return FileResponse(job.path, filename=job.filename, content_disposition_type="attachment")


@app.get("/api/media/{entry_id}/thumb")
async def api_thumb(entry_id: str):
    entry = infos.get(entry_id)
    if not entry or not entry.media.thumbnail:
        raise FriendlyError("Not found.", 404)
    return await _proxy_image(entry, entry.media.thumbnail)


@app.get("/api/media/{entry_id}/image/{index}")
async def api_image(entry_id: str, index: int):
    entry = infos.get(entry_id)
    if not entry or not 0 <= index < len(entry.media.images):
        raise FriendlyError("Not found.", 404)
    return await _proxy_image(entry, entry.media.images[index]["url"])


async def _proxy_image(entry, url: str) -> Response:
    assert _http is not None
    content, ctype = await asyncio.to_thread(
        media.fetch_remote_image, _http, url, media.request_headers(entry.platform))
    return Response(content, media_type=ctype, headers={"Cache-Control": "private, max-age=600"})


# --------------------------------------------------------------------------
# Web app


@app.get("/share", include_in_schema=False)
async def share_target():
    # The phone's share sheet opens /share?url=...&text=...; the page reads them.
    return FileResponse(WEB_DIR / "index.html")


app.mount("/", StaticFiles(directory=WEB_DIR, html=True), name="web")
