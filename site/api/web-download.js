// /api/web-download: SSRF-safe proxy to an optional self-hosted Klipzu downloader backend.
// Never accepts or proxies a user-supplied backend host — only process.env.KLIPZU_DOWNLOADER_API_URL (strict https://).

const UNCONFIGURED_REASON =
  "Android APK or Render backend required for social links; direct MP4/MP3/WAV URLs work in-browser.";

const NO_STORE = { "Cache-Control": "no-store" };

/**
 * Validates that the configured backend URL is a strict https:// origin with no credentials.
 * Returns normalized origin (e.g. "https://downloader.example.com") or null.
 */
export function getConfiguredOrigin(raw = process.env.KLIPZU_DOWNLOADER_API_URL) {
  if (typeof raw !== "string") return null;
  const trimmed = raw.trim();
  if (!trimmed) return null;
  try {
    const parsed = new URL(trimmed);
    if (parsed.protocol !== "https:") return null;
    if (!parsed.hostname || parsed.username || parsed.password) return null;
    return parsed.origin;
  } catch {
    return null;
  }
}

function isSafeHttpUrl(value) {
  if (typeof value !== "string") return false;
  const trimmed = value.trim();
  if (!trimmed || trimmed.length > 2048) return false;
  try {
    const parsed = new URL(trimmed);
    return parsed.protocol === "https:" || parsed.protocol === "http:";
  } catch {
    return false;
  }
}

function isSafeJobId(value) {
  return typeof value === "string" && /^[a-zA-Z0-9_-]{1,128}$/.test(value);
}

export async function GET() {
  const origin = getConfiguredOrigin();
  if (!origin) {
    return Response.json(
      { configured: false, message: UNCONFIGURED_REASON },
      { status: 200, headers: NO_STORE },
    );
  }
  return Response.json(
    { configured: true, message: "Klipzu downloader backend connected." },
    { status: 200, headers: NO_STORE },
  );
}

export async function POST(request) {
  const origin = getConfiguredOrigin();
  if (!origin) {
    return Response.json(
      { configured: false, reason: UNCONFIGURED_REASON },
      { status: 200, headers: NO_STORE },
    );
  }

  let body;
  try {
    body = await request.json();
  } catch {
    return Response.json({ configured: true, error: "Invalid JSON body." }, { status: 400, headers: NO_STORE });
  }

  const action = typeof body?.action === "string" ? body.action.trim().toLowerCase() : "";
  if (action !== "info" && action !== "job" && action !== "status") {
    return Response.json(
      { configured: true, error: "Invalid action. Expected info, job, or status." },
      { status: 400, headers: NO_STORE },
    );
  }

  try {
    let upstreamRes;
    if (action === "info") {
      if (!isSafeHttpUrl(body?.url)) {
        return Response.json({ configured: true, error: "Valid http(s) media URL required." }, { status: 400, headers: NO_STORE });
      }
      upstreamRes = await fetch(`${origin}/api/info`, {
        method: "POST",
        headers: { "Content-Type": "application/json", Accept: "application/json" },
        body: JSON.stringify({ url: body.url.trim() }),
      });
    } else if (action === "job") {
      if (!isSafeHttpUrl(body?.url)) {
        return Response.json({ configured: true, error: "Valid http(s) media URL required." }, { status: 400, headers: NO_STORE });
      }
      const type = typeof body?.type === "string" ? body.type.trim() : "video";
      const quality = typeof body?.quality === "string" ? body.quality.trim() : "best";
      upstreamRes = await fetch(`${origin}/api/jobs`, {
        method: "POST",
        headers: { "Content-Type": "application/json", Accept: "application/json" },
        body: JSON.stringify({ url: body.url.trim(), type, quality }),
      });
    } else {
      if (!isSafeJobId(body?.id)) {
        return Response.json({ configured: true, error: "Valid job id required." }, { status: 400, headers: NO_STORE });
      }
      upstreamRes = await fetch(`${origin}/api/jobs/${encodeURIComponent(body.id)}`, {
        method: "GET",
        headers: { Accept: "application/json" },
      });
    }

    const text = await upstreamRes.text();
    let payload;
    try {
      payload = text ? JSON.parse(text) : {};
    } catch {
      payload = { error: "Upstream returned non-JSON response." };
    }

    return Response.json(
      { configured: true, ...payload },
      { status: upstreamRes.status, headers: NO_STORE },
    );
  } catch {
    return Response.json(
      { configured: true, error: "Downloader backend unreachable." },
      { status: 502, headers: NO_STORE },
    );
  }
}
