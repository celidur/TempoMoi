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
                Text("\(Int(game.points)) points")
                    .font(.largeTitle.bold())
                    .monospacedDigit()
                    .contentTransition(.numericText())
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets())
            }
            if game.settings.boss {
                Section { BossCard(game: game) }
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
        HStack(spacing: 12) {
            Button { model.sheet = .reward(reward) } label: {
                Text(reward.name)
                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                    .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Modifier : \(reward.name)")
            Button { model.buyReward(reward) } label: {
                Text("\(Int(reward.cost)) points").monospacedDigit().frame(minHeight: 32)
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
                Toggle("Boss du jour", isOn: $settings.boss)
                if settings.boss { Toggle("Perdre des points", isOn: $settings.losses) }
                Toggle("Récompenses", isOn: $settings.rewards)
                Toggle("Grosses journées d’étude", isOn: $settings.study)
                Stepper(value: $settings.goal, in: 1...20) {
                    LabeledContent("Tâches par jour") { Text(settings.goal, format: .number) }
                }
            } footer: {
                if settings.boss, settings.losses { Text("Le boss mange des points s’il n’est pas battu.") }
            }
        }
    }
}
