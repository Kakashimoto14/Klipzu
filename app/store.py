"""In-memory state: looked-up links, download jobs, and their files.

Klipzu runs as a single process on a small free-tier box, so a dict with
expiry is all the storage it needs. Nothing is written to disk except the
media files themselves, which are deleted when they expire.
"""

from __future__ import annotations

import logging
import secrets
import shutil
import threading
import time
from collections import OrderedDict
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

from . import extractor, media
from .config import settings
from .extractor import FriendlyError, MediaInfo

log = logging.getLogger("klipzu.store")


def new_id() -> str:
    return secrets.token_urlsafe(12)


# --------------------------------------------------------------------------
# Looked-up links


@dataclass
class Entry:
    id: str
    url: str
    platform: str
    media: MediaInfo
    created: float = field(default_factory=time.time)


class InfoCache:
    def __init__(self, ttl: int, max_items: int = 300):
        self.ttl = ttl
        self.max_items = max_items
        self._by_id: OrderedDict[str, Entry] = OrderedDict()
        self._by_url: dict[str, str] = {}
        self._lock = threading.Lock()

    def put(self, url: str, platform: str, info: MediaInfo) -> Entry:
        entry = Entry(new_id(), url, platform, info)
        with self._lock:
            self._by_id[entry.id] = entry
            self._by_url[url] = entry.id
            while len(self._by_id) > self.max_items:
                _, old = self._by_id.popitem(last=False)
                self._by_url.pop(old.url, None)
        return entry

    def get(self, entry_id: str) -> Entry | None:
        with self._lock:
            entry = self._by_id.get(entry_id)
            if entry and time.time() - entry.created > self.ttl:
                self._drop(entry)
                return None
            return entry

    def get_by_url(self, url: str) -> Entry | None:
        with self._lock:
            entry_id = self._by_url.get(url)
        return self.get(entry_id) if entry_id else None

    def _drop(self, entry: Entry) -> None:
        self._by_id.pop(entry.id, None)
        if self._by_url.get(entry.url) == entry.id:
            self._by_url.pop(entry.url, None)

    def sweep(self) -> None:
        now = time.time()
        with self._lock:
            for entry in [e for e in self._by_id.values() if now - e.created > self.ttl]:
                self._drop(entry)


# --------------------------------------------------------------------------
# Download jobs


@dataclass
class Job:
    id: str
    entry: Entry
    kind: str  # video | audio | images | image
    max_height: int | None = None
    index: int | None = None
    status: str = "queued"  # queued | downloading | processing | ready | error
    progress: float = 0.0
    stage: str = ""
    error: str | None = None
    path: Path | None = None
    filename: str | None = None
    size: int | None = None
    created: float = field(default_factory=time.time)
    started: float | None = None
    finished: float | None = None
    _parts_done: int = 0

    @property
    def dir(self) -> Path:
        return settings.work_dir / self.id

    def public(self) -> dict[str, Any]:
        return {
            "id": self.id,
            "status": self.status,
            "progress": round(self.progress, 3),
            "stage": self.stage,
            "error": self.error,
            "filename": self.filename,
            "size": self.size,
        }


class JobCancelled(Exception):
    pass


class JobManager:
    def __init__(self) -> None:
        self.jobs: dict[str, Job] = {}
        self._lock = threading.Lock()
        self._pool = ThreadPoolExecutor(max_workers=settings.max_concurrent_jobs, thread_name_prefix="klipzu-dl")

    def active_count(self) -> int:
        with self._lock:
            return sum(1 for j in self.jobs.values() if j.status in ("queued", "downloading", "processing"))

    def find(self, entry_id: str, kind: str, max_height: int | None, index: int | None) -> Job | None:
        """Reuse a download that's running or done, so asking twice is instant."""
        with self._lock:
            for job in self.jobs.values():
                if (job.entry.id, job.kind, job.max_height, job.index) != (entry_id, kind, max_height, index):
                    continue
                if job.status == "error":
                    continue
                if job.status == "ready" and not (job.path and job.path.exists()):
                    continue
                return job
        return None

    def submit(self, job: Job) -> Job:
        if self.active_count() >= settings.max_concurrent_jobs * 4:
            raise FriendlyError("Klipzu is busy right now. Try again in a minute.", 503)
        with self._lock:
            self.jobs[job.id] = job
        self._pool.submit(self._run, job)
        return job

    def get(self, job_id: str) -> Job | None:
        with self._lock:
            return self.jobs.get(job_id)

    # -- worker -----------------------------------------------------------

    def _run(self, job: Job) -> None:
        job.started = time.time()
        job.status = "downloading"
        job.stage = "Starting"
        try:
            job.dir.mkdir(parents=True, exist_ok=True)
            if job.kind in ("video", "audio"):
                path = self._run_ytdlp(job)
            else:
                path = media.download_images(job.entry.media, job.dir, job.index, self._image_progress(job),
                                             platform=job.entry.platform)
            path = Path(path)
            job.path = path
            job.filename = media.nice_filename(job.entry, job.kind, path, job.index)
            job.size = path.stat().st_size
            job.progress = 1.0
            job.stage = "Ready"
            job.status = "ready"
        except JobCancelled as exc:
            self._fail(job, str(exc) or "Download took too long and was stopped.")
        except FriendlyError as exc:
            self._fail(job, exc.message)
        except Exception as exc:  # noqa: BLE001 - never leak internals to the user
            log.exception("job %s crashed", job.id)
            self._fail(job, extractor.friendly_error(exc).message)
        finally:
            job.finished = time.time()

    def _fail(self, job: Job, message: str) -> None:
        job.status = "error"
        job.error = message
        job.stage = "Failed"
        shutil.rmtree(job.dir, ignore_errors=True)

    def _guard(self, job: Job, downloaded: int | None = None) -> None:
        if job.started and time.time() - job.started > settings.extract_timeout_s * 20:
            raise JobCancelled("Download took too long and was stopped.")
        if downloaded and downloaded > settings.max_filesize_bytes:
            raise JobCancelled(f"That file is bigger than this server's {settings.max_filesize_mb} MB limit.")

    def _run_ytdlp(self, job: Job) -> str:
        # A video+audio download happens in two parts that get merged.
        expected_parts = 2 if job.kind == "video" else 1

        def on_progress(d: dict) -> None:
            self._guard(job, d.get("downloaded_bytes"))
            status = d.get("status")
            if status == "downloading":
                total = d.get("total_bytes") or d.get("total_bytes_estimate")
                done = d.get("downloaded_bytes") or 0
                frac = min(done / total, 1.0) if total else 0.0
                part = min(job._parts_done, expected_parts - 1)
                job.progress = min(0.95, (part + frac) / expected_parts * 0.95)
                job.stage = "Downloading"
            elif status == "finished":
                job._parts_done += 1

        def on_postprocess(d: dict) -> None:
            if d.get("status") == "started":
                job.status = "processing"
                job.progress = max(job.progress, 0.95)
                pp = d.get("postprocessor") or ""
                job.stage = "Converting to MP3" if "ExtractAudio" in pp else "Finishing up"

        return extractor.download(
            job.entry.media.raw, job.kind, str(job.dir),
            max_height=job.max_height, progress=on_progress, postprocess=on_postprocess,
        )

    def _image_progress(self, job: Job):
        def report(done: int, total: int) -> None:
            self._guard(job)
            job.progress = done / max(total, 1) * 0.97
            job.stage = f"Saving photo {min(done + 1, total)} of {total}" if done < total else "Packing"
        return report

    # -- cleanup ----------------------------------------------------------

    def sweep(self) -> None:
        now = time.time()
        with self._lock:
            expired = [
                j for j in self.jobs.values()
                if j.finished and now - j.finished > settings.file_ttl_s
            ]
            for job in expired:
                self.jobs.pop(job.id, None)
        for job in expired:
            shutil.rmtree(job.dir, ignore_errors=True)
        # Leftovers from a crash or restart.
        if settings.work_dir.exists():
            for child in settings.work_dir.iterdir():
                if child.is_dir() and child.name not in self.jobs:
                    try:
                        if now - child.stat().st_mtime > settings.file_ttl_s:
                            shutil.rmtree(child, ignore_errors=True)
                    except OSError:
                        pass

    def shutdown(self) -> None:
        self._pool.shutdown(wait=False, cancel_futures=True)


infos = InfoCache(settings.info_ttl_s)
jobs = JobManager()
