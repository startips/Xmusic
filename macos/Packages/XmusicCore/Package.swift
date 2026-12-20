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
    targets: [
        .target(
            name: "XmusicCore",
            dependencies: [],
            path: "Sources/XmusicCore",
            resources: [
                .copy("Resources/user-api-preload.js"),
            ],
            linkerSettings: [
                .linkedLibrary("sqlite3"),
                .linkedLibrary("z"),
            ]
        ),
        .testTarget(
            name: "XmusicCoreTests",
            dependencies: ["XmusicCore"],
            path: "Tests/XmusicCoreTests",
            resources: [
                .process("Fixtures"),
            ]
        ),
    ]
)
