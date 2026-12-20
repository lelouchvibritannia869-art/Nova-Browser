// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "NovaResolver",
    platforms: [.macOS(.v13)],
    products: [
        .library(name: "Nova", targets: ["Nova"])
    ],
    targets: [
        .target(
            name: "Nova",
            path: ".",
            sources: ["AddressResolver.swift"]
        ),
        .testTarget(
            name: "NovaTests",
            dependencies: ["Nova"],
            path: "Tests",
            sources: ["AddressResolverTests.swift"]
        )
    ]
)
