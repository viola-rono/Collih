import SwiftUI

#if os(watchOS)
struct TelefamWatchHomeView: View {
    @StateObject private var security = SecurityStateObservable()

    var body: some View {
        VStack(spacing: 8) {
            if security.isTampered {
                Image(systemName: "exclamationmark.shield.fill")
                    .foregroundStyle(TelefamPalette.crimsonPrimary)
                Text("Device Security")
                    .font(.headline)
            } else {
                TelefamBadgeLogo3D(size: 38, cornerRadius: 10)
                Text("Telefam")
                    .font(.headline)
                Text("Coming Soon")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
        }
        .onAppear { security.verifyOnLaunch() }
    }
}
#endif
