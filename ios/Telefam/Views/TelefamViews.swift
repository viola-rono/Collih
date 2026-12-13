import AuthenticationServices
import PhotosUI
import SwiftUI

struct TelefamCountryEntry: Identifiable, Hashable {
    let iso: String
    let dialCode: String
    let name: String
    let flag: String
    var id: String { iso }

    static let all: [TelefamCountryEntry] = [
        TelefamCountryEntry(iso: "KE", dialCode: "+254", name: "Kenya", flag: "🇰🇪"),
        TelefamCountryEntry(iso: "UG", dialCode: "+256", name: "Uganda", flag: "🇺🇬"),
        TelefamCountryEntry(iso: "TZ", dialCode: "+255", name: "Tanzania", flag: "🇹🇿"),
        TelefamCountryEntry(iso: "RW", dialCode: "+250", name: "Rwanda", flag: "🇷🇼"),
        TelefamCountryEntry(iso: "NG", dialCode: "+234", name: "Nigeria", flag: "🇳🇬"),
        TelefamCountryEntry(iso: "ZA", dialCode: "+27", name: "South Africa", flag: "🇿🇦"),
        TelefamCountryEntry(iso: "ET", dialCode: "+251", name: "Ethiopia", flag: "🇪🇹"),
        TelefamCountryEntry(iso: "GH", dialCode: "+233", name: "Ghana", flag: "🇬🇭"),
        TelefamCountryEntry(iso: "US", dialCode: "+1", name: "United States", flag: "🇺🇸"),
        TelefamCountryEntry(iso: "GB", dialCode: "+44", name: "United Kingdom", flag: "🇬🇧"),
        TelefamCountryEntry(iso: "CA", dialCode: "+1", name: "Canada", flag: "🇨🇦"),
        TelefamCountryEntry(iso: "IN", dialCode: "+91", name: "India", flag: "🇮🇳"),
        TelefamCountryEntry(iso: "DE", dialCode: "+49", name: "Germany", flag: "🇩🇪"),
        TelefamCountryEntry(iso: "FR", dialCode: "+33", name: "France", flag: "🇫🇷"),
        TelefamCountryEntry(iso: "AE", dialCode: "+971", name: "United Arab Emirates", flag: "🇦🇪"),
        TelefamCountryEntry(iso: "BR", dialCode: "+55", name: "Brazil", flag: "🇧🇷")
    ]

    static func byIso(_ iso: String?) -> TelefamCountryEntry {
        let code = iso?.trimmingCharacters(in: .whitespacesAndNewlines).uppercased() ?? "KE"
        return all.first { $0.iso == code } ?? all[0]
    }
}

@MainActor
final class TelefamAuthViewModel: NSObject, ObservableObject, ASWebAuthenticationPresentationContextProviding {
    let securityManager = AppleSecurityManager()
    lazy var apiClient = TelefamApiClient(security: securityManager)

    @Published var isTampered = false
    @Published var isAuthenticated = false
    @Published var isOfflineCached = false
    @Published var session: TelefamCachedSession?
    @Published var pendingUploads: [TelefamPendingUploadItem] = []

    @Published var showingOtp = false
    @Published var isBusy = false
    @Published var phoneInput = ""
    @Published var selectedDialCode = "+254"
    @Published var selectedIso = "KE"
    @Published var formattedPhone = ""
    @Published var otpCode = ""
    @Published var countdownSeconds = 0
    @Published var errorBanner: String?

    @Published var isSavingProfile = false
    @Published var profileEditError: String?
    @Published var challengeOtpSentPhone: String?
    @Published var challengeCountdown = 0
    @Published var challengeBusy = false
    @Published var challengeError: String?
    @Published var challengePhoneNumber = ""
    @Published var challengeOtpCode = ""
    @Published var challengeCountry = TelefamCountryEntry.byIso(Locale.current.region?.identifier)

    private var countdownTask: Task<Void, Never>?
    private var challengeCountdownTask: Task<Void, Never>?
    private var webAuthSession: ASWebAuthenticationSession?

    override init() {
        super.init()
        let detected = TelefamCountryEntry.byIso(Locale.current.region?.identifier)
        selectedIso = detected.iso
        selectedDialCode = detected.dialCode
        challengeCountry = detected

        apiClient.onConnectivityRestored = { [weak self] in
            Task { @MainActor in
                await self?.syncInBackground()
            }
        }
    }

    func bootstrap() {
        isTampered = !securityManager.evaluateStrictTamperGate()
        guard !isTampered else { return }

        pendingUploads = securityManager.loadPendingUploads()
        if let cached = securityManager.loadSession() {
            session = cached
            isAuthenticated = true
            isOfflineCached = !apiClient.hasConnectivity()
            formattedPhone = cached.phoneMasked ?? ""
            challengeCountry = TelefamCountryEntry.byIso(cached.countryIso)
            Task { await syncInBackground() }
        }
    }

    func syncInBackground() async {
        guard securityManager.evaluateStrictTamperGate() else {
            isTampered = true
            return
        }
        guard securityManager.loadSession() != nil else { return }
        await flushPendingQueue()
        do {
            let overview = try await apiClient.fetchHomeOverview()
            refreshLocalSessionState()
            if overview.user.requiresPhoneVerification == true {
                refreshLocalSessionState()
            }
            isOfflineCached = false
        } catch TelefamNetworkError.unauthorized {
            securityManager.clearSession()
            session = nil
            pendingUploads = []
            isAuthenticated = false
        } catch TelefamNetworkError.deviceBlocked {
            isTampered = true
        } catch {
            isOfflineCached = true
        }
    }

    func sendOtp(isResend: Bool = false) {
        guard !isBusy, (!isResend || countdownSeconds == 0) else { return }
        errorBanner = nil
        isBusy = true
        Task {
            defer { isBusy = false }
            do {
                let res = try await apiClient.sendOtp(
                    countryIso: selectedIso,
                    dialCode: selectedDialCode,
                    phoneNumber: phoneInput
                )
                formattedPhone = res.formattedPhone
                if isResend { otpCode = "" }
                showingOtp = true
                startCountdown(seconds: res.resendCooldownSeconds)
            } catch let netErr as TelefamNetworkError {
                if case .deviceBlocked = netErr { isTampered = true }
                if case .rateLimited(let sec) = netErr { startCountdown(seconds: sec) }
                errorBanner = netErr.userMessage
            } catch {
                errorBanner = "Error has occurred, try again"
            }
        }
    }

    func verifyOtp() {
        guard !isBusy, otpCode.count == 6 else { return }
        errorBanner = nil
        isBusy = true
        Task {
            defer { isBusy = false }
            do {
                let saved = try await apiClient.verifyOtp(
                    countryIso: selectedIso,
                    dialCode: selectedDialCode,
                    phoneNumber: phoneInput,
                    code: otpCode
                )
                countdownTask?.cancel()
                otpCode = ""
                session = saved
                challengeCountry = TelefamCountryEntry.byIso(saved.countryIso)
                isAuthenticated = true
                isOfflineCached = false
            } catch let netErr as TelefamNetworkError {
                if case .deviceBlocked = netErr { isTampered = true }
                errorBanner = netErr.userMessage
            } catch {
                errorBanner = "Error has occurred, try again"
            }
        }
    }

    func signInWithGoogle() {
        guard !isBusy else { return }
        let nonce = UUID().uuidString.replacingOccurrences(of: "-", with: "")
        let detectedIso = Locale.current.region?.identifier.uppercased() ?? selectedIso
        guard let clientId = Bundle.main.object(forInfoDictionaryKey: "TELEFAM_GOOGLE_CLIENT_ID") as? String,
              !clientId.isEmpty,
              let authURL = URL(
                string: "https://accounts.google.com/o/oauth2/v2/auth?response_type=id_token&client_id=\(clientId)&redirect_uri=com.telefam.company.app:/oauth2redirect&scope=openid%20profile%20email&nonce=\(nonce)"
              ) else {
            errorBanner = "Error has occurred, try again"
            return
        }

        isBusy = true
        errorBanner = nil
        webAuthSession = ASWebAuthenticationSession(
            url: authURL,
            callbackURLScheme: "com.telefam.company.app"
        ) { [weak self] callbackURL, _ in
            Task { @MainActor in
                guard let self else { return }
                guard let fragment = callbackURL?.fragment,
                      let token = fragment.split(separator: "&")
                          .first(where: { $0.hasPrefix("id_token=") })?
                          .replacingOccurrences(of: "id_token=", with: "") else {
                    self.isBusy = false
                    self.errorBanner = "Error has occurred, try again"
                    return
                }
                do {
                    let saved = try await self.apiClient.verifyGoogleSignIn(
                        idToken: token,
                        nonce: nonce,
                        suggestedCountryIso: detectedIso
                    )
                    self.session = saved
                    self.challengeCountry = TelefamCountryEntry.byIso(saved.countryIso)
                    self.isAuthenticated = true
                    self.isOfflineCached = false
                } catch let netErr as TelefamNetworkError {
                    if case .deviceBlocked = netErr { self.isTampered = true }
                    self.errorBanner = netErr.userMessage
                } catch {
                    self.errorBanner = "Error has occurred, try again"
                }
                self.isBusy = false
            }
        }
        webAuthSession?.presentationContextProvider = self
        webAuthSession?.prefersEphemeralWebBrowserSession = true
        webAuthSession?.start()
    }

    func enqueueAndUploadMedia(rawData: Data, cropRect: TelefamNormalizedCropRect, isAvatar: Bool, slotIndex: Int?) {
        let maxDim: CGFloat = isAvatar ? 1024 : 1920
        let maxOut = isAvatar ? 2 * 1024 * 1024 : 3 * 1024 * 1024
        guard let processed = AppleMediaSanitizer.sanitizeCropAndPersist(
            rawData: rawData,
            cropRect: cropRect,
            maxDimension: maxDim,
            maxOutputBytes: maxOut
        ) else { return }

        if var current = securityManager.loadSession() {
            if isAvatar {
                current.avatarUrl = processed.filePath
            } else {
                var bgs = current.backgroundUrls
                if let idx = slotIndex, idx < bgs.count {
                    bgs[idx] = processed.filePath
                } else if bgs.count < 5 {
                    bgs.append(processed.filePath)
                } else {
                    bgs[slotIndex ?? 0] = processed.filePath
                }
                current.backgroundUrls = bgs
            }
            current.needsServerSync = true
            securityManager.saveSession(current)
            session = current
        }

        let item = TelefamPendingUploadItem(
            id: UUID().uuidString,
            kind: isAvatar ? .avatar : .background,
            localFilePath: processed.filePath,
            slotIndex: slotIndex,
            payloadJson: nil,
            status: .queued,
            progressPercent: 10,
            errorCode: nil,
            createdAtEpochMillis: Int64(Date().timeIntervalSince1970 * 1000)
        )
        var list = securityManager.loadPendingUploads()
        list.append(item)
        securityManager.savePendingUploads(list)
        pendingUploads = list
        Task { await flushPendingQueue() }
    }

    func saveProfileEdit(
        displayName: String,
        handle: String,
        bio: String,
        dobIso: String,
        gender: String,
        countryIso: String,
        onCompleted: @escaping (Bool) -> Void
    ) {
        guard !isSavingProfile else { return }
        let cleanName = TelefamProfileSanitizer.sanitizeDisplayName(displayName)
        guard let cleanHandle = TelefamProfileSanitizer.sanitizeUsername(handle),
              cleanName.count >= 2,
              let cleanDob = TelefamProfileSanitizer.validateDobAge13Plus(dobIso) else {
            profileEditError = "Error has occurred, try again"
            onCompleted(false)
            return
        }
        let cleanBio = TelefamProfileSanitizer.sanitizeBio(bio)
        let cleanGender = TelefamProfileSanitizer.allowedGenders.contains(gender) ? gender : "PREFER_NOT_TO_SAY"
        let cleanCountry = TelefamCountryEntry.byIso(countryIso).iso
        let suspicious = (session?.authProvider == "GOOGLE" && session?.phoneVerified == false) &&
            TelefamProfileSanitizer.isSuspiciousEditPattern(name: cleanName, bio: cleanBio)

        if suspicious, var s = securityManager.loadSession() {
            s.requiresPhoneVerification = true
            securityManager.saveSession(s)
            session = s
        }

        if var current = securityManager.loadSession() {
            current.displayName = cleanName
            current.handle = cleanHandle
            current.bio = cleanBio
            current.dateOfBirth = cleanDob
            current.gender = cleanGender
            current.countryIso = cleanCountry
            current.needsServerSync = true
            securityManager.saveSession(current)
            session = current
        }

        let payload = UpdateProfileRequestPayload(
            displayName: cleanName,
            handle: cleanHandle,
            bio: cleanBio,
            dateOfBirth: cleanDob,
            gender: cleanGender,
            countryIso: cleanCountry
        )

        isSavingProfile = true
        profileEditError = nil
        Task {
            defer { isSavingProfile = false }
            do {
                _ = try await apiClient.updateProfile(payload, riskSignal: suspicious ? 1 : 0)
                refreshLocalSessionState()
                onCompleted(true)
            } catch TelefamNetworkError.usernameTaken {
                profileEditError = "Username unavailable"
                onCompleted(false)
            } catch TelefamNetworkError.phoneVerificationRequired {
                refreshLocalSessionState()
                queueOfflineProfileEdit(payload, waitingPhoneVerify: true)
                onCompleted(false)
            } catch TelefamNetworkError.noInternet {
                queueOfflineProfileEdit(payload, waitingPhoneVerify: false)
                onCompleted(true)
            } catch {
                profileEditError = "Error has occurred, try again"
                onCompleted(false)
            }
        }
    }

    func deleteBackgroundSlot(_ slot: Int) {
        if var current = securityManager.loadSession(), slot >= 0, slot < current.backgroundUrls.count {
            current.backgroundUrls.remove(at: slot)
            securityManager.saveSession(current)
            session = current
        }
        Task {
            _ = try? await apiClient.deleteBackground(slotIndex: slot)
            refreshLocalSessionState()
        }
    }

    func retryPendingUploads() {
        var list = securityManager.loadPendingUploads()
        for idx in list.indices {
            list[idx].status = .queued
            list[idx].errorCode = nil
        }
        securityManager.savePendingUploads(list)
        pendingUploads = list
        Task { await flushPendingQueue() }
    }

    func dismissPendingUpload(id: String) {
        var list = securityManager.loadPendingUploads()
        list.removeAll { $0.id == id }
        securityManager.savePendingUploads(list)
        pendingUploads = list
    }

    func flushPendingQueue() async {
        var list = securityManager.loadPendingUploads().sorted { $0.createdAtEpochMillis < $1.createdAtEpochMillis }
        guard !list.isEmpty, apiClient.hasConnectivity() else { return }

        for item in list {
            if item.status == .waitingPhoneVerify { continue }
            guard let idx = list.firstIndex(where: { $0.id == item.id }) else { continue }
            list[idx].status = .uploading
            list[idx].progressPercent = 40
            securityManager.savePendingUploads(list)
            pendingUploads = list

            do {
                switch item.kind {
                case .avatar:
                    if let path = item.localFilePath, let data = try? Data(contentsOf: URL(fileURLWithPath: path)) {
                        _ = try await apiClient.uploadAvatar(jpegData: data)
                        try? FileManager.default.removeItem(atPath: path)
                    }
                case .background:
                    if let path = item.localFilePath, let data = try? Data(contentsOf: URL(fileURLWithPath: path)) {
                        _ = try await apiClient.uploadBackground(jpegData: data, slotIndex: item.slotIndex)
                        try? FileManager.default.removeItem(atPath: path)
                    }
                case .profileEdit:
                    if let json = item.payloadJson?.data(using: .utf8),
                       let payload = try? JSONDecoder().decode(UpdateProfileRequestPayload.self, from: json) {
                        _ = try await apiClient.updateProfile(payload)
                    }
                }
                list.removeAll { $0.id == item.id }
                securityManager.savePendingUploads(list)
                pendingUploads = list
                refreshLocalSessionState()
            } catch TelefamNetworkError.phoneVerificationRequired {
                if let i = list.firstIndex(where: { $0.id == item.id }) {
                    list[i].status = .waitingPhoneVerify
                    list[i].errorCode = "PHONE_VERIFICATION_REQUIRED"
                }
                securityManager.savePendingUploads(list)
                pendingUploads = list
                refreshLocalSessionState()
            } catch TelefamNetworkError.noInternet {
                if let i = list.firstIndex(where: { $0.id == item.id }) {
                    list[i].status = .queued
                    list[i].errorCode = "NO_INTERNET"
                }
                securityManager.savePendingUploads(list)
                pendingUploads = list
                break
            } catch {
                if let i = list.firstIndex(where: { $0.id == item.id }) {
                    list[i].status = .failed
                    list[i].errorCode = "REQUEST_ERROR"
                }
                securityManager.savePendingUploads(list)
                pendingUploads = list
            }
        }
    }

    func sendPhoneChallengeOtp() {
        guard !challengeBusy else { return }
        challengeError = nil
        challengeBusy = true
        Task {
            defer { challengeBusy = false }
            do {
                let res = try await apiClient.sendPhoneLinkOtp(
                    countryIso: challengeCountry.iso,
                    dialCode: challengeCountry.dialCode,
                    phoneNumber: challengePhoneNumber
                )
                challengeOtpSentPhone = res.formattedPhone
                challengeOtpCode = ""
                startChallengeCountdown(seconds: res.resendCooldownSeconds)
            } catch let netErr as TelefamNetworkError {
                challengeError = netErr.userMessage
            } catch {
                challengeError = "Error has occurred, try again"
            }
        }
    }

    func verifyPhoneChallengeOtp(onVerified: @escaping () -> Void) {
        guard !challengeBusy, challengeOtpCode.count == 6 else { return }
        challengeError = nil
        challengeBusy = true
        Task {
            defer { challengeBusy = false }
            do {
                _ = try await apiClient.verifyPhoneLinkOtp(
                    countryIso: challengeCountry.iso,
                    dialCode: challengeCountry.dialCode,
                    phoneNumber: challengePhoneNumber,
                    code: challengeOtpCode
                )
                challengeCountdownTask?.cancel()
                challengeOtpSentPhone = nil
                challengePhoneNumber = ""
                challengeOtpCode = ""
                var list = securityManager.loadPendingUploads()
                for idx in list.indices where list[idx].status == .waitingPhoneVerify {
                    list[idx].status = .queued
                    list[idx].errorCode = nil
                }
                securityManager.savePendingUploads(list)
                pendingUploads = list
                refreshLocalSessionState()
                await flushPendingQueue()
                onVerified()
            } catch let netErr as TelefamNetworkError {
                challengeError = netErr.userMessage
            } catch {
                challengeError = "Error has occurred, try again"
            }
        }
    }

    func logout() {
        Task {
            await apiClient.logout()
            session = nil
            pendingUploads = []
            isAuthenticated = false
            showingOtp = false
            otpCode = ""
        }
    }

    private func queueOfflineProfileEdit(_ payload: UpdateProfileRequestPayload, waitingPhoneVerify: Bool) {
        guard let encoded = try? String(data: JSONEncoder().encode(payload), encoding: .utf8) else { return }
        var list = securityManager.loadPendingUploads()
        list.removeAll { $0.kind == .profileEdit }
        list.append(
            TelefamPendingUploadItem(
                id: UUID().uuidString,
                kind: .profileEdit,
                localFilePath: nil,
                slotIndex: nil,
                payloadJson: encoded,
                status: waitingPhoneVerify ? .waitingPhoneVerify : .queued,
                progressPercent: 10,
                errorCode: waitingPhoneVerify ? "PHONE_VERIFICATION_REQUIRED" : "NO_INTERNET",
                createdAtEpochMillis: Int64(Date().timeIntervalSince1970 * 1000)
            )
        )
        securityManager.savePendingUploads(list)
        pendingUploads = list
    }

    private func refreshLocalSessionState() {
        session = securityManager.loadSession()
    }

    private func startCountdown(seconds: Int) {
        countdownTask?.cancel()
        countdownSeconds = max(0, seconds)
        guard countdownSeconds > 0 else { return }
        countdownTask = Task {
            while countdownSeconds > 0, !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                if countdownSeconds > 0 { countdownSeconds -= 1 }
            }
        }
    }

    private func startChallengeCountdown(seconds: Int) {
        challengeCountdownTask?.cancel()
        challengeCountdown = max(0, seconds)
        guard challengeCountdown > 0 else { return }
        challengeCountdownTask = Task {
            while challengeCountdown > 0, !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                if challengeCountdown > 0 { challengeCountdown -= 1 }
            }
        }
    }

    nonisolated func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        ASPresentationAnchor()
    }
}

struct TelefamRootView: View {
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.scenePhase) private var scenePhase
    @StateObject private var vm = TelefamAuthViewModel()

    var body: some View {
        Group {
            if vm.isTampered {
                VStack(spacing: 14) {
                    Image(systemName: "exclamationmark.shield.fill")
                        .font(.system(size: 44))
                        .foregroundStyle(TelefamPalette.crimsonPrimary)
                    Text("Device Security")
                        .font(.custom("Inter-Bold", size: 22))
                    Text("Access restricted on modified devices.")
                        .font(.custom("Inter-Regular", size: 15))
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                }
                .padding(24)
            } else if vm.isAuthenticated {
                TelefamAdaptiveHomeView(
                    vm: vm,
                    useSidebar: horizontalSizeClass == .regular
                )
            } else if vm.showingOtp {
                TelefamOtpView(
                    formattedPhone: vm.formattedPhone.isEmpty ? "\(vm.selectedDialCode) \(vm.phoneInput)" : vm.formattedPhone,
                    otpCode: $vm.otpCode,
                    countdownSeconds: $vm.countdownSeconds,
                    isBusy: vm.isBusy,
                    errorBanner: vm.errorBanner,
                    onVerify: { vm.verifyOtp() },
                    onResend: { vm.sendOtp(isResend: true) },
                    onChangePhone: {
                        vm.otpCode = ""
                        vm.showingOtp = false
                    }
                )
            } else {
                TelefamPhoneAuthView(
                    selectedDialCode: $vm.selectedDialCode,
                    selectedIso: $vm.selectedIso,
                    phoneInput: $vm.phoneInput,
                    isBusy: vm.isBusy,
                    errorBanner: vm.errorBanner,
                    onSendOtp: { vm.sendOtp(isResend: false) },
                    onGoogleSignIn: { vm.signInWithGoogle() }
                )
            }
        }
        .onAppear { vm.bootstrap() }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active {
                Task { await vm.syncInBackground() }
            }
        }
    }
}

struct TelefamPhoneAuthView: View {
    @Environment(\.colorScheme) private var scheme
    @Binding var selectedDialCode: String
    @Binding var selectedIso: String
    @Binding var phoneInput: String
    let isBusy: Bool
    let errorBanner: String?
    let onSendOtp: () -> Void
    let onGoogleSignIn: () -> Void

    private var isPhoneValid: Bool {
        TelefamCoreBridge.validateAndFormatPhone(
            isoCountry: selectedIso,
            dialCode: selectedDialCode,
            rawNumber: phoneInput
        ) != nil
    }

    var body: some View {
        ZStack {
            TelefamPalette.authBackground(for: scheme).ignoresSafeArea()
            ScrollView {
                VStack(spacing: 18) {
                    TelefamBadgeLogo3D()
                    HStack(spacing: 0) {
                        Text("Tele").font(.custom("Inter-Bold", size: 34))
                        Text("fam").font(.custom("Inter-Bold", size: 34)).foregroundStyle(TelefamPalette.crimsonPrimary)
                    }
                    Text("Connect • Learn • Grow")
                        .font(.custom("Inter-Medium", size: 13))
                        .foregroundStyle(.secondary)

                    Text("Join our developer community\nand be part of something bigger!")
                        .font(.custom("Inter-Bold", size: 17))
                        .multilineTextAlignment(.center)

                    VStack(spacing: 16) {
                        HStack(spacing: 12) {
                            Circle()
                                .fill(TelefamPalette.crimsonPrimary)
                                .frame(width: 42, height: 42)
                                .overlay(Image(systemName: "phone.fill").foregroundStyle(.white))
                            VStack(alignment: .leading, spacing: 2) {
                                Text("Enter Your Phone Number")
                                    .font(.custom("Inter-Bold", size: 16))
                                Text("We'll send a verification code to your number")
                                    .font(.custom("Inter-Regular", size: 12))
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                        }

                        HStack(spacing: 10) {
                            Menu {
                                ForEach(TelefamCountryEntry.all) { c in
                                    Button("\(c.flag) \(c.name) (\(c.dialCode))") {
                                        selectedIso = c.iso
                                        selectedDialCode = c.dialCode
                                    }
                                }
                            } label: {
                                Text("\(TelefamCountryEntry.byIso(selectedIso).flag) \(selectedDialCode)")
                                    .font(.custom("Inter-SemiBold", size: 15))
                                    .padding(.horizontal, 14)
                                    .frame(height: 50)
                                    .background(Color.secondary.opacity(0.1))
                                    .clipShape(RoundedRectangle(cornerRadius: 14))
                            }

                            TextField("Phone number", text: $phoneInput)
                                .keyboardType(.phonePad)
                                .padding(.horizontal, 14)
                                .frame(height: 50)
                                .background(Color.secondary.opacity(0.1))
                                .clipShape(RoundedRectangle(cornerRadius: 14))
                        }

                        if let errorBanner {
                            Text(errorBanner)
                                .font(.custom("Inter-Medium", size: 13))
                                .foregroundStyle(TelefamPalette.crimsonPrimary)
                        }

                        Button(action: onSendOtp) {
                            HStack {
                                Text("Send OTP").font(.custom("Inter-Bold", size: 16))
                                Image(systemName: "paperplane.fill")
                            }
                            .foregroundStyle(.white)
                            .frame(maxWidth: .infinity, minHeight: 50)
                            .background(TelefamPalette.crimsonPrimary.opacity((isPhoneValid && !isBusy) ? 1 : 0.45))
                            .clipShape(Capsule())
                        }
                        .disabled(!isPhoneValid || isBusy)

                        Text("OR").font(.custom("Inter-SemiBold", size: 12)).foregroundStyle(.secondary)

                        Button(action: onGoogleSignIn) {
                            Text("Continue with Google")
                                .font(.custom("Inter-SemiBold", size: 15))
                                .frame(maxWidth: .infinity, minHeight: 48)
                                .overlay(Capsule().stroke(TelefamPalette.crimsonPrimary.opacity(0.75), lineWidth: 1.25))
                        }
                        .disabled(isBusy)
                    }
                    .padding(20)
                    .background(TelefamPalette.cardSurface(for: scheme))
                    .clipShape(RoundedRectangle(cornerRadius: 24))
                    .shadow(color: .black.opacity(0.08), radius: 14, y: 6)
                }
                .frame(maxWidth: 460)
                .padding(24)
            }
        }
    }
}

struct TelefamOtpView: View {
    @Environment(\.colorScheme) private var scheme
    let formattedPhone: String
    @Binding var otpCode: String
    @Binding var countdownSeconds: Int
    let isBusy: Bool
    let errorBanner: String?
    let onVerify: () -> Void
    let onResend: () -> Void
    let onChangePhone: () -> Void

    var body: some View {
        ZStack {
            TelefamPalette.authBackground(for: scheme).ignoresSafeArea()
            VStack(spacing: 20) {
                TelefamBadgeLogo3D()
                Text("We've sent a verification code to")
                    .font(.custom("Inter-SemiBold", size: 16))
                Text(formattedPhone)
                    .font(.custom("Inter-Bold", size: 22))
                    .foregroundStyle(TelefamPalette.crimsonPrimary)

                TextField("••••••", text: $otpCode)
                    .keyboardType(.numberPad)
                    .multilineTextAlignment(.center)
                    .font(.custom("Inter-Bold", size: 24))
                    .frame(height: 54)
                    .background(TelefamPalette.cardSurface(for: scheme))
                    .clipShape(RoundedRectangle(cornerRadius: 14))

                if let errorBanner {
                    Text(errorBanner)
                        .font(.custom("Inter-Medium", size: 13))
                        .foregroundStyle(TelefamPalette.crimsonPrimary)
                }

                Button(action: onVerify) {
                    HStack {
                        Text("Verify OTP").font(.custom("Inter-Bold", size: 16))
                        Image(systemName: "checkmark")
                    }
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity, minHeight: 50)
                    .background(TelefamPalette.crimsonPrimary)
                    .clipShape(Capsule())
                }
                .disabled(otpCode.count != 6 || isBusy)

                if countdownSeconds > 0 {
                    Text(String(format: "Resend code in %02d:%02d", countdownSeconds / 60, countdownSeconds % 60))
                        .font(.custom("Inter-SemiBold", size: 14))
                        .foregroundStyle(.secondary)
                } else {
                    Button("Resend code", action: onResend)
                        .font(.custom("Inter-SemiBold", size: 14))
                        .foregroundStyle(TelefamPalette.crimsonPrimary)
                        .disabled(isBusy)
                }

                Button("Change phone number", action: onChangePhone)
                    .font(.custom("Inter-SemiBold", size: 15))
                    .foregroundStyle(TelefamPalette.crimsonPrimary)

                HStack(spacing: 10) {
                    Image(systemName: "checkmark.shield.fill")
                        .font(.system(size: 26))
                        .foregroundStyle(TelefamPalette.crimsonPrimary)
                    Text("Your information is secure\nand never shared.")
                        .font(.custom("Inter-Regular", size: 13))
                        .foregroundStyle(.secondary)
                }
            }
            .frame(maxWidth: 440)
            .padding(24)
        }
    }
}

struct TelefamAdaptiveHomeView: View {
    @Environment(\.colorScheme) private var scheme
    @ObservedObject var vm: TelefamAuthViewModel
    let useSidebar: Bool

    @State private var activeTab: String = "Home"
    @State private var comingSoonTitle: String?
    @State private var showEditProfile = false
    @State private var showPhoneLinkScreen = false

    private var mandatoryChallengeRequired: Bool {
        vm.session?.authProvider == "GOOGLE" &&
            vm.session?.phoneVerified == false &&
            vm.session?.requiresPhoneVerification == true
    }

    var body: some View {
        ZStack {
            TelefamPalette.homeBackground(for: scheme).ignoresSafeArea()
            HStack(spacing: 0) {
                if useSidebar {
                    VStack(spacing: 22) {
                        TelefamBadgeLogo3D(size: 40, cornerRadius: 11)
                        SidebarButton(icon: "house.fill", label: "Home") { activeTab = "Home" }
                        SidebarButton(icon: "film", label: "Reels") { comingSoonTitle = "Reels" }
                        SidebarButton(icon: "plus.circle.fill", label: "Post") { comingSoonTitle = "Post" }
                        SidebarButton(icon: "message", label: "Chats") { comingSoonTitle = "Chats" }
                        Button {
                            activeTab = "Profile"
                        } label: {
                            VStack(spacing: 4) {
                                TelefamOwnerAvatarThumbnail(
                                    url: vm.apiClient.resolveMediaUrl(vm.session?.avatarUrl),
                                    size: 26
                                )
                                Text("Profile").font(.caption2)
                            }
                        }
                        Spacer()
                    }
                    .padding(14)
                    .background(TelefamPalette.cardSurface(for: scheme))
                }

                VStack(spacing: 0) {
                    if activeTab == "Profile", let profile = vm.session {
                        TelefamOwnerProfileView(
                            vm: vm,
                            profile: profile,
                            onEditProfile: { showEditProfile = true }
                        )
                    } else {
                        HStack {
                            if !useSidebar {
                                TelefamBadgeLogo3D(size: 36, cornerRadius: 10)
                            }
                            Text("Tele").font(.custom("Inter-Bold", size: 22)) +
                            Text("fam").font(.custom("Inter-Bold", size: 22)).foregroundColor(TelefamPalette.crimsonPrimary)
                            Spacer()
                            Button(action: { comingSoonTitle = "Search" }) { Image(systemName: "magnifyingglass") }
                            Button(action: { comingSoonTitle = "Notifications" }) { Image(systemName: "bell") }
                            Button(action: { comingSoonTitle = "Contacts" }) { Image(systemName: "person.2") }
                        }
                        .padding()

                        ScrollView {
                            VStack(spacing: 14) {
                                ScrollView(.horizontal, showsIndicators: false) {
                                    HStack(spacing: 10) {
                                        ForEach(0..<4, id: \.self) { idx in
                                            RoundedRectangle(cornerRadius: 16)
                                                .fill(TelefamPalette.cardSurface(for: scheme))
                                                .frame(width: 92, height: 140)
                                                .overlay(Text(idx == 0 ? "Add\nStory" : "Coming Soon").font(.caption))
                                        }
                                    }
                                    .padding(.horizontal)
                                }
                                ForEach(0..<3, id: \.self) { _ in
                                    RoundedRectangle(cornerRadius: 18)
                                        .fill(TelefamPalette.cardSurface(for: scheme))
                                        .frame(height: 190)
                                        .overlay(Text("Coming Soon").foregroundStyle(.secondary))
                                        .padding(.horizontal)
                                }
                            }
                        }
                    }

                    if !useSidebar {
                        HStack {
                            Spacer()
                            Button { activeTab = "Home" } label: {
                                VStack { Image(systemName: "house.fill"); Text("Home").font(.caption2) }
                            }
                            .foregroundStyle(activeTab == "Home" ? TelefamPalette.crimsonPrimary : .secondary)
                            Spacer()
                            Button { comingSoonTitle = "Reels" } label: {
                                VStack { Image(systemName: "film"); Text("Reels").font(.caption2) }
                            }
                            Spacer()
                            Button { comingSoonTitle = "Post" } label: {
                                Circle().fill(TelefamPalette.crimsonPrimary).frame(width: 44, height: 44)
                                    .overlay(Image(systemName: "plus").foregroundStyle(.white))
                            }
                            Spacer()
                            Button { comingSoonTitle = "Chats" } label: {
                                VStack { Image(systemName: "message"); Text("Chats").font(.caption2) }
                            }
                            Spacer()
                            Button { activeTab = "Profile" } label: {
                                VStack(spacing: 2) {
                                    TelefamOwnerAvatarThumbnail(
                                        url: vm.apiClient.resolveMediaUrl(vm.session?.avatarUrl),
                                        size: 24,
                                        isSelected: activeTab == "Profile"
                                    )
                                    Text("Profile").font(.caption2)
                                }
                            }
                            .foregroundStyle(activeTab == "Profile" ? TelefamPalette.crimsonPrimary : .secondary)
                            Spacer()
                        }
                        .padding(.vertical, 10)
                        .background(TelefamPalette.cardSurface(for: scheme))
                    }
                }
            }
        }
        .sheet(item: Binding(
            get: { comingSoonTitle.map { ComingSoonItem(id: $0) } },
            set: { comingSoonTitle = $0?.id }
        )) { item in
            VStack(spacing: 14) {
                Text(item.id).font(.headline)
                Text("Coming Soon").foregroundStyle(TelefamPalette.crimsonPrimary)
            }
            .padding(24)
        }
        .sheet(isPresented: $showEditProfile) {
            if let profile = vm.session {
                TelefamEditProfileSheet(
                    vm: vm,
                    profile: profile,
                    onChangePhone: {
                        showEditProfile = false
                        showPhoneLinkScreen = true
                    },
                    onDismiss: { showEditProfile = false }
                )
            }
        }
        .sheet(isPresented: $showPhoneLinkScreen) {
            TelefamPhoneChallengeSheet(
                vm: vm,
                allowDismiss: true,
                onDismiss: { showPhoneLinkScreen = false }
            )
        }
        .fullScreenCover(isPresented: Binding(
            get: { mandatoryChallengeRequired },
            set: { _ in }
        )) {
            TelefamPhoneChallengeSheet(
                vm: vm,
                allowDismiss: false,
                onDismiss: {}
            )
            .interactiveDismissDisabled(true)
        }
    }
}

private struct SidebarButton: View {
    let icon: String
    let label: String
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            VStack(spacing: 4) {
                Image(systemName: icon).font(.system(size: 20))
                Text(label).font(.caption2)
            }
        }
    }
}

private struct ComingSoonItem: Identifiable {
    let id: String
}
