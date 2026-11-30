// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "StashHandoff",
    platforms: [.iOS(.v15), .macOS(.v13)],
    products: [.library(name: "StashHandoff", targets: ["StashHandoff"])],
    targets: [
        .target(name: "StashHandoff"),
        .testTarget(name: "StashHandoffTests", dependencies: ["StashHandoff"]),
    ]
)
