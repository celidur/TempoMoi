import UIKit
@preconcurrency import UserNotifications

/// Ce que le modèle demande au système. Les tests le remplacent.
@MainActor
protocol AlertCenter: AnyObject {
    /// Faux avant iOS 26 : une alarme y est une simple notification.
    var offersAlarms: Bool { get }
    /// Remplace toutes les alertes en attente. Une alarme en cours ne sonne plus si elle n'est pas dans `late`.
    func replacePending(with alerts: [Alert], late: [Alert]) async
    /// Retire une alerte déjà affichée.
    func removeDelivered(_ identifier: String)
    /// Demande l'autorisation si ce n'est pas déjà fait, et renvoie la réponse.
    func requestAuthorization() async -> Bool
    func requestAlarms() async -> Bool
    /// Prévient à la fin d'une séance de concentration, ou plus du tout si `date` est `nil`.
    func scheduleFocusEnd(at date: Date?) async
}

@MainActor
final class SystemAlertCenter: NSObject, AlertCenter {
    /// Le système garde au plus 64 alertes en attente par app.
    nonisolated static let limit: UInt32 = 60

    private static let focusEnd = "focus-end"

    /// Pour « Plus tard » sur une alarme, que le système exécute hors des écrans.
    private(set) static var current: SystemAlertCenter?

    weak var model: AppModel?
    private let center = UNUserNotificationCenter.current()

    /// À appeler avant la fin du lancement, sinon l'appui qui a ouvert l'app est perdu.
    func start(model: AppModel) {
        self.model = model
        Self.current = self
        center.delegate = self
        center.setNotificationCategories([
            UNNotificationCategory(
                identifier: AlertAction.category,
                actions: [
                    UNNotificationAction(identifier: AlertAction.done, title: String(localized: "Fait")),
                    UNNotificationAction(identifier: AlertAction.later, title: String(localized: "Plus tard")),
                ],
                intentIdentifiers: []
            ),
        ])
    }

    var offersAlarms: Bool {
        if #available(iOS 26.0, *) { true } else { false }
    }

    func requestAlarms() async -> Bool {
        if #available(iOS 26.0, *) { await Alarms.requestAuthorization() } else { false }
    }

    func replacePending(with alerts: [Alert], late: [Alert]) async {
        var alarms: Set<String> = []
        if #available(iOS 26.0, *) {
            alarms = await Alarms.replace(with: alerts.filter(\.alarm), late: late.filter(\.alarm))
        }
        let pending = await center.pendingNotificationRequests()
        // Jamais deux fois la même alerte.
        let wanted = alerts.filter { !alarms.contains($0.identifier) }.map(\.request)
        let stale = Set(pending.map(\.identifier)).subtracting(wanted.map(\.identifier)).subtracting([Self.focusEnd])
        // Retirer d'abord : au-delà de 64, le système laisserait tomber des alertes.
        center.removePendingNotificationRequests(withIdentifiers: Array(stale))
        for request in wanted where !pending.contains(where: { $0.schedulesSameAlert(as: request) }) {
            // Échoue sans autorisation. Les alertes sont alors reprogrammées au retour dans l'app.
            try? await center.add(request)
        }
    }

    func scheduleFocusEnd(at date: Date?) async {
        center.removePendingNotificationRequests(withIdentifiers: [Self.focusEnd])
        guard let seconds = date?.timeIntervalSinceNow, seconds > 0 else { return }
        let content = UNMutableNotificationContent()
        content.title = String(localized: "Séance terminée")
        content.body = String(localized: "Vos points sont arrivés. Faites une pause.")
        content.sound = .default
        let trigger = UNTimeIntervalNotificationTrigger(timeInterval: seconds, repeats: false)
        // Échoue sans autorisation : l'app l'a déjà signalé.
        try? await center.add(UNNotificationRequest(identifier: Self.focusEnd, content: content, trigger: trigger))
    }

    func removeDelivered(_ identifier: String) {
        center.removeDeliveredNotifications(withIdentifiers: [identifier])
    }

    func requestAuthorization() async -> Bool {
        (try? await center.requestAuthorization(options: [.alert, .sound])) ?? false
    }
}

extension SystemAlertCenter: UNUserNotificationCenterDelegate {
    nonisolated func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .list, .sound])
        // La cloche passe à l'échéance suivante.
        Task { @MainActor in self.model?.load() }
    }

    nonisolated func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        let action = AlertAction(response.actionIdentifier, userInfo: response.notification.request.content.userInfo)
        nonisolated(unsafe) let finish = completionHandler
        Task { @MainActor in
            if let action { await self.model?.handle(action) }
            // Le système peut suspendre l'app dès cet appel.
            finish()
        }
    }
}

/// Ce que la personne a choisi sur une alerte.
enum AlertAction: Equatable, Sendable {
    case open(listID: String)
    case complete(reminderID: String, occurrence: String)
    case snooze(reminderID: String, occurrence: String)

    static let category = "reminder"
    static let done = "done"
    static let later = "later"

    init?(_ identifier: String, userInfo: [AnyHashable: Any]) {
        guard let listID = userInfo["list"] as? String,
              let reminderID = userInfo["reminder"] as? String,
              let occurrence = userInfo["occurrence"] as? String
        else { return nil }
        switch identifier {
        case UNNotificationDefaultActionIdentifier: self = .open(listID: listID)
        case Self.done: self = .complete(reminderID: reminderID, occurrence: occurrence)
        case Self.later: self = .snooze(reminderID: reminderID, occurrence: occurrence)
        default: return nil
        }
    }
}

extension Alert {
    var date: Date { Date(timeIntervalSince1970: Double(atMillis) / 1000) }
    var title: String { itemText ?? listName }
    var identifier: String { reminderId + occurrence }

    var request: UNNotificationRequest {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = itemText == nil ? String(localized: "C’est l’heure") : listName
        content.sound = .default
        content.categoryIdentifier = AlertAction.category
        content.threadIdentifier = listId
        content.userInfo = ["list": listId, "reminder": reminderId, "occurrence": occurrence]
        // Sans fuseau : après un voyage, 7 h reste 7 h même si l'app n'a pas été rouverte.
        let time = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute, .second], from: date)
        return UNNotificationRequest(
            identifier: identifier,
            content: content,
            trigger: UNCalendarNotificationTrigger(dateMatching: time, repeats: false)
        )
    }
}

private extension UNNotificationRequest {
    func schedulesSameAlert(as other: UNNotificationRequest) -> Bool {
        identifier == other.identifier
            && content.title == other.content.title
            && content.body == other.content.body
            && (trigger as? UNCalendarNotificationTrigger)?.dateComponents
            == (other.trigger as? UNCalendarNotificationTrigger)?.dateComponents
    }
}
