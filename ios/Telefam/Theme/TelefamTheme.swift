import SwiftUI

enum TelefamPalette {
    static let crimsonPrimary = Color(red: 0.851, green: 0.016, blue: 0.086)
    static let crimsonDeep = Color(red: 0.659, green: 0.0, blue: 0.055)
    static let friendsGreen = Color(red: 0.118, green: 0.659, blue: 0.325)

    static func authBackground(for scheme: ColorScheme) -> LinearGradient {
        if scheme == .dark {
            return LinearGradient(
                colors: [Color(red: 0.04, green: 0.04, blue: 0.05), Color(red: 0.09, green: 0.03, blue: 0.04)],
                startPoint: .top,
                endPoint: .bottom
            )
        }
        return LinearGradient(
            colors: [.white, Color(red: 0.992, green: 0.941, blue: 0.949)],
            startPoint: .top,
            endPoint: .bottom
        )
    }

    static func cardSurface(for scheme: ColorScheme) -> Color {
        scheme == .dark ? Color(red: 0.086, green: 0.086, blue: 0.106) : .white
    }

    static func chipSurface(for scheme: ColorScheme) -> Color {
        scheme == .dark ? Color(red: 0.11, green: 0.11, blue: 0.133) : Color(red: 0.925, green: 0.933, blue: 0.949)
    }

    static func homeBackground(for scheme: ColorScheme) -> Color {
        scheme == .dark ? Color(red: 0.02, green: 0.02, blue: 0.024) : Color(red: 0.969, green: 0.969, blue: 0.976)
    }
}

struct TelefamBadgeLogo3D: View {
    var size: CGFloat = 70
    var cornerRadius: CGFloat = 18

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                .fill(
                    LinearGradient(
                        colors: [Color(red: 0.937, green: 0.067, blue: 0.141), Color(red: 0.671, green: 0.0, blue: 0.055)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                )
                .frame(width: size, height: size)
                .shadow(color: TelefamPalette.crimsonPrimary.opacity(0.35), radius: 10, y: 4)

            Image(systemName: "paperplane.fill")
                .resizable()
                .scaledToFit()
                .frame(width: size * 0.52, height: size * 0.52)
                .foregroundStyle(.white)
        }
    }
}
