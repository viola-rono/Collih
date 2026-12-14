import Foundation
#if canImport(FirebaseCore)
import FirebaseCore
#endif
#if canImport(FirebaseAuth)
import FirebaseAuth
#endif

enum FirebaseClientAuthError: Error {
    case noInternet
    case rateLimited
    case failed
}

final class FirebaseAuthCoordinator {
    private let restSession: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 15
        config.timeoutIntervalForResource = 30
        return URLSession(configuration: config)
    }()

    private var cachedRestIdToken: String?

    private var webApiKey: String? {
        if let infoKey = Bundle.main.object(forInfoDictionaryKey: "TELEFAM_FIREBASE_WEB_API_KEY") as? String,
           !infoKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return infoKey.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        if let envKey = ProcessInfo.processInfo.environment["TELEFAM_FIREBASE_WEB_API_KEY"],
           !envKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return envKey.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return nil
    }

    private func configureFirebaseIfAvailable() -> Bool {
        #if canImport(FirebaseCore) && canImport(FirebaseAuth)
        if FirebaseApp.app() == nil {
            if Bundle.main.path(forResource: "GoogleService-Info", ofType: "plist") != nil {
                FirebaseApp.configure()
            } else {
                return false
            }
        }
        return FirebaseApp.app() != nil
        #else
        return false
        #endif
    }

    func startPhoneVerification(e164Phone: String) async throws -> String {
        #if canImport(FirebaseAuth)
        if configureFirebaseIfAvailable() {
            return try await withCheckedThrowingContinuation { continuation in
                PhoneAuthProvider.provider().verifyPhoneNumber(e164Phone, uiDelegate: nil) { verificationId, error in
                    if let error {
                        continuation.resume(throwing: self.mapFirebaseError(error))
                        return
                    }
                    guard let verificationId, !verificationId.isEmpty else {
                        continuation.resume(throwing: FirebaseClientAuthError.failed)
                        return
                    }
                    continuation.resume(returning: verificationId)
                }
            }
        }
        #endif

        guard let apiKey = webApiKey else {
            throw FirebaseClientAuthError.failed
        }
        let body = try JSONSerialization.data(withJSONObject: ["phoneNumber": e164Phone])
        let json = try await postIdentityToolkit(endpoint: "accounts:sendVerificationCode", apiKey: apiKey, body: body)
        guard let sessionInfo = json["sessionInfo"] as? String, !sessionInfo.isEmpty else {
            throw FirebaseClientAuthError.failed
        }
        return sessionInfo
    }

    func signInWithPhoneCode(verificationId: String, smsCode: String) async throws -> String {
        #if canImport(FirebaseAuth)
        if configureFirebaseIfAvailable() {
            let credential = PhoneAuthProvider.provider().credential(withVerificationID: verificationId, verificationCode: smsCode)
            let authResult = try await signInWithSdkCredential(credential)
            let idToken = try await fetchFreshIdToken(user: authResult.user)
            return idToken
        }
        #endif

        guard let apiKey = webApiKey else {
            throw FirebaseClientAuthError.failed
        }
        let body = try JSONSerialization.data(withJSONObject: [
            "sessionInfo": verificationId,
            "code": smsCode
        ])
        let json = try await postIdentityToolkit(endpoint: "accounts:signInWithPhoneNumber", apiKey: apiKey, body: body)
        guard let idToken = json["idToken"] as? String, !idToken.isEmpty else {
            throw FirebaseClientAuthError.failed
        }
        cachedRestIdToken = idToken
        return idToken
    }

    func signInWithGoogle(googleIdToken: String, accessToken: String? = nil) async throws -> String {
        #if canImport(FirebaseAuth)
        if configureFirebaseIfAvailable() {
            let credential = GoogleAuthProvider.credential(
                withIDToken: googleIdToken,
                accessToken: accessToken ?? ""
            )
            let authResult = try await signInWithSdkCredential(credential)
            return try await fetchFreshIdToken(user: authResult.user)
        }
        #endif

        guard let apiKey = webApiKey else {
            throw FirebaseClientAuthError.failed
        }
        let body = try JSONSerialization.data(withJSONObject: [
            "postBody": "id_token=\(googleIdToken)&providerId=google.com",
            "requestUri": "https://telefam.company",
            "returnIdpCredential": true,
            "returnSecureToken": true
        ])
        let json = try await postIdentityToolkit(endpoint: "accounts:signInWithIdp", apiKey: apiKey, body: body)
        guard let idToken = json["idToken"] as? String, !idToken.isEmpty else {
            throw FirebaseClientAuthError.failed
        }
        cachedRestIdToken = idToken
        return idToken
    }

    func linkPhoneCodeToCurrentUser(verificationId: String, smsCode: String) async throws -> String {
        #if canImport(FirebaseAuth)
        if configureFirebaseIfAvailable() {
            let credential = PhoneAuthProvider.provider().credential(withVerificationID: verificationId, verificationCode: smsCode)
            guard let currentUser = Auth.auth().currentUser else {
                let authResult = try await signInWithSdkCredential(credential)
                return try await fetchFreshIdToken(user: authResult.user)
            }
            if currentUser.phoneNumber?.isEmpty != false {
                try await linkSdkCredential(user: currentUser, credential: credential)
            } else {
                try await updateSdkPhoneNumber(user: currentUser, credential: credential)
            }
            return try await fetchFreshIdToken(user: currentUser)
        }
        #endif

        guard let apiKey = webApiKey else {
            throw FirebaseClientAuthError.failed
        }
        var payload: [String: Any] = [
            "sessionInfo": verificationId,
            "code": smsCode
        ]
        if let cachedRestIdToken, !cachedRestIdToken.isEmpty {
            payload["idToken"] = cachedRestIdToken
        }
        let body = try JSONSerialization.data(withJSONObject: payload)
        let json = try await postIdentityToolkit(endpoint: "accounts:signInWithPhoneNumber", apiKey: apiKey, body: body)
        guard let idToken = json["idToken"] as? String, !idToken.isEmpty else {
            throw FirebaseClientAuthError.failed
        }
        cachedRestIdToken = idToken
        return idToken
    }

    func signOut() {
        cachedRestIdToken = nil
        #if canImport(FirebaseAuth)
        if configureFirebaseIfAvailable() {
            try? Auth.auth().signOut()
        }
        #endif
    }

    #if canImport(FirebaseAuth)
    private func signInWithSdkCredential(_ credential: AuthCredential) async throws -> AuthDataResult {
        try await withCheckedThrowingContinuation { continuation in
            Auth.auth().signIn(with: credential) { result, error in
                if let error {
                    continuation.resume(throwing: self.mapFirebaseError(error))
                    return
                }
                guard let result else {
                    continuation.resume(throwing: FirebaseClientAuthError.failed)
                    return
                }
                continuation.resume(returning: result)
            }
        }
    }

    private func linkSdkCredential(user: User, credential: AuthCredential) async throws {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            user.link(with: credential) { _, error in
                if let error {
                    continuation.resume(throwing: self.mapFirebaseError(error))
                } else {
                    continuation.resume()
                }
            }
        }
    }

    private func updateSdkPhoneNumber(user: User, credential: PhoneAuthCredential) async throws {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            user.updatePhoneNumber(credential) { error in
                if let error {
                    continuation.resume(throwing: self.mapFirebaseError(error))
                } else {
                    continuation.resume()
                }
            }
        }
    }

    private func fetchFreshIdToken(user: User) async throws -> String {
        try await withCheckedThrowingContinuation { continuation in
            user.getIDTokenForcingRefresh(true) { token, error in
                if let error {
                    continuation.resume(throwing: self.mapFirebaseError(error))
                    return
                }
                guard let token, !token.isEmpty else {
                    continuation.resume(throwing: FirebaseClientAuthError.failed)
                    return
                }
                continuation.resume(returning: token)
            }
        }
    }

    private func mapFirebaseError(_ error: Error) -> FirebaseClientAuthError {
        let ns = error as NSError
        if ns.domain == AuthErrorDomain, let code = AuthErrorCode.Code(rawValue: ns.code) {
            switch code {
            case .networkError:
                return .noInternet
            case .tooManyRequests, .quotaExceeded:
                return .rateLimited
            default:
                return .failed
            }
        }
        return .failed
    }
    #endif

    private func postIdentityToolkit(endpoint: String, apiKey: String, body: Data) async throws -> [String: Any] {
        guard let url = URL(string: "https://identitytoolkit.googleapis.com/v1/\(endpoint)?key=\(apiKey)") else {
            throw FirebaseClientAuthError.failed
        }
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.httpBody = body
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")

        do {
            let (data, response) = try await restSession.data(for: request)
            guard let http = response as? HTTPURLResponse else {
                throw FirebaseClientAuthError.failed
            }
            if http.statusCode == 429 {
                throw FirebaseClientAuthError.rateLimited
            }
            guard (200...299).contains(http.statusCode),
                  let parsed = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                throw FirebaseClientAuthError.failed
            }
            return parsed
        } catch let err as FirebaseClientAuthError {
            throw err
        } catch let urlErr as URLError {
            if urlErr.code == .notConnectedToInternet ||
                urlErr.code == .networkConnectionLost ||
                urlErr.code == .timedOut ||
                urlErr.code == .cannotFindHost {
                throw FirebaseClientAuthError.noInternet
            }
            throw FirebaseClientAuthError.failed
        } catch {
            throw FirebaseClientAuthError.failed
        }
    }
}
