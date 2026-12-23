"""Keeps the server from being pointed at itself or its private network.

Klipzu opens whatever link it's given. Checking that link isn't enough: a public
page can redirect to a private address, name one in its video tag, or change its
DNS between the check and the visit. So the check happens where Python turns a
name into an address, for every connection the app makes, and the caller connects
to exactly the addresses that were checked.
"""

from __future__ import annotations

import ipaddress
import socket
import urllib.request
from urllib.parse import urlsplit

from .config import settings

BLOCKED = "Klipzu doesn't open private addresses"
_LOCAL_SUFFIXES = (".localhost", ".local", ".internal", ".lan", ".home.arpa")

_getaddrinfo = socket.getaddrinfo


class PrivateAddress(socket.gaierror):
    """The name points at a private address. An OSError, so callers treat it as "can't connect"."""

    def __init__(self) -> None:
        super().__init__(socket.EAI_FAIL, BLOCKED)


def is_public_ip(address: str) -> bool:
    ip = ipaddress.ip_address(address.split("%")[0])
    mapped = getattr(ip, "ipv4_mapped", None)  # ::ffff:127.0.0.1 is 127.0.0.1
    return (mapped or ip).is_global


def _clean(host: str) -> str:
    return host.strip("[]").rstrip(".").lower()


def is_local_name(host: str) -> bool:
    host = _clean(host)
    return host == "localhost" or host.endswith(_LOCAL_SUFFIXES)


def _is_private_literal(host: str) -> bool:
    try:
        return not is_public_ip(_clean(host))
    except ValueError:
        return False  # a name


def host_is_public(host: str) -> bool:
    """True if every address of [host] is on the public internet. OSError if it has none."""
    if is_local_name(host):
        return False
    infos = _getaddrinfo(_clean(host), None, proto=socket.IPPROTO_TCP)
    return bool(infos) and all(is_public_ip(info[4][0]) for info in infos)


def _own_proxies() -> set[tuple[str, int | None]]:
    """The outbound proxy the owner set up may be local; that one is trusted."""
    found = set()
    proxies = urllib.request.getproxies()
    for url in (settings.proxy, *(proxies.get(k) for k in ("http", "https", "all"))):
        if not url:
            continue
        parts = urlsplit(url if "://" in url else f"http://{url}")
        if parts.hostname:
            found.add((parts.hostname.lower(), parts.port))
    return found


def _guarded(host, port, family=0, type=0, proto=0, flags=0):  # noqa: A002 (socket's own names)
    infos = _getaddrinfo(host, port, family, type, proto, flags)
    # No host, or AI_PASSIVE, means "listen here": that's the web server itself starting.
    if settings.allow_any_host or not host or flags & socket.AI_PASSIVE:
        return infos
    name = host.decode("idna") if isinstance(host, bytes) else str(host)
    number = int(port) if str(port or "").isdigit() else None
    if (name.lower(), number) in _own_proxies():
        return infos
    public = [] if is_local_name(name) else [info for info in infos if is_public_ip(info[4][0])]
    if not public:
        raise PrivateAddress
    return public


def _guard_curl() -> None:
    """curl looks names up itself. yt-dlp uses it for sites that want a real browser."""
    try:
        from curl_cffi.requests import Session
        from yt_dlp.networking._curlcffi import CurlCFFIRH
    except ImportError:
        return

    class GuardedSession(Session):
        def request(self, method, url, *args, **kwargs):
            if not settings.allow_any_host:
                host = urlsplit(url).hostname or ""
                if _own_proxies():
                    # The proxy looks names up, so only what's plain from the address can be refused here.
                    if is_local_name(host) or _is_private_literal(host):
                        raise PrivateAddress
                else:
                    _guarded(host, None)
                    kwargs.setdefault("allow_redirects", "safe")  # refuses redirects to private addresses
            return super().request(method, url, *args, **kwargs)

    CurlCFFIRH._create_instance = lambda self, cookiejar=None: GuardedSession(cookies=cookiejar)


def _guard_ffmpeg() -> None:
    """yt-dlp hands a few rare streams to ffmpeg, which would open any address in the playlist."""
    from yt_dlp.downloader.external import FFmpegFD
    from yt_dlp.utils import DownloadError

    def refuse(self, tmpfilename, info_dict):
        raise DownloadError("This kind of live stream isn't supported here")

    FFmpegFD._call_downloader = refuse


def install() -> None:
    if socket.getaddrinfo is _guarded:
        return
    socket.getaddrinfo = _guarded
    _guard_curl()
    _guard_ffmpeg()
