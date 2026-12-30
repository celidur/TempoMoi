import SwiftUI

extension Reward: Identifiable {}

/// Points, boss, journée d'étude et récompenses. L'onglet n'existe que si le jeu est activé.
struct GameView: View {
    let model: AppModel
    @State private var confirmingStudy = false

    var body: some View {
        NavigationStack {
            Group {
                if let game = model.game { content(game) } else { Color.clear }
            }
            .background(Color(.systemGroupedBackground), ignoresSafeAreaEdges: .all)
            .navigationTitle("Jeu")
            .toolbar {
                if model.game?.settings.rewards == true {
                    ToolbarItem(placement: .primaryAction) {
                        Button("Nouvelle récompense", systemImage: "plus") { model.sheet = .newReward }
                    }
                }
            }
            .safeAreaInset(edge: .bottom) { UndoBanner(model: model, listID: Undo.gameScreen) }
        }
    }

    private func content(_ game: Game) -> some View {
        List {
            Section {
                CompanionHeader(model: model, game: game)
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets())
            }
            if game.settings.boss {
                Section { BossCard(game: game) }
            }
            if let map = game.map {
                Section {
                    MapCard(map: map, companion: game.companion) { model.advance() }
                        .listRowInsets(EdgeInsets())
                }
            }
            if let focus = game.focus {
                Section { FocusCard(model: model, focus: focus) }
            }
            if game.studyToday || game.settings.study && !game.defeated {
                Section { study(game) }
            }
            if game.settings.rewards {
                Section("Récompenses") {
                    if model.rewards.isEmpty {
                        Text("Ajoutez ce qui vous fait envie, et son prix.").foregroundStyle(.secondary)
                    }
                    ForEach(model.rewards) { reward in
                        RewardRow(model: model, reward: reward, game: game)
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .readableWidth()
    }

    private func study(_ game: Game) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Grosse journée d’étude").font(.headline)
            Group {
                if game.studyToday, game.defeated {
                    Text("Objectif atteint, les récompenses sont ouvertes.")
                } else if game.studyToday {
                    Text("Encore \(game.left) tâches avant les récompenses.")
                } else if game.settings.boss {
                    Text("Deux tâches de plus aujourd’hui, et un butin doublé. Les récompenses attendent la fin.")
                } else {
                    Text("Deux tâches de plus aujourd’hui, avant de prendre une récompense.")
                }
            }
            .font(.subheadline)
            .foregroundStyle(.secondary)
            if !game.studyToday {
                Button { confirmingStudy = true } label: { Text("Commencer").frame(minHeight: 32) }
                    .buttonStyle(.bordered)
                    .foregroundStyle(Color.primary)
            }
        }
        .padding(.vertical, 4)
        .alert("Grosse journée d’étude", isPresented: $confirmingStudy) {
            Button("Commencer") { model.startStudyDay() }
            Button("Annuler", role: .cancel) {}
        } message: {
            Text("Ce choix tient jusqu’à demain.")
        }
    }
}

private struct RewardRow: View {
    let model: AppModel
    let reward: Reward
    let game: Game

    var body: some View {
        PriceRow {
            Button { model.sheet = .reward(reward) } label: {
                Text(reward.name)
                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                    .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Modifier : \(reward.name)")
            Button { model.buyReward(reward) } label: {
                Text("\(Int(reward.cost)) points").monospacedDigit().fixedSize().frame(minHeight: 32)
            }
            .buttonStyle(.bordered)
            .foregroundStyle(available ? Color.primary : .secondary)
            .disabled(!available)
            .accessibilityLabel("Prendre : \(reward.name), \(Int(reward.cost)) points")
        }
        .rowActions(edit: { model.sheet = .reward(reward) }, delete: { model.deleteReward(reward) })
    }

    private var available: Bool { !game.rewardsLocked && game.points >= reward.cost }
}

struct RewardEditor: View {
    let model: AppModel
    /// `nil` pour une nouvelle récompense.
    let reward: Reward?
    @State private var name: String
    @State private var cost: String

    init(model: AppModel, reward: Reward?) {
        self.model = model
        self.reward = reward
        _name = State(initialValue: reward?.name ?? "")
        _cost = State(initialValue: reward.map { String($0.cost) } ?? "")
    }

    private var points: UInt32? { UInt32(cost).flatMap { (1...9999).contains($0) ? $0 : nil } }

    var body: some View {
        EditorForm(title: "Récompense", action: "Enregistrer", canSave: !name.isBlank && points != nil) {
            guard let points else { return }
            model.saveReward(id: reward?.id, name: name, cost: points)
        } fields: {
            Section("Nom") { TextField("Nom", text: $name) }
            Section {
                TextField("Prix en points", text: $cost).keyboardType(.numberPad)
            } header: {
                Text("Prix en points")
            } footer: {
                if !cost.isEmpty, points == nil { Text("Entre 1 et 9999.") }
            }
        }
    }
}

struct GameSettingsSection: View {
    @Binding var settings: GameSettings

    var body: some View {
        Section {
            Toggle("Mode jeu", isOn: $settings.enabled)
        } footer: {
            Text("Chaque tâche faite rapporte des points et frappe le boss du jour.")
        }
        if settings.enabled {
            Section {
                stepper("Tâches par jour", $settings.goal, in: 1...20)
                Toggle("Boss du jour", isOn: $settings.boss)
                if settings.boss {
                    Toggle("Perdre des points", isOn: $settings.losses)
                    Toggle("Butins surprises", isOn: $settings.loot)
                }
            } footer: {
                if settings.boss {
                    VStack(alignment: .leading, spacing: 4) {
                        if settings.losses { Text("Le boss mange des points s’il n’est pas battu.") }
                        if settings.loot { Text("Un boss battu laisse parfois un cadeau.") }
                    }
                }
            }
            Section {
                Toggle("Carte", isOn: $settings.map)
                if settings.map {
                    stepper("Prix d’un pas, en points", $settings.stepCost, in: 50...500, step: 50)
                    Toggle("Gardiens de zone", isOn: $settings.guardians)
                    if settings.boss { Toggle("Boss plus forts en avançant", isOn: $settings.stronger) }
                }
            } footer: {
                VStack(alignment: .leading, spacing: 4) {
                    Text("Dépensez vos points pour avancer de zone en zone.")
                    if settings.map {
                        if settings.guardians {
                            Text("Un gardien à battre en plusieurs jours, à la fin de chaque zone.")
                        }
                        if settings.boss, settings.stronger { Text("Une tâche de plus par zone, trois au maximum.") }
                    }
                }
            }
            Section {
                Toggle("Minuteur de concentration", isOn: $settings.focus)
                if settings.focus {
                    stepper("Durée d’une séance, en minutes", $settings.focusMinutes, in: 5...60, step: 5)
                }
            }
            Section {
                Toggle("Récompenses", isOn: $settings.rewards)
                Toggle("Grosses journées d’étude", isOn: $settings.study)
                Toggle("Compagnon", isOn: $settings.companion)
            }
        }
    }

    private func stepper(
        _ title: LocalizedStringKey, _ value: Binding<UInt32>, in range: ClosedRange<UInt32>, step: Int = 1
    ) -> some View {
        Stepper(value: value, in: range, step: step) {
            LabeledContent(title) { Text(value.wrappedValue, format: .number) }
        }
    }
}
