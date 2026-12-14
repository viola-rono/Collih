import CryptoKit
import DeviceCheck
import Foundation
import Security

#if os(iOS)
import UIKit
#endif

struct TelefamCachedSession: Codable {
    var accessToken: String
    var refreshToken: String
    var expiresAtEpochSeconds: Int64
    var deviceHmacKeyHex: String
    var userId: String
    var handle: String
    var displayName: String
    var bio: String = ""
    var dateOfBirth: String? = nil
    var gender: String = "PREFER_NOT_TO_SAY"
    var countryIso: String = "KE"
    var authProvider: String = "PHONE"
    var phoneVerified: BooleanAlias = false
    var requiresPhoneVerification: BooleanAlias = false
    var phoneMasked: String?
    var avatarUrl: String? = nil
    var backgroundUrls: [String] = []
    var verified: BooleanAlias = false
    var needsServerSync: BooleanAlias
}

typealias BooleanAlias = Bool

struct TelefamPendingUploadItem: Codable, Identifiable {
    enum Kind: String, Codable {
        case avatar = "AVATAR"
        case background = "BACKGROUND"
        case profileEdit = "PROFILE_EDIT"
    }

    enum Status: String, Codable {
        case queued = "QUEUED"
        case uploading = "UPLOADING"
        case waitingPhoneVerify = "WAITING_PHONE_VERIFY"
        case failed = "FAILED"
    }

    let id: String
    let kind: Kind
    var localFilePath: String?
    var slotIndex: Int?
    var payloadJson: String?
    var status: Status
    var progressPercent: Int
    var errorCode: String?
    let createdAtEpochMillis: Int64
}

enum TelefamContactRelationshipState: String, Codable, CaseIterable {
    case none = "NONE"
    case followBack = "FOLLOW_BACK"
    case following = "FOLLOWING"
    case friends = "FRIENDS"
}

enum TelefamContactTabFilter: String, Codable, CaseIterable {
    case all = "ALL"
    case followers = "FOLLOWERS"
    case following = "FOLLOWING"
}

enum TelefamContactSortOption: String, Codable, CaseIterable {
    case defaultOrder = "DEFAULT"
    case mutuals = "MUTUALS"
    case country = "COUNTRY"
    case newest = "NEWEST"

    var label: String {
        switch self {
        case .defaultOrder: return "Default"
        case .mutuals: return "Mutuals"
        case .country: return "Nearby Country"
        case .newest: return "Newest"
        }
    }
}

struct TelefamCountryDirectoryOption: Codable, Identifiable, Hashable {
    let iso: String
    let name: String
    var id: String { iso }
}

struct TelefamContactDirectoryItem: Codable, Identifiable, Equatable {
    let id: String
    let displayName: String
    let handle: String
    let avatarUrl: String?
    let countryIso: String
    let countryName: String
    var relationship: TelefamContactRelationshipState
    var mutualCount: Int
    let suggestionScore: Int
    var updatedAtEpochMillis: Int64
}

struct TelefamContactsPageResponse: Codable {
    let ok: Bool
    let items: [TelefamContactDirectoryItem]
    let page: Int
    let pageSize: Int
    let hasMore: Bool
    let nextPage: Int?
    let syncedAtEpochMillis: Int64
    let availableCountries: [TelefamCountryDirectoryOption]
}

struct TelefamFollowMutationResponse: Codable {
    let ok: Bool
    let targetUserId: String
    let relationship: TelefamContactRelationshipState
    let mutualCount: Int
    let serverTimeEpochMillis: Int64
}

struct TelefamContactsCachePayload: Codable {
    let ownerUserId: String
    var items: [TelefamContactDirectoryItem]
    var availableCountries: [TelefamCountryDirectoryOption]
    var lastSyncedEpochMillis: Int64
}

struct TelefamPendingFollowAction: Codable, Identifiable {
    let targetUserId: String
    let actionType: String // "FOLLOW" | "UNFOLLOW"
    let previousRelationship: TelefamContactRelationshipState
    let optimisticRelationship: TelefamContactRelationshipState
    let createdAtEpochMillis: Int64
    var id: String { targetUserId }
}

struct TelefamNormalizedCropRect {
    let left: CGFloat
    let top: CGFloat
    let right: CGFloat
    let bottom: CGFloat

    static let full = TelefamNormalizedCropRect(left: 0, top: 0, right: 1, bottom: 1)
}

enum TelefamProfileSanitizer {
    private static let disallowedPattern = try! NSRegularExpression(pattern: "[<>\\u{0000}-\\u{001F}\\u{007F}]")
    private static let whitespaceCollapse = try! NSRegularExpression(pattern: "\\s+")
    private static let handleRegex = try! NSRegularExpression(pattern: "^[a-z0-9_]{3,24}$")
    private static let dobRegex = try! NSRegularExpression(pattern: "^\\d{4}-\\d{2}-\\d{2}$")

    static let allowedGenders = ["MALE", "FEMALE", "NON_BINARY", "PREFER_NOT_TO_SAY"]

    static func sanitizeDisplayName(_ raw: String) -> String {
        let stripped = raw.replacingOccurrences(of: disallowedPattern.pattern, with: "", options: .regularExpression)
        let collapsed = stripped.replacingOccurrences(of: whitespaceCollapse.pattern, with: " ", options: .regularExpression)
        return String(collapsed.trimmingCharacters(in: .whitespacesAndNewlines).prefix(50))
    }

    static func sanitizeUsername(_ raw: String) -> String? {
        let normalized = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "@", with: "")
            .lowercased()
        let range = NSRange(normalized.startIndex..<normalized.endIndex, in: normalized)
        return handleRegex.firstMatch(in: normalized, options: [], range: range) != nil ? normalized : nil
    }

    static func sanitizeBio(_ raw: String) -> String {
        let stripped = raw.replacingOccurrences(of: "[<>\\u{0000}-\\u{0008}\\u{000B}-\\u{001F}\\u{007F}]", with: "", options: .regularExpression)
        return String(stripped.trimmingCharacters(in: .whitespacesAndNewlines).prefix(160))
    }

    static func validateDobAge13Plus(_ dobIso: String) -> String? {
        let trimmed = dobIso.trimmingCharacters(in: .whitespacesAndNewlines)
        let range = NSRange(trimmed.startIndex..<trimmed.endIndex, in: trimmed)
        guard dobRegex.firstMatch(in: trimmed, options: [], range: range) != nil else { return nil }

        let parts = trimmed.split(separator: "-").compactMap { Int($0) }
        guard parts.count == 3 else { return nil }
        let (year, month, day) = (parts[0], parts[1], parts[2])
        guard (1900...2100).contains(year), (1...12).contains(month), (1...31).contains(day) else { return nil }

        var utcCal = Calendar(identifier: .gregorian)
        utcCal.timeZone = TimeZone(secondsFromGMT: 0)!
        var comps = DateComponents()
        comps.year = year
        comps.month = month
        comps.day = day
        guard let dobDate = utcCal.date(from: comps) else { return nil }

        let nowComps = utcCal.dateComponents([.year, .month, .day], from: Date())
        guard let today = utcCal.date(from: nowComps),
              let age = utcCal.dateComponents([.year], from: dobDate, to: today).year else {
            return nil
        }
        return (age >= 13 && age <= 120) ? trimmed : nil
    }

    static func isSuspiciousEditPattern(name: String, bio: String) -> Bool {
        let combined = "\(name) \(bio)".lowercased()
        let needles = ["http://", "https://", "<script", "javascript:", "wa.me/", "t.me/", "bit.ly/", "onclick="]
        return needles.contains { combined.contains($0) }
    }
}

#if os(iOS)
enum AppleMediaSanitizer {
    static let maxInputBytes = 15 * 1024 * 1024

    static func detectSafeImageFormat(_ data: Data) -> String? {
        guard data.count >= 12 else { return nil }
        let prefix = String(data: data.prefix(256), encoding: .utf8)?.lowercased() ?? ""
        if prefix.contains("<svg") || prefix.contains("<html") || prefix.contains("<?xml") {
            return nil
        }
        let b = [UInt8](data.prefix(12))
        if b[0] == 0xFF && b[1] == 0xD8 && b[2] == 0xFF { return "JPEG" }
        if b[0] == 0x89 && b[1] == 0x50 && b[2] == 0x4E && b[3] == 0x47 { return "PNG" }
        if b[0] == 0x52 && b[1] == 0x49 && b[2] == 0x46 && b[3] == 0x46 &&
            b[8] == 0x57 && b[9] == 0x45 && b[10] == 0x42 && b[11] == 0x50 {
            return "WEBP"
        }
        if b[4] == 0x66 && b[5] == 0x74 && b[6] == 0x79 && b[7] == 0x70 { return "HEIC" }
        return nil
    }

    static func sanitizeCropAndPersist(
        rawData: Data,
        cropRect: TelefamNormalizedCropRect,
        maxDimension: CGFloat,
        maxOutputBytes: Int
    ) -> (filePath: String, jpegData: Data)? {
        guard !rawData.isEmpty, rawData.count <= maxInputBytes else { return nil }
        guard detectSafeImageFormat(rawData) != nil else { return nil }
        guard let image = UIImage(data: rawData), let cgImage = normalizedCgImage(image) else {
            return nil
        }

        let w = CGFloat(cgImage.width)
        let h = CGFloat(cgImage.height)
        guard w >= 64, h >= 64, w <= 12000, h <= 12000 else { return nil }

        let clampedLeft = min(max(cropRect.left, 0), 0.92)
        let clampedTop = min(max(cropRect.top, 0), 0.92)
        let clampedRight = min(max(cropRect.right, clampedLeft + 0.08), 1)
        let clampedBottom = min(max(cropRect.bottom, clampedTop + 0.08), 1)

        let cropPixelRect = CGRect(
            x: floor(clampedLeft * w),
            y: floor(clampedTop * h),
            width: max(32, floor((clampedRight - clampedLeft) * w)),
            height: max(32, floor((clampedBottom - clampedTop) * h))
        )
        guard let cropped = cgImage.cropping(to: cropPixelRect) else { return nil }

        let longest = max(CGFloat(cropped.width), CGFloat(cropped.height))
        let scale = longest > maxDimension ? (maxDimension / longest) : 1.0
        let targetSize = CGSize(
            width: max(64, floor(CGFloat(cropped.width) * scale)),
            height: max(64, floor(CGFloat(cropped.height) * scale))
        )

        // Render onto a fresh opaque bitmap to strip all EXIF, GPS, IPTC, XMP metadata
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        let cleanImage = UIGraphicsImageRenderer(size: targetSize, format: format).image { _ in
            UIImage(cgImage: cropped).draw(in: CGRect(origin: .zero, size: targetSize))
        }

        var encoded: Data?
        for quality in stride(from: 0.88, through: 0.50, by: -0.08) {
            if let jpeg = cleanImage.jpegData(compressionQuality: quality), jpeg.count <= maxOutputBytes {
                encoded = jpeg
                break
            }
        }
        guard let finalJpeg = encoded else { return nil }

        let dir = FileManager.default
            .urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("telefam_media_staging", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let dest = dir.appendingPathComponent("tf_\(UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased()).jpg")
        do {
            try finalJpeg.write(to: dest, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            return (dest.path, finalJpeg)
        } catch {
            return nil
        }
    }

    private static func normalizedCgImage(_ image: UIImage) -> CGImage? {
        if image.imageOrientation == .up, let cg = image.cgImage {
            return cg
        }
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        let normalized = UIGraphicsImageRenderer(size: image.size, format: format).image { _ in
            image.draw(in: CGRect(origin: .zero, size: image.size))
        }
        return normalized.cgImage
    }
}
#endif

final class AppleSecurityManager: NSObject, URLSessionDelegate {
    private let service = "com.telefam.company.app.vault"
    private let sessionAccount = "telefam_session_v1"
    private let queueAccount = "telefam_upload_queue_v1"
    private let contactsCacheAccount = "telefam_contacts_cache_v1"
    private let pendingFollowsAccount = "telefam_pending_follows_v1"
    private let enclaveTag = "com.telefam.company.app.secure_enclave_identity".data(using: .utf8)!

    // SPKI SHA-256 certificate pins for production TLS pinning
    private let pinnedSpkiHashes: Set<String> = [
        "47DEQpj8HBSa+/TImW+5JCeuQeRkm5NMpJWZG3hSuFU=",
        "YLh1dUR9y6Kja30RrAn7JKnbQG/uEtLMkBgFF2Fuihg="
    ]

    func evaluateStrictTamperGate() -> Bool {
        TelefamCoreBridge.evaluateTamperRisk() == 0
    }

    func getOrCreateSecureEnclaveDeviceId() -> String {
        let query: [String: Any] = [
            kSecClass as String: kSecClassKey,
            kSecAttrApplicationTag as String: enclaveTag,
            kSecAttrKeyType as String: kSecAttrKeyTypeECSECPrimeRandom,
            kSecReturnRef as String: true
        ]
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        var privateKey: SecKey?
        if status == errSecSuccess, let key = item {
            privateKey = (key as! SecKey)
        } else {
            var accessError: Unmanaged<CFError>?
            let access = SecAccessControlCreateWithFlags(
                kCFAllocatorDefault,
                kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
                [.privateKeyUsage],
                &accessError
            )
            var attrs: [String: Any] = [
                kSecAttrKeyType as String: kSecAttrKeyTypeECSECPrimeRandom,
                kSecAttrKeySizeInBits as String: 256,
                kSecPrivateKeyAttrs as String: [
                    kSecAttrIsPermanent as String: true,
                    kSecAttrApplicationTag as String: enclaveTag,
                    kSecAttrAccessControl as String: access as Any
                ]
            ]
            #if !targetEnvironment(simulator)
            attrs[kSecAttrTokenID as String] = kSecAttrTokenIDSecureEnclave
            #endif
            privateKey = SecKeyCreateRandomKey(attrs as CFDictionary, nil)
        }

        if let pk = privateKey,
           let pub = SecKeyCopyPublicKey(pk),
           let pubData = SecKeyCopyExternalRepresentation(pub, nil) as Data? {
            let digest = SHA256.hash(data: pubData)
            let hex = digest.map { String(format: "%02x", $0) }.joined()
            return "ios_\(hex.prefix(32))"
        }
        return "ios_\(UUID().uuidString.replacingOccurrences(of: "-", with: "").prefix(32))"
    }

    func fetchAppAttestOrDeviceCheckToken(challengeData: Data) async -> String? {
        #if os(iOS)
        if #available(iOS 14.0, *), DCAppAttestService.shared.isSupported {
            do {
                let keyId = try await DCAppAttestService.shared.generateKey()
                let hash = Data(SHA256.hash(data: challengeData))
                let attestation = try await DCAppAttestService.shared.attestKey(keyId, clientDataHash: hash)
                return "appattest:\(attestation.base64EncodedString())"
            } catch {
                // Fall back to DeviceCheck token if App Attest key generation is unavailable
            }
        }
        if DCDevice.current.isSupported {
            return await withCheckedContinuation { continuation in
                DCDevice.current.generateToken { data, _ in
                    if let data {
                        continuation.resume(returning: "devicecheck:\(data.base64EncodedString())")
                    } else {
                        continuation.resume(returning: nil)
                    }
                }
            }
        }
        #endif
        return nil
    }

    func saveSession(_ session: TelefamCachedSession) {
        guard let encoded = try? JSONEncoder().encode(session) else { return }
        saveKeychainBlob(encoded, account: sessionAccount)
    }

    func loadSession() -> TelefamCachedSession? {
        guard let data = loadKeychainBlob(account: sessionAccount) else { return nil }
        return try? JSONDecoder().decode(TelefamCachedSession.self, from: data)
    }

    func clearSession() {
        deleteKeychainBlob(account: sessionAccount)
        deleteKeychainBlob(account: queueAccount)
        deleteKeychainBlob(account: contactsCacheAccount)
        deleteKeychainBlob(account: pendingFollowsAccount)
    }

    func loadPendingUploads() -> [TelefamPendingUploadItem] {
        guard let data = loadKeychainBlob(account: queueAccount) else { return [] }
        return (try? JSONDecoder().decode([TelefamPendingUploadItem].self, from: data)) ?? []
    }

    func savePendingUploads(_ items: [TelefamPendingUploadItem]) {
        guard let encoded = try? JSONEncoder().encode(items) else { return }
        saveKeychainBlob(encoded, account: queueAccount)
    }

    func loadContactsCache(for ownerUserId: String) -> TelefamContactsCachePayload? {
        guard let data = loadKeychainBlob(account: contactsCacheAccount),
              let decoded = try? JSONDecoder().decode(TelefamContactsCachePayload.self, from: data),
              decoded.ownerUserId == ownerUserId else {
            return nil
        }
        return decoded
    }

    func saveContactsCache(_ cache: TelefamContactsCachePayload) {
        guard let encoded = try? JSONEncoder().encode(cache) else { return }
        saveKeychainBlob(encoded, account: contactsCacheAccount)
    }

    func loadPendingFollowActions() -> [TelefamPendingFollowAction] {
        guard let data = loadKeychainBlob(account: pendingFollowsAccount) else { return [] }
        return ((try? JSONDecoder().decode([TelefamPendingFollowAction].self, from: data)) ?? [])
            .sorted { $0.createdAtEpochMillis < $1.createdAtEpochMillis }
    }

    func savePendingFollowActions(_ actions: [TelefamPendingFollowAction]) {
        guard let encoded = try? JSONEncoder().encode(actions) else { return }
        saveKeychainBlob(encoded, account: pendingFollowsAccount)
    }

    private func saveKeychainBlob(_ data: Data, account: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account
        ]
        SecItemDelete(query as CFDictionary)
        var attrs = query
        attrs[kSecValueData as String] = data
        attrs[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(attrs as CFDictionary, nil)
    }

    private func loadKeychainBlob(account: String) -> Data? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        var item: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &item) == errSecSuccess,
              let data = item as? Data else {
            return nil
        }
        return data
    }

    private func deleteKeychainBlob(account: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account
        ]
        SecItemDelete(query as CFDictionary)
    }

    func urlSession(
        _ session: URLSession,
        didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) {
        guard challenge.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust,
              let trust = challenge.protectionSpace.serverTrust else {
            completionHandler(.cancelAuthenticationChallenge, nil)
            return
        }
        var secResult: CFError?
        guard SecTrustEvaluateWithError(trust, &secResult),
              let chain = SecTrustCopyCertificateChain(trust) as? [SecCertificate] else {
            completionHandler(.cancelAuthenticationChallenge, nil)
            return
        }
        for cert in chain {
            if let key = SecCertificateCopyKey(cert),
               let spki = spkiDerData(for: key) {
                let hash = Data(SHA256.hash(data: spki)).base64EncodedString()
                if pinnedSpkiHashes.contains(hash) {
                    completionHandler(.useCredential, URLCredential(trust: trust))
                    return
                }
            }
        }
        completionHandler(.cancelAuthenticationChallenge, nil)
    }

    private func spkiDerData(for publicKey: SecKey) -> Data? {
        guard let rawKey = SecKeyCopyExternalRepresentation(publicKey, nil) as Data?,
              let attrs = SecKeyCopyAttributes(publicKey) as? [CFString: Any],
              let keyType = attrs[kSecAttrKeyType] as? String,
              let keySize = attrs[kSecAttrKeySizeInBits] as? Int else {
            return nil
        }

        let header: [UInt8]
        switch (keyType, keySize) {
        case (kSecAttrKeyTypeECSECPrimeRandom as String, 256):
            header = [
                0x30, 0x59, 0x30, 0x13, 0x06, 0x07, 0x2A, 0x86, 0x48, 0xCE, 0x3D, 0x02, 0x01,
                0x06, 0x08, 0x2A, 0x86, 0x48, 0xCE, 0x3D, 0x03, 0x01, 0x07, 0x03, 0x42, 0x00
            ]
        case (kSecAttrKeyTypeECSECPrimeRandom as String, 384):
            header = [
                0x30, 0x76, 0x30, 0x10, 0x06, 0x07, 0x2A, 0x86, 0x48, 0xCE, 0x3D, 0x02, 0x01,
                0x06, 0x05, 0x2B, 0x81, 0x04, 0x00, 0x22, 0x03, 0x62, 0x00
            ]
        case (kSecAttrKeyTypeRSA as String, 2048):
            header = [
                0x30, 0x82, 0x01, 0x22, 0x30, 0x0D, 0x06, 0x09, 0x2A, 0x86, 0x48, 0x86, 0xF7,
                0x0D, 0x01, 0x01, 0x01, 0x05, 0x00, 0x03, 0x82, 0x01, 0x0F, 0x00
            ]
        case (kSecAttrKeyTypeRSA as String, 4096):
            header = [
                0x30, 0x82, 0x02, 0x22, 0x30, 0x0D, 0x06, 0x09, 0x2A, 0x86, 0x48, 0x86, 0xF7,
                0x0D, 0x01, 0x01, 0x01, 0x05, 0x00, 0x03, 0x82, 0x02, 0x0F, 0x00
            ]
        default:
            return rawKey
        }
        var spki = Data(header)
        spki.append(rawKey)
        return spki
    }
}
