"""Klipzu plugin for yt-dlp: TikTok photo slideshows and live photos.

yt-dlp's TikTok extractor returns only the soundtrack for /photo/ posts.
This subclass reuses its page handling and adds the images as
"klipzu_images" in the info JSON. A live photo also carries a short clip:
it is added as "motion" (with the headers needed to fetch it).
Plugins load before built-in extractors.
"""

from urllib.parse import urlsplit

from yt_dlp.extractor.tiktok import TikTokIE
from yt_dlp.utils import ExtractorError, traverse_obj, url_or_none


_VIDEO_HINTS = ('video', 'live', 'motion', 'play', 'clip')


def _looks_like_video(u):
    path = urlsplit(u).path.lower()
    return (
        '/video/' in path or path.endswith(('.mp4', '.mov', '.m4v', '.webm'))
        or 'mime_type=video' in u or 'video_mp4' in u
    ) and 'tplv' not in path and not path.endswith(('.jpeg', '.jpg', '.webp', '.heic', '.png', '.image'))


def _find_motion(obj, path=()):
    """The clip of a live photo, wherever TikTok put it in the image's data."""
    found = []

    def walk(o, keys):
        if isinstance(o, dict):
            for k, v in o.items():
                walk(v, keys + (str(k).lower(),))
        elif isinstance(o, (list, tuple)):
            for v in o:
                walk(v, keys)
        elif isinstance(o, str) and url_or_none(o):
            hinted = any(h in k for k in keys for h in _VIDEO_HINTS)
            if _looks_like_video(o) or (hinted and 'image' not in ''.join(keys[-1:])
                                         and not urlsplit(o).path.lower().endswith(('.jpeg', '.jpg', '.webp', '.heic', '.png'))):
                found.append((0 if _looks_like_video(o) else 1, o))

    walk(obj, tuple(path))
    found.sort(key=lambda x: x[0])
    return found[0][1] if found else None


def _keys(obj, depth=0):
    if not isinstance(obj, dict) or depth > 2:
        return []
    out = []
    for k, v in obj.items():
        out.append(k)
        out += [f'{k}.{c}' for c in _keys(v, depth + 1)]
    return out


def _pick(urls):
    urls = [u for u in urls if url_or_none(u)]
    for u in urls:
        if ".jpeg" in urlsplit(u).path.lower() or ".jpg" in urlsplit(u).path.lower():
            return u
    return urls[0] if urls else None


class KlipzuTikTokIE(TikTokIE):
    IE_NAME = "klipzu:tiktok"
    _VALID_URL = (
        r"https?://(?:www\.|m\.)?tiktokv?\.com/"
        r"@(?P<user_id>[\w.-]+)?/photo/(?P<id>\d+)"
    )
    _TESTS = []

    def _klipzu_headers(self, url):
        headers = {"Referer": "https://www.tiktok.com/"}
        ua = (self.get_param("http_headers") or {}).get("User-Agent")
        if ua:
            headers["User-Agent"] = ua
        try:
            cookie = self._downloader.cookiejar.get_cookie_header(url)
        except Exception:
            cookie = None
        if cookie:
            headers["Cookie"] = cookie
        return headers

    def _real_extract(self, url):
        if "/photo/" not in urlsplit(url).path.lower():
            return super()._real_extract(url)
        try:
            video_id, user_id = self._match_valid_url(url).group("id", "user_id")
            page_url = self._create_url(user_id, video_id)
            data, status = self._extract_web_data_and_status(page_url, video_id)
            if data and status == 0:
                info = self._parse_aweme_video_web(data, page_url, video_id)
                images = []
                raw_images = traverse_obj(data, ("imagePost", "images", ..., {dict})) or []
                for image in raw_images:
                    u = _pick(traverse_obj(image, ("imageURL", "urlList", ..., {str})) or [])
                    if not u:
                        u = _pick(traverse_obj(image, (("displayImage", "ownerWatermarkImage", "thumbnail"), "urlList", ..., {str})) or [])
                    if u:
                        entry = {"url": u, "width": image.get("imageWidth"), "height": image.get("imageHeight"),
                                 "headers": self._klipzu_headers(u)}
                        rest = {k: v for k, v in image.items() if k not in ("imageURL", "displayImage", "ownerWatermarkImage", "thumbnail")}
                        motion = _find_motion(rest)
                        if motion:
                            entry["motion"] = motion
                            entry["motion_headers"] = self._klipzu_headers(motion)
                        images.append(entry)
                if images:
                    info["klipzu_images"] = images
                    info.setdefault("thumbnail", images[0]["url"])
                    # Shown in the app's error details if a live photo comes out as a still.
                    info["klipzu_image_keys"] = sorted(set(_keys(raw_images[0])))[:60] if raw_images else []
                return info
            if status in (10216, 10222):
                self.raise_login_required("This post is private.")
            if status == 10204:
                raise ExtractorError("TikTok is blocking this connection right now.", expected=True)
        except ExtractorError:
            raise
        except Exception:
            pass
        return super()._real_extract(url)
