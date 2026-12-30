import SwiftUI
import UniformTypeIdentifiers

/// Fichier d'export, écrit par `exportBackup` du cœur.
struct BackupFile: FileDocument {
    static let readableContentTypes = [UTType.json]
    private static let maxSize = 20_000_000

    let text: String

    init(text: String) {
        self.text = text
    }

    init(configuration: ReadConfiguration) throws {
        text = try Self.decode(configuration.file.regularFileContents ?? Data())
    }

    func fileWrapper(configuration: WriteConfiguration) -> FileWrapper {
        FileWrapper(regularFileWithContents: Data(text.utf8))
    }

    /// Le système ajoute l'extension.
    static func name(on date: Date) -> String {
        "TempoMoi-" + date.formatted(Date.ISO8601FormatStyle(timeZone: .current).year().month().day())
    }

    /// Lit un fichier choisi hors de l'app, sans charger un fichier trop gros.
    static func read(_ url: URL) throws -> String {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }

        // La coordination attend un fichier iCloud encore en téléchargement.
        var failure: NSError?
        var result: Result<String, any Error>?
        NSFileCoordinator().coordinate(readingItemAt: url, error: &failure) { url in
            result = Result {
                guard let size = try url.resourceValues(forKeys: [.fileSizeKey]).fileSize, size <= maxSize else {
                    throw StoreError.InvalidBackup
                }
                return try decode(Data(contentsOf: url))
            }
        }
        if let failure { throw failure }
        guard let result else { throw StoreError.InvalidBackup }
        return try result.get()
    }

    private static func decode(_ data: Data) throws -> String {
        guard let text = String(data: data, encoding: .utf8) else { throw StoreError.InvalidBackup }
        return text
    }
}

extension ImportSummary {
    var message: String {
        let parts = [
            lists > 0 ? String(localized: "\(Int(lists)) listes") : nil,
            items > 0 ? String(localized: "\(Int(items)) éléments") : nil,
            reminders > 0 ? String(localized: "\(Int(reminders)) rappels") : nil,
        ].compactMap(\.self)
        // Cette tournure évite d'accorder « ajouté » avec chaque combinaison.
        let changes = parts.isEmpty
            ? String(localized: "Tout était déjà à jour.")
            : String(localized: "Ajouté ou mis à jour : \(parts.formatted(.list(type: .and))).")
        return game ? changes + " " + String(localized: "Votre partie a été reprise.") : changes
    }
}

/// Export et import, dans les réglages.
struct BackupSection: View {
    let model: AppModel
    @State private var file: BackupFile?
    @State private var exporting = false
    @State private var importing = false
    @State private var working = false
    @State private var imported: String?

    var body: some View {
        Section {
            Button("Exporter mes données") {
                run {
                    guard let text = await model.exportBackup().value else { return }
                    file = BackupFile(text: text)
                    exporting = true
                }
            }
            .fileExporter(
                isPresented: $exporting, document: file, contentType: .json, defaultFilename: BackupFile.name(on: .now)
            ) { result in
                file = nil
                if case .failure(let error) = result { model.errorMessage = error.localizedDescription }
            }
            Button("Importer un fichier") { importing = true }
                .fileImporter(isPresented: $importing, allowedContentTypes: BackupFile.readableContentTypes) { result in
                    switch result {
                    case .success(let url): run { imported = await model.importBackup(from: url) }
                    case .failure(let error): model.errorMessage = error.localizedDescription
                    }
                }
                .alert(
                    "Import terminé",
                    isPresented: Binding(get: { imported != nil }, set: { if !$0 { imported = nil } }),
                    presenting: imported
                ) { _ in
                    Button("OK") {}
                } message: {
                    Text($0)
                }
        } header: {
            Text("Sauvegarde")
        } footer: {
            Text("Le fichier n’est pas chiffré : gardez-le dans un endroit sûr.")
        }
        .disabled(working)
    }

    private func run(_ action: @escaping @MainActor () async -> Void) {
        working = true
        Task {
            await action()
            working = false
        }
    }
}
