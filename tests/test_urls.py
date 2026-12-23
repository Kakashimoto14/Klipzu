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
    "", "   ", "hello", "ftp://tiktok.com/x",
    "https://user:pass@tiktok.com/@a/video/1",
    "http://127.0.0.1/admin", "http://10.0.0.5/x", "http://169.254.169.254/latest/meta-data",
    "http://[::1]/", "http://localhost:8000/", "https://example.com:8443/v",
    "https://www.tiktok.com/" + "a" * 3000,
])
def test_normalize_rejects(text):
    with pytest.raises(InvalidLink):
        normalize(text)


def test_allow_any_host_for_tests():
    clean, platform = normalize("http://127.0.0.1:9000/a.mp4", allow_any_host=True)
    assert platform == "other" and clean == "http://127.0.0.1:9000/a.mp4"


def test_any_public_site_is_accepted():
    clean, platform = normalize("https://vimeo.com/76979871")
    assert platform == "other" and clean == "https://vimeo.com/76979871"
    _, platform = normalize("https://tiktok.com.evil.io/@a/video/1")
    assert platform == "other"  # not mistaken for TikTok


def test_dns_check_blocks_private_hosts(monkeypatch):
    import socket

    from app import netguard
    monkeypatch.setattr(netguard, "_getaddrinfo",
                        lambda *a, **k: [(socket.AF_INET, socket.SOCK_STREAM, 6, "", ("192.168.1.10", 0))])
    with pytest.raises(InvalidLink):
        normalize("https://sneaky.example.com/video", check_dns=True)
    monkeypatch.setattr(netguard, "_getaddrinfo",
                        lambda *a, **k: [(socket.AF_INET, socket.SOCK_STREAM, 6, "", ("93.184.215.14", 0))])
    assert normalize("https://fine.example.com/video", check_dns=True)[1] == "other"
