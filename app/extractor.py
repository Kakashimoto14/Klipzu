"""Everything that talks to yt-dlp lives here.

The web layer never imports yt_dlp directly, so swapping or upgrading the
engine stays a one-file change.
"""

from __future__ import annotations

import contextlib
import json
import logging
import os
import re
import shutil
import subprocess
from dataclasses import dataclass, field
from typing import Any, Callable
from urllib.parse import urlsplit

import yt_dlp
from yt_dlp.extractor.tiktok import TikTokIE
from yt_dlp.utils import DownloadError, ExtractorError, traverse_obj, url_or_none

from . import netguard
from .config import settings

log = logging.getLogger("klipzu.extractor")

netguard.install()

# Every yt-dlp extractor is allowed (about 1,800 sites plus the generic one,
# which finds videos embedded in any page). Ours goes first for TikTok.
ALLOWED_EXTRACTORS = ["klipzu:tiktok", "default"]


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
    (re.compile(re.escape(netguard.BLOCKED)), "That link points to a private address."),
    (re.compile(r"confirm you.?re not a bot|sign in to confirm|po.?token", re.I),
     "YouTube takes this website's server for a bot and blocks it. The Klipzu Android app downloads YouTube on your own connection."),
    (re.compile(r"challenge solving failed|javascript runtime|js runtime|ejs", re.I),
     "YouTube needs a JavaScript helper (Deno) that isn't installed on this server."),
    (re.compile(r"ffmpeg|ffprobe", re.I),
     "This server is missing ffmpeg, which Klipzu needs. Deploy it with the Dockerfile."),
    (re.compile(r"private|login|log in|sign in to view|permission", re.I),
     "This post is private or needs a login, so Klipzu can't get it."),
    (re.compile(r"age.?restrict|confirm your age|inappropriate for some users", re.I),
     "This video is age-restricted, so it needs a logged-in account (cookies) on the server."),
    (re.compile(r"HTTP Error 403|forbidden", re.I),
     "The site refused to talk to this server. Some sites block cloud servers."),
    (re.compile(r"requested format is not available|no video formats found", re.I),
     "The site didn't give this server any downloadable file. It may be blocking cloud servers."),
    (re.compile(r"blocked|429|too many requests|rate.?limit", re.I),
     "The platform is rate limiting this server. Try again in a minute."),
    (re.compile(r"geo|not available in your country|region", re.I),
     "This post isn't available in the server's region."),
    (re.compile(r"unsupported url|no suitable|is not a valid url", re.I),
     "Klipzu couldn't find a video on that page. Try the link to the post itself."),
    (re.compile(r"no video|there is no video|no media", re.I),
     "Klipzu couldn't find any video in that post."),
    (re.compile(r"removed|deleted|unavailable|not available|does not exist|404", re.I),
     "This post was removed or isn't available."),
    (re.compile(r"max.?filesize|larger than max|file is larger", re.I),
     "That file is too big for this server."),
    (re.compile(r"timed out|timeout", re.I),
     "The platform took too long to answer. Try again."),
]


def _clean_detail(text: str) -> str:
    """yt-dlp's message, trimmed to something safe and readable."""
    text = text.splitlines()[0] if text else ""
    text = re.sub(r"^(ERROR|WARNING):\s*", "", text)
    text = re.sub(r"^\[[^\]]+\]\s*[^:\s]*:\s*", "", text)  # "[youtube] abc123: "
    text = re.sub(r"https?://\S+", "", text)
    text = re.sub(r"\s*(Use|See|Confirm you are on the latest).*$", "", text)  # CLI hints
    text = re.sub(r"\s+", " ", text).strip(" .;:")
    return text[:180]


def friendly_error(exc: BaseException, warnings: list[str] | None = None) -> FriendlyError:
    if isinstance(exc, FriendlyError):
        return exc
    text = str(getattr(exc, "msg", None) or exc)
    # Warnings often hold the real cause (e.g. a failed YouTube JS challenge
    # makes the final error just "Requested format is not available").
    for candidate in [*reversed(warnings or []), text]:
        for pattern, message in _ERROR_RULES:
            if pattern.search(candidate):
                return FriendlyError(message)
    detail = _clean_detail(text)
    if detail:
        return FriendlyError(f"Klipzu couldn't read that link. The site said: {detail}.", 502)
    return FriendlyError("Something went wrong reading that link. Check it and try again.", 502)


# --------------------------------------------------------------------------
# yt-dlp setup


_cookie_copy: str | None = None


def cookies_path() -> str | None:
    """A writable copy of the cookies file, if one is configured.

    yt-dlp saves updated cookies back to the file it was given, and secret
    files on hosts like Render are read-only, so work on a copy.
    """
    global _cookie_copy
    source = settings.cookies_file
    if not source:
        return None
    if _cookie_copy and os.path.exists(_cookie_copy):
        return _cookie_copy
    if not os.path.isfile(source):
        log.error("KLIPZU_COOKIES_FILE %s does not exist", source)
        return None
    settings.work_dir.mkdir(parents=True, exist_ok=True)
    dest = str(settings.work_dir / "cookies.txt")
    shutil.copyfile(source, dest)
    os.chmod(dest, 0o600)
    _cookie_copy = dest
    log.info("using cookies from %s", source)
    return dest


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
        # Speed: fetch HLS/DASH pieces in parallel, and ask for big files in
        # 10 MB chunks, which avoids YouTube's per-request speed throttling.
        "concurrent_fragment_downloads": 8,
        "http_chunk_size": 10 * 1024 * 1024,
        "buffersize": 1024 * 1024,
        "ignore_no_formats_error": True,
        "windowsfilenames": True,
        "trim_file_name": 120,
        "cachedir": False,
        "js_runtimes": {"deno": {}},
        "allowed_extractors": list(ALLOWED_EXTRACTORS),
        "max_filesize": settings.max_filesize_bytes,
        "logger": _YtdlpLogger(),
    }
    cookies = cookies_path()
    if cookies:
        params["cookiefile"] = cookies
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
    qualities: list[dict]  # [{"height": 1920, "label": "1080p"}, ...] best first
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


def quality_options(video_formats: list[dict]) -> list[dict]:
    """Quality choices, labelled the way people expect.

    A vertical TikTok is 1080x1920; people call that 1080p, not 1920p. So
    the label uses the short side, while "height" (what the download
    filters on) stays the real height.
    """
    by_short: dict[int, int] = {}
    for f in video_formats:
        height = f.get("height")
        if not height:
            continue
        short = min(int(height), int(f.get("width") or height))
        by_short[short] = max(by_short.get(short, 0), int(height))
    if not by_short:
        return []
    shorts = sorted(by_short, reverse=True)
    top = shorts[0]
    picks = [top] + [step for step in (2160, 1440, 1080, 720, 480, 360)
                     if step < top and any(x <= step for x in shorts)]
    options = []
    for step in picks:
        fits = [x for x in shorts if x <= step]
        height = max(by_short[x] for x in fits)
        if options and options[-1]["height"] == height:
            continue
        options.append({"height": height, "label": f"{max(fits)}p"})
    return options


def summarize(info: dict) -> MediaInfo:
    formats = info.get("formats") or []
    # Missing codec info means "unknown", which for these sites is almost
    # always a normal file with both picture and sound.
    audio_exts = {"mp3", "m4a", "aac", "opus", "ogg", "wav", "flac", "weba"}
    video_formats = [f for f in formats if f.get("vcodec") != "none" and f.get("ext") not in audio_exts
                     and not (f.get("vcodec") is None and f.get("format_note") == "audio")]
    audio_formats = [f for f in formats if f.get("acodec") != "none"]
    if _is_tiktok(info):
        # Only files with sound count for TikTok (see video_format).
        video_formats = [f for f in video_formats if f.get("acodec") != "none"] or video_formats
    qualities = quality_options(video_formats)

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
        qualities=qualities,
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
        log.warning("lookup failed for %s: %s | warnings: %s", url, exc, logger.warnings)
        raise friendly_error(exc, logger.warnings) from None

    def explain(fallback: str) -> FriendlyError:
        # yt-dlp returned a result but only warnings say why it's empty.
        for warning in reversed(logger.warnings):
            for pattern, message in _ERROR_RULES:
                if pattern.search(warning):
                    return FriendlyError(message)
        if logger.warnings:
            log.warning("empty result for %s; warnings: %s", url, logger.warnings)
            return FriendlyError(f"{fallback} The site said: {_clean_detail(logger.warnings[-1])}.")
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


def video_format(max_height: int | None, *, combined_only: bool = False) -> str:
    """yt-dlp format selector for the video download.

    combined_only: pick a single file that already has picture and sound.
    TikTok needs this: its separate "audio" format is the post's music
    track, not the video's own sound, so merging it with a video-only
    stream gives a file whose sound doesn't match and that stutters.
    """
    h = f"[height<={max_height}]" if max_height else ""
    clean = "[format_note!*=?watermarked][format_note!=?UNPLAYABLE]"
    if combined_only:
        return "/".join([f"b{h}{clean}", f"b{h}", "b"])
    return "/".join([
        f"bv*{h}{clean}+ba",
        f"b{h}{clean}",
        f"bv*{h}+ba",
        f"b{h}",
        "bv*+ba",
        "b",
    ])


def _is_tiktok(info: dict) -> bool:
    return "tiktok" in str(info.get("extractor_key") or info.get("extractor") or "").lower()


def faststart(path: str) -> str:
    """Move the MP4 index to the front so phones start playing instantly and
    seek smoothly. Stream copy only: no quality change, takes about a second."""
    if not path.lower().endswith(".mp4"):
        return path
    tmp = path[:-4] + ".faststart.mp4"
    try:
        subprocess.run(
            ["ffmpeg", "-nostdin", "-loglevel", "error", "-y", "-i", path,
             "-map", "0", "-c", "copy", "-movflags", "+faststart", tmp],
            check=True, timeout=120,
        )
        os.replace(tmp, path)
    except (subprocess.SubprocessError, OSError) as exc:
        log.warning("faststart skipped: %s", exc)
        with contextlib.suppress(OSError):
            os.remove(tmp)
    return path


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
            "format": video_format(max_height, combined_only=_is_tiktok(raw_info)),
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
    logger = _YtdlpLogger()
    params["logger"] = logger
    try:
        with make_ydl(params) as ydl:
            result = ydl.process_ie_result(info, download=True)
    except (DownloadError, ExtractorError) as exc:
        log.warning("download failed: %s | warnings: %s", exc, logger.warnings)
        raise friendly_error(exc, logger.warnings) from None

    path = traverse_obj(result, ("requested_downloads", -1, "filepath"))
    if path:
        if kind == "video":
            if postprocess:
                postprocess({"status": "started", "postprocessor": "Faststart"})
            faststart(path)
        return path
    raise FriendlyError("No file came out. It may be bigger than this server allows. Try a lower quality.", 502)
