import Foundation

/// Seul accès au cœur Rust : l'acteur garde les appels hors du fil d'affichage, un à la fois.
actor Database {
    private let url: URL
    private var store: Store?

    init(url: URL) {
        self.url = url
    }

    func run<T: Sendable>(_ body: @Sendable (Store) throws -> T) throws -> T {
        try body(openStore())
    }

    private func openStore() throws -> Store {
        if let store { return store }
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        let opened = try Store.open(path: url.path(percentEncoded: false))
        store = opened
        return opened
    }
}
