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
            dependencies: ["TelefamCoreC"],
            path: "Telefam"
        )
    ]
)
