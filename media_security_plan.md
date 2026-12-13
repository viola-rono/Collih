# Telefam Media Processing Security Constraints Plan

## 1. Threat Model & Trust Boundaries
All client-supplied media inputs (`Uri`, MIME headers, filenames, dimensions, EXIF/ICC/XMP metadata, and raw byte payloads) are treated as **untrusted** until verified independently on both the client sandbox (pre-upload defense-in-depth) and the Ktor backend server (authoritative enforcement).

```
[Android Photo Picker / File Picker]
   │  (Zero storage permissions; scoped read-only URI)
   ▼
[Client Isolated Pre-Flight Sanitizer]
   ├─ Bounded stream read (<= 15 MiB)
   ├─ Extension + ContentResolver MIME allowlist (.jpg, .jpeg, .png, .webp)
   ├─ Magic-byte signature check (JPEG FFD8FF, PNG 89504E47, WebP RIFF/WEBP)
   ├─ Bounds-only decode (inJustDecodeBounds) -> reject < 64px or > 8192px
   ├─ Software Bitmap decode -> strips EXIF, GPS, comments, polyglot payloads
   ├─ Interactive crop & downscale (512x512 avatar / 1440x720 banner)
   ├─ Clean JPEG re-encode + adaptive compression (<= 250 KB / <= 450 KB)
   └─ Opaque random rename (tf_<kind>_<uuid>.jpg) inside noBackupFilesDir
   │
   ▼  (Offline-first Room queue + HMAC-SHA256 signed HTTPS + TLS pinning)
[Ktor Backend Media Pipeline]
   ├─ JWT auth + device-binding + Play Integrity / App Attest verification
   ├─ Server-side per-user / device / IP sliding-window rate limits
   ├─ Suspicious-signal gate (requires phone OTP verification if Google-auth)
   ├─ Authoritative byte cap (1 MiB avatar, 2 MiB banner)
   ├─ Magic-byte isolation sniff (rejects SVG, HTML, PDF, GIF, executables)
   ├─ Isolated Java ImageIO decode -> fresh RGB BufferedImage (strips metadata)
   ├─ Server-side dimension clamp & JPEG re-encode
   ├─ Opaque server UUID filename + canonical root-path confinement check
   └─ Served with X-Content-Type-Options: nosniff, Cache-Control: private
```

## 2. Mandatory Client-Side Constraints (Android / iOS / Desktop)
1. **Zero Broad Storage Permissions**: Use Android `ActivityResultContracts.PickVisualMedia` (ImageOnly) and iOS `PhotosPicker`; never request `READ_EXTERNAL_STORAGE` or `READ_MEDIA_IMAGES`.
2. **Bounded I/O**: Enforce a hard byte read ceiling (15 MiB) when streaming from `ContentResolver` to avoid memory exhaustion or infinite-stream attacks.
3. **Format & Magic-Byte Verification**: Inspect the first 12 bytes in isolation before allocating pixel buffers. Accept only JPEG (`FF D8 FF`), PNG (`89 50 4E 47 0D 0A 1A 0A`), and WebP (`RIFF....WEBP`). Reject SVG, GIF, TIFF, BMP, HTML, PDF, or disguised scripts.
4. **Pixel Bomb Mitigation**: Always run `BitmapFactory.Options(inJustDecodeBounds = true)` first; reject images outside `64..8192` px on either axis and compute power-of-2 `inSampleSize` so peak memory stays bounded.
5. **Complete Metadata Stripping & Crop Re-encoding**: Decode into an isolated software `ARGB_8888` `Bitmap`, apply the user's crop rectangle, scale to canonical dimensions (`512x512` avatar; `1440x720` background banner, max 5 background slots), and compress into a fresh JPEG stream—discarding all EXIF, GPS coordinates, camera serial numbers, XMP, and trailing polyglot bytes.
6. **Opaque Renaming & Encrypted Staging**: Discard original filenames completely; save sanitized artifacts under `noBackupFilesDir/telefam_media_staging/` as `tf_<kind>_<random_uuid>.jpg`. Never write to shared external storage.

## 3. Mandatory Server-Side Constraints (Ktor Backend)
1. **Strict Authentication & Ownership**: Every upload, slot deletion, and profile edit requires a valid Bearer JWT matching an active session family, bound device ID, valid HMAC-SHA256 request signature, fresh nonce, and clean attestation flags.
2. **Rate Limiting Everywhere**: Enforce Redis Lua / atomic sliding-window rate limits on every profile read, profile update, media upload, media delete, media fetch, and phone verification endpoint.
3. **Suspicious Action Gate for Google-Authenticated Users**: If an account was created via Google Sign-In (`phoneVerified == false`) and exhibits any suspicious signal (new/unrecognized device, client risk signal, rapid media/profile mutations, or country mismatch), reject the mutation with `428 Precondition Required` (`PHONE_VERIFICATION_REQUIRED`), log an audit record, and trigger the client Phone Verification Modal.
4. **Isolated Server Decode & Re-encode**: Never persist uploaded bytes directly to disk or trust client `Content-Type` / filename headers. Decode raw bytes via `ImageIO.createImageInputStream` with `ImageReader` dimension checks (`64..4096` px), copy pixels into a clean `BufferedImage.TYPE_INT_RGB` canvas, re-encode to clean JPEG, and store under a server-generated `srv_<uuid>.jpg` inside a canonicalized storage root (`resolvedPath.startsWith(mediaRoot.normalize())`).
5. **Safe Media Delivery**: Validate `fileId` against `^srv_[a-f0-9]{32}\.jpg$` before disk access, return `Content-Type: image/jpeg`, `X-Content-Type-Options: nosniff`, and `Content-Disposition: inline`.

## 4. Offline-First & Auto-Retry Reliability
- Profile edits and sanitized cropped images are immediately persisted to Room (`CachedProfileEntity` + `PendingUploadEntity`) so the Owner Profile updates instantly with upload progress (`0..100%`) even when offline.
- If connectivity drops mid-request or is absent, WorkManager (`NetworkType.CONNECTED`) and foreground connectivity observers automatically resume and submit queued uploads and profile edits in FIFO order without logging the user out or discarding edits.
