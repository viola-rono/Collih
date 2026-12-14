import CryptoKit
import Foundation
import Network

enum TelefamNetworkError: Error {
    case noInternet
    case deviceBlocked
    case phoneVerificationRequired
    case usernameTaken
    case validationRejected
    case rateLimited(retryAfterSeconds: Int)
    case unauthorized
    case serverError

    var userMessage: String {
        switch self {
        case .noInternet:
            return "No internet, try again"
        case .deviceBlocked:
            return "Access restricted on modified devices."
        case .usernameTaken:
            return "Username unavailable"
        case .rateLimited(let seconds):
            let mins = max(1, (seconds + 59) / 60)
            return "Limit reached. Try again in \(mins)m"
        case .phoneVerificationRequired, .validationRejected, .unauthorized, .serverError:
            return "Error has occurred, try again"
        }
    }
}

struct SendOtpResponsePayload: Codable {
    let formattedPhone: String
    let resendCooldownSeconds: Int
    let expiresInSeconds: Int
}

struct ApiUserProfilePayload: Codable {
    let id: String
    let handle: String
    let displayName: String
    let bio: String?
    let dateOfBirth: String?
    let gender: String?
    let countryIso: String?
    let authProvider: String?
    let phoneVerified: Bool?
    let requiresPhoneVerification: Bool?
    let phoneMasked: String?
    let avatarUrl: String?
    let backgroundUrls: [String]?
    let verified: Bool
}

struct AuthSessionResponsePayload: Codable {
    let accessToken: String
    let refreshToken: String
    let expiresInSeconds: Int64
    let user: ApiUserProfilePayload
}

struct HomeOverviewResponsePayload: Codable {
    let user: ApiUserProfilePayload
    let syncedAtEpochMillis: Int64
}

struct UpdateProfileRequestPayload: Codable {
    let displayName: String
    let handle: String
    let bio: String
    let dateOfBirth: String?
    let gender: String
    let countryIso: String
}

struct MediaUploadResponsePayload: Codable {
    let mediaUrl: String
    let slotIndex: Int
    let user: ApiUserProfilePayload
}

private struct DeviceKeyBootstrapRequestPayload: Codable {
    let deviceId: String
    let platform: String
}

private struct DeviceKeyBootstrapResponsePayload: Codable {
    let deviceKeyHex: String
    let serverTimeEpochSeconds: Int64
}

private struct SendOtpRequestPayload: Codable {
    let countryIso: String
    let dialCode: String
    let phoneNumber: String
}

private struct VerifyOtpRequestPayload: Codable {
    let countryIso: String
    let dialCode: String
    let phoneNumber: String
    let otpCode: String
}

private struct GoogleSignInRequestPayload: Codable {
    let idToken: String
    let nonce: String?
    let suggestedCountryIso: String?
}

private struct RefreshTokenRequestPayload: Codable {
    let refreshToken: String
}

struct FirebasePhonePreflightResponsePayload: Codable {
    let formattedPhone: String
    let resendCooldownSeconds: Int
}

private struct FirebaseAuthExchangeRequestPayload: Codable {
    let firebaseIdToken: String
    let suggestedCountryIso: String?
}

private struct FirebasePhoneLinkRequestPayload: Codable {
    let firebaseIdToken: String
    let countryIso: String?
}

private struct ApiErrorPayload: Codable {
    let retryAfterSeconds: Int?
}

private actor SessionSyncCoordinator {
    private var cachedDeviceHmacKeyHex: String?
    private var inFlightRefresh: Task<TelefamCachedSession, Error>?

    func cachedKey() -> String? {
        cachedDeviceHmacKeyHex
    }

    func setCachedKey(_ key: String) {
        cachedDeviceHmacKeyHex = key
    }

    func runSingleFlightRefresh(_ operation: @escaping () async throws -> TelefamCachedSession) async throws -> TelefamCachedSession {
        if let existing = inFlightRefresh {
            return try await existing.value
        }
        let task = Task { try await operation() }
        inFlightRefresh = task
        defer { inFlightRefresh = nil }
        return try await task.value
    }
}

final class TelefamApiClient {
    private let baseURL: URL
    private let security: AppleSecurityManager
    private let urlSession: URLSession
    private let monitor = NWPathMonitor()
    private let coordinator = SessionSyncCoordinator()
    private var isReachable = true
    var onConnectivityRestored: (() -> Void)?

    init(
        baseURL: URL = URL(string: "https://api.telefam.company")!,
        security: AppleSecurityManager
    ) {
        self.baseURL = baseURL
        self.security = security
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 15
        config.timeoutIntervalForResource = 30
        config.waitsForConnectivity = true
        self.urlSession = URLSession(configuration: config, delegate: security, delegateQueue: nil)
        monitor.pathUpdateHandler = { [weak self] path in
            guard let self else { return }
            let nowReachable = (path.status == .satisfied)
            let restored = !self.isReachable && nowReachable
            self.isReachable = nowReachable
            if restored || nowReachable {
                self.onConnectivityRestored?()
            }
        }
        monitor.start(queue: DispatchQueue(label: "com.telefam.company.reachability"))
    }

    func hasConnectivity() -> Bool {
        isReachable
    }

    func resolveMediaUrl(_ pathOrUrl: String?) -> URL? {
        guard let pathOrUrl, !pathOrUrl.isEmpty else { return nil }
        if pathOrUrl.hasPrefix("/") {
            if FileManager.default.fileExists(atPath: pathOrUrl) {
                return URL(fileURLWithPath: pathOrUrl)
            }
            return URL(string: baseURL.absoluteString.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + pathOrUrl)
        }
        return URL(string: pathOrUrl)
    }

    func preflightFirebasePhoneOtp(countryIso: String, dialCode: String, phoneNumber: String) async throws -> FirebasePhonePreflightResponsePayload {
        let body = try JSONEncoder().encode(SendOtpRequestPayload(countryIso: countryIso, dialCode: dialCode, phoneNumber: phoneNumber))
        let data = try await sendSignedRequest(method: "POST", path: "/api/v1/auth/firebase/otp/preflight", body: body, authenticated: false)
        return try JSONDecoder().decode(FirebasePhonePreflightResponsePayload.self, from: data)
    }

    func authenticateWithFirebase(idToken: String, suggestedCountryIso: String?) async throws -> TelefamCachedSession {
        let body = try JSONEncoder().encode(
            FirebaseAuthExchangeRequestPayload(firebaseIdToken: idToken, suggestedCountryIso: suggestedCountryIso)
        )
        let data = try await sendSignedRequest(method: "POST", path: "/api/v1/auth/firebase", body: body, authenticated: false)
        let payload = try JSONDecoder().decode(AuthSessionResponsePayload.self, from: data)
        return try await persistSession(payload)
    }

    func sendOtp(countryIso: String, dialCode: String, phoneNumber: String) async throws -> SendOtpResponsePayload {
        let body = try JSONEncoder().encode(SendOtpRequestPayload(countryIso: countryIso, dialCode: dialCode, phoneNumber: phoneNumber))
        let data = try await sendSignedRequest(method: "POST", path: "/api/v1/auth/otp/send", body: body, authenticated: false)
        return try JSONDecoder().decode(SendOtpResponsePayload.self, from: data)
    }

    func verifyOtp(countryIso: String, dialCode: String, phoneNumber: String, code: String) async throws -> TelefamCachedSession {
        let body = try JSONEncoder().encode(VerifyOtpRequestPayload(countryIso: countryIso, dialCode: dialCode, phoneNumber: phoneNumber, otpCode: code))
        let data = try await sendSignedRequest(method: "POST", path: "/api/v1/auth/otp/verify", body: body, authenticated: false)
        let payload = try JSONDecoder().decode(AuthSessionResponsePayload.self, from: data)
        return try await persistSession(payload)
    }

    func verifyGoogleSignIn(idToken: String, nonce: String?, suggestedCountryIso: String?) async throws -> TelefamCachedSession {
        let body = try JSONEncoder().encode(
            GoogleSignInRequestPayload(idToken: idToken, nonce: nonce, suggestedCountryIso: suggestedCountryIso)
        )
        let data = try await sendSignedRequest(method: "POST", path: "/api/v1/auth/google", body: body, authenticated: false)
        let payload = try JSONDecoder().decode(AuthSessionResponsePayload.self, from: data)
        return try await persistSession(payload)
    }

    func fetchHomeOverview() async throws -> HomeOverviewResponsePayload {
        let data = try await sendSignedRequest(method: "GET", path: "/api/v1/home/overview", authenticated: true)
        let overview = try JSONDecoder().decode(HomeOverviewResponsePayload.self, from: data)
        mergeProfileIntoSession(overview.user, needsServerSync: false)
        return overview
    }

    func fetchMyProfile() async throws -> ApiUserProfilePayload {
        let data = try await sendSignedRequest(method: "GET", path: "/api/v1/me/profile", authenticated: true)
        let profile = try JSONDecoder().decode(ApiUserProfilePayload.self, from: data)
        mergeProfileIntoSession(profile, needsServerSync: false)
        return profile
    }

    func updateProfile(_ payload: UpdateProfileRequestPayload, riskSignal: Int = 0) async throws -> ApiUserProfilePayload {
        let body = try JSONEncoder().encode(payload)
        let data = try await sendSignedRequest(
            method: "PATCH",
            path: "/api/v1/me/profile",
            body: body,
            authenticated: true,
            riskSignal: riskSignal
        )
        let updated = try JSONDecoder().decode(ApiUserProfilePayload.self, from: data)
        mergeProfileIntoSession(updated, needsServerSync: false)
        return updated
    }

    func uploadAvatar(jpegData: Data, riskSignal: Int = 0) async throws -> MediaUploadResponsePayload {
        let data = try await sendSignedRequest(
            method: "POST",
            path: "/api/v1/me/media/avatar",
            body: jpegData,
            contentType: "image/jpeg",
            authenticated: true,
            riskSignal: riskSignal
        )
        let response = try JSONDecoder().decode(MediaUploadResponsePayload.self, from: data)
        mergeProfileIntoSession(response.user, needsServerSync: false)
        return response
    }

    func uploadBackground(jpegData: Data, slotIndex: Int?, riskSignal: Int = 0) async throws -> MediaUploadResponsePayload {
        let path = slotIndex != nil ? "/api/v1/me/media/background?slot=\(slotIndex!)" : "/api/v1/me/media/background"
        let data = try await sendSignedRequest(
            method: "POST",
            path: path,
            body: jpegData,
            contentType: "image/jpeg",
            authenticated: true,
            riskSignal: riskSignal
        )
        let response = try JSONDecoder().decode(MediaUploadResponsePayload.self, from: data)
        mergeProfileIntoSession(response.user, needsServerSync: false)
        return response
    }

    func deleteBackground(slotIndex: Int) async throws -> ApiUserProfilePayload {
        let data = try await sendSignedRequest(
            method: "DELETE",
            path: "/api/v1/me/media/background/\(slotIndex)",
            body: Data(),
            authenticated: true
        )
        let updated = try JSONDecoder().decode(ApiUserProfilePayload.self, from: data)
        mergeProfileIntoSession(updated, needsServerSync: false)
        return updated
    }

    func linkPhoneViaFirebase(idToken: String, countryIso: String?) async throws -> ApiUserProfilePayload {
        let body = try JSONEncoder().encode(
            FirebasePhoneLinkRequestPayload(firebaseIdToken: idToken, countryIso: countryIso)
        )
        let data = try await sendSignedRequest(method: "POST", path: "/api/v1/auth/firebase/link-phone", body: body, authenticated: true)
        let updated = try JSONDecoder().decode(ApiUserProfilePayload.self, from: data)
        mergeProfileIntoSession(updated, needsServerSync: false)
        return updated
    }

    func sendPhoneLinkOtp(countryIso: String, dialCode: String, phoneNumber: String) async throws -> SendOtpResponsePayload {
        let body = try JSONEncoder().encode(SendOtpRequestPayload(countryIso: countryIso, dialCode: dialCode, phoneNumber: phoneNumber))
        let data = try await sendSignedRequest(method: "POST", path: "/api/v1/auth/phone/link/send", body: body, authenticated: true)
        return try JSONDecoder().decode(SendOtpResponsePayload.self, from: data)
    }

    func verifyPhoneLinkOtp(countryIso: String, dialCode: String, phoneNumber: String, code: String) async throws -> ApiUserProfilePayload {
        let body = try JSONEncoder().encode(
            VerifyOtpRequestPayload(countryIso: countryIso, dialCode: dialCode, phoneNumber: phoneNumber, otpCode: code)
        )
        let data = try await sendSignedRequest(method: "POST", path: "/api/v1/auth/phone/link/verify", body: body, authenticated: true)
        let updated = try JSONDecoder().decode(ApiUserProfilePayload.self, from: data)
        mergeProfileIntoSession(updated, needsServerSync: false)
        return updated
    }

    func fetchContacts(
        tab: TelefamContactTabFilter = .all,
        query: String = "",
        countryIso: String? = nil,
        relationship: TelefamContactRelationshipState? = nil,
        sort: TelefamContactSortOption = .defaultOrder,
        page: Int = 0,
        pageSize: Int = 25
    ) async throws -> TelefamContactsPageResponse {
        var queryItems = [
            "tab=\(tab.rawValue)",
            "sort=\(sort.rawValue)",
            "page=\(max(0, page))",
            "pageSize=\(min(50, max(1, pageSize)))"
        ]
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmed.isEmpty,
           let encodedQ = trimmed.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) {
            queryItems.append("q=\(encodedQ)")
        }
        if let countryIso, !countryIso.isEmpty,
           let encodedCountry = countryIso.uppercased().addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) {
            queryItems.append("country=\(encodedCountry)")
        }
        if let relationship {
            queryItems.append("relationship=\(relationship.rawValue)")
        }
        let path = "/api/v1/contacts?\(queryItems.joined(separator: "&"))"
        let data = try await sendSignedRequest(method: "GET", path: path, authenticated: true)
        return try JSONDecoder().decode(TelefamContactsPageResponse.self, from: data)
    }

    func followUser(targetUserId: String) async throws -> TelefamFollowMutationResponse {
        let data = try await sendSignedRequest(
            method: "POST",
            path: "/api/v1/contacts/\(targetUserId)/follow",
            body: Data(),
            authenticated: true
        )
        return try JSONDecoder().decode(TelefamFollowMutationResponse.self, from: data)
    }

    func unfollowUser(targetUserId: String) async throws -> TelefamFollowMutationResponse {
        let data = try await sendSignedRequest(
            method: "DELETE",
            path: "/api/v1/contacts/\(targetUserId)/follow",
            body: Data(),
            authenticated: true
        )
        return try JSONDecoder().decode(TelefamFollowMutationResponse.self, from: data)
    }

    func logout() async {
        _ = try? await sendSignedRequest(method: "POST", path: "/api/v1/auth/logout", body: Data(), authenticated: true)
        security.clearSession()
    }

    func refreshSessionIfNeeded(force: Bool = false) async throws -> TelefamCachedSession {
        try await coordinator.runSingleFlightRefresh { [weak self] in
            guard let self else { throw TelefamNetworkError.serverError }
            guard let existing = self.security.loadSession() else {
                throw TelefamNetworkError.unauthorized
            }
            let now = Int64(Date().timeIntervalSince1970)
            if !force && existing.expiresAtEpochSeconds - now > 90 {
                return existing
            }
            let body = try JSONEncoder().encode(RefreshTokenRequestPayload(refreshToken: existing.refreshToken))
            do {
                let data = try await self.sendSignedRequest(method: "POST", path: "/api/v1/auth/refresh", body: body, authenticated: false)
                let refreshed = try JSONDecoder().decode(AuthSessionResponsePayload.self, from: data)
                return try await self.persistSession(refreshed)
            } catch TelefamNetworkError.unauthorized {
                self.security.clearSession()
                throw TelefamNetworkError.unauthorized
            } catch TelefamNetworkError.noInternet {
                var pending = existing
                pending.needsServerSync = true
                self.security.saveSession(pending)
                throw TelefamNetworkError.noInternet
            }
        }
    }

    private func persistSession(_ payload: AuthSessionResponsePayload) async throws -> TelefamCachedSession {
        let hmacKeyHex = await coordinator.cachedKey() ?? security.loadSession()?.deviceHmacKeyHex ?? ""
        let session = TelefamCachedSession(
            accessToken: payload.accessToken,
            refreshToken: payload.refreshToken,
            expiresAtEpochSeconds: Int64(Date().timeIntervalSince1970) + payload.expiresInSeconds,
            deviceHmacKeyHex: hmacKeyHex,
            userId: payload.user.id,
            handle: payload.user.handle,
            displayName: payload.user.displayName,
            bio: payload.user.bio ?? "",
            dateOfBirth: payload.user.dateOfBirth,
            gender: payload.user.gender ?? "PREFER_NOT_TO_SAY",
            countryIso: payload.user.countryIso ?? "KE",
            authProvider: payload.user.authProvider ?? "PHONE",
            phoneVerified: payload.user.phoneVerified ?? false,
            requiresPhoneVerification: payload.user.requiresPhoneVerification ?? false,
            phoneMasked: payload.user.phoneMasked,
            avatarUrl: payload.user.avatarUrl,
            backgroundUrls: payload.user.backgroundUrls ?? [],
            verified: false,
            needsServerSync: false
        )
        security.saveSession(session)
        return session
    }

    private func mergeProfileIntoSession(_ profile: ApiUserProfilePayload, needsServerSync: Bool) {
        guard var current = security.loadSession() else { return }
        current.handle = profile.handle
        current.displayName = profile.displayName
        current.bio = profile.bio ?? ""
        current.dateOfBirth = profile.dateOfBirth
        current.gender = profile.gender ?? "PREFER_NOT_TO_SAY"
        current.countryIso = profile.countryIso ?? current.countryIso
        current.authProvider = profile.authProvider ?? current.authProvider
        current.phoneVerified = profile.phoneVerified ?? current.phoneVerified
        current.requiresPhoneVerification = profile.requiresPhoneVerification ?? current.requiresPhoneVerification
        current.phoneMasked = profile.phoneMasked
        current.avatarUrl = profile.avatarUrl
        current.backgroundUrls = profile.backgroundUrls ?? []
        current.verified = false
        current.needsServerSync = needsServerSync
        security.saveSession(current)
    }

    private func ensureDeviceHmacKey(deviceId: String, tamperFlags: UInt32) async throws -> Data {
        if let cached = await coordinator.cachedKey(), let keyData = cached.data(using: .utf8), !cached.isEmpty {
            return keyData
        }
        if let stored = security.loadSession()?.deviceHmacKeyHex, !stored.isEmpty, let keyData = stored.data(using: .utf8) {
            await coordinator.setCachedKey(stored)
            return keyData
        }
        let nonce = UUID().uuidString.replacingOccurrences(of: "-", with: "")
        let attestation = await security.fetchAppAttestOrDeviceCheckToken(challengeData: Data(nonce.utf8)) ?? ""
        let body = try JSONEncoder().encode(DeviceKeyBootstrapRequestPayload(deviceId: deviceId, platform: "ios"))
        var req = URLRequest(url: baseURL.appendingPathComponent("/api/v1/security/device-key"))
        req.httpMethod = "POST"
        req.httpBody = body
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue(nonce, forHTTPHeaderField: "X-Telefam-Nonce")
        req.setValue("\(tamperFlags)", forHTTPHeaderField: "X-Telefam-Tamper-Flags")
        req.setValue(attestation, forHTTPHeaderField: "X-Telefam-Attestation")

        let (data, response) = try await urlSession.data(for: req)
        guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
            throw TelefamNetworkError.serverError
        }
        let decoded = try JSONDecoder().decode(DeviceKeyBootstrapResponsePayload.self, from: data)
        await coordinator.setCachedKey(decoded.deviceKeyHex)
        return Data(decoded.deviceKeyHex.utf8)
    }

    func sendSignedRequest(
        method: String,
        path: String,
        body: Data = Data(),
        contentType: String = "application/json",
        authenticated: Bool = false,
        riskSignal: Int = 0
    ) async throws -> Data {
        let tamperFlags = TelefamCoreBridge.evaluateTamperRisk()
        guard tamperFlags == 0 else {
            throw TelefamNetworkError.deviceBlocked
        }
        guard isReachable else {
            throw TelefamNetworkError.noInternet
        }

        let deviceId = security.getOrCreateSecureEnclaveDeviceId()
        let deviceHmacKey = try await ensureDeviceHmacKey(deviceId: deviceId, tamperFlags: tamperFlags)

        var accessToken: String?
        if authenticated {
            accessToken = try await refreshSessionIfNeeded(force: false).accessToken
        }

        let signingPath = String(path.split(separator: "?", maxSplits: 1).first ?? Substring(path))
        let requestUrl = URL(string: baseURL.absoluteString.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + path)
            ?? baseURL.appendingPathComponent(signingPath)

        let maxAttempts = (authenticated && method == "GET") ? 2 : 1
        var attempt = 0
        while attempt < maxAttempts {
            attempt += 1
            let timestamp = Int64(Date().timeIntervalSince1970)
            let nonce = UUID().uuidString.replacingOccurrences(of: "-", with: "")
            let bodyHash = Data(SHA256.hash(data: body)).map { String(format: "%02x", $0) }.joined()
            let canonical = "\(method)\n\(signingPath)\n\(timestamp)\n\(nonce)\n\(deviceId)\n\(bodyHash)"

            guard let signature = TelefamCoreBridge.hmacSha256Hex(
                key: deviceHmacKey,
                message: Data(canonical.utf8)
            ) else {
                throw TelefamNetworkError.serverError
            }

            let attestation = await security.fetchAppAttestOrDeviceCheckToken(
                challengeData: Data(nonce.utf8)
            ) ?? ""

            var req = URLRequest(url: requestUrl)
            req.httpMethod = method
            req.httpBody = (method == "GET" || method == "DELETE") ? nil : body
            req.setValue(contentType, forHTTPHeaderField: "Content-Type")
            req.setValue(deviceId, forHTTPHeaderField: "X-Telefam-Device-Id")
            req.setValue("\(timestamp)", forHTTPHeaderField: "X-Telefam-Timestamp")
            req.setValue(nonce, forHTTPHeaderField: "X-Telefam-Nonce")
            req.setValue(signature, forHTTPHeaderField: "X-Telefam-Signature")
            req.setValue("ios", forHTTPHeaderField: "X-Telefam-Platform")
            req.setValue("\(tamperFlags)", forHTTPHeaderField: "X-Telefam-Tamper-Flags")
            req.setValue(attestation, forHTTPHeaderField: "X-Telefam-Attestation")
            if riskSignal != 0 {
                req.setValue("\(riskSignal)", forHTTPHeaderField: "X-Telefam-Risk-Signal")
            }
            if let accessToken {
                req.setValue("Bearer \(accessToken)", forHTTPHeaderField: "Authorization")
            }

            do {
                let (data, response) = try await urlSession.data(for: req)
                guard let http = response as? HTTPURLResponse else {
                    throw TelefamNetworkError.serverError
                }
                switch http.statusCode {
                case 200...299:
                    return data
                case 400:
                    throw TelefamNetworkError.validationRejected
                case 401:
                    if authenticated && attempt == 1 {
                        accessToken = try await refreshSessionIfNeeded(force: true).accessToken
                        continue
                    }
                    throw TelefamNetworkError.unauthorized
                case 403:
                    throw TelefamNetworkError.deviceBlocked
                case 409:
                    throw TelefamNetworkError.usernameTaken
                case 428:
                    if var s = security.loadSession() {
                        s.requiresPhoneVerification = true
                        security.saveSession(s)
                    }
                    throw TelefamNetworkError.phoneVerificationRequired
                case 429:
                    let retry = (try? JSONDecoder().decode(ApiErrorPayload.self, from: data).retryAfterSeconds) ?? 3600
                    throw TelefamNetworkError.rateLimited(retryAfterSeconds: retry)
                default:
                    throw TelefamNetworkError.serverError
                }
            } catch let netErr as TelefamNetworkError {
                throw netErr
            } catch let urlError as URLError {
                if urlError.code == .notConnectedToInternet ||
                    urlError.code == .networkConnectionLost ||
                    urlError.code == .timedOut ||
                    urlError.code == .cannotFindHost {
                    throw TelefamNetworkError.noInternet
                }
                if urlError.code == .serverCertificateUntrusted || urlError.code == .secureConnectionFailed {
                    throw TelefamNetworkError.deviceBlocked
                }
                throw TelefamNetworkError.serverError
            }
        }
        throw TelefamNetworkError.serverError
    }
}
