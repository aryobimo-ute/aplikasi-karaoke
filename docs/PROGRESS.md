# Progress Pengembangan — KaraokeTV Hybrid

> **Aturan Wajib:** Baca dokumen ini sebelum mulai bekerja, dan perbarui checklist + catatan teknis setiap selesai 1 fitur.

## Fase 1: Backend Worker (`backend-worker/`)
- [x] Struktur folder monorepo (`tv-app/`, `backend-worker/`, `web-remote/`, `docs/`)
- [x] Dokumentasi awal (`README.md`, `AI_RULES.md`, `ARCHITECTURE.md`, `API_CONTRACT.md`, `PROGRESS.md`)
- [x] Kerangka FastAPI + Pydantic schemas + CORS + WebSocket Hub (`/ws`)
- [x] YouTube Search via `yt-dlp` + pembersih judul (`text_cleaner.py`)
- [x] Manajemen folder cache (`cache/<video_id>/`) & Queue Manager in-memory
- [x] Placeholder AI Worker sekuensial (`asyncio.Queue`) untuk simulasi alur Smart Caching
- [x] Integrasi download audio `yt-dlp` + pemisahan vokal AI nyata (`htdemucs` CUDA RTX 3050 4GB)
- [x] Integrasi LRCLIB API + fallback `faster-whisper` dari stem vokal

## Fase 2: Web Remote (`web-remote/`)
- [x] Halaman placeholder `web-remote/index.html` agar static serving FastAPI siap diuji
- [x] UI lengkap Web Remote (HTML + Tailwind CDN + Vanilla JS) dengan tab Cari Lagu, Antrean (*Up Next*), dan Remote Kontrol
- [x] Sinkronisasi WebSocket real-time dengan `backend-worker`

## Fase 3: Android TV App Core (`tv-app/`)
- [x] Setup project Kotlin + Jetpack Compose for TV + AppContainer DI + Retrofit/OkHttp + Media3 ExoPlayer
- [x] Custom ExoPlayer `AudioProcessor` untuk *Center Channel Cancellation* (Phase Inversion) & Pitch/Key Transpose
- [x] Dual-ExoPlayer tersinkron (`instrumental.mp3` + `vocals.mp3`) untuk kontrol *Vocal Guide*
- [x] Integrasi WebSocket client & Smart Caching logic (HD AI playback + auto-switch saat `ai_job_completed`)

## Fase 4: UI Karaoke & Lirik Android TV (`tv-app/`)
- [x] Home Screen: Header (Search, status dot server, QR Code mini), Carousel (*Up Next*, *Library Cached*, *Hasil Pencarian*)
- [x] Now Playing Screen: Dynamic Color Mesh (`Palette API`) + blur & scrim ~60%, subtle visualizer, badge status (`HD AI` / `Instant Fallback`)
- [x] Lyrics Renderer: 3–4 baris besar (42sp aktif / 28sp non-aktif) dengan efek karaoke sweep/highlight & auto-hide control overlay 5 detik

## Fase 5: Polishing, Testing, & Finalisasi
- [x] Polishing navigasi D-Pad (FocusRequester overlay, `contentPadding` carousel anti-clipping, reuse `ImageLoader`)
- [x] Ketahanan mode offline & sinkronisasi dua arah (`play`/`pause` idempotent + `tv_playback_report`)
- [x] Script helper `start-backend.bat` & kesiapan build APK Android Studio Hedgehog (Gradle 8.2, AGP 8.2.2)
- [x] Finalisasi lengkap seluruh dokumentasi (`README.md`, `ARCHITECTURE.md`, `API_CONTRACT.md`, `PROGRESS.md`, `AI_RULES.md`)

---

## Catatan Teknis & Keputusan Terakhir
- **2026-12-27 (Audit Race Condition, Lag/Jank, & Sinkronisasi):**
  1. `web-remote/app.js`: Menambahkan smoothing timeline 250ms (`lastReportedPositionMs` + `lastReportTimestamp`, anti-snap mundur < 1500ms), proteksi anti-loncat saat seek (`isSeeking` & `lastSeekAt` 1.5s), debounce 150ms pada kontrol cepat (`Vocal Guide`, `Pitch`, `Lyric Offset`, `-10s`/`+10s`), serta cache-busting `?v=20261227-6`.
  2. `backend-worker`: Memisahkan guard stale `tv_playback_report` (`last_play_control_at`, `last_seek_control_at`, `last_settings_control_at`) di `queue_manager.py` & `main.py` serta memindahkan penulisan file `save_preferences` & `update_song_settings` ke `asyncio.to_thread` agar event loop WebSocket tidak terblokir.
  3. `tv-app`: Memisahkan `positionMsFlow` dari `TvUiState` sehingga tick 100ms hanya me-recompose `SyncedLyricsContent` dan `TvSeekBar` (background `blur(44.dp)` bebas lag/jank), serta menambahkan `screenFocusRequester` agar fokus D-Pad selalu kembali aman saat overlay ditutup.
- **2026-12-27 (UX YouTube TV, Fix Pause Web Remote, & D-Pad Seek Bar):**
  1. Menstabilkan UX overlay `NowPlayingScreen`: tombol `OK`/`DPAD_CENTER` membuka overlay (fokus ke `Play/Pause`) atau mengeksekusi tombol saat terbuka; `BackHandler` menutup overlay dulu sebelum keluar ke Home; di mode `Full Scroll`, D-Pad Atas/Bawah khusus men-scroll lirik tanpa membuka overlay; ditambahkan dimmed backdrop 45% dan reset timer auto-hide 5 detik pada setiap navigasi D-Pad di dalam overlay.
  2. Memperbaiki bug tombol `Pause` dari `web-remote`: `web-remote/app.js` kini mengirim aksi eksplisit `"play"`/`"pause"`, `KaraokeAudioPlayer` melacak `isDesiredPlaying` agar tidak flicker saat buffering, `MainViewModel` menunda laporan loop 1.2 detik setelah kontrol playback, `backend-worker` mengabaikan `is_playing` dari `tv_playback_report` dalam 1.2 detik setelah kontrol, serta menjaga auto-next di `STATE_ENDED` agar aman saat online maupun offline.
  3. Mengubah Timeline/Seek Bar (`TvSeekBar`) di `ControlOverlayBar` menjadi komponen yang dapat difokuskan D-Pad (border fokus + thumb membesar) dengan D-Pad Kiri/Kanan `-5s`/`+5s` serta dukungan tap/drag sentuh/mouse yang langsung menyinkronkan kedua ExoPlayer.
- **2026-12-27 (Fix Audio Speed/Jump & Persistensi Setting Global + Per-Lagu):**
  1. Memperbaiki bug lagu kadang berputar cepat/loncat di `KaraokeAudioPlayer.kt` & `MainViewModel.kt`: mengunci `PlaybackParameters(speed = 1.0f, pitchFactor)`, menghentikan/reset kedua ExoPlayer sebelum memuat lagu baru lalu menunggu `STATE_READY` keduanya sebelum `play()` bersamaan, menambah sinkronisasi drift `vocalsPlayer` dengan toleransi `> 300ms` dan debounce `2000ms`, serta memfilter echo perintah WebSocket lokal (`lastLocalCommand` 1500ms) agar `seek`/`restart` tidak berjalan 2x.
  2. Persistensi Setting Global (`lyric_mode` & `vocal_guide_volume`) di `SharedPreferences` (`ServerConfigManager.kt`) dan `cache/preferences.json` (`cache_manager.py` / `queue_manager.py`).
  3. Persistensi Setting Per-Lagu (`lyric_offset_ms` & `pitch_semitones`) di `cache/<video_id>/meta.json` sehingga otomatis dimuat ulang saat lagu yang sama diputar lagi dan kembali ke `0` untuk lagu baru.
- **2026-12-27 (3 Mode Lirik, Offset ±60s, & Badge Sumber Lirik):**
  1. Menambahkan 3 mode tampilan lirik (`Sweep`, `Sync`, `Full Scroll`) yang tersinkron dua arah antara `tv-app` (disimpan di `SharedPreferences` via `ServerConfigManager`) dan `web-remote` (`localStorage` + `POST /api/player/control` `lyric_mode`). Pada `Full Scroll`, D-Pad Atas/Bawah di `NowPlayingScreen` otomatis menggulir daftar lirik panjang tanpa mengubah timing.
  2. Memperlebar rentang `lyric_offset_ms` menjadi `±60000 ms` (±60 detik) di `backend-worker`, `tv-app`, dan `web-remote` lengkap dengan tombol cepat `-5s`, `-0.5s`, tombol reset `0.0s`, `+0.5s`, dan `+5s`.
  3. Menambahkan badge sumber lirik (`LRCLIB`, `Whisper AI`, `Tidak Ada Lirik`) di pojok kiri atas `NowPlayingScreen` (`tv-app`) dan Now Playing Mini Card (`web-remote`).
- **2026-12-27 (Fix Active Delete, Bidirectional LRCLIB, & Web Cache-Busting):**
  1. Perbaikan hapus cache lagu yang sedang diputar: `DELETE /api/cache/{video_id}` memanggil `queue_manager.handle_cache_deleted()` (`stop`/advance + broadcast `cache_updated`), menunggu singkat agar stream ExoPlayer dilepas, dan menghapus folder dengan retry/safe fallback di Windows; `tv-app` memanggil `player.stop()` (`clearMediaItems`) dan kembali ke Home jika antrean kosong.
  2. Perbaikan akurasi lirik LRCLIB & Whisper: `fetch_lrclib_lyrics` kini memvalidasi kecocokan token judul/artis pada orientasi normal `(title, artist)` dan terbalik `(artist, title)` (mencegah lirik bahasa lain yang kebetulan cocok durasi/nama artis); `faster-whisper` memakai default `WHISPER_LANGUAGE=auto` dengan `condition_on_previous_text=False`, `no_speech_threshold=0.6`, `compression_ratio_threshold=2.4`, `log_prob_threshold=-1.0`, dan filter Pinyin/non-Latin.
  3. Perbaikan `web-remote`: menambahkan header `Cache-Control: no-store` di FastAPI, query cache-busting `?v=20261227-3` pada `app.js`, serta modal konfirmasi kustom untuk tombol hapus di tab `Library HD AI`.
- **2026-12-27 (Lyrics Accuracy, Lyric Offset, & Cache Delete):**
  1. Menyempurnakan `text_cleaner.py` (`(Lirik Lagu)`, `(Audio)`, tagline `~`/`|`/`//`, potongan lirik setelah `-`) dan `fetch_lrclib_lyrics` (fallback judul bersih + pencocokan durasi terdekat).
  2. Menambahkan `condition_on_previous_text=False`, `no_speech_threshold=0.6`, `WHISPER_LANGUAGE=id`, serta filter anti-halusinasi non-Latin/looping di `faster-whisper`.
  3. Menambahkan fitur **Lyric Offset** (`-0.5s` / `+0.5s`, `lyric_offset_ms`) secara sinkron di `backend-worker`, `web-remote`, dan `tv-app`.
  4. Menambahkan aksi **Hapus Cache** (`DELETE /api/cache/{video_id}` + event WS `cache_updated`) dengan dialog konfirmasi di `web-remote` dan `tv-app`.
- **2026-12-27 (Fitur Timeline / Seek Bar):** Menambahkan timeline progress bar (`mm:ss / mm:ss`) + tombol `-10s` / `+10s` di `ControlOverlayBar` (`tv-app`), slider seek + `-10s` / `+10s` di `web-remote`, serta field `duration_ms` pada `PlaybackState` dan `tv_playback_report` di `backend-worker` dan `docs/API_CONTRACT.md`. Fungsi `seekTo()` pada `KaraokeAudioPlayer` menyinkronkan kedua ExoPlayer (`instrumental.mp3` & `vocals.mp3`).
- **2026-12-27 (Fase 5 Selesai):** Seluruh fase 1–5 selesai. Ditambahkan `FocusRequester` pada tombol Play/Pause overlay Now Playing, reuse `ImageLoader` untuk ekstraksi `Palette`, `start-backend.bat` di root proyek, serta finalisasi lengkap `README.md` (termasuk cara build & install APK ke Android TV), `ARCHITECTURE.md`, dan `PROGRESS.md`.
- **2026-12-27 (Fase 4 Selesai):** UI Karaoke TV lengkap dibangun dengan Jetpack Compose for TV + Coil (`2.7.0`) + Palette API (`1.0.0`) + ZXing (`3.5.3`). Ditambahkan `CardDefaults.scale(focusedScale = 1.04f)` dan `contentPadding` pada `LazyRow` agar kartu fokus tidak terpotong layar.
- **2026-12-27 (Perbaikan 3 Bug Fase 3):**
  1. Memperbaiki kontras `CardDefaults.colors` & `CardDefaults.border` pada kartu `Library Cached (HD AI)`.
  2. Mengubah `"toggle"` lokal menjadi `"play"`/`"pause"` eksplisit agar echo WebSocket idempotent.
  3. Mengimplementasikan dual-ExoPlayer tersinkron untuk slider *Vocal Guide* (`vocals.mp3`).
- **2026-12-27 (Penyesuaian Hedgehog):** Gradle `8.2-bin`, AGP `8.2.2`, `compileSdk`/`targetSdk` `34`, `core-ktx` `1.13.1`, `activity-compose` `1.9.0`.
- **2026-12-27 (Fase 1 & 2 Selesai):** `backend-worker` dengan `demucs` (`htdemucs --two-stems=vocals --segment 7 --mp3` dalam subprocess untuk keamanan VRAM 4GB RTX 3050) + LRCLIB/`faster-whisper`, serta `web-remote` tanpa build step.
