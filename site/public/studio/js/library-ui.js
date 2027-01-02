/**
 * Klipzu Web Local Media Library — Visual Twin of Android LibraryScreen.kt:
 * - Emerald underline tabs: Videos · Audio · Photos · More
 * - Source pills: From Klipzu / On this PC
 * - Search + Sort + Audio sub-chips (Songs, Albums, Artists, Playlists, Favorites)
 * - N songs + Shuffle + Emerald Play all + multi-select Combine / Auto Edit
 * - Clean item cards (no duplicate top-bar DJ buttons) + URL.revokeObjectURL cleanup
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

export function initLibraryUi({ onLoadDeck, onQueueTrack, onSendToEditor, onPlayAudio, onActivity, onCountChange }) {
  const items = [];
  const selectedIds = new Set();
  const favorites = new Set();
  let activeTab = "audio";
  let sourceFilter = "klipzu";
  let audioSub = "songs";
  let searchQuery = "";
  let sortMode = "newest";
  let nextId = 1;

  const listEl = document.getElementById("library-list");
  const emptyEl = document.getElementById("library-empty");
  const dropZone = document.getElementById("library-dropzone");
  const countLabel = document.getElementById("lib-count-label");
  const audioChipsEl = document.getElementById("lib-audio-chips");
  const combineBtn = document.getElementById("btn-lib-combine");
  const previewWrap = document.getElementById("library-preview");
  const previewTitle = document.getElementById("library-preview-title");
  const previewAudio = document.getElementById("library-preview-audio");
  const previewVideo = document.getElementById("library-preview-video");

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
      onPlayAudio?.(item);
    } else if (item.kind === "video" || item.kind === "mix") {
      if (previewVideo) {
        previewVideo.src = item.url;
        previewVideo.hidden = false;
        previewVideo.play().catch(() => {});
      }
    }
  }

function parseTrackMeta(file) {
  const base = (file?.name || "").replace(/\.[^/.]+$/, "").trim();
  const rel = (file?.webkitRelativePath || "").split("/").filter(Boolean);
  const album = rel.length >= 2 ? rel[rel.length - 2] : "Unsorted Folder";
  const dashIdx = base.indexOf(" - ");
  const artist = dashIdx > 0 ? base.slice(0, dashIdx).trim() : "Unknown Artist";
  return { artist, album };
}

  function addFiles(fileList, source = "pc") {
    let added = 0;
    for (const file of Array.from(fileList || [])) {
      const kind = classifyFile(file);
      if (!kind) continue;
      const url = URL.createObjectURL(file);
      const { artist, album } = parseTrackMeta(file);
      items.unshift({
        id: nextId++,
        name: file.name,
        artist,
        album,
        kind,
        source,
        size: file.size || 0,
        createdAt: Date.now(),
        file,
        url,
      });
      added++;
    }
    if (added > 0) {
      if (source === "pc") sourceFilter = "pc";
      onActivity?.(`Imported ${added} file${added === 1 ? "" : "s"} to Library`);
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
      artist: "Klipzu DJ",
      album: "Recorded Mixes",
      kind: "mix",
      source: "klipzu",
      size: blob.size || 0,
      createdAt: Date.now(),
      file,
      url,
    });
    notifyCount();
    render();
  }

  function removeItem(id) {
    const idx = items.findIndex((i) => i.id === id);
    if (idx < 0) return;
    const [removed] = items.splice(idx, 1);
    selectedIds.delete(id);
    favorites.delete(id);
    if (removed?.url) URL.revokeObjectURL(removed.url);
    notifyCount();
    render();
  }

  function filteredItems() {
    let out = items.filter((item) => {
      if (activeTab === "audio") return item.kind === "audio";
      if (activeTab === "video") return item.kind === "video" || item.kind === "mix";
      if (activeTab === "photo") return item.kind === "photo";
      return favorites.has(item.id) || item.kind === "mix";
    });
    if (sourceFilter === "klipzu") {
      const fromKlipzu = out.filter((i) => i.source === "klipzu");
      if (fromKlipzu.length > 0 || items.every((i) => i.source === "klipzu")) out = fromKlipzu;
    }
    if (activeTab === "audio" && audioSub === "favorites") {
      out = out.filter((i) => favorites.has(i.id));
    }
    if (searchQuery.trim()) {
      const q = searchQuery.trim().toLowerCase();
      out = out.filter((i) => i.name.toLowerCase().includes(q) || (i.artist || "").toLowerCase().includes(q) || (i.album || "").toLowerCase().includes(q));
    }
    if (sortMode === "name") out = [...out].sort((a, b) => a.name.localeCompare(b.name));
    else if (sortMode === "size") out = [...out].sort((a, b) => b.size - a.size);
    return out;
  }

  function groupAudioItems(shown) {
    if (activeTab !== "audio") return [[null, shown]];
    if (audioSub === "albums") {
      const map = new Map();
      for (const item of shown) {
        const key = item.album || "Unsorted Folder";
        if (!map.has(key)) map.set(key, []);
        map.get(key).push(item);
      }
      return Array.from(map.entries()).sort((a, b) => a[0].localeCompare(b[0]));
    }
    if (audioSub === "artists") {
      const map = new Map();
      for (const item of shown) {
        const key = item.artist || "Unknown Artist";
        if (!map.has(key)) map.set(key, []);
        map.get(key).push(item);
      }
      return Array.from(map.entries()).sort((a, b) => a[0].localeCompare(b[0]));
    }
    if (audioSub === "playlists") {
      const groups = [];
      const favs = shown.filter((i) => favorites.has(i.id));
      const klipzu = shown.filter((i) => i.source === "klipzu");
      const local = shown.filter((i) => i.source !== "klipzu");
      if (favs.length) groups.push(["Favorites", favs]);
      if (klipzu.length) groups.push(["Klipzu Imports", klipzu]);
      if (local.length) groups.push(["Local PC Tracks", local]);
      return groups;
    }
    return [[null, shown]];
  }

  function renderCard(item) {
    const card = document.createElement("article");
    card.className = `lib-card${selectedIds.has(item.id) ? " selected" : ""}`;

    const meta = document.createElement("div");
    meta.className = "lib-meta";
    if (item.kind === "video" || item.kind === "photo") {
      const chk = document.createElement("input");
      chk.type = "checkbox";
      chk.checked = selectedIds.has(item.id);
      chk.setAttribute("aria-label", `Select ${item.name}`);
      chk.addEventListener("change", () => {
        if (chk.checked) selectedIds.add(item.id);
        else selectedIds.delete(item.id);
        render();
      });
      meta.appendChild(chk);
    }

    const titleWrap = document.createElement("div");
    titleWrap.className = "deck-meta";
    const title = document.createElement("strong");
    title.className = "lib-title";
    title.textContent = item.name;
    const sub = document.createElement("span");
    sub.className = "lib-sub";
    sub.textContent =
      item.kind === "audio" && item.artist && item.artist !== "Unknown Artist"
        ? `${item.artist} · ${formatSize(item.size)}`
        : `${item.kind.toUpperCase()} · ${formatSize(item.size)}`;
    titleWrap.append(title, sub);
    meta.appendChild(titleWrap);

    const actions = document.createElement("div");
    actions.className = "lib-actions";

    const favBtn = makeBtn(favorites.has(item.id) ? "Fav" : "+ Fav", "Favorite", () => {
      if (favorites.has(item.id)) favorites.delete(item.id);
      else favorites.add(item.id);
      render();
    });
    if (favorites.has(item.id)) favBtn.classList.add("active");
    actions.appendChild(favBtn);

    if (item.kind === "audio") {
      actions.append(
        makeBtn("Play", "Play", () => previewItem(item)),
        makeBtn("Deck A", "Load on Deck A", () => onLoadDeck?.("A", item.file)),
        makeBtn("+ Q", "Add to DJ Queue", () => onQueueTrack?.(item.file)),
      );
    } else if (item.kind === "video" || item.kind === "photo") {
      if (item.kind === "video") actions.append(makeBtn("Play", "Preview", () => previewItem(item)));
      actions.append(makeBtn("Edit", "Open in Video Editor", () => onSendToEditor?.([item.file]), true));
    } else {
      actions.append(makeBtn("Play", "Preview mix", () => previewItem(item)));
    }

    actions.appendChild(makeBtn("×", "Remove", () => removeItem(item.id)));
    card.append(meta, actions);
    return card;
  }

  function render() {
    if (!listEl) return;
    if (audioChipsEl) audioChipsEl.hidden = activeTab !== "audio";
    document.querySelectorAll("[data-lib-source]").forEach((b) => {
      const active = b.dataset.libSource === sourceFilter;
      b.classList.toggle("active", active);
      b.classList.toggle("lime", active);
    });

    const shown = filteredItems();
    const unit = activeTab === "audio" ? "song" : activeTab === "video" ? "video" : activeTab === "photo" ? "photo" : "item";
    if (countLabel) countLabel.textContent = `${shown.length} ${unit}${shown.length === 1 ? "" : "s"}`;

    const selectedVisuals = items.filter((i) => selectedIds.has(i.id) && (i.kind === "video" || i.kind === "photo"));
    if (combineBtn) combineBtn.hidden = selectedVisuals.length < 2;

    if (emptyEl) emptyEl.hidden = shown.length > 0;
    listEl.textContent = "";

    for (const [groupName, groupItems] of groupAudioItems(shown)) {
      if (groupName) {
        const header = document.createElement("div");
        header.className = "lib-group-header";
        const nameEl = document.createElement("span");
        nameEl.textContent = groupName;
        const countEl = document.createElement("span");
        countEl.textContent = `${groupItems.length}`;
        header.append(nameEl, countEl);
        listEl.appendChild(header);
      }
      for (const item of groupItems) {
        listEl.appendChild(renderCard(item));
      }
    }
  }

  function makeBtn(label, title, onClick, emerald = false) {
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = emerald ? "btn emerald sm" : "chip";
    btn.textContent = label;
    btn.title = title;
    btn.addEventListener("click", onClick);
    return btn;
  }

  // Underline Tabs
  document.querySelectorAll("[data-lib-tab]").forEach((btn) => {
    btn.addEventListener("click", () => {
      activeTab = btn.dataset.libTab || "audio";
      document.querySelectorAll("[data-lib-tab]").forEach((b) => {
        const active = b === btn;
        b.classList.toggle("active", active);
        b.setAttribute("aria-selected", String(active));
      });
      render();
    });
  });

  // Source pills
  document.querySelectorAll("[data-lib-source]").forEach((btn) => {
    btn.addEventListener("click", () => {
      sourceFilter = btn.dataset.libSource || "klipzu";
      render();
    });
  });

  // Audio sub-chips
  document.querySelectorAll("[data-audio-sub]").forEach((btn) => {
    btn.addEventListener("click", () => {
      audioSub = btn.dataset.audioSub || "songs";
      document.querySelectorAll("[data-audio-sub]").forEach((b) => {
        const active = b === btn;
        b.classList.toggle("active", active);
        b.classList.toggle("mint", active);
      });
      render();
    });
  });

  // Search & Sort
  document.getElementById("lib-search")?.addEventListener("input", (e) => {
    searchQuery = e.target.value;
    render();
  });
  document.getElementById("lib-sort")?.addEventListener("change", (e) => {
    sortMode = e.target.value;
    render();
  });

  // Shuffle, Play All & Combine / Auto Edit
  document.getElementById("btn-lib-shuffle")?.addEventListener("click", () => {
    const audio = filteredItems().filter((i) => i.kind === "audio");
    if (!audio.length) return;
    const pick = audio[Math.floor(Math.random() * audio.length)];
    previewItem(pick);
  });
  document.getElementById("btn-lib-play-all")?.addEventListener("click", () => {
    const audio = filteredItems().filter((i) => i.kind === "audio");
    if (!audio.length) return;
    previewItem(audio[0]);
  });
  combineBtn?.addEventListener("click", () => {
    const visuals = items.filter((i) => selectedIds.has(i.id) && (i.kind === "video" || i.kind === "photo")).map((i) => i.file);
    if (visuals.length >= 2) {
      selectedIds.clear();
      onSendToEditor?.(visuals);
      render();
    }
  });

  // File & Folder pickers
  document.getElementById("lib-add-files")?.addEventListener("change", (e) => {
    addFiles(e.target.files, "pc");
    e.target.value = "";
  });
  document.getElementById("lib-add-folder")?.addEventListener("change", (e) => {
    addFiles(e.target.files, "pc");
    e.target.value = "";
  });
  document.getElementById("btn-lib-folder")?.addEventListener("click", async () => {
    if (typeof window.showDirectoryPicker === "function") {
      try {
        const dir = await window.showDirectoryPicker({ mode: "read" });
        const picked = [];
        for await (const entry of dir.values()) {
          if (entry.kind === "file") picked.push(await entry.getFile());
        }
        addFiles(picked, "pc");
        return;
      } catch {
        return;
      }
    }
    document.getElementById("lib-add-folder")?.click();
  });

  document.getElementById("btn-lib-preview-close")?.addEventListener("click", closePreview);

  dropZone?.addEventListener("dragover", (e) => {
    e.preventDefault();
    dropZone.classList.add("drag-over");
  });
  dropZone?.addEventListener("dragleave", () => dropZone.classList.remove("drag-over"));
  dropZone?.addEventListener("drop", (e) => {
    e.preventDefault();
    dropZone.classList.remove("drag-over");
    addFiles(e.dataTransfer?.files, "pc");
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
