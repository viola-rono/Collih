import PhotosUI
import SwiftUI

struct TelefamOwnerAvatarThumbnail: View {
    let url: URL?
    let size: CGFloat
    var isSelected: Bool = false

    var body: some View {
        Group {
            if let url {
                AsyncImage(url: url) { phase in
                    switch phase {
                    case .success(let image):
                        image.resizable().scaledToFill()
                    default:
                        placeholder
                    }
                }
            } else {
                placeholder
            }
        }
        .frame(width: size, height: size)
        .clipShape(Circle())
        .overlay(
            Circle().stroke(isSelected ? TelefamPalette.crimsonPrimary : .clear, lineWidth: 2)
        )
    }

    private var placeholder: some View {
        Circle()
            .fill(TelefamPalette.crimsonPrimary.opacity(0.16))
            .overlay(
                Image(systemName: "person.fill")
                    .font(.system(size: size * 0.5))
                    .foregroundStyle(TelefamPalette.crimsonPrimary)
            )
    }
}

private struct TelefamCropRequest: Identifiable {
    let id = UUID()
    let data: Data
    let image: UIImage
    let isAvatar: Bool
    let slotIndex: Int?
}

struct TelefamOwnerProfileView: View {
    @Environment(\.colorScheme) private var scheme
    @ObservedObject var vm: TelefamAuthViewModel
    let profile: TelefamCachedSession
    let onEditProfile: () -> Void

    @State private var activeBgIndex = 0
    @State private var selectedFilter = 0
    @State private var showSettingsSheet = false
    @State private var showBgManager = false
    @State private var targetBgSlot: Int? = nil

    @State private var avatarPickerItem: PhotosPickerItem?
    @State private var bgPickerItem: PhotosPickerItem?
    @State private var activeCropRequest: TelefamCropRequest?

    private let bgTimer = Timer.publish(every: 5, on: .main, in: .common).autoconnect()
    private let filters = ["Posts", "Reposts", "Locked", "Saved"]

    private var resolvedBackgrounds: [URL] {
        profile.backgroundUrls.compactMap { vm.apiClient.resolveMediaUrl($0) }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                // Hero wave banner + 5-second crossfade background carousel
                ZStack(alignment: .bottomLeading) {
                    ZStack(alignment: .topTrailing) {
                        ZStack {
                            if resolvedBackgrounds.isEmpty {
                                LinearGradient(
                                    colors: [TelefamPalette.crimsonPrimary, TelefamPalette.crimsonDeep],
                                    startPoint: .topLeading,
                                    endPoint: .bottomTrailing
                                )
                            } else {
                                let safeIndex = activeBgIndex % resolvedBackgrounds.count
                                AsyncImage(url: resolvedBackgrounds[safeIndex]) { phase in
                                    if case .success(let image) = phase {
                                        image.resizable().scaledToFill()
                                    } else {
                                        LinearGradient(
                                            colors: [TelefamPalette.crimsonPrimary, TelefamPalette.crimsonDeep],
                                            startPoint: .topLeading,
                                            endPoint: .bottomTrailing
                                        )
                                    }
                                }
                                .id(safeIndex)
                                .transition(.opacity)
                                .animation(.easeInOut(duration: 0.7), value: activeBgIndex)
                            }
                        }
                        .frame(height: 196)
                        .clipped()

                        if resolvedBackgrounds.count > 1 {
                            HStack(spacing: 5) {
                                ForEach(0..<resolvedBackgrounds.count, id: \.self) { idx in
                                    Circle()
                                        .fill(idx == (activeBgIndex % resolvedBackgrounds.count) ? .white : .white.opacity(0.45))
                                        .frame(width: 6, height: 6)
                                }
                            }
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(.black.opacity(0.42))
                            .clipShape(Capsule())
                            .padding(14)
                        }

                        Button {
                            showBgManager = true
                        } label: {
                            HStack(spacing: 6) {
                                Image(systemName: "camera")
                                Text("Change\nBackground")
                                    .font(.custom("Inter-Medium", size: 11))
                                    .multilineTextAlignment(.leading)
                            }
                            .foregroundStyle(.white)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .background(.black.opacity(0.5))
                            .clipShape(RoundedRectangle(cornerRadius: 14))
                        }
                        .padding(.top, 132)
                        .padding(.trailing, 14)
                    }

                    HStack(alignment: .bottom) {
                        ZStack(alignment: .bottomTrailing) {
                            TelefamOwnerAvatarThumbnail(
                                url: vm.apiClient.resolveMediaUrl(profile.avatarUrl),
                                size: 112
                            )
                            .padding(4)
                            .background(TelefamPalette.homeBackground(for: scheme))
                            .clipShape(Circle())
                            .shadow(color: .black.opacity(0.18), radius: 8, y: 4)

                            PhotosPicker(selection: $avatarPickerItem, matching: .images) {
                                Circle()
                                    .fill(TelefamPalette.cardSurface(for: scheme))
                                    .frame(width: 36, height: 36)
                                    .shadow(radius: 4)
                                    .overlay(Image(systemName: "camera").font(.system(size: 14)).foregroundStyle(.primary))
                            }
                        }

                        Spacer()

                        HStack(spacing: 8) {
                            Button(action: onEditProfile) {
                                Label("Edit Profile", systemImage: "pencil")
                                    .font(.custom("Inter-SemiBold", size: 13))
                                    .padding(.horizontal, 12)
                                    .frame(height: 36)
                                    .background(TelefamPalette.cardSurface(for: scheme))
                                    .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)

                            Button { showSettingsSheet = true } label: {
                                Label("Settings", systemImage: "gearshape")
                                    .font(.custom("Inter-SemiBold", size: 13))
                                    .padding(.horizontal, 12)
                                    .frame(height: 36)
                                    .background(TelefamPalette.cardSurface(for: scheme))
                                    .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                        .padding(.bottom, 6)
                    }
                    .padding(.horizontal, 16)
                    .offset(y: 44)
                }
                .padding(.bottom, 54)

                // Upload progress & retry status banner
                if !vm.pendingUploads.isEmpty {
                    VStack(spacing: 8) {
                        ForEach(vm.pendingUploads) { item in
                            HStack(spacing: 10) {
                                ProgressView(value: Double(item.progressPercent), total: 100)
                                    .tint(TelefamPalette.crimsonPrimary)
                                Text("\(item.kind.rawValue) • \(item.status == .failed ? "Error" : "\(item.progressPercent)%")")
                                    .font(.custom("Inter-SemiBold", size: 12))
                                if item.status == .failed || item.status == .queued {
                                    Button("Retry") { vm.retryPendingUploads() }
                                        .font(.custom("Inter-Bold", size: 12))
                                        .foregroundStyle(TelefamPalette.crimsonPrimary)
                                }
                                Button("Dismiss") { vm.dismissPendingUpload(id: item.id) }
                                    .font(.custom("Inter-Medium", size: 12))
                                    .foregroundStyle(.secondary)
                            }
                            .padding(10)
                            .background(TelefamPalette.cardSurface(for: scheme))
                            .clipShape(RoundedRectangle(cornerRadius: 12))
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.bottom, 10)
                }

                // Identity (NO verification badge)
                VStack(alignment: .leading, spacing: 4) {
                    Text(profile.displayName)
                        .font(.custom("Inter-Bold", size: 22))
                    Text("@\(profile.handle)")
                        .font(.custom("Inter-Medium", size: 14))
                        .foregroundStyle(.secondary)

                    let countryFlag = TelefamCountryEntry.byIso(profile.countryIso).flag
                    HStack(alignment: .top, spacing: 8) {
                        Text("“")
                            .font(.custom("Inter-Bold", size: 22))
                            .foregroundStyle(.secondary)
                        Text((profile.bio.isEmpty ? "Telefam User" : profile.bio) + " \(countryFlag)")
                            .font(.custom("Inter-Regular", size: 14))
                    }
                    .padding(.top, 4)
                }
                .padding(.horizontal, 16)

                // Followers / Following (Coming Soon) + Share Profile
                HStack(spacing: 12) {
                    VStack(spacing: 2) {
                        Text("Coming Soon").font(.custom("Inter-Bold", size: 13)).foregroundStyle(TelefamPalette.crimsonPrimary)
                        Text("Followers").font(.custom("Inter-Medium", size: 12)).foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity)

                    Divider().frame(height: 30)

                    VStack(spacing: 2) {
                        Text("Coming Soon").font(.custom("Inter-Bold", size: 13)).foregroundStyle(TelefamPalette.crimsonPrimary)
                        Text("Following").font(.custom("Inter-Medium", size: 12)).foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity)

                    ShareLink(item: URL(string: "https://telefam.company/@\(profile.handle)")!) {
                        HStack(spacing: 6) {
                            Image(systemName: "square.and.arrow.up")
                            Text("Share Profile").font(.custom("Inter-SemiBold", size: 14))
                        }
                        .foregroundStyle(.white)
                        .padding(.horizontal, 16)
                        .frame(height: 44)
                        .background(TelefamPalette.crimsonPrimary)
                        .clipShape(Capsule())
                    }
                }
                .padding(16)

                // Filter tabs + 3-column Coming Soon grid
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(filters.indices, id: \.self) { idx in
                            Button { selectedFilter = idx } label: {
                                Text(filters[idx])
                                    .font(.custom("Inter-SemiBold", size: 13))
                                    .foregroundStyle(selectedFilter == idx ? .white : .primary)
                                    .padding(.horizontal, 14)
                                    .frame(height: 36)
                                    .background(selectedFilter == idx ? TelefamPalette.crimsonPrimary : TelefamPalette.cardSurface(for: scheme))
                                    .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 16)
                }

                LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible()), GridItem(.flexible())], spacing: 6) {
                    ForEach(0..<6, id: \.self) { _ in
                        RoundedRectangle(cornerRadius: 12)
                            .fill(TelefamPalette.cardSurface(for: scheme))
                            .aspectRatio(0.95, contentMode: .fit)
                            .overlay(
                                Text("Coming Soon")
                                    .font(.custom("Inter-Medium", size: 11))
                                    .foregroundStyle(.secondary)
                            )
                    }
                }
                .padding(16)
            }
        }
        .onReceive(bgTimer) { _ in
            if resolvedBackgrounds.count > 1 {
                activeBgIndex = (activeBgIndex + 1) % resolvedBackgrounds.count
            }
        }
        .onChange(of: avatarPickerItem) { _, item in
            guard let item else { return }
            Task {
                if let data = try? await item.loadTransferable(type: Data.self),
                   let img = UIImage(data: data) {
                    activeCropRequest = TelefamCropRequest(data: data, image: img, isAvatar: true, slotIndex: nil)
                }
                avatarPickerItem = nil
            }
        }
        .onChange(of: bgPickerItem) { _, item in
            guard let item else { return }
            Task {
                if let data = try? await item.loadTransferable(type: Data.self),
                   let img = UIImage(data: data) {
                    activeCropRequest = TelefamCropRequest(data: data, image: img, isAvatar: false, slotIndex: targetBgSlot)
                }
                bgPickerItem = nil
            }
        }
        .sheet(item: $activeCropRequest) { req in
            TelefamImageCropperSheet(
                image: req.image,
                aspectRatio: req.isAvatar ? 1.0 : (16.0 / 9.0),
                onConfirm: { rect in
                    vm.enqueueAndUploadMedia(rawData: req.data, cropRect: rect, isAvatar: req.isAvatar, slotIndex: req.slotIndex)
                    activeCropRequest = nil
                },
                onCancel: { activeCropRequest = nil }
            )
        }
        .sheet(isPresented: $showBgManager) {
            TelefamBackgroundManagerSheet(
                backgroundUrls: resolvedBackgrounds,
                onPickSlot: { slot in
                    targetBgSlot = slot
                    showBgManager = false
                },
                onDeleteSlot: { slot in vm.deleteBackgroundSlot(slot) }
            )
            .overlay(
                PhotosPicker(selection: $bgPickerItem, matching: .images) {
                    Text("Add Photo").font(.custom("Inter-Bold", size: 15)).padding()
                }
                .frame(maxHeight: .infinity, alignment: .bottom)
            )
        }
        .sheet(isPresented: $showSettingsSheet) {
            VStack(spacing: 16) {
                Text("Settings").font(.custom("Inter-Bold", size: 18))
                Text("Coming Soon").font(.custom("Inter-SemiBold", size: 15)).foregroundStyle(TelefamPalette.crimsonPrimary)
                Button("Log Out") {
                    showSettingsSheet = false
                    vm.logout()
                }
                .foregroundStyle(.white)
                .frame(maxWidth: .infinity, minHeight: 46)
                .background(TelefamPalette.crimsonPrimary)
                .clipShape(Capsule())
            }
            .padding(24)
        }
    }
}

struct TelefamBackgroundManagerSheet: View {
    let backgroundUrls: [URL]
    let onPickSlot: (Int?) -> Void
    let onDeleteSlot: (Int) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("Background (\(backgroundUrls.count)/5)").font(.custom("Inter-Bold", size: 18))
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 10) {
                    ForEach(backgroundUrls.indices, id: \.self) { idx in
                        ZStack(alignment: .topTrailing) {
                            AsyncImage(url: backgroundUrls[idx]) { phase in
                                if case .success(let img) = phase { img.resizable().scaledToFill() }
                                else { Color.secondary.opacity(0.2) }
                            }
                            .frame(width: 112, height: 84)
                            .clipShape(RoundedRectangle(cornerRadius: 12))
                            .onTapGesture { onPickSlot(idx) }

                            Button { onDeleteSlot(idx) } label: {
                                Image(systemName: "trash.fill")
                                    .font(.caption)
                                    .foregroundStyle(.white)
                                    .padding(6)
                                    .background(.black.opacity(0.6))
                                    .clipShape(Circle())
                            }
                            .padding(4)
                        }
                    }
                }
            }
            Spacer()
        }
        .padding(24)
    }
}

struct TelefamImageCropperSheet: View {
    let image: UIImage
    let aspectRatio: CGFloat
    let onConfirm: (TelefamNormalizedCropRect) -> Void
    let onCancel: () -> Void

    @State private var scale: CGFloat = 1.0
    @State private var offset: CGSize = .zero

    var body: some View {
        VStack(spacing: 16) {
            HStack {
                Button("Cancel", action: onCancel)
                Spacer()
                Text("Crop Photo").font(.custom("Inter-Bold", size: 17))
                Spacer()
                Button("Save") {
                    let zoom = max(1.0, scale)
                    let half = 0.5 / zoom
                    let dx = min(max(-offset.width / 320.0, -(0.5 - half)), (0.5 - half))
                    let dy = min(max(-offset.height / 320.0, -(0.5 - half)), (0.5 - half))
                    onConfirm(
                        TelefamNormalizedCropRect(
                            left: max(0, 0.5 + dx - half),
                            top: max(0, 0.5 + dy - half),
                            right: min(1, 0.5 + dx + half),
                            bottom: min(1, 0.5 + dy + half)
                        )
                    )
                }
                .font(.custom("Inter-Bold", size: 16))
                .foregroundStyle(TelefamPalette.crimsonPrimary)
            }
            .padding(.horizontal)

            GeometryReader { geo in
                let boxW = min(geo.size.width - 32, 320)
                let boxH = boxW / aspectRatio
                ZStack {
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFill()
                        .scaleEffect(scale)
                        .offset(offset)
                        .frame(width: boxW, height: boxH)
                        .clipShape(RoundedRectangle(cornerRadius: 18))
                        .gesture(
                            DragGesture()
                                .onChanged { value in offset = value.translation }
                        )
                        .gesture(
                            MagnificationGesture()
                                .onChanged { value in scale = min(max(value, 1.0), 4.0) }
                        )
                    RoundedRectangle(cornerRadius: 18)
                        .stroke(.white, lineWidth: 2)
                        .frame(width: boxW, height: boxH)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .padding(.top, 16)
    }
}

struct TelefamEditProfileSheet: View {
    @ObservedObject var vm: TelefamAuthViewModel
    let profile: TelefamCachedSession
    let onChangePhone: () -> Void
    let onDismiss: () -> Void

    @State private var displayName: String = ""
    @State private var handle: String = ""
    @State private var bio: String = ""
    @State private var dobDate: Date = Calendar.current.date(byAdding: .year, value: -18, to: Date()) ?? Date()
    @State private var gender: String = "PREFER_NOT_TO_SAY"
    @State private var countryIso: String = "KE"

    private var dobIsoString: String {
        let fmt = DateFormatter()
        fmt.calendar = Calendar(identifier: .gregorian)
        fmt.timeZone = TimeZone(secondsFromGMT: 0)
        fmt.dateFormat = "yyyy-MM-dd"
        return fmt.string(from: dobDate)
    }

    private var ageValid: Bool {
        TelefamProfileSanitizer.validateDobAge13Plus(dobIsoString) != nil
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("Profile") {
                    TextField("Name", text: $displayName)
                    TextField("Username", text: $handle)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    TextField("Bio", text: $bio, axis: .vertical)
                        .lineLimit(2...4)
                }

                Section("Details") {
                    DatePicker("Date of Birth", selection: $dobDate, in: ...Date(), displayedComponents: .date)
                    if !ageValid {
                        Text("Age 13+ required")
                            .font(.caption)
                            .foregroundStyle(TelefamPalette.crimsonPrimary)
                    }
                    Picker("Gender", selection: $gender) {
                        Text("Male").tag("MALE")
                        Text("Female").tag("FEMALE")
                        Text("Non-binary").tag("NON_BINARY")
                        Text("Private").tag("PREFER_NOT_TO_SAY")
                    }
                }

                Section("Country & Phone") {
                    let country = TelefamCountryEntry.byIso(countryIso)
                    Button {
                        onChangePhone()
                    } label: {
                        HStack {
                            Text("\(country.flag) \(country.name) (\(country.dialCode))")
                            Spacer()
                            Text("Verify").foregroundStyle(TelefamPalette.crimsonPrimary)
                        }
                    }
                }

                if let err = vm.profileEditError {
                    Text(err).foregroundStyle(TelefamPalette.crimsonPrimary)
                }

                Section {
                    Button {
                        vm.saveProfileEdit(
                            displayName: displayName,
                            handle: handle,
                            bio: bio,
                            dobIso: dobIsoString,
                            gender: gender,
                            countryIso: countryIso
                        ) { ok in
                            if ok { onDismiss() }
                        }
                    } label: {
                        Text("Save")
                            .font(.custom("Inter-Bold", size: 16))
                            .frame(maxWidth: .infinity)
                            .foregroundStyle(.white)
                    }
                    .listRowBackground(TelefamPalette.crimsonPrimary.opacity(ageValid ? 1 : 0.45))
                    .disabled(!ageValid || vm.isSavingProfile)
                }
            }
            .navigationTitle("Edit Profile")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close", action: onDismiss)
                }
            }
            .onAppear {
                displayName = profile.displayName
                handle = profile.handle
                bio = profile.bio
                gender = profile.gender
                countryIso = profile.authProvider == "GOOGLE" && (profile.countryIso.isEmpty)
                    ? (Locale.current.region?.identifier.uppercased() ?? "KE")
                    : profile.countryIso
                if let dob = profile.dateOfBirth {
                    let fmt = DateFormatter()
                    fmt.calendar = Calendar(identifier: .gregorian)
                    fmt.timeZone = TimeZone(secondsFromGMT: 0)
                    fmt.dateFormat = "yyyy-MM-dd"
                    if let parsed = fmt.date(from: dob) { dobDate = parsed }
                }
            }
        }
    }
}

struct TelefamPhoneChallengeSheet: View {
    @ObservedObject var vm: TelefamAuthViewModel
    let allowDismiss: Bool
    let onDismiss: () -> Void

    private var isPhoneValid: Bool {
        TelefamCoreBridge.validateAndFormatPhone(
            isoCountry: vm.challengeCountry.iso,
            dialCode: vm.challengeCountry.dialCode,
            rawNumber: vm.challengePhoneNumber
        ) != nil
    }

    var body: some View {
        VStack(spacing: 18) {
            HStack {
                if allowDismiss {
                    Button("Back", action: onDismiss)
                }
                Spacer()
                Text("Verify Phone")
                    .font(.custom("Inter-Bold", size: 18))
                Spacer()
            }

            if vm.challengeOtpSentPhone == nil {
                HStack(spacing: 10) {
                    Menu {
                        ForEach(TelefamCountryEntry.all) { c in
                            Button("\(c.flag) \(c.name) (\(c.dialCode))") { vm.challengeCountry = c }
                        }
                    } label: {
                        Text("\(vm.challengeCountry.flag) \(vm.challengeCountry.dialCode)")
                            .padding(.horizontal, 14)
                            .frame(height: 50)
                            .background(Color.secondary.opacity(0.1))
                            .clipShape(RoundedRectangle(cornerRadius: 14))
                    }

                    TextField("Phone number", text: $vm.challengePhoneNumber)
                        .keyboardType(.phonePad)
                        .padding(.horizontal, 14)
                        .frame(height: 50)
                        .background(Color.secondary.opacity(0.1))
                        .clipShape(RoundedRectangle(cornerRadius: 14))
                }

                if let err = vm.challengeError {
                    Text(err).foregroundStyle(TelefamPalette.crimsonPrimary)
                }

                Button("Send OTP") { vm.sendPhoneChallengeOtp() }
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity, minHeight: 50)
                    .background(TelefamPalette.crimsonPrimary.opacity((isPhoneValid && !vm.challengeBusy) ? 1 : 0.45))
                    .clipShape(Capsule())
                    .disabled(!isPhoneValid || vm.challengeBusy)
            } else {
                Text(vm.challengeOtpSentPhone ?? "")
                    .font(.custom("Inter-Bold", size: 20))
                    .foregroundStyle(TelefamPalette.crimsonPrimary)

                TextField("••••••", text: $vm.challengeOtpCode)
                    .keyboardType(.numberPad)
                    .multilineTextAlignment(.center)
                    .font(.custom("Inter-Bold", size: 24))
                    .frame(height: 54)
                    .background(Color.secondary.opacity(0.1))
                    .clipShape(RoundedRectangle(cornerRadius: 14))

                if let err = vm.challengeError {
                    Text(err).foregroundStyle(TelefamPalette.crimsonPrimary)
                }

                Button("Verify OTP") {
                    vm.verifyPhoneChallengeOtp(onVerified: onDismiss)
                }
                .foregroundStyle(.white)
                .frame(maxWidth: .infinity, minHeight: 50)
                .background(TelefamPalette.crimsonPrimary)
                .clipShape(Capsule())
                .disabled(vm.challengeOtpCode.count != 6 || vm.challengeBusy)

                if vm.challengeCountdown > 0 {
                    Text(String(format: "%02d:%02d", vm.challengeCountdown / 60, vm.challengeCountdown % 60))
                        .foregroundStyle(.secondary)
                } else {
                    Button("Resend") { vm.sendPhoneChallengeOtp() }
                        .foregroundStyle(TelefamPalette.crimsonPrimary)
                }
            }
            Spacer()
        }
        .padding(24)
    }
}
