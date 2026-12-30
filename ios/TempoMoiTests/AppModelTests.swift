import Foundation
import Testing
@testable import TempoMoi

/// Passe par le vrai cœur Rust, sur une base temporaire.
@MainActor
struct AppModelTests {
    private let url = URL.temporaryDirectory.appending(path: "\(UUID().uuidString)/test.db")
    private let model: AppModel

    init() {
        model = AppModel(database: Database(url: url), alertCenter: FakeAlertCenter())
        model.tab = .lists
    }

    @Test func addsAndChecksItems() async throws {
        let list = try await openList(with: ["Lait", "Pain", "Œufs"])
        #expect(texts == ["Lait", "Pain", "Œufs"])

        let task = model.toggle(try item("Pain"))
        #expect(try item("Pain").checked, "la case change sans attendre la base")
        await task.value

        #expect(texts == ["Lait", "Œufs", "Pain"])
        #expect(model.selectedList?.id == list.id)
        #expect(model.selectedList?.done == 1)
        #expect(model.selectedList?.total == 3)

        await model.toggle(try item("Pain")).value
        #expect(texts == ["Lait", "Pain", "Œufs"])
    }

    @Test func quickTapsKeepTheLastState() async throws {
        try await openList(with: ["Lait", "Pain"])
        let tasks = [model.toggle(try item("Lait")), model.toggle(try item("Pain")), model.toggle(try item("Lait"))]
        for task in tasks { await task.value }
        #expect(try !item("Lait").checked)
        #expect(try item("Pain").checked)
        #expect(try await saved(\.checked) == [false, true])
    }

    @Test func editsItem() async throws {
        try await openList(with: ["Lait"])
        _ = await model.updateItem(id: try item("Lait").id, text: "Lait entier", quantity: "2 L", note: " ").value
        let edited = try item("Lait entier")
        #expect(edited.quantity == "2 L")
        #expect(edited.note == nil)
    }

    /// Toutes les destinations possibles de `onMove`, comparées à ce que la base a gardé.
    @Test func reordersItemsLikeOnMove() async throws {
        try await openList(with: ["A", "B", "C", "D", "Coché"])
        await model.toggle(try item("Coché")).value
        for from in 0..<4 {
            for destination in 0...4 {
                var expected = Array(texts.prefix(4))
                expected.move(fromOffsets: [from], toOffset: destination)
                await model.moveItem(from: [from], to: destination)?.value
                #expect(texts == expected + ["Coché"])
                #expect(try await saved(\.text) == expected + ["Coché"])
            }
        }
    }

    @Test func reordersLists() async throws {
        for name in ["A", "B", "C"] { await create(name) }
        await model.moveList(from: [0], to: 3)?.value
        #expect(model.lists?.map(\.name) == ["B", "C", "A"])
        await model.moveList(from: [2], to: 1)?.value
        #expect(model.lists?.map(\.name) == ["B", "A", "C"])
    }

    @Test func deletesAndRestoresItem() async throws {
        try await openList(with: ["Lait", "Pain", "Œufs"])
        await model.deleteItem(try item("Pain")).value
        #expect(texts == ["Lait", "Œufs"])
        #expect(model.undo?.message == "«\u{A0}Pain\u{A0}» supprimé")
        await model.undoLast()?.value
        #expect(texts == ["Lait", "Pain", "Œufs"])
        #expect(model.undo == nil)
    }

    @Test func clearsAndRestoresCheckedItems() async throws {
        let list = try await openList(with: ["Lait", "Pain", "Œufs"])
        await model.toggle(try item("Pain")).value
        _ = await model.clearChecked(in: list.id).value
        #expect(model.undo?.message == "1 élément effacé")
        await model.undoLast()?.value
        await model.toggle(try item("Lait")).value

        _ = await model.clearChecked(in: list.id).value
        #expect(texts == ["Œufs"])
        #expect(model.undo?.message == "2 éléments effacés")
        await model.undoLast()?.value
        #expect(Set(texts) == ["Lait", "Pain", "Œufs"])
        #expect(model.selectedList?.done == 2)
    }

    @Test func deletesAndRestoresList() async throws {
        let list = try await openList(with: ["Lait"])
        await model.deleteList(list).value
        #expect(model.lists?.isEmpty == true)
        #expect(model.selection == nil)
        await model.undoLast()?.value
        #expect(model.lists?.map(\.name) == ["Courses"])
        #expect(model.lists?.first?.total == 1)
    }

    @Test func reportsErrorsAndKeepsTheRealState() async throws {
        let list = try await openList(with: ["Lait"])
        #expect(await model.addItem("  ", to: list.id).value == nil)
        #expect(model.errorMessage == "Le texte est vide.")
        #expect(texts == ["Lait"])

        let broken = AppModel(database: Database(url: URL(filePath: "/dev/null/test.db")), alertCenter: FakeAlertCenter())
        await broken.load().value
        #expect(broken.loadFailed)
        #expect(broken.errorMessage != nil)
    }

    // MARK: Outils

    private var texts: [String] { model.detail?.items.map(\.text) ?? [] }

    private func item(_ text: String) throws -> Item {
        try #require(model.detail?.items.first { $0.text == text })
    }

    @discardableResult
    private func create(_ name: String) async -> ListSummary? {
        await model.createList(name: name, kind: .simple, color: "green", icon: "cart").value
    }

    @discardableResult
    private func openList(with texts: [String]) async throws -> ListSummary {
        let list = try #require(await create("Courses"))
        for text in texts { _ = await model.addItem(text, to: list.id).value }
        return list
    }

    /// Relit la base avec une autre connexion.
    private func saved<Value: Sendable>(_ value: KeyPath<Item, Value> & Sendable) async throws -> [Value] {
        let id = try #require(model.selection)
        return try await Database(url: url).run { try $0.list(id: id).items.map { $0[keyPath: value] } }
    }
}
