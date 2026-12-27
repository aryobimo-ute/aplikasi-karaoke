# Arsitektur Sistem — KaraokeTV Hybrid

Sistem bekerja secara **standalone** di jaringan lokal (LAN / Wi-Fi yang sama) tanpa ketergantungan server cloud pribadi.

## 1. Komponen Utama & Sinkronisasi Dua Arah

```mermaid
flowchart LR
    subgraph LAN["Jaringan Lokal (Wi-Fi / LAN)"]
        TV["Android TV App\n(tv-app/)\nKotlin + Compose TV + Dual ExoPlayer"]
        PC["Local GPU Worker\n(backend-worker/)\nWindows 11 + RTX 3050 4GB\nFastAPI + WebSocket + yt-dlp + Demucs"]
        HP["Web Remote\n(web-remote/)\nBrowser HP via QR Code\nHTML + Tailwind + Vanilla JS"]
    end

    YT["YouTube\n(Search & Audio Download)"]
    LRC["LRCLIB Public API\n(.lrc Timestamped Lyrics)"]

    HP -- "REST API & WS\n(/ws?client_type=remote)" --> PC
    TV -- "REST API & WS\n(/ws?client_type=tv)\nStream Instrumental & Vocals" --> PC
    PC -- "yt-dlp Search & Audio" --> YT
    PC -- "Fetch Synced Lyrics" --> LRC
```

## 2. Alur Smart Caching / Hybrid

```mermaid
flowchart TD
    Start(["User Memilih Lagu (video_id)"]) --> CheckPC{"Backend Laptop\nAktif?"}

    CheckPC -- "Tidak (Skenario C)" --> OfflineMode["TV Tetap Berjalan Aman\nIndikator Status: 'Offline'\nTidak Crash"]

    CheckPC -- "Ya" --> CheckCache{"Lagu Ada di\nCache Laptop?"}

    CheckCache -- "Ya (Skenario A)" --> HDAI["TV Memutar Dual-Player HD AI\ninstrumental.mp3 + vocals.mp3\nBadge: 'HD AI' + Lirik Sweep"]

    CheckCache -- "Tidak (Skenario B)" --> BGJob["Laptop Menjalankan AI Worker (1 Job/Waktu)\n1. yt-dlp download audio-only\n2. Demucs htdemucs --two-stems=vocals (CUDA)\n3. LRCLIB / faster-whisper lirik\n4. Simpan ke cache/<video_id>/"]
    BGJob --> WSNotify["Broadcast WebSocket:\n'ai_job_progress' -> 'ai_job_completed'"]
    WSNotify --> TVAutoSwitch["TV Otomatis Beralih ke Mode HD AI\n+ Memuat Lirik Tersinkron"]
```

## 3. Arsitektur Komponen Detail

### A. `backend-worker/` (Python + FastAPI)
- **WebSocket Hub (`/ws`):** Memelihara koneksi `tv` dan `remote`, mengirim `state_sync` saat connect, serta mem-broadcast `queue_updated`, `player_state_updated`, `player_command`, `ai_job_progress`, `ai_job_completed`, dan `ai_job_failed`.
- **Sequential AI Worker (`asyncio.Queue`):** Memproses maksimal **1 lagu sekaligus**. `demucs` dijalankan sebagai *subprocess* (`--segment 7 --mp3`) sehingga 100% VRAM RTX 3050 (4GB) dilepas ke OS setiap selesai 1 lagu.
- **Cache Manager:** Menyimpan aset di `backend-worker/cache/<video_id>/` (`meta.json`, `instrumental.mp3`, `vocals.mp3`, `lyrics.json`).
- **Lyrics Service:** Mengutamakan `.lrc` dari API publik **LRCLIB**; jika tidak ditemukan, otomatis menjalankan transkripsi `faster-whisper` (`small`, `int8`, `word_timestamps=True`) pada stem `vocals.mp3`.

### B. `web-remote/` (HTML + Tailwind CDN + Vanilla JS)
- Di-serve langsung oleh FastAPI pada `http://<IP_LAPTOP>:8000/`.
- Diakses melalui **QR Code mini** di layar TV (`ZXing`) tanpa proses instalasi atau build step.

### C. `tv-app/` (Kotlin + Jetpack Compose for TV + Media3)
- **Dual-ExoPlayer Audio Engine (`KaraokeAudioPlayer`):**
  - `exoPlayer` utama memutar `instrumental.mp3` (volume `1.0`) dengan `CenterCancelAudioProcessor` (aktif hanya pada mode *Instant Fallback*, bypass pada mode `HD AI`) serta dukungan Pitch/Key Transpose (`-6`..`+6` semitone).
  - `vocalsPlayer` sekunder memutar `vocals.mp3` secara tersinkron (`play`, `pause`, `restart`, `seekTo`, `setPitch`) dengan volume dikontrol oleh slider **Vocal Guide** (`0.0`–`1.0`).
- **Idempotent Control Sync:** Perintah `toggle` dari tombol TV dikonversi menjadi `play`/`pause` eksplisit sebelum dikirim ke `POST /api/player/control` agar echo WebSocket tidak membalik state dua kali.
- **Now Playing UI:** Background thumbnail blur + *Dynamic Color Mesh* (`Palette API`) + scrim ~60%, *subtle visualizer*, lirik sweep tersinkron `100ms`, dan overlay kontrol *auto-hide* 5 detik.
