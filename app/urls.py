"""Find and validate the link a user pasted or shared."""

from __future__ import annotations

import ipaddress
import re
import socket
from urllib.parse import urlsplit, urlunsplit

MAX_URL_LENGTH = 2048

# host suffix -> platform key
PLATFORM_HOSTS: dict[str, str] = {
    "tiktok.com": "tiktok",
    "youtube.com": "youtube",
    "youtu.be": "youtube",
    "youtube-nocookie.com": "youtube",
    "instagram.com": "instagram",
    "facebook.com": "facebook",
    "fb.watch": "facebook",
    "fb.com": "facebook",
    "x.com": "x",
    "twitter.com": "x",
}

PLATFORM_NAMES = {
    "tiktok": "TikTok",
    "youtube": "YouTube",
    "instagram": "Instagram",
    "facebook": "Facebook",
    "x": "X",
    "other": "Link",  # replaced by the site's domain
}

_URL_RE = re.compile(r"https?://[^\s<>\"'`]+", re.IGNORECASE)
_BARE_RE = re.compile(
    r"(?:^|\s)((?:www\.|m\.|vm\.|vt\.)?(?:" + "|".join(re.escape(h) for h in PLATFORM_HOSTS) + r")/[^\s<>\"'`]*)",
    re.IGNORECASE,
)


class InvalidLink(ValueError):
    """The text has no supported link in it."""


def find_url(text: str) -> str | None:
    """Pull the first link out of free text (share sheets add captions around it)."""
    if not text:
        return None
    text = text.strip()
    match = _URL_RE.search(text)
    if match:
        return match.group(0).rstrip(".,!?)]}")
    match = _BARE_RE.search(text)
    if match:
        return "https://" + match.group(1).rstrip(".,!?)]}")
    return None


def platform_for_host(host: str) -> str | None:
    host = host.lower().rstrip(".")
    for suffix, platform in PLATFORM_HOSTS.items():
        if host == suffix or host.endswith("." + suffix):
            return platform
    return None


def _host_is_public(host: str) -> bool:
    """True if every address the host resolves to is on the public internet.

    Klipzu fetches whatever page it's given, so it must refuse links that
    point at the server itself or its private network.
    """
    host = host.strip("[]").lower()
    if host == "localhost" or host.endswith((".localhost", ".local", ".internal", ".lan", ".home.arpa")):
        return False
    try:
        return ipaddress.ip_address(host).is_global
    except ValueError:
        pass
    try:
        infos = socket.getaddrinfo(host, None, proto=socket.IPPROTO_TCP)
    except (socket.gaierror, UnicodeError, OSError):
        raise InvalidLink("That website doesn't exist or can't be reached.") from None
    return bool(infos) and all(ipaddress.ip_address(info[4][0].split("%")[0]).is_global for info in infos)


def site_name(host: str) -> str:
    host = host.lower()
    for prefix in ("www.", "m.", "mobile."):
        if host.startswith(prefix):
            host = host[len(prefix):]
    return host


def normalize(text: str, *, allow_any_host: bool = False, check_dns: bool = False) -> tuple[str, str]:
    """Return (clean_url, platform) or raise InvalidLink with a friendly message.

    Any public website is accepted. platform is a key from PLATFORM_HOSTS
    for the big ones, otherwise "other".
    """
    if not text or not text.strip():
        raise InvalidLink("Paste a link first.")
    if len(text) > 10_000:
        raise InvalidLink("That's a lot of text. Paste just the link.")
    url = find_url(text)
    if not url:
        raise InvalidLink("That doesn't look like a link.")
    if len(url) > MAX_URL_LENGTH:
        raise InvalidLink("That link is too long.")

    parts = urlsplit(url)
    if parts.scheme.lower() not in {"http", "https"} or not parts.hostname:
        raise InvalidLink("That doesn't look like a link.")
    if parts.username or parts.password:
        raise InvalidLink("Links with logins in them aren't supported.")
    if parts.port not in (None, 80, 443) and not allow_any_host:
        raise InvalidLink("Links to unusual ports aren't supported.")

    host = parts.hostname.lower()
    platform = platform_for_host(host)
    if platform is None:
        platform = "other"
        needs_check = check_dns or _is_ip_literal(host) or "." not in host
        if not allow_any_host and needs_check and not _host_is_public(host):
            raise InvalidLink("That link points to a private address.")

    netloc = host if parts.port in (None, 80, 443) else f"{host}:{parts.port}"
    scheme = "https" if platform != "other" else parts.scheme.lower()
    clean = urlunsplit((scheme, netloc, parts.path or "/", parts.query, ""))
    return clean, platform


def _is_ip_literal(host: str) -> bool:
    try:
        ipaddress.ip_address(host.strip("[]"))
        return True
    except ValueError:
        return False
