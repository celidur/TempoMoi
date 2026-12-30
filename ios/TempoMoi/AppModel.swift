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
    case reminder(ListSummary)
    case settings

    var id: String {
        switch self {
        case .newList: "new"
        case .list(let list): list.id
        case .item(let item): item.id
        case .reminder(let list): "reminder-\(list.id)"
        case .settings: "settings"
        }
    }
}

enum HomeTab {
    case today, lists
}

@MainActor @Observable
final class AppModel {
    private(set) var lists: [ListSummary]?
    private(set) var detail: ListDetail?
    private(set) var nextAlerts: [ReminderTarget: Date] = [:]
    private(set) var today: Today?
    /// En minutes après minuit.
    private(set) var dayStart = 0
    private(set) var loadFailed = false
    var undo: Undo?
    var sheet: Sheet?
    var errorMessage: String?

    var tab = HomeTab.today {
        didSet { if tab != oldValue { openListChanged() } }
    }

    /// Liste ouverte dans l'onglet « Listes ».
    var selection: String? {
        didSet { if selection != oldValue { openListChanged() } }
    }

    /// Liste ouverte dans l'onglet « Aujourd'hui ».
    var todayList: String? {
        didSet { if todayList != oldValue { openListChanged() } }
    }

    /// Liste ouverte à l'écran, dont `detail` garde le contenu.
    var openList: String? { tab == .today ? todayList : selection }

    var selectedList: ListSummary? {
        lists?.first { $0.id == selection }
    }

    @ObservationIgnored private let database: Database
    @ObservationIgnored private let alertCenter: any AlertCenter
    @ObservationIgnored private var revision = 0
    @ObservationIgnored private var refresh: Task<Void, Never>?
    /// Les tests avancent l'heure.
    @ObservationIgnored var clock: @Sendable () -> Date = { .now }
    /// Dernière programmation des alertes, qui suit la précédente.
    @ObservationIgnored private(set) var scheduling: Task<Void, Never>?

    init(database: Database, alertCenter: any AlertCenter) {
        self.database = database
        self.alertCenter = alertCenter
    }

    @discardableResult
    func load() -> Task<Void?, Never> {
        perform { _ in }
    }

    /// Ouvre une liste depuis l'accueil ou une alerte.
    func open(_ listID: String) {
        tab = .today
        todayList = listID
    }

    private func showList(_ listID: String) {
        if tab == .today { todayList = listID } else { selection = listID }
    }

    private func openListChanged() {
        if undo?.listID != nil { undo = nil }
        guard let openList else { return }
        if detail?.list.id != openList { detail = nil }
        load()
    }

    @discardableResult
    func setDayStart(minutes: Int) -> Task<Void?, Never> {
        perform {
            try $0.setDayStart(minutes: UInt32(minutes))
        } then: {
            self.sheet = nil
        }
    }

    // MARK: Listes

    @discardableResult
    func copyList(id: String, name: String) -> Task<ListSummary?, Never> {
        perform {
            try $0.copyList(id: id, name: name)
        } then: {
            self.showList($0.id)
        }
    }

    @discardableResult
    func createList(name: String, kind: ListKind, color: String, icon: String) -> Task<ListSummary?, Never> {
        perform {
            try $0.createList(name: name, kind: kind, color: color, icon: icon)
        } then: {
            self.sheet = nil
            self.showList($0.id)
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
        if todayList == list.id { todayList = nil }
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

    // MARK: Rappels

    func reminder(for target: ReminderTarget) async -> Reminder? {
        try? await database.run { try $0.reminder(listId: target.listID, itemId: target.itemID) }
    }

    @discardableResult
    func setReminder(_ draft: ReminderDraft, for target: ReminderTarget) -> Task<Reminder?, Never> {
        let (startsAt, rule) = (draft.startsAt, draft.repeat)
        return perform {
            try $0.setReminder(listId: target.listID, itemId: target.itemID, startsAt: startsAt, repeat: rule)
        }
    }

    @discardableResult
    func removeReminder(id: String) -> Task<Void?, Never> {
        perform { try $0.removeReminder(id: id) }
    }

    /// Le système ne garde aucune alerte sans autorisation : on les reprogramme une fois accordée.
    func allowAlerts() async -> Bool {
        guard await alertCenter.requestAuthorization() else { return false }
        load()
        return true
    }

    /// Se termine quand les alertes sont reprogrammées : l'app peut être suspendue juste après.
    func handle(_ action: AlertAction) async {
        switch action {
        case .open(let listID):
            await load().value
            guard lists?.contains(where: { $0.id == listID }) == true else { return }
            sheet = nil
            open(listID)
        case .complete(let reminderID, let occurrence):
            await complete(reminderID: reminderID, occurrence: occurrence).value
        case .snooze(let reminderID, let occurrence):
            await snooze(reminderID: reminderID, occurrence: occurrence).value
        }
        await scheduling?.value
    }

    @discardableResult
    func complete(reminderID: String, occurrence: String) -> Task<Void?, Never> {
        alertCenter.removeDelivered(reminderID + occurrence)
        return perform(ignoringMissing {
            try $0.completeOccurrence(reminderId: reminderID, occurrence: occurrence)
        })
    }

    @discardableResult
    func snooze(reminderID: String, occurrence: String) -> Task<Void?, Never> {
        alertCenter.removeDelivered(reminderID + occurrence)
        let until = clock().addingTimeInterval(30 * 60).millis
        return perform(ignoringMissing {
            try $0.snoozeOccurrence(reminderId: reminderID, occurrence: occurrence, untilMillis: until)
        })
    }

    /// Une alerte affichée peut survivre à son rappel : agir dessus n'est pas une erreur.
    private func ignoringMissing(
        _ change: @escaping @Sendable (Store) throws -> Void
    ) -> @Sendable (Store) throws -> Void {
        { store in
            do { try change(store) } catch StoreError.NotFound {}
        }
    }

    private func schedule(_ alerts: [Alert]) {
        let previous = scheduling
        scheduling = Task { [alertCenter] in
            await previous?.value
            await alertCenter.replacePending(with: alerts)
        }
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
        let (openList, now) = (self.openList, clock())
        return Task {
            do {
                let (result, snapshot) = try await database.run { store in
                    (Result { try change(store) }, try Snapshot(store, openList: openList, now: now))
                }
                if current == revision {
                    show(snapshot)
                    schedule(snapshot.alerts)
                    refreshLater(snapshot, now: now)
                }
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
            if nextAlerts != snapshot.nextAlerts { nextAlerts = snapshot.nextAlerts }
            if today != snapshot.today { today = snapshot.today }
            dayStart = snapshot.dayStart
            // Le détail reste affiché pendant le retour à l'écran précédent.
            if openList != nil, detail != snapshot.detail { detail = snapshot.detail }
        }
    }

    /// Si l'app reste ouverte, relit au début de la prochaine journée ou à la prochaine échéance.
    private func refreshLater(_ snapshot: Snapshot, now: Date) {
        let start = DateComponents(hour: snapshot.dayStart / 60, minute: snapshot.dayStart % 60)
        let nextDay = Calendar.current.nextDate(after: now, matching: start, matchingPolicy: .nextTime)
        refresh?.cancel()
        guard let next = [nextDay, snapshot.alerts.first?.date].compactMap(\.self).min() else { return }
        refresh = Task { [weak self] in
            // Une seconde de marge, pour ne pas relire juste avant l'heure.
            guard (try? await Task.sleep(for: .seconds(next.timeIntervalSince(now) + 1))) != nil else { return }
            self?.load()
        }
    }

    private static func message(for error: any Error) -> String {
        switch error {
        case StoreError.NotFound: String(localized: "Cet élément n’existe plus.")
        case StoreError.EmptyText: String(localized: "Le texte est vide.")
        case StoreError.InvalidReminder: String(localized: "Cette date ou cette répétition n’est pas valide.")
        case StoreError.Database(let reason): String(localized: "Problème de base de données : \(reason)")
        default: error.localizedDescription
        }
    }
}

private struct Snapshot: Sendable {
    let lists: [ListSummary]
    let detail: ListDetail?
    let alerts: [Alert]
    let nextAlerts: [ReminderTarget: Date]
    let today: Today
    let dayStart: Int

    init(_ store: Store, openList: String?, now date: Date) throws {
        let (zone, now) = (TimeZone.current.identifier, date.millis)
        _ = try store.resetRoutines(timeZone: zone, nowMillis: now)
        lists = try store.lists()
        detail = try lists.first { $0.id == openList }.map { try store.list(id: $0.id) }
        alerts = try store.upcomingAlerts(timeZone: zone, nowMillis: now, limit: SystemAlertCenter.limit)
        let next = try lists.flatMap { try store.nextAlerts(listId: $0.id, timeZone: zone, nowMillis: now) }
        nextAlerts = Dictionary(
            next.map { (ReminderTarget(listID: $0.listId, itemID: $0.itemId), $0.date) },
            uniquingKeysWith: min
        )
        today = try store.today(timeZone: zone, nowMillis: now)
        dayStart = Int(try store.dayStart())
    }
}

private extension Date {
    var millis: Int64 { Int64(timeIntervalSince1970 * 1000) }
}
