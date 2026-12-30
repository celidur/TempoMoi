import Foundation
import Testing
@testable import TempoMoi

/// Accueil, modèles et routines, avec le vrai cœur Rust et une horloge avancée à la main.
@MainActor
struct TodayTests {
    private let center = FakeAlertCenter()
    private let model: AppModel
    /// Minute en cours : le cœur date lui-même les cases cochées avec l'heure réelle.
    private let now: Date

    init() throws {
        let url = URL.temporaryDirectory.appending(path: "\(UUID().uuidString)/test.db")
        model = AppModel(database: Database(url: url), alertCenter: center)
        now = try #require(Calendar.current.dateInterval(of: .minute, for: .now)).start
    }

    @Test func movesARemindedItemFromUpcomingToLateThenDone() async throws {
        await startDay(at: hours(-1))
        let list = try await makeList("Maison", .simple, item: "Plantes")
        await remind(list, at: hours(1))
        #expect(model.today?.upcoming.map(\.title) == ["Plantes"])
        #expect(model.today?.late.isEmpty == true)

        await advance(2)
        let late = try #require(model.today?.late.first)
        #expect(late.title == "Plantes")
        #expect(model.today?.upcoming.isEmpty == true)

        await model.complete(reminderID: late.reminderId, occurrence: late.occurrence).value
        #expect(model.today?.late.isEmpty == true)
        #expect(model.detail?.items.first?.checked == true)
        #expect(center.removed == [late.identifier])
    }

    @Test func snoozesALateReminder() async throws {
        await startDay(at: hours(-1))
        await remind(try await makeList("Maison", .simple, item: "Plantes"), at: hours(1))
        await advance(2)
        let late = try #require(model.today?.late.first)
        await model.snooze(reminderID: late.reminderId, occurrence: late.occurrence).value
        #expect(model.today?.late.isEmpty == true)
        let next = try #require(model.today?.upcoming.first)
        #expect(abs(next.date.timeIntervalSince(model.clock()) - 30 * 60) < 10)
    }

    @Test func resetsRoutinesWhenTheDayStarts() async throws {
        let list = try await makeList("Matin", .routine, item: "Vitamines")
        await startDay(at: hours(2))
        await model.toggle(try #require(model.detail?.items.first)).value
        #expect(model.today?.routines.map(\.done) == [1])
        #expect(model.today?.routines.map(\.id) == [list.listID])

        await advance(3)
        #expect(model.today?.routines.map(\.done) == [0])
        #expect(model.detail?.items.first?.checked == false)
    }

    @Test func aCheckedRoutineItemKeepsItsBell() async throws {
        let target = try await makeList("Matin", .routine, item: "Vitamines")
        await startDay(at: hours(2))
        await remind(target, at: hours(1), rule: .daily)
        let before = try #require(model.nextAlerts[target]?.date)
        await model.toggle(try #require(model.detail?.items.first)).value
        let after = try #require(model.nextAlerts[target]?.date)
        #expect(after > before)
        await model.scheduling?.value
        #expect(center.pending.first?.date == after)
    }

    @Test func copiesATemplateAndOpensTheCopy() async throws {
        let template = try await makeList("Valise", .template, item: "Passeport")
        let copy = try #require(await model.copyList(id: template.listID, name: "Valise été").value)
        await model.load().value
        #expect(model.openList == copy.id)
        #expect(copy.kind == .simple)
        #expect(model.detail?.items.map(\.text) == ["Passeport"])
        #expect(model.lists?.count == 2)
    }

    @Test func eachTabKeepsItsOwnList() async throws {
        let first = try await makeList("Matin", .routine, item: "Vitamines")
        model.tab = .lists
        let second = try await makeList("Maison", .simple, item: "Plantes")
        #expect(model.detail?.list.id == second.listID)
        model.tab = .today
        await model.load().value
        #expect(model.detail?.list.id == first.listID)
        #expect(model.selection == second.listID)
    }

    @Test func savesTheDayStart() async throws {
        await model.load().value
        #expect(model.dayStart == 4 * 60)
        model.sheet = .settings
        await model.setDayStart(minutes: 5 * 60 + 30).value
        #expect(model.dayStart == 330)
        #expect(model.sheet == nil)
    }

    // MARK: Outils

    private func hours(_ count: Double) -> Date { now.addingTimeInterval(count * 3600) }

    private func advance(_ count: Double) async {
        let offset = count * 3600
        model.clock = { Date.now.addingTimeInterval(offset) }
        await model.load().value
    }

    private func startDay(at date: Date) async {
        let time = Calendar.current.dateComponents([.hour, .minute], from: date)
        await model.setDayStart(minutes: (time.hour ?? 0) * 60 + (time.minute ?? 0)).value
    }

    private func makeList(_ name: String, _ kind: ListKind, item: String) async throws -> ReminderTarget {
        let list = try #require(await model.createList(name: name, kind: kind, color: "blue", icon: "sun").value)
        let item = try #require(await model.addItem(item, to: list.id).value)
        return ReminderTarget(listID: list.id, itemID: item.id)
    }

    private func remind(_ target: ReminderTarget, at date: Date, rule: ReminderDraft.Rule = .never) async {
        var draft = ReminderDraft(date: date)
        draft.rule = rule
        #expect(await model.setReminder(draft, for: target).value != nil)
    }
}
