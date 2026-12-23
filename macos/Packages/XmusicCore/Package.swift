// swift-tools-version: 5.10
import PackageDescription

let package = Package(
    name: "XmusicCore",
    platforms: [
        .macOS(.v14),
        .iOS(.v17),
    ],
    products: [
        .library(
            name: "XmusicCore",
            targets: ["XmusicCore"]
        ),
    ],
    dependencies: [
        .package(url: "https://github.com/startips/xmusic-sdk.git", from: "0.1.0"),
    ],
    targets: [
        .target(
            name: "XmusicCore",
            dependencies: [
                .product(name: "XmusicSdk", package: "xmusic-sdk"),
            ],
            path: "Sources/XmusicCore",
            linkerSettings: [
                .linkedLibrary("sqlite3"),
                .linkedLibrary("z"),
            ]
        ),
        .testTarget(
            name: "XmusicCoreTests",
            dependencies: [
                "XmusicCore",
                .product(name: "XmusicSdk", package: "xmusic-sdk"),
            ],
            path: "Tests/XmusicCoreTests",
            resources: [
                .process("Fixtures"),
            ]
        ),
    ]
)
