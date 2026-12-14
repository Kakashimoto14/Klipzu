"""Runtime settings, all overridable with environment variables."""

from __future__ import annotations

import os
import tempfile
from dataclasses import dataclass, field
from pathlib import Path


def _int(name: str, default: int) -> int:
    try:
        return int(os.environ.get(name, default))
    except ValueError:
        return default


def _bool(name: str, default: bool = False) -> bool:
    value = os.environ.get(name)
    if value is None:
        return default
    return value.strip().lower() in {"1", "true", "yes", "on"}


@dataclass(frozen=True)
class Settings:
    # Where in-progress and finished files live. Wiped per job.
    work_dir: Path = field(
        default_factory=lambda: Path(os.environ.get("KLIPZU_WORK_DIR") or Path(tempfile.gettempdir()) / "klipzu")
    )
    # Biggest single file we will produce (MB). Free hosts have small disks.
    max_filesize_mb: int = field(default_factory=lambda: _int("KLIPZU_MAX_FILESIZE_MB", 500))
    # Longest media we accept (seconds). Keeps a 10 hour stream from hogging the box.
    max_duration_s: int = field(default_factory=lambda: _int("KLIPZU_MAX_DURATION_S", 3 * 60 * 60))
    # Downloads that may run at the same time.
    max_concurrent_jobs: int = field(default_factory=lambda: _int("KLIPZU_MAX_CONCURRENT_JOBS", 3))
    # How long a finished file stays available (seconds).
    file_ttl_s: int = field(default_factory=lambda: _int("KLIPZU_FILE_TTL_S", 15 * 60))
    # How long a looked-up link stays cached (seconds).
    info_ttl_s: int = field(default_factory=lambda: _int("KLIPZU_INFO_TTL_S", 20 * 60))
    # Requests per minute per IP for lookups and downloads.
    rate_limit_per_min: int = field(default_factory=lambda: _int("KLIPZU_RATE_LIMIT_PER_MIN", 20))
    # Hard limit for one extraction / download, seconds.
    extract_timeout_s: int = field(default_factory=lambda: _int("KLIPZU_EXTRACT_TIMEOUT_S", 45))
    # Optional Netscape cookies file (helps with YouTube bot checks, private IG, etc).
    cookies_file: str | None = field(default_factory=lambda: os.environ.get("KLIPZU_COOKIES_FILE") or None)
    # Optional outbound proxy for yt-dlp (e.g. residential proxy if a host IP is blocked).
    proxy: str | None = field(default_factory=lambda: os.environ.get("KLIPZU_PROXY") or None)
    # Trust X-Forwarded-For (only when behind a known reverse proxy like Render/Koyeb).
    trust_proxy_headers: bool = field(default_factory=lambda: _bool("KLIPZU_TRUST_PROXY", True))
    # Testing only: allow any host instead of the supported platforms list.
    allow_any_host: bool = field(default_factory=lambda: _bool("KLIPZU_ALLOW_ANY_HOST", False))

    @property
    def max_filesize_bytes(self) -> int:
        return self.max_filesize_mb * 1024 * 1024


settings = Settings()
