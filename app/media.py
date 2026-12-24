"""Photos, thumbnails and file naming."""

from __future__ import annotations

import re
import unicodedata
import zipfile
from pathlib import Path
from typing import TYPE_CHECKING, Callable
from urllib.parse import urlsplit

import httpx

from . import netguard
from .config import settings
from .extractor import FriendlyError, MediaInfo

if TYPE_CHECKING:
    from .store import Entry

MAX_IMAGE_BYTES = 30 * 1024 * 1024
BROWSER_UA = (
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
)
REFERERS = {
    "tiktok": "https://www.tiktok.com/",
    "instagram": "https://www.instagram.com/",
    "facebook": "https://www.facebook.com/",
    "x": "https://x.com/",
    "youtube": "https://www.youtube.com/",
}
_EXT_BY_TYPE = {"image/jpeg": ".jpg", "image/png": ".png", "image/webp": ".webp", "image/heic": ".heic",
                "image/avif": ".avif", "image/gif": ".gif"}


def safe_remote_url(url: str | None) -> bool:
    """Media URLs come from the platform, but never fetch local/private addresses."""
    if not url:
        return False
    parts = urlsplit(url)
    if parts.scheme not in ("http", "https") or not parts.hostname:
        return False
    if settings.allow_any_host:
        return True
    if netguard.is_local_name(parts.hostname):
        return False
    try:
        return netguard.is_public_ip(parts.hostname)
    except ValueError:
        return True  # a name: netguard checks its addresses when it's opened


def request_headers(platform: str) -> dict[str, str]:
    headers = {"User-Agent": BROWSER_UA, "Accept": "image/avif,image/webp,image/jpeg,image/*;q=0.8"}
    referer = REFERERS.get(platform)
    if referer:
        headers["Referer"] = referer
    return headers


def _ext_for(content_type: str, url: str) -> str:
    ext = _EXT_BY_TYPE.get(content_type.split(";")[0].strip().lower())
    if ext:
        return ext
    suffix = Path(urlsplit(url).path).suffix.lower()
    return suffix if suffix in _EXT_BY_TYPE.values() or suffix == ".jpeg" else ".jpg"


def fetch_image_to(client: httpx.Client, url: str, dest_stem: Path) -> Path:
    if not safe_remote_url(url):
        raise FriendlyError("That photo link isn't allowed.")
    with client.stream("GET", url) as resp:
        if resp.status_code != 200:
            raise FriendlyError("The platform refused to send that photo. Try again.", 502)
        ctype = resp.headers.get("content-type", "")
        if not ctype.startswith("image/"):
            raise FriendlyError("The platform sent something that isn't a photo.", 502)
        path = dest_stem.with_suffix(_ext_for(ctype, url))
        size = 0
        with path.open("wb") as fh:
            for chunk in resp.iter_bytes(64 * 1024):
                size += len(chunk)
                if size > MAX_IMAGE_BYTES:
                    raise FriendlyError("That photo is too big.")
                fh.write(chunk)
    return path


def download_images(info: MediaInfo, out_dir: Path, index: int | None,
                    report: Callable[[int, int], None], platform: str = "tiktok") -> Path:
    images = info.images
    if not images:
        raise FriendlyError("This post has no photos.")
    if index is not None:
        if not 0 <= index < len(images):
            raise FriendlyError("That photo doesn't exist.")
        picks = [(index, images[index])]
    else:
        picks = list(enumerate(images))

    paths: list[Path] = []
    with httpx.Client(headers=request_headers(platform), timeout=20, follow_redirects=True,
                      limits=httpx.Limits(max_connections=6)) as client:
        for n, (i, image) in enumerate(picks):
            report(n, len(picks))
            paths.append(fetch_image_to(client, image["url"], out_dir / f"photo-{i + 1:02d}"))
    report(len(picks), len(picks))

    if len(paths) == 1:
        return paths[0]
    archive = out_dir / "photos.zip"
    # Photos are already compressed; storing them is faster and loses nothing.
    with zipfile.ZipFile(archive, "w", compression=zipfile.ZIP_STORED) as zf:
        for path in paths:
            zf.write(path, arcname=path.name)
    return archive


def fetch_remote_image(client: httpx.Client, url: str, headers: dict[str, str]):
    """Fetch one image for preview. Returns (bytes, content_type).

    Not async on purpose: the server's event loop looks names up without going through netguard.
    """
    if not safe_remote_url(url):
        raise FriendlyError("That image link isn't allowed.", 400)
    try:
        resp = client.get(url, headers=headers)
    except httpx.HTTPError:
        raise FriendlyError("Couldn't load that image.", 502) from None
    ctype = resp.headers.get("content-type", "")
    if resp.status_code != 200 or not ctype.startswith("image/"):
        raise FriendlyError("Couldn't load that image.", 502)
    if len(resp.content) > MAX_IMAGE_BYTES:
        raise FriendlyError("That image is too big.", 502)
    return resp.content, ctype.split(";")[0]


# --------------------------------------------------------------------------
# File names


def _clean(text: str, limit: int) -> str:
    text = unicodedata.normalize("NFC", text or "")
    text = re.sub(r"https?://\S+", "", text)
    text = re.sub(r"#\w+", "", text)  # hashtags make filenames unreadable
    text = re.sub(r'[\\/:*?"<>|\x00-\x1f]+', " ", text)
    text = re.sub(r"\s+", " ", text).strip(" .-_")
    if len(text) > limit:
        text = text[:limit].rsplit(" ", 1)[0].rstrip(" .-_") or text[:limit]
    return text


def nice_filename(entry: "Entry", kind: str, path: Path, index: int | None) -> str:
    info = entry.media
    title = _clean(info.title, 60)
    who = _clean(info.uploader or "", 30)
    base = " - ".join(p for p in (who, title) if p) or f"klipzu-{info.raw.get('id', 'download')}"
    if kind == "images" and index is not None:
        base += f" ({index + 1})"
    elif kind == "images" and path.suffix == ".zip":
        base += " (photos)"
    return f"{base}{path.suffix.lower()}"
