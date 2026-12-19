# RemoteLocker Protocol Specification (v2.3 — Lock + Clipboard & LAN Drop + Desk + Screen)

## 1. Cryptographic Authentication

Every PC generates on first launch:
- `deviceId`: UUID v4 string
- `sharedSecret`: 32-byte random secret encoded as lowercase hex (64 hex chars)

Canonical signing string for `POST /api/command`:
- When `data` is omitted or empty:
  ```
  <ACTION>|<deviceId>|<timestampMs>|<nonce>
  ```
- When `data` is present and non-empty:
  ```
  <ACTION>|<deviceId>|<timestampMs>|<nonce>|<sha256Hex(utf8(data))>
  ```

Signature:
```
sig = hex(HMAC-SHA256(key = utf8(sharedSecret), data = utf8(canonicalString)))
```

Signed command JSON envelope:
```json
{
  "action": "CLIP_SET",
  "deviceId": "550e8400-e29b-41d4-a716-446655440000",
  "timestampMs": 1733680000000,
  "nonce": "a1b2c3d4...",
  "data": "Hello from phone!",
  "sig": "9f8e7d..."
}
```

## 2. Supported Actions (`POST /api/command`)

### Lock Actions
- `LOCK` / `UNLOCK` / `STATUS`

### Clipboard & Link Drop Actions
- `CLIP_GET` -> returns `{ ok, clipboardText, history: [{ id, text, source, timestampMs }] }`
- `CLIP_SET` (`data` = text) -> sets Windows clipboard & adds to history, returns updated clipboard + history
- `OPEN_URL` (`data` = `http://...` or `https://...`) -> opens URL in default Windows browser

### LAN File Drop Actions
- `FILE_LIST` -> lists files in `%USERPROFILE%\Downloads\RemoteLocker Drops\` (`[{ name, sizeBytes, modifiedMs }]`)
- `FILE_DELETE` (`data` = filename) -> safely deletes a dropped file inside `RemoteLocker Drops` and returns updated `files` list
- `FILE_UPLOAD_B64` (`data` = JSON `{"name":"photo.jpg","base64":"..."}`) -> saves small file (<=2.5 MB, works over Relay & LAN)
- `FILE_DOWNLOAD_B64` (`data` = filename) -> returns `{ ok, fileName, base64 }` (small files <=2.5 MB over Relay & LAN)
- Streaming binary LAN endpoints (64 KB chunks, zero RAM buffering, up to **2 GB** with end-to-end SHA-256 verification):
  - `POST /api/files/upload` with headers `X-Device-Id`, `X-Timestamp`, `X-Nonce`, `X-Filename` (URL-encoded), optional `X-Content-SHA256`, and `X-Signature` = HMAC of `FILE_UPLOAD|<deviceId>|<timestampMs>|<nonce>|<safeFilename>`. Streams directly to a `.part` temp file, verifies SHA-256 before moving into place, and returns `{ ok, fileName, sizeBytes, sha256, verified, folder, transport }`.
  - `GET /api/files/download?name=<encodedName>` with headers `X-Device-Id`, `X-Timestamp`, `X-Nonce`, `X-Signature` = HMAC of `FILE_DOWNLOAD|<deviceId>|<timestampMs>|<nonce>|<safeFilename>`. Streams in 64 KB chunks and includes `X-Content-SHA256` response header.

### PC Desk Stats, Media, Volume & Power Actions
- `STATS` -> returns live `{ cpuPercent, ramUsedMb, ramTotalMb, ramPercent, diskUsedGb, diskTotalGb, diskPercent, netDownKbps, netUpKbps, uptimeSec, batteryPercent, isCharging, volumePercent, isMuted, timerActive, timerAction, timerRemainingSec }`
- `MEDIA` (`data` = `"PLAY_PAUSE"` | `"NEXT"` | `"PREV"`)
- `VOLUME_SET` (`data` = `"0"`..`"100"` or `"MUTE_TOGGLE"`) -> returns updated `volumePercent`, `isMuted`
- `POWER` (`data` = `"SLEEP"` | `"SHUTDOWN"` | `"RESTART"`)
- `POWER_TIMER` (`data` = JSON `{"action":"SLEEP"|"SHUTDOWN"|"CANCEL","minutes":30}`)

### Screen & Remote Control Actions
- `SCREEN_INFO` -> lists connected monitors
- `SCREEN_FRAME_B64` / `GET /api/screen/frame` -> live JPEG screen capture
- `REMOTE_INPUT` -> remote mouse/scroll/keyboard input (blocked while PC is locked)
