// The page works without this: links go to /download/<abi> and /studio.
const ua = navigator.userAgent;
const isAppleMobile = /iPhone|iPad|iPod/.test(ua) || (/Macintosh/.test(ua) && navigator.maxTouchPoints > 1);
if (!/Android/.test(ua)) {
  const notice = document.getElementById("notice");
  if (notice) {
    notice.textContent = "";
    if (isAppleMobile) {
      notice.textContent = "The Klipzu APK is for Android phones. On PC or Mac, open Klipzu Web Studio in Chrome, Brave, or Edge.";
    } else {
      notice.append("On PC or Mac? ");
      const link = document.createElement("a");
      link.href = "/studio";
      link.textContent = "Launch Klipzu Web Studio";
      notice.append(link, " in Chrome, Brave, or Edge for full Web Audio + USB MIDI mixing (or open this page on Android to install the APK).");
    }
    notice.hidden = false;
  }
}

// Hydrate live version, APK sizes, and SHA-256 digests from /api/release (no stale hardcoded hashes).
fetch("/api/release")
  .then((res) => (res.ok ? res.json() : Promise.reject(res.status)))
  .then(({ version, files }) => {
    if (version) {
      for (const el of document.querySelectorAll("[data-version]")) el.textContent = version;
    }
    for (const { abi, size, sha256 } of files) {
      for (const el of document.querySelectorAll(`[data-size="${abi}"]`)) {
        if (size) el.textContent = `${Math.round(size / 1e6)} MB`;
      }
      const sumEl = document.querySelector(`[data-sum="${abi}"]`);
      if (sumEl) sumEl.textContent = sha256 ?? "Check SHA256SUMS.txt on GitHub Releases";
    }
  })
  .catch(() => {
    for (const el of document.querySelectorAll("[data-sum]")) {
      el.textContent = "Unavailable offline — verify via SHA256SUMS.txt on GitHub Releases";
    }
  });
