"use strict";

/* Klipzu web app. No framework, no trackers, no third-party requests. */

const $ = (sel, root = document) => root.querySelector(sel);

const els = {
  form: $("#finder"),
  input: $("#link"),
  go: $("#go"),
  paste: $("#paste"),
  clear: $("#clear"),
  error: $("#link-error"),
  result: $("#result"),
  install: $("#install"),
};

const ICON_DOWN = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 4v11m0 0l-4.5-4.5M12 15l4.5-4.5M5 20h14"/></svg>';
const ICON_CHECK = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12.5l4.5 4.5L19 7"/></svg>';
const LINK_RE = /https?:\/\/[^\s<>"'`]+/i;
const BARE_RE = /(?:^|\s)((?:www\.|m\.|vm\.|vt\.)?(?:tiktok\.com|youtube\.com|youtu\.be|instagram\.com|facebook\.com|fb\.watch|x\.com|twitter\.com)\/\S*)/i;

/* ---------- tiny DOM helper (text only, never innerHTML with server data) */
function h(tag, attrs = {}, ...children) {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (v === false || v == null) continue;
    if (k === "class") el.className = v;
    else if (k === "html") el.innerHTML = v; // only used with constants above
    else if (k.startsWith("on")) el.addEventListener(k.slice(2), v);
    else if (k === "style") el.style.cssText = v;
    else el.setAttribute(k, v === true ? "" : v);
  }
  for (const c of children.flat()) if (c != null && c !== false) el.append(c);
  return el;
}

function findLink(text) {
  if (!text) return "";
  const m = text.match(LINK_RE);
  if (m) return m[0].replace(/[.,!?)\]}]+$/, "");
  const b = text.match(BARE_RE);
  return b ? "https://" + b[1].replace(/[.,!?)\]}]+$/, "") : "";
}

function fmtDuration(s) {
  if (!s || !isFinite(s)) return "";
  s = Math.round(s);
  const hh = Math.floor(s / 3600), mm = Math.floor((s % 3600) / 60), ss = s % 60;
  const pad = (n) => String(n).padStart(2, "0");
  return hh ? `${hh}:${pad(mm)}:${pad(ss)}` : `${mm}:${pad(ss)}`;
}

function fmtSize(bytes) {
  if (!bytes) return "";
  const mb = bytes / (1024 * 1024);
  return mb >= 1 ? `${mb.toFixed(mb >= 100 ? 0 : 1)} MB` : `${Math.max(1, Math.round(bytes / 1024))} KB`;
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function api(path, options = {}) {
  let res;
  try {
    res = await fetch(path, {
      ...options,
      headers: { "Content-Type": "application/json", ...(options.headers || {}) },
    });
  } catch {
    throw new Error("You seem to be offline. Check your connection and try again.");
  }
  let data = null;
  try { data = await res.json(); } catch { /* not json */ }
  if (!res.ok) {
    const msg = data && (typeof data.error === "string" ? data.error : null);
    throw new Error(msg || (res.status >= 500 ? "The server had a problem. Try again." : "That didn't work. Try again."));
  }
  return data;
}

function toast(text) {
  document.querySelector(".toast")?.remove();
  const t = h("div", { class: "toast", role: "status" }, text);
  document.body.append(t);
  setTimeout(() => t.remove(), 3200);
}

/* ---------- link form */
function setFieldError(msg) {
  els.error.hidden = !msg;
  els.error.textContent = msg || "";
  els.input.setAttribute("aria-invalid", msg ? "true" : "false");
}

function syncFieldButtons() {
  const has = els.input.value.trim().length > 0;
  els.clear.hidden = !has;
  els.paste.hidden = has || !navigator.clipboard?.readText;
}

function setBusy(btn, busy) {
  btn.setAttribute("aria-busy", busy ? "true" : "false");
  btn.disabled = busy;
}

let lookupSeq = 0;

async function lookup(raw) {
  const url = findLink(raw);
  if (!raw.trim()) return setFieldError("Paste a link first.");
  if (!url) return setFieldError("That doesn't look like a link. Copy the link from the app's Share button.");
  setFieldError("");
  if (els.input.value !== url) els.input.value = url;
  syncFieldButtons();

  const seq = ++lookupSeq;
  setBusy(els.go, true);
  $(".btn-label", els.go).textContent = "Looking it up…";
  els.result.setAttribute("aria-busy", "true");
  els.result.replaceChildren($("#tpl-skeleton").content.cloneNode(true));
  const slow = setTimeout(() => {
    if (seq === lookupSeq) els.result.append(h("p", { class: "hint", role: "status" }, "Still working. If nobody used Klipzu for a while, the server needs up to a minute to wake up."));
  }, 7000);

  try {
    const info = await api("/api/info", { method: "POST", body: JSON.stringify({ url }) });
    if (seq !== lookupSeq) return;
    renderResult(info);
  } catch (err) {
    if (seq !== lookupSeq) return;
    renderError(err.message, () => lookup(url));
  } finally {
    clearTimeout(slow);
    if (seq === lookupSeq) {
      setBusy(els.go, false);
      $(".btn-label", els.go).textContent = "Get download";
      els.result.setAttribute("aria-busy", "false");
    }
  }
}

function renderError(message, retry) {
  els.result.replaceChildren(
    h("div", { class: "alert card", role: "alert" },
      h("p", {}, message),
      h("div", { class: "row" },
        h("button", { class: "btn btn-secondary btn-sm", type: "button", onclick: retry }, "Try again"),
        h("button", {
          class: "btn btn-ghost btn-sm", type: "button",
          onclick: () => { els.input.value = ""; syncFieldButtons(); els.result.replaceChildren(); els.input.focus(); },
        }, "Use another link"),
      ),
    ),
  );
}

/* ---------- downloads */
async function runJob(payload, onUpdate) {
  const job = await api("/api/jobs", { method: "POST", body: JSON.stringify(payload) });
  onUpdate(job);
  if (job.status === "ready") return job;
  let delay = 250;
  for (;;) {
    await sleep(delay);
    delay = Math.min(delay + 150, 1200);
    const state = await api(`/api/jobs/${encodeURIComponent(job.id)}`);
    onUpdate(state);
    if (state.status === "ready") return state;
    if (state.status === "error") throw new Error(state.error || "The download failed. Try again.");
  }
}

function saveFile(job) {
  const a = h("a", { href: `/api/jobs/${encodeURIComponent(job.id)}/file`, download: job.filename || "" });
  document.body.append(a);
  a.click();
  a.remove();
}

function downloadButton(label) {
  const fill = h("span", { class: "fill", "aria-hidden": "true" });
  const text = h("span", { class: "btn-label" }, label);
  const btn = h("button", { class: "btn btn-primary btn-block dl", type: "button" }, fill, text, h("span", { class: "spinner", "aria-hidden": "true" }));
  btn.setProgress = (p) => btn.style.setProperty("--p", String(Math.max(0, Math.min(1, p))));
  btn.setLabel = (t) => { text.textContent = t; };
  return btn;
}

function wireDownload(btn, status, idleLabel, makePayload) {
  let lastJob = null;
  btn.addEventListener("reset", () => {
    lastJob = null; btn.setLabel(idleLabel); btn.setProgress(0); status.textContent = ""; status.className = "status";
  });
  btn.addEventListener("click", async () => {
    if (lastJob) { saveFile(lastJob); return; }
    setBusy(btn, true);
    status.className = "status";
    status.textContent = "Starting…";
    btn.setProgress(0.02);
    btn.setLabel("Preparing…");
    try {
      const job = await runJob(makePayload(), (s) => {
        btn.setProgress(Math.max(0.02, s.progress || 0));
        const pct = Math.round((s.progress || 0) * 100);
        if (s.status === "queued") { btn.setLabel("Waiting in line…"); status.textContent = "Another download is running. You're next."; }
        else if (s.status === "processing") { btn.setLabel(s.stage || "Finishing up…"); status.textContent = "Almost done…"; }
        else if (s.status === "downloading") { btn.setLabel(`${s.stage || "Downloading"} ${pct}%`); status.textContent = "Getting the best quality…"; }
      });
      lastJob = job;
      btn.setProgress(0);
      btn.setLabel("Save again");
      status.className = "status ok";
      status.textContent = `Saved ${job.filename || "file"}${job.size ? ` (${fmtSize(job.size)})` : ""}. Check your downloads.`;
      saveFile(job);
      // Files expire on the server, so allow a fresh download later.
      setTimeout(() => { lastJob = null; btn.setLabel(idleLabel); btn.setProgress(0); }, 10 * 60 * 1000);
    } catch (err) {
      btn.setProgress(0);
      btn.setLabel(idleLabel);
      status.className = "status bad";
      status.textContent = err.message;
    } finally {
      setBusy(btn, false);
    }
  });
}

/* ---------- result card */
function renderResult(info) {
  const duration = fmtDuration(info.duration);
  const thumb = h("div", { class: "thumb" },
    info.thumbnail ? h("img", { src: info.thumbnail, alt: "", loading: "eager", decoding: "async", width: "120", height: "160" }) : null,
    duration && info.kind !== "images" ? h("span", { class: "badge" }, h("span", { class: "visually-hidden" }, "Length "), duration) : null,
    info.kind === "images" ? h("span", { class: "badge" }, `${info.images.length} photos`) : null,
  );
  const img = $("img", thumb);
  if (img) img.addEventListener("error", () => img.remove(), { once: true });

  const meta = h("div", { class: "meta" },
    h("span", { class: "tag" }, info.platform_name || "Link"),
    h("h2", { class: "title", id: "result-title" }, info.title || "Untitled"),
    info.uploader ? h("p", { class: "by" }, `by ${info.uploader}`) : null,
  );

  const modes = [];
  if (info.video) modes.push(["video", "Video"]);
  if (info.audio) modes.push(["audio", "MP3"]);
  if (info.images?.length) modes.push(["images", "Photos"]);
  const initial = info.kind === "images" && info.images?.length ? "images" : modes[0]?.[0];

  const panel = h("div", { class: "panel" });
  const seg = modes.length > 1
    ? h("fieldset", { class: "seg" },
        h("legend", {}, "What to save"),
        modes.map(([value, label]) => h("label", {},
          h("input", { type: "radio", name: "mode", value, checked: value === initial,
            onchange: () => showPanel(panel, info, value) }),
          label)))
    : null;

  els.result.replaceChildren(
    h("article", { class: "card", "aria-labelledby": "result-title" },
      h("div", { class: thumb.childElementCount ? "media" : "media no-thumb" }, thumb.childElementCount ? thumb : null, meta),
      h("div", { class: "options" }, seg, panel),
    ),
  );
  showPanel(panel, info, initial);
  els.result.scrollIntoView({ behavior: matchMedia("(prefers-reduced-motion: reduce)").matches ? "auto" : "smooth", block: "nearest" });
}

function showPanel(panel, info, mode) {
  const status = h("p", { class: "status", role: "status" });

  if (mode === "video") {
    // Accept both {height, label} and plain numbers (older servers).
    const qualities = (info.video?.qualities || []).map((q) =>
      typeof q === "number" ? { height: q, label: `${q}p` } : q);
    let select = null;
    const children = [];
    if (qualities.length > 1) {
      select = h("select", { id: "quality" },
        qualities.map((q, i) => h("option", { value: String(q.height) }, i === 0 ? `${q.label} (best)` : q.label)));
      children.push(h("div", { class: "row" },
        h("label", { class: "select-wrap", for: "quality" }, h("span", {}, "Quality"), select)));
    } else {
      children.push(h("p", { class: "hint" },
        qualities[0] ? `Best quality available: ${qualities[0].label}, no watermark.` : "Best quality available, no watermark."));
    }
    const btn = downloadButton("Download video");
    wireDownload(btn, status, "Download video", () => ({
      // Best quality is sent as null so it matches the download the server
      // already started in the background.
      id: info.id, type: "video", quality: select && select.selectedIndex > 0 ? Number(select.value) : null,
    }));
    select?.addEventListener("change", () => btn.dispatchEvent(new CustomEvent("reset")));
    panel.replaceChildren(...children, btn, status);
  } else if (mode === "audio") {
    const btn = downloadButton("Download MP3");
    wireDownload(btn, status, "Download MP3", () => ({ id: info.id, type: "audio" }));
    panel.replaceChildren(h("p", { class: "hint" }, "Best audio the post has, saved as a high quality MP3."), btn, status);
  } else if (mode === "images") {
    const grid = h("div", { class: "photos" },
      info.images.map((im) => photoTile(info, im)));
    const children = [grid];
    if (info.images.length > 1) {
      const btn = downloadButton(`Save all ${info.images.length} photos`);
      wireDownload(btn, status, `Save all ${info.images.length} photos`, () => ({ id: info.id, type: "images" }));
      children.push(h("p", { class: "hint" }, "Tap a photo to save just that one. All photos come as a .zip file."), btn);
    }
    panel.replaceChildren(...children, status);
  }
}

function photoTile(info, im) {
  const n = im.index + 1;
  const tile = h("button", { class: "photo", type: "button", "aria-label": `Save photo ${n}` },
    h("img", { src: im.src, alt: "", loading: "lazy", decoding: "async" }),
    h("span", { class: "save", html: ICON_DOWN }));
  tile.addEventListener("click", async () => {
    if (tile.getAttribute("aria-busy") === "true") return;
    tile.setAttribute("aria-busy", "true");
    try {
      const job = await runJob({ id: info.id, type: "images", index: im.index }, () => {});
      saveFile(job);
      tile.classList.add("done");
      $(".save", tile).innerHTML = ICON_CHECK;
      toast(`Photo ${n} saved`);
    } catch (err) {
      toast(err.message);
    } finally {
      tile.setAttribute("aria-busy", "false");
    }
  });
  return tile;
}

/* ---------- events */
els.form.addEventListener("submit", (e) => {
  e.preventDefault();
  lookup(els.input.value);
});

els.input.addEventListener("input", () => {
  syncFieldButtons();
  if (els.input.getAttribute("aria-invalid") === "true") setFieldError("");
});

// Pasting a link is the whole job, so look it up right away.
els.input.addEventListener("paste", () => {
  setTimeout(() => { if (findLink(els.input.value)) lookup(els.input.value); }, 0);
});

els.paste.addEventListener("click", async () => {
  try {
    const text = await navigator.clipboard.readText();
    if (!text) return toast("Your clipboard is empty.");
    els.input.value = text;
    syncFieldButtons();
    lookup(text);
  } catch {
    els.input.focus();
    toast("Long-press the box and tap Paste.");
  }
});

els.clear.addEventListener("click", () => {
  els.input.value = "";
  setFieldError("");
  syncFieldButtons();
  els.input.focus();
});

/* ---------- install + offline */
let installPrompt = null;
window.addEventListener("beforeinstallprompt", (e) => {
  e.preventDefault();
  installPrompt = e;
  els.install.hidden = false;
});
els.install.addEventListener("click", async () => {
  if (!installPrompt) return;
  installPrompt.prompt();
  await installPrompt.userChoice.catch(() => null);
  installPrompt = null;
  els.install.hidden = true;
});
window.addEventListener("appinstalled", () => { els.install.hidden = true; toast("Klipzu installed. Share links to it from any app."); });

if ("serviceWorker" in navigator) {
  window.addEventListener("load", () => navigator.serviceWorker.register("/sw.js").catch(() => {}));
}

/* ---------- opened from the share sheet (/share?url=…&text=…) or ?url= */
(function handleIncoming() {
  const params = new URLSearchParams(location.search);
  const incoming = [params.get("url"), params.get("text"), params.get("title")].filter(Boolean).join(" ");
  syncFieldButtons();
  if (!incoming) return;
  history.replaceState(null, "", "/");
  els.input.value = findLink(incoming) || incoming;
  syncFieldButtons();
  lookup(incoming);
})();
