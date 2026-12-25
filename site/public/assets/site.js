// The page works without this: links go to /download/<file>, which finds the newest version.
const ua = navigator.userAgent;
const isApple = /iPhone|iPad|iPod/.test(ua) || (/Macintosh/.test(ua) && navigator.maxTouchPoints > 1);
if (!/Android/.test(ua)) {
  const notice = document.getElementById("notice");
  notice.textContent = isApple
    ? "Klipzu is only for Android, so it won't run on this device."
    : "Klipzu runs on Android phones. Open this page on your phone to install it.";
  notice.hidden = false;
}

// Newest version, sizes and checksums. If this fails, the values written in the page stay.
fetch("/api/release")
  .then((res) => (res.ok ? res.json() : Promise.reject(res.status)))
  .then(({ version, files }) => {
    for (const el of document.querySelectorAll("[data-version]")) el.textContent = version;
    for (const { abi, size, sha256 } of files) {
      for (const el of document.querySelectorAll(`[data-size="${abi}"]`)) {
        el.textContent = size ? `${Math.round(size / 1e6)} MB` : "";
      }
      document.querySelector(`[data-sum="${abi}"]`).textContent = sha256 ?? "Not available right now";
    }
  })
  .catch(() => {});
