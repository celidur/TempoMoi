import SwiftUI

/// Accueil : ce qui est en retard, les routines du jour et les prochains rappels.
struct TodayView: View {
    @Bindable var model: AppModel

    var body: some View {
        NavigationStack {
            content
                .background(Color(.systemGroupedBackground), ignoresSafeAreaEdges: .all)
                .navigationTitle("Aujourd’hui")
                .toolbar {
                    ToolbarItem(placement: .primaryAction) {
                        Button("Réglages", systemImage: "gearshape") { model.sheet = .settings }
                    }
                }
                .navigationDestination(item: $model.todayList) { id in
                    if let list = model.lists?.first(where: { $0.id == id }) {
                        ListDetailView(model: model, list: list).id(id)
                    }
                }
        }
    }

    @ViewBuilder private var content: some View {
        if let today = model.today {
            if !showsGame, today.late.isEmpty, today.routines.isEmpty, today.upcoming.isEmpty {
                ContentUnavailableView {
                    Label("Rien de prévu aujourd’hui", systemImage: "calendar")
                } description: {
                    Text("Vos rappels et vos routines du jour s’afficheront ici.")
                } actions: {
                    ProminentButton(title: "Voir mes listes") { model.tab = .lists }
                }
            } else {
                sections(today)
            }
        } else if model.loadFailed {
            LoadFailedView(model: model)
        } else {
            Color.clear
        }
    }

    private var showsGame: Bool {
        guard let game = model.game, game.settings.enabled else { return false }
        return game.settings.boss || game.bite != nil
    }

    @ViewBuilder private func gameSections(_ game: Game) -> some View {
        if let bite = game.bite {
            Section {
                VStack(alignment: .leading, spacing: 8) {
                    Text("Le boss vous a mangé \(Int(bite.points)) points.")
                    Button { model.dismissBite() } label: { Text("Compris").frame(minHeight: 32) }
                        .buttonStyle(.bordered)
                        .foregroundStyle(Color.primary)
                }
                .padding(.vertical, 4)
            }
        }
        if game.settings.boss {
            Section {
                Button { model.tab = .game } label: { BossCard(game: game).contentShape(.rect) }
                    .buttonStyle(.plain)
            }
        }
    }

    private func sections(_ today: Today) -> some View {
        List {
            if showsGame, let game = model.game { gameSections(game) }
            if !today.late.isEmpty {
                Section("En retard") {
                    ForEach(today.late, id: \.reminderId) { LateRow(model: model, alert: $0) }
                }
            }
            if !today.routines.isEmpty {
                Section("Routines") {
                    ForEach(today.routines) { list in
                        let done = list.total > 0 && list.done == list.total
                        OpenRow(symbol: done ? "checkmark" : "chevron.forward") {
                            model.open(list.id)
                        } content: {
                            ListLabel(list: list, reminder: nil, muted: done)
                        }
                    }
                }
            }
            if !today.upcoming.isEmpty {
                Section("Plus tard aujourd’hui") {
                    ForEach(today.upcoming, id: \.identifier) { alert in
                        OpenRow(symbol: "chevron.forward") {
                            model.open(alert.listId)
                        } content: {
                            HStack(alignment: .firstTextBaseline, spacing: 12) {
                                Text(alert.date.timeText)
                                    .fontWeight(.medium)
                                    .monospacedDigit()
                                AlertTitle(alert: alert)
                            }
                        }
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .readableWidth()
    }
}

private struct LateRow: View {
    let model: AppModel
    let alert: Alert

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            OpenRow(symbol: "chevron.forward") {
                model.open(alert.listId)
            } content: {
                VStack(alignment: .leading, spacing: 2) {
                    AlertTitle(alert: alert)
                    Text(alert.date.reminderText)
                        .font(.subheadline)
                        .foregroundStyle(ListColor.red.color)
                }
            }
            ViewThatFits(in: .horizontal) {
                HStack { actions }
                VStack(alignment: .leading) { actions }
            }
        }
        .padding(.vertical, 4)
    }

    @ViewBuilder private var actions: some View {
        Button { model.complete(reminderID: alert.reminderId, occurrence: alert.occurrence) } label: {
            Text("Fait").fontWeight(.semibold).frame(minWidth: 44, minHeight: 32)
        }
        .accessibilityLabel("Fait : \(alert.title)")
        .buttonStyle(.bordered)
        .foregroundStyle(Color.primary)
        Button { model.snooze(reminderID: alert.reminderId, occurrence: alert.occurrence) } label: {
            Text("Plus tard").frame(minWidth: 44, minHeight: 32)
        }
        .accessibilityLabel("Plus tard : \(alert.title)")
        .buttonStyle(.bordered)
        .foregroundStyle(Color.primary)
    }
}

/// Texte de l'élément puis sa liste, ou seulement la liste quand le rappel la vise.
private struct AlertTitle: View {
    let alert: Alert

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(alert.title)
            if alert.itemText != nil {
                Text(alert.listName).font(.subheadline).foregroundStyle(.secondary)
            }
        }
    }
}

/// Ligne qui ouvre une liste.
private struct OpenRow<Content: View>: View {
    let symbol: String
    let action: () -> Void
    @ViewBuilder let content: Content

    var body: some View {
        Button(action: action) {
            HStack {
                content
                Spacer(minLength: 0)
                Image(systemName: symbol)
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .accessibilityHidden(true)
            }
            .frame(minHeight: 44)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
    }
}

/// Bouton plein. En sombre, la couleur d'accent est claire : le texte y devient noir.
struct ProminentButton: View {
    let title: LocalizedStringKey
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(title).foregroundStyle(Color(.systemBackground))
        }
        .buttonStyle(.borderedProminent)
    }
}

struct LoadFailedView: View {
    let model: AppModel

    var body: some View {
        ContentUnavailableView {
            Label("Listes indisponibles", systemImage: "exclamationmark.triangle")
        } actions: {
            Button("Réessayer") { model.load() }
        }
    }
}

/// S'enregistre avec un bouton : une heure choisie en passant remettrait des routines à zéro.
struct SettingsEditor: View {
    let model: AppModel
    @State private var dayStart: Date
    @State private var game: GameSettings?

    init(model: AppModel) {
        self.model = model
        _dayStart = State(initialValue: Self.time(model.dayStart))
        _game = State(initialValue: model.game?.settings)
    }

    private static func time(_ minutes: Int) -> Date {
        let midnight = Calendar.current.startOfDay(for: .now)
        return Calendar.current.date(bySettingHour: minutes / 60, minute: minutes % 60, second: 0, of: midnight)
            ?? midnight
    }

    var body: some View {
        EditorForm(title: "Réglages", action: "Enregistrer", canSave: true) {
            let time = Calendar.current.dateComponents([.hour, .minute], from: dayStart)
            model.setDayStart(minutes: (time.hour ?? 0) * 60 + (time.minute ?? 0), game: game)
        } fields: {
            Section {
                DatePicker("Début de journée", selection: $dayStart, displayedComponents: .hourAndMinute)
            } footer: {
                Text("Les routines se remettent à zéro à cette heure.")
            }
            Section {
                Picker("Thème", selection: Binding(get: { model.theme }, set: { model.setTheme($0) })) {
                    ForEach(Theme.allCases, id: \.self) { Text($0.label) }
                }
            }
            if let settings = Binding($game) { GameSettingsSection(settings: settings) }
            BackupSection(model: model)
        }
        // Un import peut changer ces réglages : « Enregistrer » ne doit pas remettre les anciens.
        .onChange(of: model.dayStart) { _, minutes in dayStart = Self.time(minutes) }
        .onChange(of: model.game?.settings) { _, settings in game = settings }
    }
}
