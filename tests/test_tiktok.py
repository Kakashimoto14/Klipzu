from app import extractor
from app.extractor import KlipzuTikTokIE, extract_tiktok_images, make_ydl, summarize

PHOTO_POST = {
    "id": "7300000000000000001",
    "desc": "Weekend photo dump #travel",
    "author": {"uniqueId": "aaron", "nickname": "Aaron"},
    "music": {"playUrl": "https://sf16.tiktokcdn.com/obj/music.mp3", "title": "original sound", "authorName": "Aaron"},
    "imagePost": {"images": [
        {"imageURL": {"urlList": ["https://p16.tiktokcdn.com/a~tplv-photomode-image.webp",
                                  "https://p16.tiktokcdn.com/a~tplv-photomode-image.jpeg"]},
         "imageWidth": 1080, "imageHeight": 1440},
        {"imageURL": {"urlList": ["https://p16.tiktokcdn.com/b.webp"]}, "imageWidth": 1080, "imageHeight": 1350},
        {"imageURL": {"urlList": []}},
    ]},
    "video": {},
}


def test_extract_images_prefers_jpeg_and_skips_empty():
    images = extract_tiktok_images(PHOTO_POST)
    assert [i["url"] for i in images] == [
        "https://p16.tiktokcdn.com/a~tplv-photomode-image.jpeg",
        "https://p16.tiktokcdn.com/b.webp",
    ]
    assert images[0]["width"] == 1080


def test_custom_extractor_matches_photo_and_video_urls():
    for url in (
        "https://www.tiktok.com/@aaron/photo/7300000000000000001",
        "https://www.tiktok.com/@aaron/video/7300000000000000001?lang=en",
        "https://m.tiktok.com/@aaron/video/7300000000000000001",
    ):
        assert KlipzuTikTokIE.suitable(url), url


def test_photo_post_lookup(monkeypatch):
    monkeypatch.setattr(KlipzuTikTokIE, "_extract_web_data_and_status",
                        lambda self, url, vid, fatal=True: (PHOTO_POST, 0))
    with make_ydl({"skip_download": True}) as ydl:
        info = ydl.extract_info("https://www.tiktok.com/@aaron/photo/7300000000000000001", download=False)
    assert info["extractor"] == "klipzu:tiktok"
    media = summarize(extractor._json_safe(info))
    assert media.kind == "images"
    assert len(media.images) == 2
    assert media.has_audio  # the slideshow's soundtrack can be saved as MP3
    assert not media.has_video


def test_private_post_message(monkeypatch):
    monkeypatch.setattr(KlipzuTikTokIE, "_extract_web_data_and_status",
                        lambda self, url, vid, fatal=True: ({}, 10216))
    try:
        extractor.lookup("https://www.tiktok.com/@aaron/video/7300000000000000001")
    except extractor.FriendlyError as exc:
        assert "private" in exc.message
    else:
        raise AssertionError("expected FriendlyError")


def test_video_format_avoids_watermark_first():
    fmt = extractor.video_format(720)
    first = fmt.split("/")[0]
    assert "watermarked" in first and "height<=720" in first
    assert fmt.endswith("/b")


def test_empty_result_explains_bot_check(monkeypatch):
    """YouTube's bot check can arrive only as a warning; the user should see it."""
    import yt_dlp

    def fake_extract(self, url, download=False, **kw):
        self.report_warning("Sign in to confirm you're not a bot. Use --cookies-from-browser")
        return {"id": "x", "title": "t", "formats": [
            {"format_id": "sb0", "url": "https://i.ytimg.com/sb.jpg", "ext": "mhtml",
             "vcodec": "none", "acodec": "none"}]}

    monkeypatch.setattr(yt_dlp.YoutubeDL, "extract_info", fake_extract)
    try:
        extractor.lookup("https://www.youtube.com/watch?v=RVm2Debv_Ic")
    except extractor.FriendlyError as exc:
        assert "bot" in exc.message
    else:
        raise AssertionError("expected FriendlyError")


def test_tiktok_never_merges_music_track():
    fmt = extractor.video_format(None, combined_only=True)
    assert "+" not in fmt  # one file with its own sound, never video + music
    assert "UNPLAYABLE" in fmt


def test_quality_labels_use_short_side():
    formats = [
        {"width": 1080, "height": 1920}, {"width": 720, "height": 1280}, {"width": 576, "height": 1024},
    ]
    opts = extractor.quality_options(formats)
    assert opts[0] == {"height": 1920, "label": "1080p"}
    assert {"height": 1280, "label": "720p"} in opts
    land = extractor.quality_options([{"width": 1920, "height": 1080}, {"width": 1280, "height": 720}])
    assert land[0] == {"height": 1080, "label": "1080p"}


def test_tiktok_qualities_ignore_video_only(monkeypatch):
    info = {"extractor_key": "KlipzuTikTok", "formats": [
        {"format_id": "hvc1", "vcodec": "h265", "acodec": "none", "width": 1440, "height": 2560, "ext": "mp4"},
        {"format_id": "h264", "vcodec": "h264", "acodec": "aac", "width": 1080, "height": 1920, "ext": "mp4"},
        {"format_id": "audio", "vcodec": "none", "acodec": "aac", "ext": "m4a"},
    ]}
    media = summarize(info)
    assert media.qualities[0]["label"] == "1080p"


def test_errors_use_warnings_and_show_details():
    from yt_dlp.utils import DownloadError
    err = extractor.friendly_error(
        DownloadError("ERROR: [youtube] abc: Requested format is not available. Use --list-formats"),
        ["[youtube] abc: n challenge solving failed: Some formats may be missing"])
    assert "JavaScript" in err.message  # the warning explains the real cause

    err = extractor.friendly_error(DownloadError("ERROR: [somesite] 123: Unable to extract video data; please report"))
    assert "The site said: Unable to extract video data" in err.message
    assert "[somesite]" not in err.message


def test_cookies_file_is_copied(tmp_path, monkeypatch):
    src = tmp_path / "secret-cookies.txt"
    src.write_text("# Netscape HTTP Cookie File\n")
    src.chmod(0o400)
    from dataclasses import replace
    monkeypatch.setattr(extractor, "settings", replace(extractor.settings, cookies_file=str(src), work_dir=tmp_path / "w"))
    monkeypatch.setattr(extractor, "_cookie_copy", None)
    path = extractor.cookies_path()
    assert path and path != str(src)
    open(path, "a").write("x")  # writable, unlike the original
