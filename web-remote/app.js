(() => {
  "use strict";

  const state = {
    currentSong: null,
    queue: [],
    playback: {
      is_playing: false,
      position_ms: 0,
      duration_ms: 0,
      pitch_semitones: 0,
      vocal_guide_volume: 0,
      lyric_offset_ms: 0,
      lyric_mode: localStorage.getItem("karaoke_lyric_mode") || "sweep",
      lyrics_source: "none",
      audio_mode: "instant_fallback",
    },
    isSeeking: false,
    lastReportedPositionMs: 0,
    lastReportTimestamp: Date.now(),
    lastSeekAt: 0,
    lastSeekTargetMs: 0,
    lastControlAt: {},
    aiJobs: {}, // video_id -> { status, progress, message }
    searchResults: [],
    cachedItems: [],
    activeTab: "search",
    requesterName: localStorage.getItem("karaoke_requester_name") || "HP Remote",
    ws: null,
    wsReconnectTimer: null,
  };

  // DOM helpers
  const $ = (id) => document.getElementById(id);
  const els = {
    wsDot: $("ws-dot"),
    wsText: $("ws-text"),
    serverInfo: $("server-info"),
    requesterLabel: $("requester-label"),
    btnSetName: $("btn-set-name"),
    npThumb: $("np-thumb"),
    npThumbPlaceholder: $("np-thumb-placeholder"),
    npTitle: $("np-title"),
    npArtist: $("np-artist"),
    npModeBadge: $("np-mode-badge"),
    npLyricsBadge: $("np-lyrics-badge"),
    seekSlider: $("seek-slider"),
    npPosTime: $("np-pos-time"),
    npDurTime: $("np-dur-time"),
    btnSeekBack: $("btn-seek-back"),
    btnSeekFwd: $("btn-seek-fwd"),
    btnRestart: $("btn-restart"),
    btnPlayToggle: $("btn-play-toggle"),
    iconPlay: $("icon-play"),
    iconPause: $("icon-pause"),
    btnSkip: $("btn-skip"),
    btnPitchDown: $("btn-pitch-down"),
    btnPitchUp: $("btn-pitch-up"),
    pitchValue: $("pitch-value"),
    vocalSlider: $("vocal-slider"),
    vocalVolLabel: $("vocal-vol-label"),
    btnOffsetM5: $("btn-offset-m5"),
    btnOffsetDown: $("btn-offset-down"),
    btnOffsetReset: $("btn-offset-reset"),
    btnOffsetUp: $("btn-offset-up"),
    btnOffsetP5: $("btn-offset-p5"),
    searchForm: $("search-form"),
    searchInput: $("search-input"),
    searchStatus: $("search-status"),
    searchResults: $("search-results"),
    queueCount: $("queue-count"),
    navQueueBadge: $("nav-queue-badge"),
    queueList: $("queue-list"),
    btnRefreshQueue: $("btn-refresh-queue"),
    cacheCount: $("cache-count"),
    cacheList: $("cache-list"),
    btnRefreshCache: $("btn-refresh-cache"),
    toastContainer: $("toast-container"),
    confirmModal: $("confirm-modal"),
    confirmModalText: $("confirm-modal-text"),
    btnConfirmCancel: $("btn-confirm-cancel"),
    btnConfirmOk: $("btn-confirm-ok"),
  };

  // Utilities
  function escapeHtml(str) {
    return String(str ?? "")
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;");
  }

  function formatDuration(sec) {
    const s = Number(sec) || 0;
    if (s <= 0) return "";
    const m = Math.floor(s / 60);
    const rem = s % 60;
    return `${m}:${String(rem).padStart(2, "0")}`;
  }

  function formatMs(ms) {
    const totalSec = Math.max(0, Math.floor((Number(ms) || 0) / 1000));
    const m = Math.floor(totalSec / 60);
    const s = totalSec % 60;
    return `${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}`;
  }

  function showToast(message, type = "info") {
    const colors = {
      info: "bg-slate-800 border-slate-700 text-slate-100",
      success: "bg-emerald-950/95 border-emerald-700 text-emerald-200",
      error: "bg-rose-950/95 border-rose-700 text-rose-200",
    };
    const toast = document.createElement("div");
    toast.className = `px-4 py-2.5 rounded-xl border text-xs font-medium shadow-lg backdrop-blur-md transition-opacity duration-300 ${colors[type] || colors.info}`;
    toast.textContent = message;
    els.toastContainer.appendChild(toast);
    setTimeout(() => {
      toast.style.opacity = "0";
      setTimeout(() => toast.remove(), 300);
    }, 2800);
  }

  async function apiFetch(path, options = {}) {
    const res = await fetch(path, {
      headers: { "Content-Type": "application/json", ...(options.headers || {}) },
      ...options,
    });
    if (!res.ok) {
      let detail = `HTTP ${res.status}`;
      try {
        const err = await res.json();
        if (err.detail) detail = err.detail;
      } catch (_) {}
      throw new Error(detail);
    }
    return res.json();
  }

  // Tab switching
  function switchTab(tabName) {
    state.activeTab = tabName;
    ["search", "queue", "cache"].forEach((name) => {
      const section = $(`tab-${name}`);
      if (section) section.classList.toggle("hidden", name !== tabName);
    });
    document.querySelectorAll(".nav-tab").forEach((btn) => {
      const active = btn.dataset.tab === tabName;
      btn.classList.toggle("text-indigo-400", active);
      btn.classList.toggle("text-slate-400", !active);
    });

    if (tabName === "queue") fetchQueue();
    if (tabName === "cache") fetchCache();
  }

  function getDurationMs() {
    return Math.max(
      Number(state.playback.duration_ms) || 0,
      (Number(state.currentSong?.duration_seconds) || 0) * 1000
    );
  }

  function getEstimatedPositionMs() {
    const durMs = getDurationMs();
    const base = Number(state.lastReportedPositionMs) || 0;
    const elapsed = state.playback.is_playing
      ? Math.max(0, Date.now() - state.lastReportTimestamp)
      : 0;
    const raw = Math.max(0, base + elapsed);
    return durMs > 0 ? Math.min(durMs, raw) : raw;
  }

  function renderTimelineOnly() {
    if (state.isSeeking || !state.currentSong) return;
    const durMs = getDurationMs();
    const posMs = getEstimatedPositionMs();
    els.seekSlider.max = durMs > 0 ? String(durMs) : "100";
    els.seekSlider.value = durMs > 0 ? String(posMs) : "0";
    els.npPosTime.textContent = formatMs(posMs);
    els.npDurTime.textContent = formatMs(durMs);
  }

  function applyPlaybackSnapshot(incoming) {
    if (!incoming) return;
    const now = Date.now();
    const prev = state.playback;
    const next = { ...prev, ...incoming };

    // Protect recent debounced local controls from brief stale broadcasts
    if (now - (state.lastControlAt.pitch || 0) < 500) {
      next.pitch_semitones = prev.pitch_semitones;
    }
    if (now - (state.lastControlAt.vocal_volume || 0) < 500) {
      next.vocal_guide_volume = prev.vocal_guide_volume;
    }
    if (now - (state.lastControlAt.lyric_offset || 0) < 500) {
      next.lyric_offset_ms = prev.lyric_offset_ms;
    }

    if ("position_ms" in incoming) {
      const incomingPos = Math.max(0, Number(incoming.position_ms) || 0);
      const inSeekGrace = now - state.lastSeekAt < 1500;
      const farFromSeekTarget = Math.abs(incomingPos - state.lastSeekTargetMs) > 1500;

      if (state.isSeeking || (inSeekGrace && farFromSeekTarget)) {
        next.position_ms = getEstimatedPositionMs();
      } else if (next.is_playing && !inSeekGrace) {
        const est = getEstimatedPositionMs();
        if (Math.abs(incomingPos - est) < 1500 && incomingPos < est) {
          // Keep smooth forward estimate rather than snapping slider backward
          next.position_ms = est;
        } else {
          state.lastReportedPositionMs = incomingPos;
          state.lastReportTimestamp = now;
          next.position_ms = incomingPos;
        }
      } else {
        state.lastReportedPositionMs = incomingPos;
        state.lastReportTimestamp = now;
        next.position_ms = incomingPos;
      }
    }

    state.playback = next;
  }

  // Renderers
  function renderNowPlaying() {
    const song = state.currentSong;
    if (!song) {
      els.npTitle.textContent = "Belum ada lagu diputar";
      els.npArtist.textContent = "Pilih lagu dari tab Cari atau Library";
      els.npThumb.classList.add("hidden");
      els.npThumbPlaceholder.classList.remove("hidden");
      els.npModeBadge.classList.add("hidden");
      els.npLyricsBadge.classList.add("hidden");
    } else {
      els.npTitle.textContent = song.title;
      els.npArtist.textContent = `${song.artist}${song.requested_by ? ` • oleh ${song.requested_by}` : ""}`;
      if (song.thumbnail_url) {
        els.npThumb.src = song.thumbnail_url;
        els.npThumb.classList.remove("hidden");
        els.npThumbPlaceholder.classList.add("hidden");
      }

      const isHdAi = song.is_cached || state.playback.audio_mode === "hd_ai";
      els.npModeBadge.classList.remove("hidden");
      if (isHdAi) {
        els.npModeBadge.textContent = "HD AI";
        els.npModeBadge.className = "text-[10px] font-bold px-2 py-0.5 rounded-full bg-emerald-500/20 text-emerald-300 border border-emerald-500/30";
      } else {
        els.npModeBadge.textContent = "Instant Fallback";
        els.npModeBadge.className = "text-[10px] font-bold px-2 py-0.5 rounded-full bg-amber-500/20 text-amber-300 border border-amber-500/30";
      }

      const lyrSrc = (state.playback.lyrics_source || "none").toLowerCase();
      els.npLyricsBadge.classList.remove("hidden");
      if (lyrSrc === "lrclib") {
        els.npLyricsBadge.textContent = "Lirik: LRCLIB";
        els.npLyricsBadge.className = "text-[10px] font-bold px-2 py-0.5 rounded-full bg-sky-500/20 text-sky-300 border border-sky-500/30";
      } else if (lyrSrc === "faster-whisper") {
        els.npLyricsBadge.textContent = "Lirik: Whisper AI";
        els.npLyricsBadge.className = "text-[10px] font-bold px-2 py-0.5 rounded-full bg-purple-500/20 text-purple-300 border border-purple-500/30";
      } else {
        els.npLyricsBadge.textContent = "Tidak Ada Lirik";
        els.npLyricsBadge.className = "text-[10px] font-bold px-2 py-0.5 rounded-full bg-slate-800 text-slate-400 border border-slate-700";
      }
    }

    const activeLyricMode = state.playback.lyric_mode || localStorage.getItem("karaoke_lyric_mode") || "sweep";
    document.querySelectorAll(".lyric-mode-btn").forEach((btn) => {
      const isSelected = btn.dataset.lyricMode === activeLyricMode;
      btn.className = isSelected
        ? "lyric-mode-btn px-2.5 h-8 rounded-lg bg-indigo-600 text-white font-semibold text-xs transition"
        : "lyric-mode-btn px-2.5 h-8 rounded-lg bg-slate-800 text-slate-300 hover:bg-slate-700 font-semibold text-xs transition";
    });

    const playing = Boolean(state.playback.is_playing);
    els.iconPlay.classList.toggle("hidden", playing);
    els.iconPause.classList.toggle("hidden", !playing);

    const pitch = Number(state.playback.pitch_semitones) || 0;
    els.pitchValue.textContent = pitch > 0 ? `+${pitch}` : `${pitch}`;

    const vocalPct = Math.round((Number(state.playback.vocal_guide_volume) || 0) * 100);
    els.vocalSlider.value = vocalPct;
    els.vocalVolLabel.textContent = `${vocalPct}%`;

    const offsetSec = (Number(state.playback.lyric_offset_ms) || 0) / 1000;
    els.btnOffsetReset.textContent = `${offsetSec > 0 ? "+" : ""}${offsetSec.toFixed(1)}s`;

    renderTimelineOnly();
  }

  function statusBadgeHtml(videoId, isCached, fallbackStatus) {
    const job = state.aiJobs[videoId];
    const status = isCached ? "ready" : (job?.status || fallbackStatus || "not_cached");

    if (status === "ready" || isCached) {
      return `<span class="inline-flex items-center px-2 py-0.5 rounded-full text-[10px] font-bold bg-emerald-500/15 text-emerald-300 border border-emerald-500/30">HD AI</span>`;
    }
    if (status === "queued") {
      return `<span class="inline-flex items-center px-2 py-0.5 rounded-full text-[10px] font-medium bg-slate-800 text-slate-300 border border-slate-700">Antre GPU</span>`;
    }
    if (status === "downloading") {
      return `<span class="inline-flex items-center px-2 py-0.5 rounded-full text-[10px] font-medium bg-sky-500/15 text-sky-300 border border-sky-500/30">Unduh ${job?.progress ?? ""}%</span>`;
    }
    if (status === "separating") {
      return `<span class="inline-flex items-center px-2 py-0.5 rounded-full text-[10px] font-medium bg-purple-500/15 text-purple-300 border border-purple-500/30">AI Vokal ${job?.progress ?? ""}%</span>`;
    }
    if (status === "transcribing") {
      return `<span class="inline-flex items-center px-2 py-0.5 rounded-full text-[10px] font-medium bg-indigo-500/15 text-indigo-300 border border-indigo-500/30">Lirik ${job?.progress ?? ""}%</span>`;
    }
    if (status === "failed") {
      return `<span class="inline-flex items-center px-2 py-0.5 rounded-full text-[10px] font-medium bg-rose-500/15 text-rose-300 border border-rose-500/30">Gagal</span>`;
    }
    return "";
  }

  function renderSearchResults() {
    if (!state.searchResults.length) return;
    els.searchResults.innerHTML = state.searchResults
      .map((item) => {
        const dur = formatDuration(item.duration_seconds);
        const badge = statusBadgeHtml(item.video_id, item.is_cached, item.job_status);
        return `
          <div class="bg-slate-900 border border-slate-800/90 rounded-2xl p-3 flex items-center gap-3">
            <img src="${escapeHtml(item.thumbnail_url)}" alt="" class="w-16 h-12 rounded-xl object-cover bg-slate-800 shrink-0" loading="lazy" />
            <div class="flex-1 min-w-0">
              <div class="flex items-center gap-1.5 flex-wrap">
                ${badge}
                ${dur ? `<span class="text-[10px] text-slate-500 tabular-nums">${dur}</span>` : ""}
              </div>
              <h4 class="text-sm font-semibold text-white truncate mt-0.5">${escapeHtml(item.title)}</h4>
              <p class="text-xs text-slate-400 truncate">${escapeHtml(item.artist)}</p>
            </div>
            <button
              type="button"
              data-add-video="${escapeHtml(item.video_id)}"
              class="px-3 py-2 rounded-xl bg-indigo-600 hover:bg-indigo-500 active:scale-95 text-xs font-semibold text-white shrink-0 transition"
            >
              + Antre
            </button>
          </div>
        `;
      })
      .join("");
  }

  function renderQueue() {
    const count = state.queue.length;
    els.queueCount.textContent = String(count);
    els.navQueueBadge.textContent = String(count);
    els.navQueueBadge.classList.toggle("hidden", count === 0);

    if (!count) {
      els.queueList.innerHTML = `
        <div class="text-center py-10 text-slate-500 text-sm bg-slate-900/40 border border-slate-800/60 rounded-2xl">
          Antrean kosong. Tambahkan lagu dari tab Cari atau Library HD AI!
        </div>
      `;
      return;
    }

    els.queueList.innerHTML = state.queue
      .map((item, idx) => {
        const badge = statusBadgeHtml(item.video_id, item.is_cached, item.job_status);
        return `
          <div class="bg-slate-900 border border-slate-800/90 rounded-2xl p-3 flex items-center gap-3">
            <span class="w-5 text-center text-xs font-bold text-slate-500 tabular-nums">${idx + 1}</span>
            <img src="${escapeHtml(item.thumbnail_url)}" alt="" class="w-14 h-11 rounded-xl object-cover bg-slate-800 shrink-0" loading="lazy" />
            <div class="flex-1 min-w-0">
              <div class="flex items-center gap-1.5 flex-wrap">
                ${badge}
                <span class="text-[10px] text-slate-500">oleh ${escapeHtml(item.requested_by)}</span>
              </div>
              <h4 class="text-sm font-semibold text-white truncate mt-0.5">${escapeHtml(item.title)}</h4>
              <p class="text-xs text-slate-400 truncate">${escapeHtml(item.artist)}</p>
            </div>
            <div class="flex items-center gap-1 shrink-0">
              ${
                idx > 0
                  ? `<button type="button" data-move-up="${escapeHtml(item.item_id)}" title="Naikkan" class="w-8 h-8 rounded-lg bg-slate-800 hover:bg-slate-700 text-slate-300 flex items-center justify-center text-xs">↑</button>`
                  : ""
              }
              <button type="button" data-remove-item="${escapeHtml(item.item_id)}" title="Hapus" class="w-8 h-8 rounded-lg bg-rose-950/60 hover:bg-rose-900/80 text-rose-300 flex items-center justify-center text-xs">✕</button>
            </div>
          </div>
        `;
      })
      .join("");
  }

  function renderCache() {
    els.cacheCount.textContent = String(state.cachedItems.length);
    if (!state.cachedItems.length) {
      els.cacheList.innerHTML = `
        <div class="text-center py-10 text-slate-500 text-sm bg-slate-900/40 border border-slate-800/60 rounded-2xl">
          Belum ada lagu di Library HD AI. Putar lagu dari pencarian agar otomatis tersimpan di cache laptop.
        </div>
      `;
      return;
    }

    els.cacheList.innerHTML = state.cachedItems
      .map((item) => {
        const dur = formatDuration(item.duration_seconds);
        return `
          <div class="bg-slate-900 border border-slate-800/90 rounded-2xl p-3 flex items-center gap-3">
            <img src="${escapeHtml(item.thumbnail_url)}" alt="" class="w-16 h-12 rounded-xl object-cover bg-slate-800 shrink-0" loading="lazy" />
            <div class="flex-1 min-w-0">
              <div class="flex items-center gap-1.5">
                <span class="inline-flex items-center px-2 py-0.5 rounded-full text-[10px] font-bold bg-emerald-500/15 text-emerald-300 border border-emerald-500/30">HD AI</span>
                ${dur ? `<span class="text-[10px] text-slate-500 tabular-nums">${dur}</span>` : ""}
              </div>
              <h4 class="text-sm font-semibold text-white truncate mt-0.5">${escapeHtml(item.title)}</h4>
              <p class="text-xs text-slate-400 truncate">${escapeHtml(item.artist)}</p>
            </div>
            <div class="flex items-center gap-2 shrink-0">
              <button
                type="button"
                data-add-cached="${escapeHtml(item.video_id)}"
                class="px-3 py-2 rounded-xl bg-emerald-600 hover:bg-emerald-500 active:scale-95 text-xs font-semibold text-white transition"
              >
                + Antre
              </button>
              <button
                type="button"
                data-delete-cached="${escapeHtml(item.video_id)}"
                title="Hapus dari Cache"
                class="w-9 h-9 rounded-xl bg-rose-950/70 hover:bg-rose-900 border border-rose-800/60 text-rose-300 flex items-center justify-center active:scale-95 transition"
              >
                <svg class="w-4 h-4" fill="none" stroke="currentColor" stroke-width="2" viewBox="0 0 24 24">
                  <path stroke-linecap="round" stroke-linejoin="round" d="m14.74 9-.346 9m-4.788 0L9.26 9m9.968-3.21c.342.052.682.107 1.022.166m-1.022-.165L18.16 19.673a2.25 2.25 0 0 1-2.244 2.077H8.084a2.25 2.25 0 0 1-2.244-2.077L4.772 5.79m14.456 0a48.108 48.108 0 0 0-3.478-.397m-12 .562c.34-.059.68-.114 1.022-.165m0 0a48.11 48.11 0 0 1 3.478-.397m7.5 0v-.916c0-1.18-.91-2.164-2.09-2.201a51.964 51.964 0 0 0-3.32 0c-1.18.037-2.09 1.022-2.09 2.201v.916m7.5 0a48.667 48.667 0 0 0-7.5 0" />
                </svg>
              </button>
            </div>
          </div>
        `;
      })
      .join("");
  }

  // API Calls
  async function fetchHealth() {
    try {
      const data = await apiFetch("/api/health");
      const gpuInfo = data.cuda_available && data.gpu_name ? ` • ${data.gpu_name}` : " • CPU Mode";
      els.serverInfo.textContent = `Server v${data.version}${gpuInfo}`;
    } catch (_) {
      els.serverInfo.textContent = "Server tidak terjangkau";
    }
  }

  async function fetchQueue() {
    try {
      const data = await apiFetch("/api/queue");
      state.currentSong = data.current_song;
      state.queue = data.queue || [];
      if (data.playback) applyPlaybackSnapshot(data.playback);
      renderNowPlaying();
      renderQueue();
    } catch (err) {
      showToast(`Gagal memuat antrean: ${err.message}`, "error");
    }
  }

  async function fetchCache() {
    try {
      const data = await apiFetch("/api/cache");
      state.cachedItems = data.items || [];
      renderCache();
    } catch (err) {
      showToast(`Gagal memuat library: ${err.message}`, "error");
    }
  }

  async function addSongToQueue(song) {
    try {
      await apiFetch("/api/queue", {
        method: "POST",
        body: JSON.stringify({
          video_id: song.video_id,
          title: song.title,
          artist: song.artist || "Unknown Artist",
          thumbnail_url: song.thumbnail_url || "",
          duration_seconds: song.duration_seconds || 0,
          requested_by: state.requesterName,
          play_next: false,
        }),
      });
      showToast(`Ditambahkan: ${song.title}`, "success");
    } catch (err) {
      showToast(`Gagal menambah lagu: ${err.message}`, "error");
    }
  }

  async function sendPlayerControl(action, value = null) {
    try {
      const updated = await apiFetch("/api/player/control", {
        method: "POST",
        body: JSON.stringify({ action, value }),
      });
      applyPlaybackSnapshot(updated);
      renderNowPlaying();
    } catch (err) {
      showToast(`Kontrol gagal: ${err.message}`, "error");
    }
  }

  // WebSocket
  function setWsIndicator(connected) {
    els.wsDot.className = `w-2 h-2 rounded-full ${connected ? "bg-emerald-400 animate-pulse" : "bg-rose-500"}`;
    els.wsText.textContent = connected ? "Terhubung" : "Terputus";
  }

  function connectWebSocket() {
    if (state.ws && state.ws.readyState === WebSocket.OPEN) return;
    const protocol = location.protocol === "https:" ? "wss:" : "ws:";
    const wsUrl = `${protocol}//${location.host}/ws?client_type=remote`;
    const ws = new WebSocket(wsUrl);
    state.ws = ws;

    ws.onopen = () => {
      setWsIndicator(true);
      if (state.wsReconnectTimer) {
        clearTimeout(state.wsReconnectTimer);
        state.wsReconnectTimer = null;
      }
      fetchHealth();
    };

    ws.onclose = () => {
      setWsIndicator(false);
      state.wsReconnectTimer = setTimeout(connectWebSocket, 3000);
    };

    ws.onerror = () => {
      ws.close();
    };

    ws.onmessage = (event) => {
      try {
        const msg = JSON.parse(event.data);
        handleWsEvent(msg.event, msg.data || {});
      } catch (_) {}
    };
  }

  function handleWsEvent(eventName, data) {
    switch (eventName) {
      case "state_sync":
        state.currentSong = data.current_song || null;
        state.queue = data.queue || [];
        if (data.playback) applyPlaybackSnapshot(data.playback);
        renderNowPlaying();
        renderQueue();
        break;

      case "queue_updated":
        state.currentSong = data.current_song || null;
        state.queue = data.queue || [];
        renderNowPlaying();
        renderQueue();
        break;

      case "player_state_updated":
        applyPlaybackSnapshot(data);
        renderNowPlaying();
        break;

      case "ai_job_progress":
        if (data.video_id) {
          state.aiJobs[data.video_id] = data;
          renderSearchResults();
          renderQueue();
        }
        break;

      case "ai_job_completed":
        if (data.video_id) {
          state.aiJobs[data.video_id] = { status: "ready", progress: 100 };
          showToast(`HD AI Siap: ${data.title || data.video_id}`, "success");
          fetchQueue();
          if (state.activeTab === "cache") fetchCache();
          renderSearchResults();
        }
        break;

      case "ai_job_failed":
        if (data.video_id) {
          state.aiJobs[data.video_id] = { status: "failed", progress: 0 };
          showToast(`AI gagal memproses lagu: ${data.error || "Unknown error"}`, "error");
          renderSearchResults();
          renderQueue();
        }
        break;

      case "cache_updated":
        fetchCache();
        break;
    }
  }

  // Event Listeners
  function bindEvents() {
    els.requesterLabel.textContent = state.requesterName;
    els.btnSetName.addEventListener("click", () => {
      const next = prompt("Masukkan nama Anda (tampil di antrean TV):", state.requesterName);
      if (next && next.trim()) {
        state.requesterName = next.trim().slice(0, 24);
        localStorage.setItem("karaoke_requester_name", state.requesterName);
        els.requesterLabel.textContent = state.requesterName;
      }
    });

    document.querySelectorAll(".nav-tab").forEach((btn) => {
      btn.addEventListener("click", () => switchTab(btn.dataset.tab));
    });

    els.btnPlayToggle.addEventListener("click", () => {
      const action = state.playback.is_playing ? "pause" : "play";
      state.playback.is_playing = !state.playback.is_playing;
      state.lastReportedPositionMs = getEstimatedPositionMs();
      state.lastReportTimestamp = Date.now();
      renderNowPlaying();
      sendPlayerControl(action);
    });
    els.btnSkip.addEventListener("click", () => sendPlayerControl("next"));
    els.btnRestart.addEventListener("click", () => {
      state.lastSeekAt = Date.now();
      state.lastSeekTargetMs = 0;
      state.lastReportedPositionMs = 0;
      state.lastReportTimestamp = Date.now();
      renderTimelineOnly();
      sendPlayerControl("restart");
    });

    const controlTimers = {};
    function debouncedControl(action, value, delayMs = 150) {
      state.lastControlAt[action] = Date.now();
      clearTimeout(controlTimers[action]);
      controlTimers[action] = setTimeout(() => {
        sendPlayerControl(action, value);
      }, delayMs);
    }

    function nudgeSeek(deltaMs) {
      const dur = getDurationMs();
      const current = getEstimatedPositionMs();
      const rawNext = Math.max(0, current + deltaMs);
      const target = dur > 0 ? Math.min(dur, rawNext) : rawNext;
      state.lastSeekAt = Date.now();
      state.lastSeekTargetMs = target;
      state.lastReportedPositionMs = target;
      state.lastReportTimestamp = Date.now();
      state.playback.position_ms = target;
      renderTimelineOnly();
      debouncedControl("seek", target, 150);
    }

    els.btnSeekBack.addEventListener("click", () => nudgeSeek(-10000));
    els.btnSeekFwd.addEventListener("click", () => nudgeSeek(10000));

    els.seekSlider.addEventListener("input", (e) => {
      state.isSeeking = true;
      els.npPosTime.textContent = formatMs(Number(e.target.value));
    });
    els.seekSlider.addEventListener("change", (e) => {
      const target = Number(e.target.value);
      state.isSeeking = false;
      state.lastSeekAt = Date.now();
      state.lastSeekTargetMs = target;
      state.lastReportedPositionMs = target;
      state.lastReportTimestamp = Date.now();
      state.playback.position_ms = target;
      renderTimelineOnly();
      sendPlayerControl("seek", target);
    });

    els.btnPitchDown.addEventListener("click", () => {
      const next = Math.max(-6, (Number(state.playback.pitch_semitones) || 0) - 1);
      state.playback.pitch_semitones = next;
      renderNowPlaying();
      debouncedControl("pitch", next, 150);
    });
    els.btnPitchUp.addEventListener("click", () => {
      const next = Math.min(6, (Number(state.playback.pitch_semitones) || 0) + 1);
      state.playback.pitch_semitones = next;
      renderNowPlaying();
      debouncedControl("pitch", next, 150);
    });

    document.querySelectorAll(".lyric-mode-btn").forEach((btn) => {
      btn.addEventListener("click", () => {
        const mode = btn.dataset.lyricMode;
        if (!mode) return;
        localStorage.setItem("karaoke_lyric_mode", mode);
        state.playback.lyric_mode = mode;
        renderNowPlaying();
        sendPlayerControl("lyric_mode", mode);
      });
    });

    const adjustOffset = (deltaMs) => {
      const next = Math.max(-60000, Math.min(60000, (Number(state.playback.lyric_offset_ms) || 0) + deltaMs));
      state.playback.lyric_offset_ms = next;
      renderNowPlaying();
      debouncedControl("lyric_offset", next, 150);
    };
    els.btnOffsetM5.addEventListener("click", () => adjustOffset(-5000));
    els.btnOffsetDown.addEventListener("click", () => adjustOffset(-500));
    els.btnOffsetReset.addEventListener("click", () => {
      state.playback.lyric_offset_ms = 0;
      renderNowPlaying();
      debouncedControl("lyric_offset", 0, 100);
    });
    els.btnOffsetUp.addEventListener("click", () => adjustOffset(500));
    els.btnOffsetP5.addEventListener("click", () => adjustOffset(5000));

    els.vocalSlider.addEventListener("input", (e) => {
      const pct = Number(e.target.value);
      const vol = pct / 100;
      state.playback.vocal_guide_volume = vol;
      els.vocalVolLabel.textContent = `${pct}%`;
      debouncedControl("vocal_volume", vol, 150);
    });

    els.searchForm.addEventListener("submit", async (e) => {
      e.preventDefault();
      const q = els.searchInput.value.trim();
      if (!q) return;

      els.searchStatus.textContent = "Mencari di YouTube...";
      els.searchStatus.classList.remove("hidden");
      els.searchResults.innerHTML = "";

      try {
        const data = await apiFetch(`/api/search?q=${encodeURIComponent(q)}&limit=15`);
        state.searchResults = data.results || [];
        els.searchStatus.classList.add("hidden");
        if (!state.searchResults.length) {
          els.searchResults.innerHTML = `<div class="text-center py-8 text-slate-500 text-sm">Tidak ada hasil ditemukan.</div>`;
        } else {
          renderSearchResults();
        }
      } catch (err) {
        els.searchStatus.textContent = `Pencarian gagal: ${err.message}`;
      }
    });

    els.searchResults.addEventListener("click", (e) => {
      const btn = e.target.closest("[data-add-video]");
      if (!btn) return;
      const vid = btn.getAttribute("data-add-video");
      const song = state.searchResults.find((r) => r.video_id === vid);
      if (song) addSongToQueue(song);
    });

    let pendingDeleteVideoId = null;
    let pendingDeleteTitle = "";

    function openDeleteModal(videoId, title) {
      pendingDeleteVideoId = videoId;
      pendingDeleteTitle = title;
      els.confirmModalText.textContent = `File instrumental, vokal, dan lirik untuk "${title}" akan dihapus permanen dari laptop.`;
      els.confirmModal.classList.remove("hidden");
    }

    function closeDeleteModal() {
      pendingDeleteVideoId = null;
      pendingDeleteTitle = "";
      els.confirmModal.classList.add("hidden");
    }

    els.btnConfirmCancel.addEventListener("click", closeDeleteModal);
    els.confirmModal.addEventListener("click", (e) => {
      if (e.target === els.confirmModal) closeDeleteModal();
    });
    els.btnConfirmOk.addEventListener("click", async () => {
      const vid = pendingDeleteVideoId;
      const label = pendingDeleteTitle;
      closeDeleteModal();
      if (!vid) return;
      try {
        await apiFetch(`/api/cache/${encodeURIComponent(vid)}`, { method: "DELETE" });
        showToast(`Dihapus dari cache: ${label}`, "success");
        fetchCache();
        fetchQueue();
      } catch (err) {
        showToast(`Gagal menghapus cache: ${err.message}`, "error");
      }
    });

    els.cacheList.addEventListener("click", (e) => {
      const addBtn = e.target.closest("[data-add-cached]");
      if (addBtn) {
        const vid = addBtn.getAttribute("data-add-cached");
        const song = state.cachedItems.find((c) => c.video_id === vid);
        if (song) addSongToQueue(song);
        return;
      }

      const delBtn = e.target.closest("[data-delete-cached]");
      if (delBtn) {
        const vid = delBtn.getAttribute("data-delete-cached");
        const song = state.cachedItems.find((c) => c.video_id === vid);
        openDeleteModal(vid, song ? song.title : vid);
      }
    });

    els.queueList.addEventListener("click", async (e) => {
      const removeBtn = e.target.closest("[data-remove-item]");
      if (removeBtn) {
        const itemId = removeBtn.getAttribute("data-remove-item");
        try {
          await apiFetch(`/api/queue/${encodeURIComponent(itemId)}`, { method: "DELETE" });
          showToast("Lagu dihapus dari antrean");
        } catch (err) {
          showToast(err.message, "error");
        }
        return;
      }

      const upBtn = e.target.closest("[data-move-up]");
      if (upBtn) {
        const itemId = upBtn.getAttribute("data-move-up");
        const idx = state.queue.findIndex((q) => q.item_id === itemId);
        if (idx > 0) {
          const ids = state.queue.map((q) => q.item_id);
          [ids[idx - 1], ids[idx]] = [ids[idx], ids[idx - 1]];
          try {
            await apiFetch("/api/queue/reorder", {
              method: "POST",
              body: JSON.stringify({ item_ids: ids }),
            });
          } catch (err) {
            showToast(err.message, "error");
          }
        }
      }
    });

    els.btnRefreshQueue.addEventListener("click", fetchQueue);
    els.btnRefreshCache.addEventListener("click", fetchCache);
  }

  // Init
  bindEvents();
  fetchHealth();
  fetchQueue();
  connectWebSocket();
  setInterval(() => {
    if (state.playback.is_playing && !state.isSeeking && state.currentSong) {
      renderTimelineOnly();
    }
  }, 250);
})();
