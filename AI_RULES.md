# AI_RULES.md — Aturan Pengembangan Proyek KaraokeTV Hybrid

Dokumen ini adalah aturan wajib bagi setiap AI coding assistant yang bekerja pada repositori ini.

## 1. Alur Kerja Wajib (Memory & Progress)
1. **Baca dulu sebelum menulis kode:** Sebelum mengerjakan tugas apa pun, WAJIB membaca:
   - `docs/PROGRESS.md` (untuk mengetahui fase aktif, apa yang sudah selesai, dan catatan teknis/bug terakhir).
   - `docs/API_CONTRACT.md` (untuk memastikan endpoint, payload JSON, dan event WebSocket sesuai kontrak).
   - `docs/ARCHITECTURE.md` (jika menyentuh alur antar-komponen).
2. **Perbarui `docs/PROGRESS.md`:** Setiap kali selesai mengimplementasikan 1 fitur atau sub-fase, WAJIB memperbarui checklist `[ ]` -> `[x]` dan menambahkan catatan keputusan teknis atau perubahan penting di `docs/PROGRESS.md`.
3. **Sinkronisasi Kontrak API:** DILARANG mengubah path endpoint, struktur JSON request/response, atau nama/payload event WebSocket secara sepihak. Jika perubahan kontrak diperlukan:
   - Perbarui `docs/API_CONTRACT.md` terlebih dahulu.
   - Pastikan `backend-worker`, `tv-app`, dan `web-remote` tetap kompatibel.

## 2. Konvensi Kode & Bahasa
- **Kode Sumber (Identifier, Class, Function, Variable, Komentar Teknis):** Gunakan **Bahasa Inggris** yang jelas dan idiomatik (Python PEP 8 / Kotlin official coding conventions).
- **UI Copy & Dokumentasi:** Gunakan **Bahasa Indonesia** yang natural dan konsisten (kecuali istilah teknis standar seperti `HD AI`, `Up Next`, `Cache`, `Play/Pause`).
- **Kualitas Kode:**
  - Hindari duplikasi logika; ekstrak helper bersama.
  - Jaga fungsi tetap ringkas, fokus, dan mudah diuji.
  - Jangan menghapus komentar atau docstring yang sudah ada kecuali kode terkait memang diubah/dihapus.

## 3. Aturan Arsitektur & Batasan Hardware
1. **Standalone & Non-Blocking (Smart Caching):**
   - `tv-app` HARUS tetap berjalan normal jika `backend-worker` mati atau tidak terjangkau (Skenario C). Semua panggilan jaringan ke backend harus memiliki timeout singkat dan fallback yang aman.
   - Pemutaran lagu di TV TIDAK BOLEH menunggu proses AI selesai (Skenario B).
2. **Now Playing Screen TV:**
   - **DILARANG** memutar video klip YouTube di latar belakang layar karaoke. Gunakan *Dynamic Color Mesh* / thumbnail blur (`Palette API`) + dark scrim.
3. **Manajemen VRAM GPU (RTX 3050 4GB VRAM):**
   - `backend-worker` hanya boleh memproses **1 AI job pada satu waktu** (gunakan antrean sekuensial `asyncio.Queue` / worker tunggal).
   - Selalu bersihkan tensor/cache CUDA (`torch.cuda.empty_cache()`, `gc.collect()`) setelah setiap lagu selesai diproses.
   - Gunakan konfigurasi model yang ramah 4GB VRAM (misalnya `htdemucs` dengan segment kecil atau model MDX-Net ringan, dan `faster-whisper` ukuran `small` atau `base` dengan `compute_type="int8"` / `float16`).
4. **Web Remote Tanpa Build Step:**
   - `web-remote/` harus tetap menggunakan HTML + Tailwind CSS (CDN/minimal) + Vanilla JavaScript agar dapat di-serve langsung oleh FastAPI tanpa Node.js/npm build step.
