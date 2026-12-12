# ShareFiles-YV System Architecture & Shared Protocol Specification

**Package:** `in.sharefiles.yourview`  
**Support:** `yourview.in@gmail.com`

---

## 1. Network Fallback State Machine (3-Tier Hybrid Architecture)

```
+-----------------------------------------------------------------------+
|                         IDLE / APP INITIALIZED                        |
+-----------------------------------+-----------------------------------+
                                    |
                                    v
+-----------------------------------------------------------------------+
| TIER 1: LOCAL LAN DIRECT (Fastest - Home Wi-Fi / Open Router)         |
| - UDP Multicast 224.0.0.167:53317 announcer + listener                |
| - Embedded single-port TLS/HTTP Server on :53317 (0x16 ClientHello    |
|   byte-peek upgrades to SSLSocket with SHA-256 certificate pinning)   |
| - 128 KB chunked streaming + SHA-256 checksum verification            |
+-------------------+-----------------------------------+---------------+
                    |                                   |
      Multicast blocked /                      AP Isolation, mobile data,
      No Wi-Fi router                          or cross-network transfer
                    |                                   |
                    v                                   v
+-----------------------------------+  +--------------------------------+
| TIER 2: QR / MANUAL IP & HOTSPOT  |  | TIER 3: WEBRTC + HOSTINGER 443 |
| - Scan QR JSON (ip, port, fp)     |  | - HTTPS Port 443 PHP Signaling |
| - Manual IP:Port probe            |  | - 6-Digit Room PIN pairing     |
| - 1-Tap LocalOnlyHotspot          |  | - /api/turn.php short-lived    |
|   (SSID + Passphrase + QR)        |  |   TURN creds (TCP/TLS :443)    |
+-----------------------------------+  | - DTLS E2EE DataChannel        |
                                       +--------------------------------+
```

---

## 2. Hostinger PHP 8.x + MySQL Signaling & TURN Proxy (`hostinger-backend/`)

Designed for Hostinger Shared Hosting (`public_html/` + MySQL, zero Node.js dependency):

### Database Schema (`schema.sql`)
- `sfyv_rooms` (`room_code` PK, `expires_at` 5-minute TTL)
- `sfyv_signals` (`id` cursor PK, `room_code`, `peer_id`, `target_peer_id`, `msg_type`, `payload_json`, `created_at`)

### Signaling Endpoint (`api/signal.php`)
- `POST /api/signal.php`: Enqueues `join`, `offer`, `answer`, `ice-candidate`, or `leave` envelopes and prunes expired rooms.
- `GET /api/signal.php?roomCode=482910&peerId=...&afterId=0`: Returns cursor-paginated messages since `afterId`.
- **Hostinger CPU Protection:** Clients poll every **1.5–2.0 seconds** ONLY while pairing, and **immediately stop polling** once `DataChannel.onopen` fires.

### Secure TURN Proxy (`api/turn.php`)
- `GET /api/turn.php`: Server-side cURL proxy fetching ephemeral TURN credentials (UDP + TCP/TLS port 443) using API secrets stored strictly in `api/config.local.php`, never exposed in frontend JavaScript or Android APKs.

---

## 3. System Share Sheet Integration

- **Android (`AndroidManifest.xml` + `MainActivity.kt` + `ChunkProcessor.kt`):**
  - Registers `ACTION_SEND` and `ACTION_SEND_MULTIPLE` for `*/*` (`Intent.EXTRA_STREAM` and `Intent.EXTRA_TEXT`).
  - Streams incoming `content://` URIs immediately to `cacheDir/shared_stage/` so temporary `FLAG_GRANT_READ_URI_PERMISSION` grants from WhatsApp/Gallery cannot expire mid-transfer, then opens the Send Radar screen.
- **Web PWA (`web-app/public/manifest.json` + `web-app/public/sw.js`):**
  - Configures `share_target` (`POST`, `multipart/form-data`, `files` + `title`/`text`/`url`).
  - `sw.js` intercepts `/share-target`, stores shared blobs/text in IndexedDB (`sharefiles_yv_share_target`), and redirects to `/?shared=true` to pre-populate the transfer queue.

---

## 4. DataChannel & Local HTTP/HTTPS Chunk Transfer Framing

1. **Offer Control Packet** (`offer` / `/prepare-upload`): Sender transmits `sessionId`, `senderAlias`, `files[]` (`id`, `fileName`, `mimeType`, `sizeBytes`, `sha256`), and optional `textSnippet`.
2. **Consent Gate** (`accept` / `reject`): Receiver displays an explicit Accept/Decline prompt (or auto-accepts if the peer fingerprint is trusted).
3. **Chunked Binary Stream** (`file-start` -> 64KB–128KB frames -> `file-end`):
   - Android streams directly to `MediaStore.Downloads/ShareFiles-YV`.
   - Web PWA streams directly to disk via File System Access API (`createWritable`) or chunked Blob fallback.
4. **Integrity Verification**: Incremental SHA-256 digest computed on the fly with zero full-file RAM buffering.
