import SwiftUI

/// Rappel d'une liste, ouvert depuis son menu.
struct ReminderSheet: View {
    let model: AppModel
    let list: ListSummary
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ReminderEditor(model: model, target: ReminderTarget(listID: list.id))
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("Annuler") { dismiss() }
                    }
                }
        }
    }
}

/// Écran de rappel, seul dans une feuille ou poussé depuis l'édition d'un élément.
struct ReminderEditor: View {
    let model: AppModel
    let target: ReminderTarget

    @State private var draft: ReminderDraft?
    @State private var savedID: String?
    @State private var saving = false
    @State private var refused = false
    @State private var alarmsRefused = false
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL

    var body: some View {
        Form {
            if let draft = Binding($draft) {
                ReminderFields(draft: draft, offersAlarms: model.offersAlarms)
                if let savedID {
                    Button("Supprimer le rappel", role: .destructive) { remove(savedID) }
                }
            }
        }
        .navigationTitle("Rappel")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .confirmationAction) {
                Button("Enregistrer", action: save).disabled(saving || draft?.canSave != true)
            }
        }
        .task {
            guard draft == nil else { return }
            let reminder = await model.reminder(for: target)
            savedID = reminder?.id
            draft = reminder.map(ReminderDraft.init) ?? ReminderDraft(date: .nextReminder)
        }
        .alert("Notifications désactivées", isPresented: $refused) {
            Button("Ouvrir les réglages") {
                if let url = URL(string: UIApplication.openNotificationSettingsURLString) { openURL(url) }
                dismiss()
            }
            Button("OK", role: .cancel) { dismiss() }
        } message: {
            Text("Le rappel est enregistré, mais il ne sonnera pas tant que les notifications sont désactivées.")
        }
        .alert("Alarmes désactivées", isPresented: $alarmsRefused) {
            Button("Ouvrir les réglages") {
                if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                dismiss()
            }
            Button("OK", role: .cancel) { dismiss() }
        } message: {
            Text("Le rappel est enregistré, mais il arrivera comme une simple notification.")
        }
    }

    private func save() {
        guard let draft else { return }
        saving = true
        Task {
            defer { saving = false }
            guard await model.setReminder(draft, for: target).value != nil else { return }
            switch await model.allowAlerts(alarm: draft.alarm) {
            case .allowed: dismiss()
            case .alarmsRefused: alarmsRefused = true
            case .refused: refused = true
            }
        }
    }

    private func remove(_ id: String) {
        Task {
            if await model.removeReminder(id: id).value != nil { dismiss() }
        }
    }
}

private struct ReminderFields: View {
    @Binding var draft: ReminderDraft
    let offersAlarms: Bool

    var body: some View {
        Section {
            DatePicker("Date", selection: $draft.date, displayedComponents: .date)
            DatePicker("Heure", selection: $draft.date, displayedComponents: .hourAndMinute)
        } footer: {
            if draft.isPast { Text("Cette date est déjà passée.") }
        }
        if offersAlarms {
            Section {
                Toggle("Alarme", isOn: $draft.alarm)
            } footer: {
                Text("Sonne même en silencieux.")
            }
        }
        Section {
            Picker("Répétition", selection: $draft.rule) {
                ForEach(ReminderDraft.Rule.allCases, id: \.self) { Text($0.label) }
            }
            switch draft.rule {
            case .everyDays:
                Stepper("Tous les \(draft.every) jours", value: $draft.every, in: 2...3650)
            case .weekdays:
                weekdays
            case .never, .daily, .monthly:
                EmptyView()
            }
        }
    }

    private var weekdays: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 44), spacing: 0)], spacing: 8) {
            ForEach(1...7, id: \.self) { (day: UInt8) in
                let selected = draft.days.contains(day)
                Button {
                    draft.days.formSymmetricDifference([day])
                } label: {
                    Text(Calendar.current.veryShortStandaloneWeekdaySymbols[Int(day) % 7])
                        .fontWeight(selected ? .semibold : .regular)
                        .foregroundStyle(selected ? Color(.systemBackground) : .primary)
                        .frame(width: 40, height: 40)
                        .background(selected ? Color.primary : Color(.tertiarySystemFill), in: .circle)
                        .frame(minWidth: 44, minHeight: 44)
                        .contentShape(.rect)
                }
                .accessibilityLabel(Calendar.current.standaloneWeekdaySymbols[Int(day) % 7])
                .accessibilityAddTraits(selected ? .isSelected : [])
            }
        }
        // Sans style, une ligne de formulaire déclenche tous ses boutons à la fois.
        .buttonStyle(.plain)
    }
}

/// La cloche, ou le réveil, et la prochaine échéance d'une ligne.
struct ReminderLabel: View {
    let alert: Alert

    var body: some View {
        HStack(spacing: 4) {
            Image(systemName: alert.alarm ? "alarm.fill" : "bell.fill").imageScale(.small)
            Text(alert.date.reminderText)
        }
        .font(.subheadline)
        .foregroundStyle(Color(.secondaryLabel))
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(alert.reminderLabel)
    }
}
