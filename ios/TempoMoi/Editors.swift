import SwiftUI

struct ListEditor: View {
    let model: AppModel
    /// `nil` pour une nouvelle liste.
    let list: ListSummary?

    @State private var name: String
    @State private var kind: ListKind
    @State private var color: String
    @State private var icon: String
    @State private var styleChosen = false
    @FocusState private var nameFocused: Bool

    init(model: AppModel, list: ListSummary?) {
        self.model = model
        self.list = list
        let kind = list?.kind ?? .simple
        _name = State(initialValue: list?.name ?? "")
        _kind = State(initialValue: kind)
        _color = State(initialValue: list?.color ?? kind.defaultColor.rawValue)
        _icon = State(initialValue: list?.icon ?? kind.defaultIcon.rawValue)
    }

    var body: some View {
        EditorForm(
            title: list == nil ? "Nouvelle liste" : "Modifier la liste",
            action: list == nil ? "Créer" : "Enregistrer",
            canSave: !name.isBlank,
            save: save
        ) {
            Section {
                TextField("Nom", text: $name)
                    .focused($nameFocused)
                    .submitLabel(.done)
            }
            if list == nil {
                Section("Type") {
                    Picker("Type", selection: $kind) {
                        ForEach(ListKind.all, id: \.self) { Text($0.label) }
                    }
                    .pickerStyle(.segmented)
                    .listRowInsets(EdgeInsets())
                    .listRowBackground(Color.clear)
                }
            }
            Section("Couleur") {
                choices(ListColor.allCases) { choice in
                    let selected = choice == ListColor(name: color)
                    Button {
                        color = choice.rawValue
                        styleChosen = true
                    } label: {
                        Circle()
                            .fill(choice.color)
                            .padding(5)
                            .overlay { if selected { Circle().strokeBorder(choice.color, lineWidth: 2) } }
                            .frame(width: 44, height: 44)
                    }
                    .accessibilityLabel(Text(choice.label))
                    .accessibilityAddTraits(selected ? .isSelected : [])
                }
            }
            Section("Icône") {
                choices(ListIcon.allCases) { choice in
                    let selected = choice == ListIcon(name: icon)
                    let tint = ListColor(name: color).color
                    Button {
                        icon = choice.rawValue
                        styleChosen = true
                    } label: {
                        Image(systemName: choice.symbol)
                            .font(.system(size: 20))
                            .foregroundStyle(selected ? tint : .secondary)
                            .frame(width: 44, height: 44)
                            .background(selected ? tint.opacity(0.15) : .clear, in: .rect(cornerRadius: 11))
                    }
                    .accessibilityLabel(Text(choice.label))
                    .accessibilityAddTraits(selected ? .isSelected : [])
                }
            }
        }
        .onAppear { nameFocused = list == nil }
        .onChange(of: kind) { _, kind in
            guard !styleChosen else { return }
            color = kind.defaultColor.rawValue
            icon = kind.defaultIcon.rawValue
        }
    }

    private func choices<Choice: Identifiable>(
        _ all: [Choice],
        @ViewBuilder button: @escaping (Choice) -> some View
    ) -> some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 44))], spacing: 8) {
            ForEach(all) { button($0) }
        }
        // Sans style, une ligne de formulaire déclenche tous ses boutons à la fois.
        .buttonStyle(.plain)
    }

    private func save() {
        if let list {
            model.updateList(id: list.id, name: name, color: color, icon: icon)
        } else {
            model.createList(name: name, kind: kind, color: color, icon: icon)
        }
    }
}

struct ItemEditor: View {
    let model: AppModel
    let item: Item

    @State private var text: String
    @State private var quantity: String
    @State private var note: String

    init(model: AppModel, item: Item) {
        self.model = model
        self.item = item
        _text = State(initialValue: item.text)
        _quantity = State(initialValue: item.quantity ?? "")
        _note = State(initialValue: item.note ?? "")
    }

    var body: some View {
        EditorForm(title: "Modifier l’élément", action: "Enregistrer", canSave: !text.isBlank) {
            model.updateItem(id: item.id, text: text, quantity: quantity, note: note)
        } fields: {
            Section("Texte") { TextField("Texte", text: $text) }
            Section("Quantité") { TextField("Facultative", text: $quantity) }
            Section("Note") { TextField("Facultative", text: $note, axis: .vertical).lineLimit(3...8) }
            // Le rappel d'un élément coché ne sonne plus, sauf dans une routine, qui revient.
            if !item.checked || model.lists?.first(where: { $0.id == item.listId })?.kind == .routine {
                let target = ReminderTarget(listID: item.listId, itemID: item.id)
                Section {
                    NavigationLink {
                        ReminderEditor(model: model, target: target)
                    } label: {
                        LabeledContent("Rappel") {
                            if let date = model.nextAlerts[target] { Text(date.reminderText) } else { Text("Aucun") }
                        }
                    }
                }
            }
        }
    }
}

struct EditorForm<Fields: View>: View {
    let title: LocalizedStringKey
    let action: LocalizedStringKey
    let canSave: Bool
    let save: () -> Void
    @ViewBuilder let fields: Fields
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form { fields }
                .navigationTitle(title)
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("Annuler") { dismiss() }
                    }
                    ToolbarItem(placement: .confirmationAction) {
                        Button(action, action: save).disabled(!canSave)
                    }
                }
        }
    }
}
