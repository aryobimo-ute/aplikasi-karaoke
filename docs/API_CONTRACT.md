# API Contract — KaraokeTV Hybrid

Dokumen ini mendefinisikan kontrak komunikasi **REST API** dan **WebSocket** antara `backend-worker`, `tv-app`, dan `web-remote`.

- **Base URL:** `http://<LAPTOP_LAN_IP>:8000`
- **WebSocket URL:** `ws://<LAPTOP_LAN_IP>:8000/ws?client_type=tv|remote`

---

## 1. REST API Endpoints

### 1.1 Health & Server Info
- **`GET /api/health`**
  - **Response (`200 OK`):**
    ```json
    {
      "status": "ok",
      "service": "karaoke-backend-worker",
      "version": "0.1.0",
      "cuda_available": true,
      "gpu_name": "NVIDIA GeForce RTX 3050 Laptop GPU",
      "active_job": null,
      "queued_jobs": 0
    }
    ```

### 1.2 Pencarian YouTube
- **`GET /api/search?q={query}&limit={15}`**
  - **Response (`200 OK`):**
    ```json
    {
      "query": "tulus hati hati di jalan",
      "results": [
        {
          "video_id": "dQw4w9WgXcQ",
          "title": "Hati-Hati di Jalan",
          "artist": "Tulus",
          "original_title": "TULUS - Hati-Hati di Jalan (Official Lyric Video)",
          "channel": "Tulus",
          "duration_seconds": 242,
          "thumbnail_url": "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
          "is_cached": false,
          "job_status": "not_cached"
        }
      ]
    }
    ```

### 1.3 Cache Library & Status Lagu
- **`GET /api/cache`** — Mengambil daftar seluruh lagu yang sudah berstatus `ready` (`HD AI`).
  - **Response (`200 OK`):**
    ```json
    {
      "items": [
        {
          "video_id": "dQw4w9WgXcQ",
          "title": "Hati-Hati di Jalan",
          "artist": "Tulus",
          "duration_seconds": 242,
          "thumbnail_url": "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
          "has_vocals_stem": true,
          "lyrics_source": "lrclib",
          "created_at": "2026-12-27T12:00:00Z"
        }
      ]
    }
    ```
- **`DELETE /api/cache/{video_id}`** — Menghapus folder cache untuk `video_id`.
- **`GET /api/songs/{video_id}/status`** — Mengecek status pemrosesan AI untuk lagu tertentu.
  - **Nilai `status`:** `not_cached` | `queued` | `downloading` | `separating` | `transcribing` | `ready` | `failed`
  - **Response (`200 OK`):**
    ```json
    {
      "video_id": "dQw4w9WgXcQ",
      "status": "separating",
      "progress": 55,
      "message": "Memisahkan vokal dengan AI...",
      "is_cached": false,
      "instrumental_url": null,
      "vocals_url": null,
      "lyrics_url": "/api/songs/dQw4w9WgXcQ/lyrics"
    }
    ```

### 1.4 Audio Streaming & Lirik
- **`GET /api/songs/{video_id}/stream/instrumental`**
  - Mengembalikan file audio instrumental (`.m4a` / `.mp3` / `.wav`) dengan dukungan HTTP `Range` untuk seeking di ExoPlayer. `404` jika belum `ready`.
- **`GET /api/songs/{video_id}/stream/vocals`**
  - Mengembalikan stem vokal terpisah (opsional untuk slider *Vocal Guide* di mode `HD AI`). `404` jika tidak tersedia.
- **`GET /api/songs/{video_id}/lyrics`**
  - **Response (`200 OK`):**
    ```json
    {
      "video_id": "dQw4w9WgXcQ",
      "source": "lrclib",
      "synced": true,
      "lines": [
        {
          "start_ms": 12400,
          "end_ms": 16800,
          "text": "Perjalanan membawamu",
          "words": []
        }
      ]
    }
    ```

### 1.5 Manajemen Antrean (Queue) & Kontrol Pemutar
- **`GET /api/queue`** — Mengambil state lengkap antrean dan status pemutar.
  - **Response (`200 OK`):**
    ```json
    {
      "current_song": null,
      "queue": [],
      "playback": {
        "is_playing": false,
        "position_ms": 0,
        "duration_ms": 0,
        "pitch_semitones": 0,
        "vocal_guide_volume": 0.0,
        "lyric_offset_ms": 0,
        "lyric_mode": "sweep",
        "lyrics_source": "none",
        "audio_mode": "instant_fallback"
      }
    }
    ```
- **`POST /api/queue`** — Menambahkan lagu ke antrean (otomatis mendaftarkan background AI job jika `is_cached == false`).
  - **Request Body:**
    ```json
    {
      "video_id": "dQw4w9WgXcQ",
      "title": "Hati-Hati di Jalan",
      "artist": "Tulus",
      "thumbnail_url": "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
      "duration_seconds": 242,
      "requested_by": "HP Remote",
      "play_next": false
    }
    ```
  - **Response (`201 Created`):** Mengembalikan objek `QueueItem` beserta status cache/AI job.
- **`DELETE /api/queue/{item_id}`** — Menghapus item dari antrean.
- **`POST /api/queue/reorder`** — Mengubah urutan antrean (`{"item_ids": ["id1", "id2"]}`).
- **`POST /api/player/control`** — Mengirim perintah kontrol pemutar dari Web Remote / TV.
  - **Request Body:**
    ```json
    {
      "action": "toggle",
      "value": null
    }
    ```
  - **Daftar `action` yang valid:**
    - `play`, `pause`, `stop`, `toggle`, `next`, `restart`
    - `seek` (`value`: posisi dalam milidetik `int`)
    - `pitch` (`value`: semitone `-6` s.d. `+6`)
    - `vocal_volume` (`value`: `0.0` s.d. `1.0`)
    - `lyric_offset` (`value`: offset lirik dalam milidetik `-60000` s.d. `+60000`, step `500` / `5000`)
    - `lyric_mode` (`value`: `"sweep"` | `"sync"` | `"full_scroll"`)

---

## 2. WebSocket Events (`/ws`)

Semua pesan menggunakan format JSON:
```json
{
  "event": "<event_name>",
  "data": { }
}
```

### 2.1 Server -> Clients
| Event | Deskripsi | Contoh `data` |
| :--- | :--- | :--- |
| `state_sync` | Dikirim otomatis saat klien terhubung | Sama dengan response `GET /api/queue` |
| `queue_updated` | Antrean atau `current_song` berubah | `{"current_song": ..., "queue": [...]}` |
| `player_state_updated` | State playback (play/pause/pitch/vocal) berubah | `{"is_playing": true, "pitch_semitones": 0, ...}` |
| `player_command` | Perintah langsung ke TV player (dari HP Remote) | `{"action": "next", "value": null}` |
| `ai_job_progress` | Progres pemrosesan AI di latar belakang | `{"video_id": "...", "status": "separating", "progress": 60, "message": "..."}` |
| `ai_job_completed` | Pemrosesan selesai (`"HD AI Siap"`) | `{"video_id": "...", "title": "...", "instrumental_url": "...", "vocals_url": "...", "lyrics_url": "..."}` |
| `ai_job_failed` | Pemrosesan gagal | `{"video_id": "...", "error": "Alasan kegagalan"}` |
| `cache_updated` | Cache dihapus via `DELETE /api/cache/{video_id}` | `{"deleted_video_id": "..."}` |

### 2.2 Client -> Server
- `tv_playback_report`: TV melaporkan posisi/status aktual pemutar ke server agar Web Remote selalu sinkron.
  ```json
  {
    "event": "tv_playback_report",
    "data": {
      "current_item_id": "...",
      "is_playing": true,
      "position_ms": 45000,
      "duration_ms": 242000,
      "audio_mode": "hd_ai",
      "lyrics_source": "lrclib",
      "lyric_mode": "sweep"
    }
  }
  ```
- `player_command`: Web Remote bisa mengirim perintah kontrol langsung lewat WebSocket atau REST `POST /api/player/control`.
