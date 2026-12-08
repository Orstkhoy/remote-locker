# RemoteLocker Protocol Specification (v2 — Lock + Clipboard + Desk)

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

### File Drop Actions
- `FILE_LIST` -> lists files in `%USERPROFILE%\Downloads\RemoteLocker Drops\` (`[{ name, sizeBytes, modifiedMs }]`)
- `FILE_UPLOAD_B64` (`data` = JSON `{"name":"photo.jpg","base64":"..."}`) -> saves small file (<3 MB, works over Relay & LAN)
- `FILE_DOWNLOAD_B64` (`data` = filename) -> returns `{ ok, fileName, base64 }` (small files <3 MB over Relay & LAN)
- Binary LAN endpoints (up to 50 MB, zero base64 overhead):
  - `POST /api/files/upload` with headers `X-Device-Id`, `X-Timestamp`, `X-Nonce`, `X-Filename` (URL-encoded), `X-Signature` = HMAC of `FILE_UPLOAD|<deviceId>|<timestampMs>|<nonce>|<safeFilename>`
  - `GET /api/files/download?name=<encodedName>` with headers `X-Device-Id`, `X-Timestamp`, `X-Nonce`, `X-Signature` = HMAC of `FILE_DOWNLOAD|<deviceId>|<timestampMs>|<nonce>|<safeFilename>`

### PC Desk Stats, Media, Volume & Power Actions
- `STATS` -> returns live `{ cpuPercent, ramUsedMb, ramTotalMb, ramPercent, diskUsedGb, diskTotalGb, diskPercent, netDownKbps, netUpKbps, uptimeSec, batteryPercent, isCharging, volumePercent, isMuted, timerActive, timerAction, timerRemainingSec }`
- `MEDIA` (`data` = `"PLAY_PAUSE"` | `"NEXT"` | `"PREV"`)
- `VOLUME_SET` (`data` = `"0"`..`"100"` or `"MUTE_TOGGLE"`) -> returns updated `volumePercent`, `isMuted`
- `POWER` (`data` = `"SLEEP"` | `"SHUTDOWN"` | `"RESTART"`)
- `POWER_TIMER` (`data` = JSON `{"action":"SLEEP"|"SHUTDOWN"|"CANCEL","minutes":30}`)
