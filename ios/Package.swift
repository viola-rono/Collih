// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "Telefam",
    platforms: [
        .iOS(.v16),
        .watchOS(.v9)
    ],
    products: [
        .library(name: "TelefamApp", targets: ["TelefamApp"])
    ],
    dependencies: [
        .package(url: "https://github.com/firebase/firebase-ios-sdk.git", from: "11.0.0")
    ],
    targets: [
        .target(
            name: "TelefamCoreC",
            path: "../core-cpp",
            sources: [
                "src/telefam_sha256.cpp",
                "src/telefam_phone.cpp",
                "src/telefam_tamper.cpp"
            ],
            publicHeadersPath: "include",
            cxxSettings: [.cxxLanguageStandard(.cxx17)]
        ),
        .target(
            name: "TelefamApp",
            dependencies: [
                "TelefamCoreC",
                .product(name: "FirebaseAuth", package: "firebase-ios-sdk")
            ],
            path: "Telefam"
        )
    ]
)
