import pytest

from app.urls import InvalidLink, find_url, normalize


@pytest.mark.parametrize("text,expected", [
    ("https://vm.tiktok.com/ZMabc123/", "https://vm.tiktok.com/ZMabc123/"),
    ("Check this out! https://www.tiktok.com/@a.b/video/123?is_from_webapp=1 #fyp",
     "https://www.tiktok.com/@a.b/video/123?is_from_webapp=1"),
    ("watch (https://youtu.be/dQw4w9WgXcQ).", "https://youtu.be/dQw4w9WgXcQ"),
    ("vt.tiktok.com/ZSabc/", "https://vt.tiktok.com/ZSabc/"),
    ("no link here", None),
])
def test_find_url(text, expected):
    assert find_url(text) == expected


@pytest.mark.parametrize("url,platform", [
    ("https://www.tiktok.com/@x/photo/7300000000000000000", "tiktok"),
    ("https://m.youtube.com/watch?v=abc#t=10", "youtube"),
    ("https://www.instagram.com/reel/Cabc/", "instagram"),
    ("https://fb.watch/abc/", "facebook"),
    ("https://x.com/user/status/1", "x"),
    ("http://twitter.com/user/status/1", "x"),
])
def test_normalize_supported(url, platform):
    clean, got = normalize(url)
    assert got == platform
    assert clean.startswith("https://")
    assert "#" not in clean


@pytest.mark.parametrize("text", [
    "", "   ", "hello", "https://evil.example.com/video.mp4", "ftp://tiktok.com/x",
    "https://user:pass@tiktok.com/@a/video/1", "https://tiktok.com.evil.io/@a/video/1",
    "http://127.0.0.1/admin", "https://www.tiktok.com/" + "a" * 3000,
])
def test_normalize_rejects(text):
    with pytest.raises(InvalidLink):
        normalize(text)


def test_allow_any_host_for_tests():
    clean, platform = normalize("http://127.0.0.1:9000/a.mp4", allow_any_host=True)
    assert platform == "other" and clean == "http://127.0.0.1:9000/a.mp4"
