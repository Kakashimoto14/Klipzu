/**
 * Klipzu Web Local Media Library + Built-In Mini Player:
 * - Supports Audio, Videos, Photos, and Recorded Mixes filter tabs
 * - Universal file & folder import (<input multiple>, webkitdirectory, showDirectoryPicker, drag-and-drop)
 * - 1-click actions: Load Deck A, Load Deck B, Add to DJ Queue, Edit / Auto Edit
 * - Proper URL.revokeObjectURL() cleanup on removal
 */

function classifyFile(file) {
  const type = (file.type || "").toLowerCase();
  const name = (file.name || "").toLowerCase();
  if (type.startsWith("audio/") || /\.(mp3|wav|m4a|flac|ogg|aac|opus)$/.test(name)) return "audio";
  if (type.startsWith("video/") || /\.(mp4|webm|mov|mkv|m4v)$/.test(name)) return "video";
  if (type.startsWith("image/") || /\.(jpg|jpeg|png|webp|gif|avif)$/.test(name)) return "photo";
  return null;
}

function formatSize(bytes) {
  if (!Number.isFinite(bytes) || bytes <= 0) return "";
  if (bytes >= 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  return `${Math.max(1, Math.round(bytes / 1024))} KB`;
}

export function initLibraryUi({ onLoadDeck, onQueueTrack, onSendToEditor, onActivity, onCountChange }) {
  const items = [];
  let activeFilter = "all";
  let nextId = 1;

  const listEl = document.getElementById("library-list");
  const emptyEl = document.getElementById("library-empty");
  const dropZone = document.getElementById("library-dropzone");
  const previewWrap = document.getElementById("library-preview");
  const previewTitle = document.getElementById("library-preview-title");
  const previewAudio = document.getElementById("library-preview-audio");
  const previewVideo = document.getElementById("library-preview-video");
  const autoEditAllBtn = document.getElementById("btn-lib-auto-edit-all");

  function notifyCount() {
    onCountChange?.(items.length);
  }

  function closePreview() {
    if (previewAudio) {
      previewAudio.pause();
      previewAudio.removeAttribute("src");
      previewAudio.hidden = true;
    }
    if (previewVideo) {
      previewVideo.pause();
      previewVideo.removeAttribute("src");
      previewVideo.hidden = true;
    }
    if (previewWrap) previewWrap.hidden = true;
  }

  function previewItem(item) {
    if (!previewWrap) return;
    closePreview();
    if (previewTitle) previewTitle.textContent = item.name;
    previewWrap.hidden = false;
    if (item.kind === "audio") {
      if (previewAudio) {
        previewAudio.src = item.url;
        previewAudio.hidden = false;
        previewAudio.play().catch(() => {});
      }
    } else if (item.kind === "video" || item.kind === "mix") {
      if (previewVideo) {
        previewVideo.src = item.url;
        previewVideo.hidden = false;
        previewVideo.play().catch(() => {});
      }
    }
  }

  function addFiles(fileList) {
    let added = 0;
    for (const file of Array.from(fileList || [])) {
      const kind = classifyFile(file);
      if (!kind) continue;
      const url = URL.createObjectURL(file);
      items.unshift({
        id: nextId++,
        name: file.name,
        kind,
        size: file.size || 0,
        file,
        url,
      });
      added++;
    }
    if (added > 0) {
      onActivity?.(`Imported ${added} local file${added === 1 ? "" : "s"} to Library`);
      notifyCount();
      render();
    }
    return added;
  }

  function addRecordedMix(name, blob) {
    const file = new File([blob], name, { type: blob.type || "video/webm" });
    const url = URL.createObjectURL(blob);
    items.unshift({
      id: nextId++,
      name,
      kind: "mix",
      size: blob.size || 0,
      file,
      url,
    });
    onActivity?.(`Saved recorded DJ mix: ${name}`);
    notifyCount();
    render();
  }

  function removeItem(id) {
    const idx = items.findIndex((i) => i.id === id);
    if (idx < 0) return;
    const [removed] = items.splice(idx, 1);
    if (removed?.url) URL.revokeObjectURL(removed.url);
    notifyCount();
    render();
  }

  function filteredItems() {
    if (activeFilter === "all") return items;
    return items.filter((item) => item.kind === activeFilter);
  }

  function render() {
    if (!listEl) return;
    const shown = filteredItems();
    const visualFiles = items.filter((i) => i.kind === "video" || i.kind === "photo").map((i) => i.file);
    if (autoEditAllBtn) autoEditAllBtn.hidden = visualFiles.length === 0;
    if (emptyEl) emptyEl.hidden = shown.length > 0;
    listEl.textContent = "";

    for (const item of shown) {
      const card = document.createElement("article");
      card.className = "lib-card";

      const meta = document.createElement("div");
      meta.className = "lib-meta";
      const badge = document.createElement("span");
      badge.className = `lib-badge ${item.kind}`;
      badge.textContent = item.kind === "mix" ? "MIX" : item.kind.toUpperCase();
      const title = document.createElement("strong");
      title.className = "lib-title";
      title.textContent = item.name;
      const sub = document.createElement("span");
      sub.className = "lib-sub";
      sub.textContent = formatSize(item.size);
      meta.append(badge, title, sub);

      const actions = document.createElement("div");
      actions.className = "lib-actions";

      if (item.kind === "audio") {
        const playBtn = makeBtn("▶", "Preview", () => previewItem(item));
        const deckA = makeBtn("Deck A", "Load on Deck A", () => onLoadDeck?.("A", item.file));
        const deckB = makeBtn("Deck B", "Load on Deck B", () => onLoadDeck?.("B", item.file));
        const queueBtn = makeBtn("+ Queue", "Add to DJ Queue", () => onQueueTrack?.(item.file));
        actions.append(playBtn, deckA, deckB, queueBtn);
      } else if (item.kind === "video" || item.kind === "photo") {
        if (item.kind === "video") actions.append(makeBtn("▶", "Preview video", () => previewItem(item)));
        actions.append(makeBtn("Edit / Auto Edit", "Open in Video Editor", () => onSendToEditor?.([item.file]), true));
      } else {
        actions.append(makeBtn("▶ Play", "Preview mix", () => previewItem(item)));
        const dl = document.createElement("a");
        dl.className = "pill";
        dl.href = item.url;
        dl.download = item.name;
        dl.textContent = "Download";
        actions.append(dl);
      }

      const delBtn = makeBtn("×", "Remove from Library", () => removeItem(item.id));
      actions.append(delBtn);

      card.append(meta, actions);
      listEl.appendChild(card);
    }
  }

  function makeBtn(label, title, onClick, accent = false) {
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = accent ? "pill accent" : "pill";
    btn.textContent = label;
    btn.title = title;
    btn.addEventListener("click", onClick);
    return btn;
  }

  // Filter tabs
  document.querySelectorAll("[data-lib-filter]").forEach((btn) => {
    btn.addEventListener("click", () => {
      activeFilter = btn.dataset.libFilter || "all";
      document.querySelectorAll("[data-lib-filter]").forEach((b) => b.classList.toggle("active", b === btn));
      render();
    });
  });

  // File & Folder pickers
  document.getElementById("lib-add-files")?.addEventListener("change", (e) => {
    addFiles(e.target.files);
    e.target.value = "";
  });
  document.getElementById("lib-add-folder")?.addEventListener("change", (e) => {
    addFiles(e.target.files);
    e.target.value = "";
  });

  // Progressive File System Access API folder button (falls back to hidden webkitdirectory input)
  document.getElementById("btn-lib-folder")?.addEventListener("click", async () => {
    if (typeof window.showDirectoryPicker === "function") {
      try {
        const dir = await window.showDirectoryPicker({ mode: "read" });
        const picked = [];
        for await (const entry of dir.values()) {
          if (entry.kind === "file") picked.push(await entry.getFile());
        }
        addFiles(picked);
        return;
      } catch {
        // User cancelled or browser blocked; fall through cleanly
        return;
      }
    }
    document.getElementById("lib-add-folder")?.click();
  });

  autoEditAllBtn?.addEventListener("click", () => {
    const visualFiles = items.filter((i) => i.kind === "video" || i.kind === "photo").map((i) => i.file);
    if (visualFiles.length) onSendToEditor?.(visualFiles);
  });

  document.getElementById("btn-lib-preview-close")?.addEventListener("click", closePreview);

  // Drag & Drop anywhere on Library dropzone
  dropZone?.addEventListener("dragover", (e) => {
    e.preventDefault();
    dropZone.classList.add("drag-over");
  });
  dropZone?.addEventListener("dragleave", () => dropZone.classList.remove("drag-over"));
  dropZone?.addEventListener("drop", (e) => {
    e.preventDefault();
    dropZone.classList.remove("drag-over");
    addFiles(e.dataTransfer?.files);
  });

  render();
  notifyCount();

  return {
    addFiles,
    addRecordedMix,
    getCount: () => items.length,
    closePreview,
  };
}
