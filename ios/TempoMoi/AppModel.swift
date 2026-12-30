import Observation
import SwiftUI

extension ListSummary: Identifiable {}
extension Item: Identifiable {}

struct Undo {
    let id = UUID()
    let message: String
    /// Liste dont l'écran affiche le bandeau, `nil` pour l'écran des listes.
    let listID: String?
    let restore: @Sendable (Store) throws -> Void
}

enum Sheet: Identifiable {
    case newList
    case list(ListSummary)
    case item(Item)

    var id: String {
        switch self {
        case .newList: "new"
        case .list(let list): list.id
        case .item(let item): item.id
        }
    }
}

@MainActor @Observable
final class AppModel {
    private(set) var lists: [ListSummary]?
    private(set) var detail: ListDetail?
    private(set) var loadFailed = false
    var undo: Undo?
    var sheet: Sheet?
    var errorMessage: String?

    var selection: String? {
        didSet {
            guard selection != oldValue else { return }
            if undo?.listID != nil { undo = nil }
            guard let selection else { return }
            if detail?.list.id != selection { detail = nil }
            load()
        }
    }

    var selectedList: ListSummary? {
        lists?.first { $0.id == selection }
    }

    @ObservationIgnored private let database: Database
    @ObservationIgnored private var revision = 0

    init(database: Database) {
        self.database = database
    }

    @discardableResult
    func load() -> Task<Void?, Never> {
        perform { _ in }
    }

    // MARK: Listes

    @discardableResult
    func createList(name: String, kind: ListKind, color: String, icon: String) -> Task<ListSummary?, Never> {
        perform {
            try $0.createList(name: name, kind: kind, color: color, icon: icon)
        } then: {
            self.sheet = nil
            self.selection = $0.id
        }
    }

    @discardableResult
    func updateList(id: String, name: String, color: String, icon: String) -> Task<ListSummary?, Never> {
        perform {
            try $0.updateList(id: id, name: name, color: color, icon: icon)
        } then: { _ in
            self.sheet = nil
        }
    }

    @discardableResult
    func deleteList(_ list: ListSummary) -> Task<Void?, Never> {
        lists?.removeAll { $0.id == list.id }
        if selection == list.id { selection = nil }
        return perform {
            try $0.deleteList(id: list.id)
        } then: {
            self.offerUndo(String(localized: "« \(list.name) » supprimée"), listID: nil) {
                try $0.restoreList(id: list.id)
            }
        }
    }

    @discardableResult
    func moveList(from source: IndexSet, to destination: Int) -> Task<Void?, Never>? {
        guard let from = source.first, let id = lists?[from].id else { return nil }
        lists?.move(fromOffsets: source, toOffset: destination)
        let target = Self.finalIndex(from: from, to: destination)
        return perform { try $0.moveList(id: id, toIndex: target) }
    }

    // MARK: Éléments

    @discardableResult
    func addItem(_ text: String, to listID: String) -> Task<Item?, Never> {
        perform { try $0.addItem(listId: listID, text: text, quantity: nil) }
    }

    @discardableResult
    func updateItem(id: String, text: String, quantity: String, note: String) -> Task<Item?, Never> {
        perform {
            try $0.updateItem(id: id, text: text, quantity: quantity, note: note)
        } then: { _ in
            self.sheet = nil
        }
    }

    @discardableResult
    func toggle(_ item: Item) -> Task<Void?, Never> {
        let checked = !item.checked
        if let index = detail?.items.firstIndex(where: { $0.id == item.id }) {
            withAnimation { detail?.items[index].checked = checked }
        }
        return perform { try $0.setChecked(id: item.id, checked: checked) }
    }

    @discardableResult
    func deleteItem(_ item: Item) -> Task<Void?, Never> {
        detail?.items.removeAll { $0.id == item.id }
        return perform {
            try $0.deleteItem(id: item.id)
        } then: {
            self.offerUndo(String(localized: "« \(item.text) » supprimé"), listID: item.listId) {
                try $0.restoreItem(id: item.id)
            }
        }
    }

    @discardableResult
    func clearChecked(in listID: String) -> Task<[String]?, Never> {
        perform {
            try $0.clearChecked(listId: listID)
        } then: { ids in
            guard !ids.isEmpty else { return }
            self.offerUndo(String(localized: "\(ids.count) éléments effacés"), listID: listID) { store in
                for id in ids { try store.restoreItem(id: id) }
            }
        }
    }

    /// Les positions comptent seulement les éléments à faire, comme `moveItem` du cœur.
    @discardableResult
    func moveItem(from source: IndexSet, to destination: Int) -> Task<Void?, Never>? {
        guard let from = source.first, let items = detail?.items else { return nil }
        var open = items.filter { !$0.checked }
        let id = open[from].id
        open.move(fromOffsets: source, toOffset: destination)
        detail?.items = open + items.filter(\.checked)
        let target = Self.finalIndex(from: from, to: destination)
        return perform { try $0.moveItem(id: id, toIndex: target) }
    }

    // MARK: Annulation

    @discardableResult
    func undoLast() -> Task<Void?, Never>? {
        guard let restore = undo?.restore else { return nil }
        withAnimation { undo = nil }
        return perform(restore)
    }

    private func offerUndo(_ message: String, listID: String?, restore: @escaping @Sendable (Store) throws -> Void) {
        withAnimation { undo = Undo(message: message, listID: listID, restore: restore) }
    }

    // MARK: Accès au cœur

    /// `onMove` compte la position avant le retrait de la ligne, le cœur compte après.
    private static func finalIndex(from: Int, to destination: Int) -> UInt32 {
        UInt32(destination > from ? destination - 1 : destination)
    }

    /// Applique un changement puis relit l'état, même après un échec, pour annuler l'affichage anticipé.
    /// Seule la dernière action met l'écran à jour : une relecture plus ancienne effacerait la suivante.
    @discardableResult
    private func perform<T: Sendable>(
        _ change: @escaping @Sendable (Store) throws -> T,
        then: @escaping @MainActor (T) -> Void = { _ in }
    ) -> Task<T?, Never> {
        revision += 1
        let current = revision
        let openList = selection
        return Task {
            do {
                let (result, snapshot) = try await database.run { store in
                    (Result { try change(store) }, try Snapshot(store, openList: openList))
                }
                if current == revision { show(snapshot) }
                let value = try result.get()
                then(value)
                return value
            } catch {
                loadFailed = lists == nil
                errorMessage = Self.message(for: error)
                return nil
            }
        }
    }

    private func show(_ snapshot: Snapshot) {
        let animated = lists != nil && (snapshot.detail == nil || detail != nil)
        withAnimation(animated ? .default : nil) {
            if lists != snapshot.lists { lists = snapshot.lists }
            // Le détail reste affiché pendant le retour vers les listes.
            if selection != nil, detail != snapshot.detail { detail = snapshot.detail }
        }
    }

    private static func message(for error: any Error) -> String {
        switch error {
        case StoreError.NotFound: String(localized: "Cet élément n’existe plus.")
        case StoreError.EmptyText: String(localized: "Le texte est vide.")
        case StoreError.Database(let reason): String(localized: "Problème de base de données : \(reason)")
        default: error.localizedDescription
        }
    }
}

private struct Snapshot: Sendable {
    let lists: [ListSummary]
    let detail: ListDetail?

    init(_ store: Store, openList: String?) throws {
        lists = try store.lists()
        detail = try lists.first { $0.id == openList }.map { try store.list(id: $0.id) }
    }
}
