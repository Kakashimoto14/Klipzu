"""Tiny per-IP sliding-window rate limiter (single process, in memory)."""

from __future__ import annotations

import threading
import time
from collections import defaultdict, deque

from starlette.requests import Request

from .config import settings


class RateLimiter:
    def __init__(self, limit: int, window: float = 60.0):
        self.limit = limit
        self.window = window
        self._hits: dict[str, deque[float]] = defaultdict(deque)
        self._lock = threading.Lock()

    def hit(self, key: str) -> float | None:
        """Record a hit. Returns seconds to wait if over the limit, else None."""
        now = time.monotonic()
        with self._lock:
            q = self._hits[key]
            while q and now - q[0] > self.window:
                q.popleft()
            if len(q) >= self.limit:
                return max(1.0, self.window - (now - q[0]))
            q.append(now)
            return None

    def sweep(self) -> None:
        now = time.monotonic()
        with self._lock:
            for key in [k for k, q in self._hits.items() if not q or now - q[-1] > self.window]:
                del self._hits[key]


def client_ip(request: Request) -> str:
    if settings.trust_proxy_headers:
        for header in ("cf-connecting-ip", "true-client-ip"):
            value = request.headers.get(header)
            if value:
                return value.strip()
        forwarded = request.headers.get("x-forwarded-for")
        if forwarded:
            # The proxy in front of us appends the real client IP last.
            return forwarded.split(",")[-1].strip()
    return request.client.host if request.client else "unknown"


limiter = RateLimiter(settings.rate_limit_per_min)
