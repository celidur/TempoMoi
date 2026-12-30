import Foundation

/// Ligne sur laquelle un rappel est posé : une liste entière, ou un de ses éléments.
struct ReminderTarget: Hashable, Sendable {
    let listID: String
    var itemID: String?
}

/// Ce que l'écran de rappel modifie, avant l'enregistrement.
struct ReminderDraft: Equatable, Sendable {
    enum Rule: CaseIterable {
        case never, daily, everyDays, weekdays, monthly

        var label: LocalizedStringResource {
            switch self {
            case .never: "Jamais"
            case .daily: "Chaque jour"
            case .everyDays: "Tous les N jours"
            case .weekdays: "Jours de la semaine"
            case .monthly: "Chaque mois"
            }
        }
    }

    var date: Date
    var rule = Rule.never
    var every = 2
    /// De 1 (lundi) à 7 (dimanche), comme dans le cœur.
    var days: Set<UInt8>
    var alarm = false

    init(date: Date) {
        self.date = date
        // `Calendar` compte à partir du dimanche.
        days = [UInt8((Calendar.current.component(.weekday, from: date) + 5) % 7 + 1)]
    }

    init(_ reminder: Reminder) {
        self.init(date: Self.localTime.date(from: reminder.startsAt) ?? .nextReminder)
        alarm = reminder.alarm
        switch reminder.repeat {
        case .never: rule = .never
        case .days(every: 1): rule = .daily
        case .days(let every): (rule, self.every) = (.everyDays, Int(every))
        case .weekdays(let days): (rule, self.days) = (.weekdays, Set(days))
        case .monthly: rule = .monthly
        }
    }

    var startsAt: String { Self.localTime.string(from: date) }

    var `repeat`: Repeat {
        switch rule {
        case .never: .never
        case .daily: .days(every: 1)
        case .everyDays: .days(every: UInt32(every))
        case .weekdays: .weekdays(days: Data(days.sorted()))
        case .monthly: .monthly
        }
    }

    /// Un rappel unique dans le passé ne sonnerait jamais.
    var isPast: Bool { rule == .never && date <= .now }

    var canSave: Bool { !isPast && !(rule == .weekdays && days.isEmpty) }

    /// Le format du cœur, dans le fuseau du téléphone. Les secondes sont toujours à zéro.
    private static var localTime: DateFormatter {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.timeZone = .current
        formatter.dateFormat = "yyyy-MM-dd'T'HH:mm:'00'"
        // Accepte une heure sautée par le passage à l'heure d'été.
        formatter.isLenient = true
        return formatter
    }
}

extension Date {
    /// Date proposée pour un nouveau rappel : la prochaine heure pile.
    /// Les tests d'interface demandent une alerte proche avec `--soon`.
    static var nextReminder: Date {
        let soon = ProcessInfo.processInfo.arguments.contains("--soon")
        let start = soon ? Date.now.addingTimeInterval(60) : .now
        let match = soon ? DateComponents(second: 0) : DateComponents(minute: 0, second: 0)
        return Calendar.current.nextDate(after: start, matching: match, matchingPolicy: .nextTime) ?? start
    }

    /// Par exemple « demain à 07:00 ».
    var reminderText: String { text(dateStyle: .medium) }

    /// L'heure seule, écrite comme dans `reminderText`.
    var timeText: String { text(dateStyle: .none) }

    private func text(dateStyle: DateFormatter.Style) -> String {
        let formatter = DateFormatter()
        formatter.dateStyle = dateStyle
        formatter.timeStyle = .short
        formatter.doesRelativeDateFormatting = true
        return formatter.string(from: self)
    }
}

extension Alert {
    var reminderLabel: String {
        alarm
            ? String(localized: "Alarme : \(date.reminderText)")
            : String(localized: "Rappel : \(date.reminderText)")
    }
}
