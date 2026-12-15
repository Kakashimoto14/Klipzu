# Klipzu: secure DNS (DNS over HTTPS) for yt-dlp.
#
# Some internet providers block sites by lying in DNS: the name doesn't resolve, or it resolves
# to a block page or a dead address. This module patches socket.getaddrinfo so yt-dlp can look
# names up over HTTPS (Cloudflare 1.1.1.1, then Google 8.8.8.8) instead.
#
# The app writes klipzu_dns.json next to the plugin folder:
#   {"mode": "off" | "fallback" | "always"}
#   fallback: use the normal lookup, and DoH only when it fails or returns a sinkhole address.
#   always:   use DoH for every name in this run (for providers that return a block-page IP).
#
# It defines no extractor; yt-dlp just imports it, which installs the patch.

import ipaddress
import json
import os
import socket
import ssl
import threading
import time
import urllib.request

_CONFIG = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))), 'klipzu_dns.json')
_LOG = os.path.join(os.path.dirname(_CONFIG), 'klipzu_dns_used.txt')


def _mode():
    try:
        with open(_CONFIG) as f:
            return json.load(f).get('mode', 'fallback')
    except Exception:
        return 'fallback'


_orig = socket.getaddrinfo
_cache = {}
_lock = threading.Lock()
_SERVERS = (
    ('https://1.1.1.1/dns-query?name={}&type={}', {'accept': 'application/dns-json'}),
    ('https://8.8.8.8/resolve?name={}&type={}', {}),
)


def _is_ip(host):
    try:
        ipaddress.ip_address(host.strip('[]'))
        return True
    except ValueError:
        return False


def _sinkhole(results):
    # 0.0.0.0, 127.x, private ranges: a provider's "blocked" answer, never a real public site.
    for r in results:
        try:
            ip = ipaddress.ip_address(r[4][0].split('%')[0])
        except Exception:
            continue
        if ip.is_unspecified or ip.is_loopback or ip.is_private or ip.is_link_local:
            return True
    return False


def _doh(host, rtype):
    key = (host, rtype)
    with _lock:
        hit = _cache.get(key)
        if hit and hit[0] > time.time():
            return hit[1]
    ctx = ssl.create_default_context()
    want = 1 if rtype == 'A' else 28
    for url, headers in _SERVERS:
        try:
            req = urllib.request.Request(url.format(host, rtype), headers=headers)
            with urllib.request.urlopen(req, timeout=6, context=ctx) as resp:
                data = json.loads(resp.read().decode())
            ips = [a['data'] for a in data.get('Answer', []) if a.get('type') == want]
            if ips or data.get('Status') == 0:
                ttl = min([a.get('TTL', 300) for a in data.get('Answer', [])] or [300])
                with _lock:
                    _cache[key] = (time.time() + max(ttl, 60), ips)
                return ips
        except Exception:
            continue
    return None


def _resolve_doh(host, port, family, type, proto, flags):
    ips = []
    if family in (0, socket.AF_INET):
        ips += _doh(host, 'A') or []
    if not ips and family in (0, socket.AF_INET6):
        ips += _doh(host, 'AAAA') or []
    if not ips:
        return None
    out = []
    for ip in ips:
        try:
            out += _orig(ip, port, family, type, proto, flags | socket.AI_NUMERICHOST)
        except Exception:
            pass
    if out:
        try:
            with open(_LOG, 'a') as f:
                f.write(host + '\n')
        except Exception:
            pass
    return out or None


def _getaddrinfo(host, port, family=0, type=0, proto=0, flags=0):
    if not host or not isinstance(host, str) or host == 'localhost' or _is_ip(host):
        return _orig(host, port, family, type, proto, flags)
    mode = _mode()
    if mode == 'off':
        return _orig(host, port, family, type, proto, flags)
    if mode == 'always':
        res = _resolve_doh(host, port, family, type, proto, flags)
        return res if res else _orig(host, port, family, type, proto, flags)
    try:
        res = _orig(host, port, family, type, proto, flags)
    except socket.gaierror:
        res2 = _resolve_doh(host, port, family, type, proto, flags)
        if res2:
            return res2
        raise
    if _sinkhole(res):
        return _resolve_doh(host, port, family, type, proto, flags) or res
    return res


if getattr(socket.getaddrinfo, '__name__', '') != '_getaddrinfo':
    socket.getaddrinfo = _getaddrinfo
