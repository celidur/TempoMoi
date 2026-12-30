import Foundation
import Testing
@preconcurrency import UserNotifications
@testable import TempoMoi

/// Garde les alertes demandées au lieu de les confier au système.
@MainActor
final class FakeAlertCenter: AlertCenter {
    private(set) var pending: [Alert] = []
    private(set) var removed: [String] = []
    var allowed = true

    func replacePending(with alerts: [Alert]) async { pending = alerts }
    func removeDelivered(_ identifier: String) { removed.append(identifier) }
    func requestAuthorization() async -> Bool { allowed }
}

@MainActor
struct ReminderTests {
    private let center = FakeAlertCenter()
    private let model: AppModel
    /// Demain à 7 h, pour ne pas dépendre de l'heure du test.
    private let tomorrow: Date

    init() throws {
        let url = URL.temporaryDirectory.appending(path: "\(UUID().uuidString)/test.db")
        model = AppModel(database: Database(url: url), alertCenter: center)
        let day = try #require(Calendar.current.date(byAdding: .day, value: 1, to: .now))
        tomorrow = try #require(Calendar.current.date(bySettingHour: 7, minute: 0, second: 0, of: day))
    }

    @Test func schedulesAndShowsItemReminder() async throws {
        let target = try await makeItem()
        await remind(target)
        #expect(center.pending.map(\.date) == [tomorrow])
        #expect(center.pending.first?.itemText == "Lait")
        #expect(model.nextAlerts == [target: tomorrow])

        let id = try #require(await model.reminder(for: target)?.id)
        await model.removeReminder(id: id).value
        await model.scheduling?.value
        #expect(center.pending.isEmpty)
        #expect(model.nextAlerts.isEmpty)
    }

    @Test func fillsTheSystemLimitWithRepeats() async throws {
        let target = ReminderTarget(listID: try await makeItem().listID)
        await remind(target, rule: .daily)
        #expect(center.pending.count == Int(SystemAlertCenter.limit))
        #expect(Set(center.pending.map(\.request.identifier)).count == center.pending.count)
        #expect(model.nextAlerts == [target: tomorrow])
    }

    @Test func doneChecksTheItem() async throws {
        await remind(try await makeItem())
        let alert = try #require(center.pending.first)
        await model.handle(.complete(reminderID: alert.reminderId, occurrence: alert.occurrence))
        #expect(model.detail?.items.first?.checked == true)
        #expect(center.pending.isEmpty)
        #expect(center.removed == [alert.identifier])
    }

    @Test func doneKeepsTheNextRepeats() async throws {
        await remind(try await makeItem(), rule: .daily)
        let alerts = center.pending
        await model.handle(.complete(reminderID: alerts[0].reminderId, occurrence: alerts[0].occurrence))
        #expect(model.detail?.items.first?.checked == false)
        #expect(center.pending.first == alerts[1])
    }

    @Test func laterRingsAgainInHalfAnHour() async throws {
        await remind(try await makeItem())
        let alert = try #require(center.pending.first)
        await model.handle(.snooze(reminderID: alert.reminderId, occurrence: alert.occurrence))
        let snoozed = try #require(center.pending.first)
        #expect(center.pending.count == 1)
        #expect(snoozed.occurrence == alert.occurrence)
        #expect(abs(snoozed.date.timeIntervalSinceNow - 30 * 60) < 10)
    }

    @Test func ignoresAnAlertWithoutReminder() async throws {
        _ = try await makeItem()
        await model.handle(.complete(reminderID: "absent", occurrence: "2027-01-04T07:00:00"))
        #expect(model.errorMessage == nil)
    }

    @Test func deletingAListSilencesItUntilUndo() async throws {
        await remind(try await makeItem())
        await model.deleteList(try #require(model.detail?.list)).value
        await model.scheduling?.value
        #expect(center.pending.isEmpty)
        await model.undoLast()?.value
        await model.scheduling?.value
        #expect(center.pending.count == 1)
    }

    @Test func openingAnAlertShowsItsList() async throws {
        let listID = try await makeItem().listID
        model.todayList = nil
        model.tab = .lists
        model.sheet = .newList
        await model.handle(.open(listID: listID))
        #expect(model.openList == listID)
        #expect(model.sheet == nil)
        await model.handle(.open(listID: "absent"))
        #expect(model.openList == listID)
    }

    @Test func keepsTheReminderWhenRefused() async throws {
        center.allowed = false
        let target = try await makeItem()
        await remind(target)
        #expect(await model.allowAlerts() == false)
        #expect(await model.reminder(for: target) != nil)
    }

    @Test func draftSurvivesSaving() async throws {
        let target = try await makeItem()
        for rule in ReminderDraft.Rule.allCases {
            var draft = ReminderDraft(date: tomorrow)
            draft.rule = rule
            if rule == .everyDays { draft.every = 3 }
            if rule == .weekdays { draft.days = [7, 1, 3] }
            _ = await model.setReminder(draft, for: target).value
            let saved = try #require(await model.reminder(for: target))
            #expect(ReminderDraft(saved) == draft)
        }
    }

    @Test func refusesDraftsThatNeverRing() {
        var draft = ReminderDraft(date: .now.addingTimeInterval(-60))
        #expect(!draft.canSave)
        draft.rule = .weekdays
        #expect(draft.canSave)
        draft.days = []
        #expect(!draft.canSave)
    }

    @Test func buildsTheSystemRequest() async throws {
        let target = try await makeItem()
        await remind(target)
        let alert = try #require(center.pending.first)
        let request = alert.request
        #expect(request.content.title == "Lait")
        #expect(request.content.body == "Courses")
        let trigger = try #require(request.trigger as? UNCalendarNotificationTrigger)
        #expect(trigger.nextTriggerDate() == tomorrow)
        #expect(AlertAction(AlertAction.done, userInfo: request.content.userInfo)
            == .complete(reminderID: alert.reminderId, occurrence: alert.occurrence))
        #expect(AlertAction(UNNotificationDefaultActionIdentifier, userInfo: request.content.userInfo)
            == .open(listID: target.listID))
        #expect(AlertAction(UNNotificationDismissActionIdentifier, userInfo: request.content.userInfo) == nil)

        await remind(ReminderTarget(listID: target.listID))
        let list = try #require(center.pending.first { $0.itemId == nil }).request.content
        #expect(list.title == "Courses")
        #expect(list.body == "C’est l’heure")
    }

    @Test func writesTimesTheSameWayEverywhere() {
        #expect(tomorrow.reminderText.hasSuffix(tomorrow.timeText))
    }

    // MARK: Outils

    private func makeItem() async throws -> ReminderTarget {
        let list = try #require(await model.createList(name: "Courses", kind: .simple, color: "green", icon: "cart").value)
        let item = try #require(await model.addItem("Lait", to: list.id).value)
        return ReminderTarget(listID: list.id, itemID: item.id)
    }

    private func remind(_ target: ReminderTarget, rule: ReminderDraft.Rule = .never) async {
        var draft = ReminderDraft(date: tomorrow)
        draft.rule = rule
        #expect(await model.setReminder(draft, for: target).value != nil)
        await model.scheduling?.value
    }
}
