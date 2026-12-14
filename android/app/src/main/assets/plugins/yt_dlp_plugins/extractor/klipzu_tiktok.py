"""Klipzu plugin for yt-dlp: TikTok photo slideshows.

yt-dlp's TikTok extractor returns only the soundtrack for /photo/ posts.
This subclass reuses its page handling and adds the images as
"klipzu_images" in the info JSON. Plugins load before built-in extractors.
"""

from urllib.parse import urlsplit

from yt_dlp.extractor.tiktok import TikTokIE
from yt_dlp.utils import ExtractorError, traverse_obj, url_or_none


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
        r"(?:@(?P<user_id>[\w.-]+)?/(?:video|photo)|share/video|embed(?:/v2)?)/(?P<id>\d+)"
    )
    _TESTS = []

    def _real_extract(self, url):
        video_id, user_id = self._match_valid_url(url).group("id", "user_id")
        page_url = self._create_url(user_id, video_id)
        data, status = self._extract_web_data_and_status(page_url, video_id)
        if data and status == 0:
            info = self._parse_aweme_video_web(data, page_url, video_id)
            images = []
            for image in traverse_obj(data, ("imagePost", "images", ..., {dict})) or []:
                u = _pick(traverse_obj(image, ("imageURL", "urlList", ..., {str})) or [])
                if u:
                    images.append({"url": u, "width": image.get("imageWidth"), "height": image.get("imageHeight")})
            if images:
                info["klipzu_images"] = images
                info.setdefault("thumbnail", images[0]["url"])
            return info
        if status in (10216, 10222):
            self.raise_login_required("This post is private.")
        if status == 10204:
            raise ExtractorError("TikTok is blocking this connection right now.", expected=True)
        raise ExtractorError(f"Post not available (status {status}).", expected=True)
