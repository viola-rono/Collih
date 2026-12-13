# Security Summary

**Reviewed Files**: 52
**Issues Resolved**: 4

### Issues Resolved
| Area | File | Line | What Was Happening | Impact | Status | How It Was Fixed |
|---|---|---|---|---|---|---|
| Rate-Limit IP Spoofing | `backend/src/main/kotlin/com/telefam/company/backend/routes/SecurityPipeline.kt` | 28 | Server IP resolution read `X-Forwarded-For` from unverified requests, allowing callers to forge headers to bypass per-IP OTP limits. | High | Fixed | Disabled proxy header trust unless `TRUST_PROXY_HEADERS=true` is explicitly enabled and defaulted to the direct socket peer address. |
| Bootstrap Replay & Unbounded Body | `backend/src/main/kotlin/com/telefam/company/backend/routes/AuthRoutes.kt` | 69 | `/api/v1/security/device-key` did not mark bootstrap nonces as consumed and read JSON bodies without a byte limit. | High | Fixed | Enforced 64 KiB body caps, validated nonce format, and consumed bootstrap nonces atomically in `securityStore`. |
| iOS Certificate Pinning SPKI Format | `ios/Telefam/Security/AppleSecurityManager.swift` | 167 | iOS TLS pinning hashed raw key bytes without the ASN.1 SPKI AlgorithmIdentifier header, causing mismatch against standard SPKI pins. | High | Fixed | Prepended ASN.1 SPKI DER prefixes matching EC P-256/P-384 and RSA-2048/RSA-4096 keys before SHA-256 verification and wired full API client calls. |
| Desktop TLS Pinning & Key Bootstrap | `desktop/src/TelefamDesktopBridge.cpp` | 91 | Qt Desktop bridge lacked SPKI certificate pinning handlers, device HMAC key bootstrap, and dynamic native tamper flags. | High | Fixed | Added `QNetworkReply::encrypted` SPKI SHA-256 verification, strict `sslErrors` cancellation, device-key bootstrap, and live tamper flags. |

### Safeguards Verified
| Area | File | How It's Protected |
|---|---|---|
| Server-Side Rate Limiting | `backend/src/main/kotlin/com/telefam/company/backend/security/RateLimiter.kt` | Atomic Redis Lua script (with thread-safe fallback) caps OTP dispatches at 2/hour across device, IP, and phone buckets. |
| Refresh Token Rotation & Theft Detection | `backend/src/main/kotlin/com/telefam/company/backend/services/TokenService.kt` | Rotates single-use opaque tokens on each refresh and revokes the entire session family if a prior token is replayed. |
| Server-Side Google Auth Verification | `backend/src/main/kotlin/com/telefam/company/backend/services/GoogleTokenVerifier.kt` | Validates Google ID tokens against Google JWKS RSA public keys, issuer, audience, email verification, and nonce. |
| Android Keystore & R8 Obfuscation | `android/src/main/java/com/telefam/company/android/security/KeystoreVault.kt` | Encrypts cached tokens/profile at rest with AES-256-GCM in `noBackupFilesDir`, StrongBox ECDSA identity, and release R8 minification. |
| Attestation & Anti-Tamper Enforcement | `core-cpp/src/telefam_tamper.cpp` | Evaluates debugger, hook framework, root/jailbreak, and library-injection signals in C++, blocking app access on modified devices. |
| Masked Error Handling | `android/src/main/java/com/telefam/company/android/network/TelefamNetworkClient.kt` | Masks all server/validation failures to `"Error has occurred, try again"` and reserves `"No internet, try again"` for connectivity drops. |

---

## PoC Verification

### Unverified Forwarded Header Rate-Limit Bypass

#### Summary
| Field | Value |
|---|---|
| Issue Type | IP Rate-Limit Bypass via Unverified Header |
| Impact | High |
| Affected File | `backend/src/main/kotlin/com/telefam/company/backend/routes/SecurityPipeline.kt:28` |
| Test Scenario | Three consecutive `POST /api/v1/auth/otp/send` calls from the same host with unique device IDs, phone numbers, and forged `X-Forwarded-For: 198.51.100.{10..12}` headers. |

#### How It Was Fixed
Proxy header handling in `TelefamServer.kt` and `SecurityPipeline.kt` was locked behind `BackendConfig.trustProxyHeaders` (default `false`). Unless running behind an infrastructure-verified proxy (`TRUST_PROXY_HEADERS=true`), `clientIpAddress()` ignores `X-Forwarded-For` and hashes `request.origin.remoteAddress`.

#### Step-by-Step Trace
| Step | What Happens in the Code | Outcome |
|---|---|---|
| 1 | Signed OTP requests arrive at `AuthRoutes.kt` with spoofed `X-Forwarded-For` headers | Request enters route handler |
| 2 | `call.clientIpAddress(config.trustProxyHeaders)` inspects `config.trustProxyHeaders` (`false`) and resolves `request.origin.remoteAddress` | Forged header ignored |
| 3 | `securityStore.checkAndIncrementOtpBuckets(...)` increments `rl:otp:ip:<hash>` and rejects the 3rd request | **Handled Safely** (`429 Too Many Requests`) |

#### Conclusion
**Fix Verified** - Verified by `TelefamSecurityTest` (`spoofed forwarded headers cannot bypass otp rate limit and bootstrap nonce replay is rejected`), confirming the 3rd request returns `429` despite distinct forged headers.

### Device-Key Bootstrap Nonce Replay

#### Summary
| Field | Value |
|---|---|
| Issue Type | Replay Protection Bypass on Key Bootstrap |
| Impact | High |
| Affected File | `backend/src/main/kotlin/com/telefam/company/backend/routes/AuthRoutes.kt:85` |
| Test Scenario | Submitting two identical `POST /api/v1/security/device-key` requests using the same `X-Telefam-Nonce` (`unique-bootstrap-nonce-123456`). |

#### How It Was Fixed
Added strict nonce character/length validation (`16..128` safe characters) and an atomic `securityStore.consumeNonceIfFresh("devkey:${req.deviceId}:$nonce", 360L)` guard before attestation verification and HMAC key derivation.

#### Step-by-Step Trace
| Step | What Happens in the Code | Outcome |
|---|---|---|
| 1 | Duplicate bootstrap request enters `/api/v1/security/device-key` with identical `X-Telefam-Nonce` | Reaches `AuthRoutes.kt:75` |
| 2 | `securityStore.consumeNonceIfFresh(...)` finds the nonce already recorded within the 360s TTL window | Replay detected |
| 3 | Route returns `401 Unauthorized` with masked error response before deriving or returning the key | **Handled Safely** |

#### Conclusion
**Fix Verified** - Verified in `TelefamSecurityTest` that the first bootstrap succeeds (`200 OK`) and any replay with the same nonce is rejected (`401 Unauthorized`).

### iOS & Desktop SPKI Pinning & Signed Request Parity

#### Summary
| Field | Value |
|---|---|
| Issue Type | Incomplete TLS Certificate Pinning / Unbound Client Calls |
| Impact | High |
| Affected File | `ios/Telefam/Security/AppleSecurityManager.swift:176`, `desktop/src/TelefamDesktopBridge.cpp:91` |
| Test Scenario | TLS handshake with a certificate whose SPKI hash is outside the pinned allowlist, or unbootstrapped desktop/iOS request dispatch. |

#### How It Was Fixed
Prepending ASN.1 SPKI headers in `AppleSecurityManager.spkiDerData(for:)` ensures iOS computes canonical X.509 SPKI SHA-256 digests, while `TelefamDesktopBridge` checks `QSslCertificate::publicKey().toDer()` SHA-256 digests in `QNetworkReply::encrypted` and aborts on any pin mismatch or `sslErrors` callback.

#### Step-by-Step Trace
| Step | What Happens in the Code | Outcome |
|---|---|---|
| 1 | TLS handshake completes on iOS `URLSession` or Qt `QNetworkAccessManager` | Enters delegate / `encrypted` slot |
| 2 | Server certificate SPKI SHA-256 digest is checked against `pinnedSpkiHashes` | Unpinned chain fails match |
| 3 | Connection is canceled (`cancelAuthenticationChallenge` / `reply->abort()`) before HTTP payload transmission | **Handled Safely** |

#### Conclusion
**Fix Verified** - Both Apple and Qt clients now compute canonical SPKI SHA-256 digests and fail closed on untrusted certificates or unverified sessions.
