import Foundation
import Testing
@testable import TempoMoi

/// Thème, export et import, avec le vrai cœur Rust et de vrais fichiers.
@MainActor
struct BackupTests {
    private let center = FakeAlertCenter()
    private let model = Self.makeModel(FakeAlertCenter())
    private let file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString).json")

    @Test func bringsEverythingToANewPhone() async throws {
        await fill(model, reminderAt: .now.addingTimeInterval(3600), alarm: true)
        await model.setTheme(.dark).value
        try await export()

        let phone = Self.makeModel(center)
        #expect(await phone.importBackup(from: file) == "Ajouté ou mis à jour : 1 liste, 1 élément et 1 rappel.")
        await phone.scheduling?.value
        #expect(phone.lists?.map(\.name) == ["Courses"])
        #expect(phone.nextAlerts.count == 1)
        #expect(phone.theme == .dark)
        #expect(center.pending.map(\.alarm) == [true])
        #expect(phone.errorMessage == nil)

        #expect(await phone.importBackup(from: file) == "Tout était déjà à jour.")
        #expect(phone.lists?.count == 1)
    }

    @Test func aPastReminderIsLateButDoesNotRing() async throws {
        await fill(model, reminderAt: .now.addingTimeInterval(3600))
        try await export()
        let phone = Self.makeModel(center)
        phone.clock = { .now.addingTimeInterval(7200) }
        #expect(await phone.importBackup(from: file) != nil)
        await phone.scheduling?.value
        #expect(phone.today?.late.count == 1)
        #expect(center.pending.isEmpty)
    }

    @Test func saysWhenImportedRemindersCannotRing() async throws {
        await fill(model, reminderAt: .now.addingTimeInterval(3600))
        try await export()
        center.allowed = false
        let message = await Self.makeModel(center).importBackup(from: file)
        #expect(message?.contains("ne sonneront pas") == true)
    }

    @Test func refusesOtherFilesWithoutTouchingTheLists() async throws {
        await fill(model, reminderAt: .now.addingTimeInterval(3600))
        for data in [Data("bonjour".utf8), Data([0xFF, 0xFE, 0x00]), Data(count: 20_000_001)] {
            try data.write(to: file)
            #expect(await model.importBackup(from: file) == nil)
            #expect(model.errorMessage == "Ce fichier n’est pas une sauvegarde TempoMoi.")
            model.errorMessage = nil
        }
        #expect(model.lists?.count == 1)
    }

    @Test func namesTheFileAfterTheLocalDay() throws {
        let day = try #require(Calendar.current.date(from: DateComponents(year: 2026, month: 12, day: 30, hour: 23)))
        #expect(BackupFile.name(on: day) == "TempoMoi-2026-12-30")
    }

    // MARK: Outils

    private static func makeModel(_ center: FakeAlertCenter) -> AppModel {
        let url = URL.temporaryDirectory.appending(path: "\(UUID().uuidString)/test.db")
        return AppModel(database: Database(url: url), alertCenter: center)
    }

    private func export() async throws {
        let text = try #require(await model.exportBackup().value)
        try Data(text.utf8).write(to: file)
    }

    private func fill(_ model: AppModel, reminderAt date: Date, alarm: Bool = false) async {
        let list = await model.createList(name: "Courses", kind: .simple, color: "green", icon: "cart").value
        guard let list, let item = await model.addItem("Lait", to: list.id).value else {
            Issue.record("liste non créée")
            return
        }
        var draft = ReminderDraft(date: date)
        draft.alarm = alarm
        #expect(await model.setReminder(draft, for: ReminderTarget(listID: list.id, itemID: item.id)).value != nil)
    }
}
