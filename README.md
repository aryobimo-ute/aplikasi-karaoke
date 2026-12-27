# KaraokeTV Hybrid — Smart Caching Android TV Karaoke

Sistem karaoke mandiri (*standalone*) berbasis jaringan lokal (LAN/Wi-Fi) dengan arsitektur **Smart Caching / Hybrid**, pemisahan vokal AI menggunakan GPU lokal, dan kontrol ganda melalui **Android TV (D-Pad)** serta **Web Remote (HP via QR Code)**.

---

## Fitur Utama

- **Smart Caching / Hybrid (Tanpa Tunggu):**
  - **Skenario A (Cached `HD AI`):** Lagu sudah tersedia di laptop → TV langsung memutar `instrumental.mp3` bersih hasil pemisahan AI + lirik tersinkron.
  - **Skenario B (Instant Fallback + Background AI):** Lagu belum di-cache → TV tetap responsif, sementara laptop mengunduh audio via `yt-dlp`, memisahkan vokal dengan **Demucs (`htdemucs`)** di GPU CUDA, mengambil/menyelaraskan lirik, dan mengirim event WebSocket `"HD AI Siap"`.
  - **Skenario C (Laptop Offline):** Aplikasi TV tetap berjalan aman tanpa crash dengan indikator status `"Offline"`.
- **Dual-Player Vocal Guide (`0%`–`100%`):**
  - `ExoPlayer` ganda yang tersinkron (`instrumental.mp3` + `vocals.mp3`) memungkinkan pengguna mengatur volume vokal pemandu secara *real-time* dari TV maupun HP.
- **Layar Karaoke Fokus Keterbacaan:**
  - Latar belakang *Dynamic Color Mesh* (`Palette API`) + blur thumbnail + dark scrim ~60% (tanpa video klip YouTube agar ringan dan bebas lag).
  - *Subtle audio visualizer* di bagian bawah layar.
  - Lirik besar (`42.sp` aktif / `28.sp` non-aktif) dengan efek **karaoke sweep/highlight** tersinkron tiap `100ms`.
  - Overlay kontrol *auto-hide* 5 detik (Play/Pause, Skip, Restart, Pitch `-6`..`+6`, Vocal Guide, Home).
- **Web Remote Tanpa Install Aplikasi:**
  - Cukup scan **QR Code mini** di pojok kanan atas layar TV untuk membuka antarmuka *mobile-first* di browser HP (Cari Lagu, Antrean *Up Next* dengan progress AI *real-time*, Library `HD AI`, serta Remote Kontrol).

---

## Struktur Monorepo

```text
aplikasi-karaoke/
├── backend-worker/     # Server lokal Python (FastAPI + WebSocket + yt-dlp + Demucs CUDA + LRCLIB/Whisper)
├── web-remote/         # Web Remote ringan (HTML + Tailwind CDN + Vanilla JS, di-serve oleh FastAPI)
├── tv-app/             # Aplikasi Android TV (Kotlin + Jetpack Compose for TV + Media3/ExoPlayer)
├── docs/               # Dokumentasi teknis proyek
│   ├── ARCHITECTURE.md
│   ├── API_CONTRACT.md
│   └── PROGRESS.md
├── start-backend.bat   # Script cepat menjalankan backend-worker di Windows
├── AI_RULES.md         # Aturan wajib pengembangan untuk AI coding assistant
├── AGENTS.md           # Ringkasan aturan AI
├── .cursorrules        # Ringkasan aturan AI
└── README.md           # Dokumen ini
```

---

## Prasyarat Sistem

- **Laptop / PC Server (Windows 11):**
  - Python 3.10+
  - GPU NVIDIA dengan dukungan CUDA (diuji pada **RTX 3050 Laptop 4GB VRAM**)
  - `ffmpeg` tersedia di PATH Windows (`winget install Gyan.FFmpeg`)
- **Build Aplikasi TV (`tv-app/`):**
  - **Android Studio Hedgehog (2023.1.1)** atau lebih baru (konfigurasi Gradle `8.2`, AGP `8.2.2`, `compileSdk 34`, Kotlin `2.0.21`)

---

## Cara Menjalankan Semua Komponen dari Nol

### 1. Menjalankan `backend-worker` (Laptop)
1. Masuk ke folder `backend-worker/`, buat virtual environment, dan install PyTorch CUDA + dependencies:
   ```powershell
   cd backend-worker
   python -m venv .venv
   .\.venv\Scripts\Activate.ps1
   pip install torch torchaudio --index-url https://download.pytorch.org/whl/cu124
   pip install -r requirements.txt
   Copy-Item .env.example .env
   ```
2. Untuk pemakaian harian berikutnya, cukup klik ganda **`start-backend.bat`** di root proyek (atau jalankan `uvicorn app.main:app --host 0.0.0.0 --port 8000`).
3. Verifikasi server berjalan di `http://localhost:8000/api/health` (`"cuda_available": true`).

### 2. Membuka `web-remote` (HP)
1. Pastikan HP dan Laptop berada di jaringan Wi-Fi yang sama.
2. Scan **QR Code** di pojok kanan atas layar TV, atau buka langsung `http://<IP-LAPTOP>:8000/` di browser HP.

### 3. Build APK & Menjalankan `tv-app` (Android TV / Emulator)
1. Buka folder `tv-app/` di **Android Studio Hedgehog** dan tunggu Gradle Sync selesai.
2. Untuk menjalankan langsung ke Emulator/TV yang terhubung: klik **Run (▶)**.
3. **Untuk Build APK Siap Install:**
   - Di Android Studio: menu **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
   - File APK akan dihasilkan di:
     `tv-app/app/build/outputs/apk/debug/app-debug.apk`

---

## Cara Install APK ke Android TV (TCL Google TV / Perangkat Fisik)

### Metode A: Via Flashdisk
1. Salin `app-debug.apk` ke Flashdisk.
2. Colokkan Flashdisk ke port USB Android TV.
3. Buka aplikasi File Manager di TV (misalnya *File Commander* atau *X-plore*), pilih `app-debug.apk`, dan izinkan *"Install unknown apps"* jika diminta.

### Metode B: Via ADB Wi-Fi (Dari PowerShell Laptop)
1. Aktifkan **Developer Options** & **USB/Network Debugging** di Android TV, lalu catat IP TV.
2. Jalankan di PowerShell:
   ```powershell
   adb connect <IP_ANDROID_TV>:5555
   adb install -r d:\aplikasi-karaoke\tv-app\app\build\outputs\apk\debug\app-debug.apk
   adb shell am start -n com.karaoketv.app/.MainActivity
   ```

---

## Troubleshooting Umum

- **Konfigurasi IP Server di Aplikasi TV:**
  - **Android Emulator** (di laptop yang sama): gunakan IP **`10.0.2.2`** dan Port **`8000`**.
  - **Android TV Fisik** (TCL Google TV di Wi-Fi yang sama): cek IPv4 laptop lewat `ipconfig`, lalu masukkan IP LAN tersebut (misal **`192.168.1.15`**) dan Port **`8000`**.
- **HP / TV Tidak Bisa Terhubung ke Laptop:**
  - Pastikan Windows Firewall mengizinkan `python.exe` / `uvicorn` pada jaringan *Private*.
  - Pastikan laptop dan TV/HP tidak terisolasi oleh fitur *AP Isolation* pada router Wi-Fi.
- **Lagu Gagal Dipisahkan (`Demucs` error):**
  - Pastikan `ffmpeg` sudah terpasang dan bisa dipanggil dari terminal (`ffmpeg -version`).
