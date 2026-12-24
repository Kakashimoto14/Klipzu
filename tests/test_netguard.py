"""The server never connects to private addresses, whatever a link leads to."""

import http.server
import socket
import threading

import httpx
import pytest

from app import extractor, media, netguard
from app.config import settings


class _Server(http.server.ThreadingHTTPServer):
    def __init__(self, location=None):
        self.hits = []
        outer = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                outer.hits.append(self.path)
                self.send_response(302 if location else 200)
                if location:
                    self.send_header("Location", location)
                self.send_header("Content-Type", "video/mp4")
                self.send_header("Content-Length", "10")
                self.end_headers()
                self.wfile.write(b"0" * 10)

            do_HEAD = do_GET

            def log_message(self, *args):
                pass

        super().__init__(("127.0.0.1", 0), Handler)
        self.url = f"http://127.0.0.1:{self.server_port}/a.mp4"
        threading.Thread(target=self.serve_forever, daemon=True).start()


@pytest.fixture
def servers(monkeypatch):
    """A "public" server that redirects to a private one; only the first one's address is let through."""
    for name in ("http_proxy", "https_proxy", "HTTP_PROXY", "HTTPS_PROXY", "all_proxy", "ALL_PROXY"):
        monkeypatch.delenv(name, raising=False)
    private = _Server()
    public = _Server(location=private.url)
    real = netguard._own_proxies
    monkeypatch.setattr(netguard, "_own_proxies", lambda: real() | {("127.0.0.1", public.server_port)})
    object.__setattr__(settings, "allow_any_host", False)
    yield public, private
    object.__setattr__(settings, "allow_any_host", True)
    public.shutdown()
    private.shutdown()


def test_lookup_does_not_follow_a_redirect_to_a_private_address(servers):
    public, private = servers
    with pytest.raises(extractor.FriendlyError, match="private address"):
        extractor.lookup(public.url)
    assert public.hits and not private.hits


def test_image_preview_does_not_follow_it_either(servers):
    public, private = servers
    with httpx.Client(follow_redirects=True) as client:
        with pytest.raises(httpx.ConnectError):
            client.get(public.url)
        with pytest.raises(extractor.FriendlyError):
            media.fetch_remote_image(client, "http://name-of-a-private-host.localhost/x.jpg", {})
    assert public.hits and not private.hits


def test_curl_requests_are_guarded_too(servers, monkeypatch):
    pytest.importorskip("curl_cffi")
    from yt_dlp.networking._curlcffi import CurlCFFIRH

    session = CurlCFFIRH._create_instance(None)
    with pytest.raises(OSError, match="private addresses"):
        session.request("GET", servers[1].url)
    # Let the first address through: curl itself must refuse the redirect.
    monkeypatch.setattr(netguard, "_own_proxies", set)
    monkeypatch.setattr(netguard, "_guarded", lambda *a: [])
    with pytest.raises(Exception, match="(?i)redirect|private|internal|refused|blocked"):
        session.request("GET", servers[0].url)
    assert servers[0].hits and not servers[1].hits


@pytest.mark.parametrize("address", ["127.0.0.1", "10.0.0.8", "169.254.169.254", "::1", "::ffff:127.0.0.1", "0.0.0.0", "fd00::1"])
def test_private_ips(address):
    assert not netguard.is_public_ip(address)


def test_public_names_and_listening_still_work(servers, monkeypatch):
    answers = [(socket.AF_INET, 1, 6, "", ("10.0.0.1", 80)), (socket.AF_INET, 1, 6, "", ("93.184.216.34", 80))]
    monkeypatch.setattr(netguard, "_getaddrinfo", lambda *a: answers)
    assert socket.getaddrinfo("example.com", 80) == answers[1:]
    assert socket.getaddrinfo("0.0.0.0", 80, flags=socket.AI_PASSIVE) == answers
