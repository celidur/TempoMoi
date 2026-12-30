@preconcurrency import AlarmKit
import AppIntents
import CryptoKit
import OSLog
import SwiftUI

/// Vraies alarmes d'iOS 26, qui sonnent même en silencieux.
/// Pas de compte à rebours, donc pas besoin d'extension widget.
/// Hors du fil d’affichage : chaque appel à AlarmKit interroge un autre processus.
@available(iOS 26.0, *)
enum Alarms {
    private struct Metadata: AlarmMetadata {}

    /// Le bleu clair de l'app, même en mode clair : le système l'assombrit et l'affiche sur du noir.
    private static let tint = Color(red: 0x7F / 255, green: 0xA8 / 255, blue: 0xF5 / 255)

    static func requestAuthorization() async -> Bool {
        (try? await AlarmManager.shared.requestAuthorization()) == .authorized
    }

    /// Remplace les alarmes en attente et coupe celles qui sonnent sans figurer dans `late`.
    /// Renvoie les identifiants acceptés : les autres alertes deviennent des notifications.
    static func replace(with alerts: [Alert], late: [Alert]) async -> Set<String> {
        let manager = AlarmManager.shared
        let known = (try? manager.alarms) ?? []
        let kept = Set((alerts + late).map(\.alarmID))
        for alarm in known where !kept.contains(alarm.id) {
            if alarm.state == .alerting {
                try? manager.stop(id: alarm.id)
            } else {
                try? manager.cancel(id: alarm.id)
            }
        }
        // Sans cette vérification, programmer une alarme demanderait l'autorisation à l'improviste.
        guard manager.authorizationState == .authorized else { return [] }

        let scheduled = Set(known.map(\.id))
        var accepted: Set<String> = []
        for alert in alerts {
            if !scheduled.contains(alert.alarmID) {
                // Le système limite le nombre d'alarmes, sans dire à combien. Les plus proches passent d'abord.
                guard (try? await manager.schedule(id: alert.alarmID, configuration: configuration(alert))) != nil else {
                    break
                }
            }
            accepted.insert(alert.identifier)
        }
        return accepted
    }

    /// Sans `stopIntent` : Arrêter ne coche rien, et le rappel passe en retard tout seul.
    private static func configuration(_ alert: Alert) -> AlarmManager.AlarmConfiguration<Metadata> {
        let title = LocalizedStringResource(stringLiteral: alert.title)
        let later = AlarmButton(text: "Plus tard", textColor: .white, systemImageName: "zzz")
        let content = if #available(iOS 26.1, *) {
            AlarmPresentation.Alert(title: title, secondaryButton: later, secondaryButtonBehavior: .custom)
        } else {
            AlarmPresentation.Alert(
                title: title,
                stopButton: AlarmButton(text: "Arrêter", textColor: .white, systemImageName: "stop.fill"),
                secondaryButton: later,
                secondaryButtonBehavior: .custom
            )
        }
        return .alarm(
            schedule: .fixed(alert.date),
            attributes: AlarmAttributes(
                presentation: AlarmPresentation(alert: content), metadata: Metadata(), tintColor: tint
            ),
            secondaryIntent: SnoozeAlarmIntent(alert)
        )
    }
}

/// « Plus tard » sur une alarme. S'exécute dans l'app, sans l'ouvrir.
@available(iOS 26.0, *)
struct SnoozeAlarmIntent: LiveActivityIntent {
    static let title: LocalizedStringResource = "Plus tard"
    static let isDiscoverable = false

    @Parameter(title: "Alarme") var alarmID: String
    @Parameter(title: "Rappel") var reminderID: String
    @Parameter(title: "Échéance") var occurrence: String

    init() {}

    init(_ alert: Alert) {
        alarmID = alert.alarmID.uuidString
        reminderID = alert.reminderId
        occurrence = alert.occurrence
    }

    func perform() async throws -> some IntentResult {
        // Un bouton sur mesure ne coupe pas l'alarme : elle se tait d'abord, même si l'affichage est occupé.
        if let id = UUID(uuidString: alarmID) {
            do { try AlarmManager.shared.stop(id: id) } catch { Self.log.error("Alarme non coupée : \(error)") }
        }
        await snooze()
        return .result()
    }

    private static let log = Logger(subsystem: "com.celidur.tempomoi", category: "alarmes")

    @MainActor
    private func snooze() async {
        // Créé par `TempoMoiApp.init`, y compris quand iOS relance l'app fermée pour ce bouton.
        guard let model = SystemAlertCenter.current?.model else {
            Self.log.error("Plus tard ignoré : modèle absent")
            return
        }
        await model.handle(.snooze(reminderID: reminderID, occurrence: occurrence))
    }
}

extension Alert {
    /// Toujours le même pour la même alerte. Change avec l'heure ou le texte, pour qu'elle soit reprogrammée.
    var alarmID: UUID {
        let digest = SHA256.hash(data: Data("\(identifier)|\(atMillis)|\(title)".utf8))
        return digest.withUnsafeBytes { UUID(uuid: $0.loadUnaligned(as: uuid_t.self)) }
    }
}
