// Finds the newest published Klipzu, the same way the app does: it looks in both
// repositories and takes the higher version, so the site keeps working when the code
// repository goes private. klipzu-releases is first, so it wins when both have the same one.
export const REPOS = ["Kakashimoto14/klipzu-releases", "Kakashimoto14/Klipzu"];
export const ABIS = ["arm64-v8a", "armeabi-v7a", "x86_64"];

const TIMEOUT_MS = 6000;

const get = (url, options = {}) =>
  fetch(url, { ...options, signal: AbortSignal.timeout(TIMEOUT_MS) });

function isNewer(a, b) {
  const x = a.split(".").map(Number);
  const y = b.split(".").map(Number);
  for (let i = 0; i < Math.max(x.length, y.length); i++) {
    const d = (x[i] ?? 0) - (y[i] ?? 0);
    if (d) return d > 0;
  }
  return false;
}

// GitHub answers /releases/latest with a redirect to the release's tag. Unlike its API, that
// has no small hourly limit. A missing, private or empty repository gives no tag.
async function newestIn(repo) {
  try {
    const res = await get(`https://github.com/${repo}/releases/latest`, { redirect: "manual" });
    const version = res.headers.get("location")?.match(/\/releases\/tag\/v(\d+(?:\.\d+)+)$/)?.[1];
    return version ? { repo, version } : null;
  } catch {
    return null;
  }
}

/** The newest release as { repo, version }, or null when neither repository answers. */
export async function findLatest() {
  const found = (await Promise.all(REPOS.map(newestIn))).filter(Boolean);
  return found.reduce((best, r) => (!best || isNewer(r.version, best.version) ? r : best), null);
}

export const fileName = (version, abi) => `klipzu-${version}-${abi}.apk`;

export const fileUrl = ({ repo, version }, name) =>
  `https://github.com/${repo}/releases/download/v${version}/${name}`;

/** Size in bytes and SHA-256 of each APK. A detail that can't be read is null. */
export async function describeFiles(release) {
  const sums = await get(fileUrl(release, "SHA256SUMS.txt"))
    .then((r) => (r.ok ? r.text() : ""))
    .catch(() => "");
  return Promise.all(
    ABIS.map(async (abi) => {
      const name = fileName(release.version, abi);
      const line = sums.split("\n").find((l) => l.trim().endsWith(name));
      const size = await get(fileUrl(release, name), { method: "HEAD" })
        .then((r) => (r.ok ? Number(r.headers.get("content-length")) || null : null))
        .catch(() => null);
      return { abi, size, sha256: line?.match(/^[0-9a-f]{64}/i)?.[0].toLowerCase() ?? null };
    }),
  );
}
