"""Everything that talks to yt-dlp lives here.

The web layer never imports yt_dlp directly, so swapping or upgrading the
engine stays a one-file change.
"""

from __future__ import annotations

import json
import logging
import re
from dataclasses import dataclass, field
from typing import Any, Callable
from urllib.parse import urlsplit

import yt_dlp
from yt_dlp.extractor.tiktok import TikTokIE
from yt_dlp.utils import DownloadError, ExtractorError, traverse_obj, url_or_none

from .config import settings

log = logging.getLogger("klipzu.extractor")

# Only these yt-dlp extractors may run. This stops a redirect (for example a
# short link) from sending yt-dlp's generic extractor to an arbitrary page.
ALLOWED_EXTRACTORS = [
    "klipzu:tiktok",
    "tiktok",
    "vm.tiktok",
    "youtube",
    "youtube:clip",
    "youtube:shorts:pivot:audio",
    "instagram",
    "instagram:story",
    "facebook",
    "facebook:reel",
    "facebookredirecturl",
    "twitter",
    "twitter:card",
    "twitter:shortener",
    "twitter:broadcast",
]


class KlipzuTikTokIE(TikTokIE):
    """TikTok extractor that also understands photo slideshows.

    yt-dlp's built-in TikTok extractor only returns the soundtrack for
    /photo/ posts. This subclass reuses its webpage handling (impersonation,
    challenge cookies, error codes) and adds the slideshow images.
    """

    IE_NAME = "klipzu:tiktok"
    _VALID_URL = (
        r"https?://(?:www\.|m\.)?tiktokv?\.com/"
        r"(?:@(?P<user_id>[\w.-]+)?/(?:video|photo)|share/video|embed(?:/v2)?)/(?P<id>\d+)"
    )
    _TESTS: list = []
    _WORKING = True
    _ENABLED = True

    def _real_extract(self, url):
        video_id, user_id = self._match_valid_url(url).group("id", "user_id")
        page_url = self._create_url(user_id, video_id)
        video_data, status = self._extract_web_data_and_status(page_url, video_id)

        if video_data and status == 0:
            info = self._parse_aweme_video_web(video_data, page_url, video_id)
            images = extract_tiktok_images(video_data)
            if images:
                info["klipzu_images"] = images
                if not info.get("thumbnail"):
                    info["thumbnail"] = images[0]["url"]
            return info
        if status in (10216, 10222):
            self.raise_login_required("This post is private.")
        if status == 10204:
            raise ExtractorError("TikTok is blocking this server right now.", expected=True)
        raise ExtractorError(f"Post not available (status {status}).", video_id=video_id, expected=True)


def _pick_image_url(urls: list[str]) -> str | None:
    urls = [u for u in urls if url_or_none(u)]
    if not urls:
        return None
    # Prefer JPEG: it opens everywhere, including older phones' galleries.
    for u in urls:
        path = urlsplit(u).path.lower()
        if path.endswith((".jpeg", ".jpg")) or ".jpeg" in path or ".jpg" in path:
            return u
    return urls[0]


def extract_tiktok_images(video_data: dict) -> list[dict]:
    images = []
    for image in traverse_obj(video_data, ("imagePost", "images", ..., {dict})) or []:
        url = _pick_image_url(traverse_obj(image, ("imageURL", "urlList", ..., {str})) or [])
        if not url:
            continue
        images.append({
            "url": url,
            "width": image.get("imageWidth"),
            "height": image.get("imageHeight"),
        })
    return images


# --------------------------------------------------------------------------
# Friendly errors


class FriendlyError(Exception):
    """An error message that is safe and useful to show the user."""

    def __init__(self, message: str, status: int = 422):
        super().__init__(message)
        self.message = message
        self.status = status


_ERROR_RULES: list[tuple[re.Pattern, str]] = [
    (re.compile(r"confirm you.?re not a bot|sign in to confirm|po.?token", re.I),
     "YouTube is blocking this server as a bot. YouTube needs cookies set up on the server to work here."),
    (re.compile(r"challenge solving failed|javascript runtime|js runtime|ejs", re.I),
     "YouTube needs a JavaScript helper (Deno) that isn't installed on this server."),
    (re.compile(r"ffmpeg|ffprobe", re.I),
     "This server is missing ffmpeg, which Klipzu needs. Deploy it with the Dockerfile."),
    (re.compile(r"private|login|log in|sign in to view|permission", re.I),
     "This post is private or needs a login, so Klipzu can't get it."),
    (re.compile(r"blocked|429|too many requests|rate.?limit", re.I),
     "The platform is rate limiting this server. Try again in a minute."),
    (re.compile(r"geo|not available in your country|region", re.I),
     "This post isn't available in the server's region."),
    (re.compile(r"unsupported url|no suitable|is not a valid url", re.I),
     "That link isn't a single video or post Klipzu can read."),
    (re.compile(r"no video|there is no video|no media", re.I),
     "Klipzu couldn't find any video in that post."),
    (re.compile(r"removed|deleted|unavailable|not available|does not exist|404", re.I),
     "This post was removed or isn't available."),
    (re.compile(r"max.?filesize|larger than max|file is larger", re.I),
     "That file is too big for this server."),
    (re.compile(r"timed out|timeout", re.I),
     "The platform took too long to answer. Try again."),
]


def friendly_error(exc: BaseException) -> FriendlyError:
    if isinstance(exc, FriendlyError):
        return exc
    text = str(getattr(exc, "msg", None) or exc)
    for pattern, message in _ERROR_RULES:
        if pattern.search(text):
            return FriendlyError(message)
    return FriendlyError("Something went wrong reading that link. Check it and try again.", 502)


# --------------------------------------------------------------------------
# yt-dlp setup


def base_params() -> dict[str, Any]:
    params: dict[str, Any] = {
        "quiet": True,
        "no_warnings": True,
        "noprogress": True,
        "noplaylist": True,
        "playlist_items": "1",
        "socket_timeout": 20,
        "retries": 3,
        "fragment_retries": 5,
        "extractor_retries": 2,
        "concurrent_fragment_downloads": 4,
        "ignore_no_formats_error": True,
        "windowsfilenames": True,
        "trim_file_name": 120,
        "cachedir": False,
        "js_runtimes": {"deno": {}},
        "allowed_extractors": list(ALLOWED_EXTRACTORS),
        "max_filesize": settings.max_filesize_bytes,
        "logger": _YtdlpLogger(),
    }
    if settings.allow_any_host:
        params["allowed_extractors"] = ["klipzu:tiktok", "default"]
    if settings.cookies_file:
        params["cookiefile"] = settings.cookies_file
    if settings.proxy:
        params["proxy"] = settings.proxy
    return params


def make_ydl(extra: dict[str, Any] | None = None) -> yt_dlp.YoutubeDL:
    params = {**base_params(), **(extra or {})}
    ydl = yt_dlp.YoutubeDL(params, auto_init=False)
    # Our TikTok extractor goes first so it wins over the built-in one.
    ydl.add_info_extractor(KlipzuTikTokIE())
    ydl.add_default_info_extractors()
    return ydl


class _YtdlpLogger:
    """Sends yt-dlp output to our log and remembers its warnings.

    Some problems (a bot check, a missing JS runtime) only show up as
    warnings, so we keep them to explain an empty result to the user.
    """

    def __init__(self) -> None:
        self.warnings: list[str] = []

    def debug(self, msg: str) -> None:
        if msg.startswith("[debug]"):
            log.debug(msg)

    def info(self, msg: str) -> None:
        log.debug(msg)

    def warning(self, msg: str) -> None:
        self.warnings.append(msg)
        log.warning("yt-dlp warning: %s", msg)

    def error(self, msg: str) -> None:
        self.warnings.append(msg)
        log.warning("yt-dlp error: %s", msg)


# --------------------------------------------------------------------------
# Lookup


@dataclass
class MediaInfo:
    """A looked-up link, trimmed to what the app needs."""

    raw: dict[str, Any]
    title: str
    uploader: str | None
    duration: float | None
    thumbnail: str | None
    heights: list[int]
    has_video: bool
    has_audio: bool
    images: list[dict] = field(default_factory=list)

    @property
    def kind(self) -> str:
        return "images" if self.images and not self.has_video else "video" if self.has_video else "audio"


def _json_safe(info: dict) -> dict:
    # Same round trip yt-dlp does for --write-info-json / --load-info-json,
    # so the dict can be fed back in later to download.
    return json.loads(json.dumps(yt_dlp.YoutubeDL.sanitize_info(info), default=str))


def summarize(info: dict) -> MediaInfo:
    formats = info.get("formats") or []
    # Missing codec info means "unknown", which for these sites is almost
    # always a normal file with both picture and sound.
    audio_exts = {"mp3", "m4a", "aac", "opus", "ogg", "wav", "flac", "weba"}
    video_formats = [f for f in formats if f.get("vcodec") != "none" and f.get("ext") not in audio_exts
                     and not (f.get("vcodec") is None and f.get("format_note") == "audio")]
    audio_formats = [f for f in formats if f.get("acodec") != "none"]
    heights = sorted({int(f["height"]) for f in video_formats if f.get("height")}, reverse=True)
    # Keep the list short and meaningful: highest plus common steps below it.
    if heights:
        top = heights[0]
        steps = [h for h in (2160, 1440, 1080, 720, 480, 360) if h < top and any(x <= h for x in heights)]
        heights = [top] + steps

    images = info.get("klipzu_images") or []
    has_video = bool(video_formats) and not images
    title = (info.get("title") or info.get("description") or "Untitled").strip()
    title = re.sub(r"\s+", " ", title)[:200]

    return MediaInfo(
        raw=info,
        title=title,
        uploader=info.get("uploader") or info.get("channel") or info.get("creator"),
        duration=info.get("duration"),
        thumbnail=info.get("thumbnail"),
        heights=heights,
        has_video=has_video,
        has_audio=bool(audio_formats) or has_video,
        images=images,
    )


def lookup(url: str) -> MediaInfo:
    """Read a link's metadata without downloading the media."""
    logger = _YtdlpLogger()
    try:
        with make_ydl({"skip_download": True, "logger": logger}) as ydl:
            info = ydl.extract_info(url, download=False)
    except (DownloadError, ExtractorError) as exc:
        log.warning("lookup failed for %s: %s", url, exc)
        raise friendly_error(exc) from None

    def explain(fallback: str) -> FriendlyError:
        # yt-dlp returned a result but only warnings say why it's empty.
        for warning in reversed(logger.warnings):
            err = friendly_error(Exception(warning))
            if err.status != 502:
                return err
        if logger.warnings:
            log.warning("empty result for %s; warnings: %s", url, logger.warnings)
        return FriendlyError(fallback)

    if not info:
        raise FriendlyError("Klipzu couldn't read that link.")
    if info.get("_type") == "playlist":
        entries = [e for e in info.get("entries") or [] if e]
        if not entries:
            raise explain("That link has nothing Klipzu can download.")
        info = entries[0]

    if info.get("is_live"):
        raise FriendlyError("Live streams can't be downloaded. Try again after the stream ends.")
    duration = info.get("duration")
    if duration and duration > settings.max_duration_s:
        hours = settings.max_duration_s / 3600
        raise FriendlyError(f"That video is too long. The limit is {hours:g} hours.")

    media = summarize(_json_safe(info))
    if not media.has_video and not media.has_audio and not media.images:
        raise explain("Klipzu couldn't find any video, audio or photos in that post.")
    return media


# --------------------------------------------------------------------------
# Download


def video_format(max_height: int | None) -> str:
    h = f"[height<={max_height}]" if max_height else ""
    clean = "[format_note!*=?watermarked]"
    return "/".join([
        f"bv*{h}{clean}+ba",
        f"b{h}{clean}",
        f"bv*{h}+ba",
        f"b{h}",
        "bv*+ba",
        "b",
    ])


ProgressFn = Callable[[dict], None]


def download(raw_info: dict, kind: str, out_dir: str, *, max_height: int | None = None,
             progress: ProgressFn | None = None, postprocess: ProgressFn | None = None) -> str:
    """Download media for a looked-up link. Returns the final file path."""
    params: dict[str, Any] = {
        "outtmpl": {"default": "%(title).70B [%(id)s].%(ext)s"},
        "paths": {"home": out_dir, "temp": out_dir},
        "overwrites": True,
        "progress_hooks": [progress] if progress else [],
        "postprocessor_hooks": [postprocess] if postprocess else [],
        "ignore_no_formats_error": False,
    }
    if kind == "video":
        params.update({
            "format": video_format(max_height),
            # Highest resolution first; at equal resolution prefer H.264/AAC in
            # MP4, which plays on every phone.
            "format_sort": ["res", "vcodec:h264", "acodec:aac", "ext:mp4:m4a"],
            "merge_output_format": "mp4",
        })
    elif kind == "audio":
        params.update({
            "format": "ba/b",
            "format_sort": ["abr", "asr"],
            "postprocessors": [
                {"key": "FFmpegExtractAudio", "preferredcodec": "mp3", "preferredquality": "0"},
                {"key": "FFmpegMetadata", "add_metadata": True},
            ],
        })
    else:
        raise ValueError(f"unknown kind {kind}")

    info = json.loads(json.dumps(raw_info))
    try:
        with make_ydl(params) as ydl:
            result = ydl.process_ie_result(info, download=True)
    except (DownloadError, ExtractorError) as exc:
        log.info("download failed: %s", exc)
        raise friendly_error(exc) from None

    path = traverse_obj(result, ("requested_downloads", -1, "filepath"))
    if path:
        return path
    raise FriendlyError("No file came out. It may be bigger than this server allows. Try a lower quality.", 502)
