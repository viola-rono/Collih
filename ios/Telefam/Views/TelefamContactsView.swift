import SwiftUI

struct TelefamContactsView: View {
    @Environment(\.colorScheme) private var scheme
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var vm: TelefamAuthViewModel

    @State private var showFilterSheet = false
    @State private var comingSoonTitle: String?

    private var hasActiveFilters: Bool {
        vm.contactsCountryFilter != nil || vm.contactsRelationshipFilter != nil
    }

    var body: some View {
        ZStack {
            TelefamPalette.homeBackground(for: scheme).ignoresSafeArea()

            VStack(spacing: 0) {
                // Minimal navigation bar
                HStack(spacing: 10) {
                    Button {
                        dismiss()
                    } label: {
                        Image(systemName: "arrow.left")
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundStyle(.primary)
                            .frame(width: 44, height: 44)
                    }
                    Text("Contacts")
                        .font(.custom("Inter-Bold", size: 20))
                    Spacer()
                }
                .padding(.horizontal, 12)
                .padding(.top, 4)

                // Category tabs matching reference strip
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 10) {
                        ContactsCategoryCard(
                            label: "All",
                            systemIcon: "person.2",
                            selected: vm.contactsTab == .all
                        ) {
                            vm.selectContactsTab(.all)
                        }
                        ContactsCategoryCard(
                            label: "Followers",
                            systemIcon: "star",
                            selected: vm.contactsTab == .followers
                        ) {
                            vm.selectContactsTab(.followers)
                        }
                        ContactsCategoryCard(
                            label: "Following",
                            systemIcon: "person.badge.plus",
                            selected: vm.contactsTab == .following
                        ) {
                            vm.selectContactsTab(.following)
                        }
                        ContactsCategoryCard(
                            label: "Groups",
                            systemIcon: "person.2",
                            selected: false
                        ) {
                            comingSoonTitle = "Groups"
                        }
                        ContactsCategoryCard(
                            label: "Channels",
                            systemIcon: "paperplane",
                            selected: false
                        ) {
                            comingSoonTitle = "Channels"
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 6)
                }

                // Search bar + Filter icon
                HStack(spacing: 10) {
                    HStack(spacing: 10) {
                        Image(systemName: "magnifyingglass")
                            .foregroundStyle(.secondary)
                        TextField("Search users, groups or channels…", text: Binding(
                            get: { vm.contactsSearchQuery },
                            set: { vm.onContactsSearchChanged($0) }
                        ))
                        .font(.custom("Inter-Regular", size: 15))
                        .textInputAutocapitalization(.never)
                        .disableAutocorrection(true)

                        if !vm.contactsSearchQuery.isEmpty {
                            Button {
                                vm.onContactsSearchChanged("")
                            } label: {
                                Image(systemName: "xmark.circle.fill")
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                    .padding(.horizontal, 14)
                    .frame(height: 46)
                    .background(TelefamPalette.cardSurface(for: scheme))
                    .overlay(
                        RoundedRectangle(cornerRadius: 23, style: .continuous)
                            .stroke(Color.secondary.opacity(0.22), lineWidth: 1)
                    )
                    .clipShape(RoundedRectangle(cornerRadius: 23, style: .continuous))

                    Button {
                        showFilterSheet = true
                    } label: {
                        ZStack(alignment: .topTrailing) {
                            Circle()
                                .fill(TelefamPalette.cardSurface(for: scheme))
                                .frame(width: 46, height: 46)
                                .overlay(
                                    Circle().stroke(
                                        hasActiveFilters ? TelefamPalette.crimsonPrimary : Color.secondary.opacity(0.22),
                                        lineWidth: 1
                                    )
                                )
                                .overlay(
                                    Image(systemName: "slider.horizontal.3")
                                        .font(.system(size: 17, weight: .medium))
                                        .foregroundStyle(hasActiveFilters ? TelefamPalette.crimsonPrimary : .primary)
                                )
                            if hasActiveFilters {
                                Circle()
                                    .fill(TelefamPalette.crimsonPrimary)
                                    .frame(width: 8, height: 8)
                                    .offset(x: -7, y: 7)
                            }
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.top, 6)

                // Discover People + Sort menu
                HStack {
                    Text("Discover People")
                        .font(.custom("Inter-SemiBold", size: 18))
                    Spacer()
                    Menu {
                        ForEach(TelefamContactSortOption.allCases, id: \.self) { option in
                            Button {
                                vm.selectContactsSort(option)
                            } label: {
                                HStack {
                                    Text(option.label)
                                    if vm.contactsSort == option {
                                        Image(systemName: "checkmark")
                                    }
                                }
                            }
                        }
                    } label: {
                        HStack(spacing: 4) {
                            Text("Sort by: \(vm.contactsSort.label)")
                                .font(.custom("Inter-Regular", size: 13))
                                .foregroundStyle(.secondary)
                            Image(systemName: "chevron.down")
                                .font(.system(size: 11, weight: .medium))
                                .foregroundStyle(.secondary)
                        }
                        .padding(.vertical, 6)
                    }
                }
                .padding(.horizontal, 16)
                .padding(.top, 14)
                .padding(.bottom, 6)

                if vm.contactsOfflineUnreachable && !vm.contactsItems.isEmpty {
                    HStack {
                        Image(systemName: "wifi.slash")
                            .foregroundStyle(.secondary)
                        Text("No internet, try again")
                            .font(.custom("Inter-Regular", size: 13))
                            .foregroundStyle(.secondary)
                        Spacer()
                        Button("Retry") {
                            vm.refreshContacts()
                        }
                        .font(.custom("Inter-SemiBold", size: 13))
                        .foregroundStyle(TelefamPalette.crimsonPrimary)
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(TelefamPalette.chipSurface(for: scheme))
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .padding(.horizontal, 16)
                    .padding(.bottom, 6)
                }

                if let banner = vm.contactsErrorBanner {
                    HStack {
                        Image(systemName: "exclamationmark.circle")
                            .foregroundStyle(TelefamPalette.crimsonPrimary)
                        Text(banner)
                            .font(.custom("Inter-Medium", size: 13))
                            .foregroundStyle(TelefamPalette.crimsonPrimary)
                        Spacer()
                        Button {
                            vm.contactsErrorBanner = nil
                        } label: {
                            Image(systemName: "xmark")
                                .font(.caption)
                                .foregroundStyle(TelefamPalette.crimsonPrimary)
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(TelefamPalette.crimsonPrimary.opacity(0.12))
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .padding(.horizontal, 16)
                    .padding(.bottom, 6)
                }

                if vm.contactsInitialLoading && vm.contactsItems.isEmpty {
                    ScrollView {
                        VStack(spacing: 16) {
                            ForEach(0..<8, id: \.self) { _ in
                                ContactsSkeletonRow(scheme: scheme)
                            }
                        }
                        .padding(16)
                    }
                } else if vm.contactsItems.isEmpty && vm.contactsOfflineUnreachable {
                    ScrollView {
                        VStack(spacing: 12) {
                            Image(systemName: "wifi.slash")
                                .font(.system(size: 30))
                                .foregroundStyle(.secondary)
                            Text("No internet, try again")
                                .font(.custom("Inter-Medium", size: 15))
                            Button("Retry") { vm.refreshContacts() }
                                .buttonStyle(.borderedProminent)
                                .tint(TelefamPalette.crimsonPrimary)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.top, 72)
                    }
                    .refreshable {
                        await vm.refreshContactsAsync()
                    }
                } else if vm.contactsItems.isEmpty {
                    ScrollView {
                        VStack(spacing: 10) {
                            Image(systemName: "person.2")
                                .font(.system(size: 30))
                                .foregroundStyle(.secondary)
                            Text("No contacts found")
                                .font(.custom("Inter-Medium", size: 15))
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.top, 72)
                    }
                    .refreshable {
                        await vm.refreshContactsAsync()
                    }
                } else {
                    List {
                        ForEach(vm.contactsItems) { item in
                            ContactRowView(
                                item: item,
                                avatarUrl: vm.apiClient.resolveMediaUrl(item.avatarUrl),
                                isPending: vm.contactsMutatingIds.contains(item.id),
                                scheme: scheme,
                                onToggle: { vm.toggleContactFollow(targetUserId: item.id) }
                            )
                            .listRowBackground(Color.clear)
                            .listRowSeparator(.hidden)
                            .listRowInsets(EdgeInsets(top: 8, leading: 16, bottom: 8, trailing: 16))
                            .onAppear {
                                if item.id == vm.contactsItems.last?.id {
                                    vm.loadNextContactsPage()
                                }
                            }
                        }

                        if vm.contactsLoadingMore {
                            HStack {
                                Spacer()
                                ProgressView()
                                    .tint(TelefamPalette.crimsonPrimary)
                                Spacer()
                            }
                            .listRowBackground(Color.clear)
                            .listRowSeparator(.hidden)
                        }
                    }
                    .listStyle(.plain)
                    .scrollContentBackground(.hidden)
                    .refreshable {
                        await vm.refreshContactsAsync()
                    }
                }
            }
            .frame(maxWidth: 620)
        }
        .navigationBarBackButtonHidden(true)
        .onAppear {
            vm.openContactsScreen()
        }
        .sheet(isPresented: $showFilterSheet) {
            ContactsFilterSheetView(
                countries: vm.contactsAvailableCountries,
                initialCountryIso: vm.contactsCountryFilter,
                initialRelationship: vm.contactsRelationshipFilter,
                onApply: { country, rel in
                    showFilterSheet = false
                    vm.applyContactsFilter(countryIso: country, relationship: rel)
                }
            )
            .presentationDetents([.medium, .large])
        }
        .sheet(item: Binding(
            get: { comingSoonTitle.map { ContactsComingSoonItem(id: $0) } },
            set: { comingSoonTitle = $0?.id }
        )) { item in
            VStack(spacing: 14) {
                Text(item.id).font(.headline)
                Text("Coming Soon").foregroundStyle(TelefamPalette.crimsonPrimary)
            }
            .padding(24)
            .presentationDetents([.fraction(0.28)])
        }
    }
}

private struct ContactsCategoryCard: View {
    @Environment(\.colorScheme) private var scheme
    let label: String
    let systemIcon: String
    let selected: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(spacing: 5) {
                Image(systemName: systemIcon)
                    .font(.system(size: 18, weight: .medium))
                Text(label)
                    .font(.custom("Inter-Medium", size: 12))
            }
            .foregroundStyle(selected ? .white : .primary)
            .frame(minWidth: 74, minHeight: 62)
            .padding(.horizontal, 12)
            .background(selected ? TelefamPalette.crimsonPrimary : TelefamPalette.cardSurface(for: scheme))
            .overlay(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .stroke(selected ? TelefamPalette.crimsonPrimary : Color.secondary.opacity(0.22), lineWidth: 1)
            )
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        }
    }
}

private struct ContactRowView: View {
    let item: TelefamContactDirectoryItem
    let avatarUrl: URL?
    let isPending: Bool
    let scheme: ColorScheme
    let onToggle: () -> Void

    var body: some View {
        // Row itself performs NO profile navigation yet.
        HStack(spacing: 12) {
            ZStack {
                Circle()
                    .fill(
                        LinearGradient(
                            colors: [TelefamPalette.crimsonPrimary, TelefamPalette.crimsonDeep],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        )
                    )
                Text(String(item.displayName.trimmingCharacters(in: .whitespaces).prefix(1)).uppercased())
                    .font(.custom("Inter-Bold", size: 18))
                    .foregroundStyle(.white)

                if let avatarUrl {
                    AsyncImage(url: avatarUrl) { phase in
                        if case .success(let image) = phase {
                            image.resizable().scaledToFill()
                        }
                    }
                    .clipShape(Circle())
                }
            }
            .frame(width: 48, height: 48)
            .clipShape(Circle())

            VStack(alignment: .leading, spacing: 2) {
                Text(item.displayName)
                    .font(.custom("Inter-SemiBold", size: 15))
                    .lineLimit(1)
                Text("@\(item.handle)")
                    .font(.custom("Inter-Regular", size: 13))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }

            Spacer(minLength: 8)

            Button(action: onToggle) {
                HStack(spacing: 6) {
                    Image(systemName: actionIcon)
                        .font(.system(size: 13, weight: .semibold))
                    Text(actionTitle)
                        .font(.custom("Inter-SemiBold", size: 13))
                }
                .foregroundStyle(actionForeground)
                .padding(.horizontal, 14)
                .frame(height: 36)
                .background(actionBackground)
                .overlay(
                    RoundedRectangle(cornerRadius: 13, style: .continuous)
                        .stroke(actionBorder, lineWidth: item.relationship == .following ? 1 : 0)
                )
                .clipShape(RoundedRectangle(cornerRadius: 13, style: .continuous))
            }
            .buttonStyle(.plain)
            .disabled(isPending)
        }
    }

    private var actionTitle: String {
        switch item.relationship {
        case .none: return "Follow"
        case .followBack: return "Follow Back"
        case .following: return "Following"
        case .friends: return "Friends"
        }
    }

    private var actionIcon: String {
        switch item.relationship {
        case .none, .followBack: return "person.badge.plus"
        case .following, .friends: return "person.badge.checkmark"
        }
    }

    private var actionBackground: Color {
        switch item.relationship {
        case .none, .followBack: return TelefamPalette.crimsonPrimary
        case .following: return TelefamPalette.cardSurface(for: scheme)
        case .friends: return TelefamPalette.friendsGreen
        }
    }

    private var actionForeground: Color {
        item.relationship == .following ? .primary : .white
    }

    private var actionBorder: Color {
        Color.secondary.opacity(0.28)
    }
}

private struct ContactsSkeletonRow: View {
    let scheme: ColorScheme
    var body: some View {
        HStack(spacing: 12) {
            Circle()
                .fill(TelefamPalette.chipSurface(for: scheme))
                .frame(width: 48, height: 48)
            VStack(alignment: .leading, spacing: 6) {
                RoundedRectangle(cornerRadius: 6)
                    .fill(TelefamPalette.chipSurface(for: scheme))
                    .frame(width: 140, height: 14)
                RoundedRectangle(cornerRadius: 6)
                    .fill(TelefamPalette.chipSurface(for: scheme))
                    .frame(width: 96, height: 11)
            }
            Spacer()
            RoundedRectangle(cornerRadius: 13)
                .fill(TelefamPalette.chipSurface(for: scheme))
                .frame(width: 102, height: 36)
        }
        .redacted(reason: .placeholder)
    }
}

private struct ContactsFilterSheetView: View {
    let countries: [TelefamCountryDirectoryOption]
    let initialCountryIso: String?
    let initialRelationship: TelefamContactRelationshipState?
    let onApply: (String?, TelefamContactRelationshipState?) -> Void

    @State private var selectedCountryIso: String?
    @State private var selectedRelationship: TelefamContactRelationshipState?

    init(
        countries: [TelefamCountryDirectoryOption],
        initialCountryIso: String?,
        initialRelationship: TelefamContactRelationshipState?,
        onApply: @escaping (String?, TelefamContactRelationshipState?) -> Void
    ) {
        self.countries = countries
        self.initialCountryIso = initialCountryIso
        self.initialRelationship = initialRelationship
        self.onApply = onApply
        _selectedCountryIso = State(initialValue: initialCountryIso)
        _selectedRelationship = State(initialValue: initialRelationship)
    }

    var body: some View {
        NavigationStack {
            List {
                Section("Relationship") {
                    Button {
                        selectedRelationship = nil
                    } label: {
                        HStack {
                            Text("All")
                            Spacer()
                            if selectedRelationship == nil { Image(systemName: "checkmark").foregroundStyle(TelefamPalette.crimsonPrimary) }
                        }
                    }
                    ForEach(TelefamContactRelationshipState.allCases, id: \.self) { rel in
                        Button {
                            selectedRelationship = rel
                        } label: {
                            HStack {
                                Text(relLabel(rel))
                                Spacer()
                                if selectedRelationship == rel { Image(systemName: "checkmark").foregroundStyle(TelefamPalette.crimsonPrimary) }
                            }
                        }
                    }
                }

                if !countries.isEmpty {
                    Section("Country") {
                        Button {
                            selectedCountryIso = nil
                        } label: {
                            HStack {
                                Text("All")
                                Spacer()
                                if selectedCountryIso == nil { Image(systemName: "checkmark").foregroundStyle(TelefamPalette.crimsonPrimary) }
                            }
                        }
                        ForEach(countries) { c in
                            Button {
                                selectedCountryIso = c.iso
                            } label: {
                                HStack {
                                    Text(c.name)
                                    Spacer()
                                    if selectedCountryIso == c.iso { Image(systemName: "checkmark").foregroundStyle(TelefamPalette.crimsonPrimary) }
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle("Filter")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Reset") {
                        onApply(nil, nil)
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Apply") {
                        onApply(selectedCountryIso, selectedRelationship)
                    }
                    .foregroundStyle(TelefamPalette.crimsonPrimary)
                }
            }
        }
    }

    private func relLabel(_ rel: TelefamContactRelationshipState) -> String {
        switch rel {
        case .none: return "Follow"
        case .followBack: return "Follow Back"
        case .following: return "Following"
        case .friends: return "Friends"
        }
    }
}

private struct ContactsComingSoonItem: Identifiable {
    let id: String
}
