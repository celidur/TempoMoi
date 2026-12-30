import SwiftUI

struct ListDetailView: View {
    let model: AppModel
    let list: ListSummary

    @State private var newText = ""
    @State private var copying = false
    @State private var copyName = ""
    @State private var editMode = EditMode.inactive
    @FocusState private var addFieldFocused: Bool
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        let color = ListColor(name: list.color).color
        ScrollViewReader { proxy in
            items(color: color)
                .safeAreaInset(edge: .bottom, spacing: 0) {
                    VStack(spacing: 0) {
                        UndoBanner(model: model, listID: list.id)
                        addBar { proxy.scrollTo($0, anchor: .bottom) }
                    }
                }
        }
        .navigationTitle(list.name)
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                if editMode.isEditing {
                    Button("OK") { withAnimation { editMode = .inactive } }
                } else {
                    Menu("Options", systemImage: "ellipsis.circle") {
                        Button("Modifier la liste", systemImage: "pencil") { model.sheet = .list(list) }
                        Button("Rappel", systemImage: "bell") { model.sheet = .reminder(list) }
                        Button("Réordonner", systemImage: "arrow.up.arrow.down") {
                            withAnimation { editMode = .active }
                        }
                    }
                }
            }
        }
        .environment(\.editMode, $editMode)
        // Sinon, le clavier revient à la fermeture de la feuille et couvre les onglets.
        .onChange(of: model.sheet?.id) { _, sheet in
            if sheet != nil { addFieldFocused = false }
        }
        .alert("Utiliser ce modèle", isPresented: $copying) {
            TextField("Nom", text: $copyName)
            Button("Créer la liste") { model.copyList(id: list.id, name: copyName) }
            Button("Annuler", role: .cancel) {}
        }
        .tint(color)
    }

    private func items(color: Color) -> some View {
        // L'autre onglet peut avoir une autre liste ouverte.
        let detail = model.detail.flatMap { $0.list.id == list.id ? $0 : nil }
        let items = detail?.items ?? []
        let open = items.filter { !$0.checked }
        let done = items.filter(\.checked)
        return List {
            if let game = model.game, game.settings.enabled, game.settings.boss,
               !isTemplate, !items.isEmpty, model.inGame.contains(list.id) {
                Section { BossCard(game: game, compact: true) }
            }
            if isTemplate, !items.isEmpty {
                Section {
                    Button {
                        copyName = list.name
                        copying = true
                    } label: {
                        HStack(spacing: 12) {
                            Image(systemName: "doc.on.doc").accessibilityHidden(true)
                            Text("Utiliser ce modèle").fixedSize(horizontal: false, vertical: true)
                            Spacer(minLength: 0)
                        }
                        .foregroundStyle(color)
                        .frame(minHeight: 44)
                        .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                }
            }
            if !open.isEmpty || isTemplate && !done.isEmpty {
                Section {
                    rows(open, color: color).onMove { model.moveItem(from: $0, to: $1) }
                    // Cochés avant que les modèles n'aient plus de cases.
                    if isTemplate { rows(done, color: color) }
                }
            }
            if !done.isEmpty, !isTemplate {
                Section {
                    rows(done, color: color)
                } header: {
                    HStack {
                        Text("Terminés")
                        Spacer()
                        Button { model.clearChecked(in: list.id) } label: {
                            Text("Effacer").font(.subheadline).frame(minWidth: 44, minHeight: 44).contentShape(.rect)
                        }
                            .accessibilityLabel("Effacer les éléments terminés")
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .scrollDismissesKeyboard(.interactively)
        .overlay {
            if detail != nil, items.isEmpty {
                ContentUnavailableView(
                    "Liste vide",
                    systemImage: ListIcon(name: list.icon).symbol,
                    description: Text("Ajoutez un premier élément ci-dessous.")
                )
            }
        }
    }

    private func rows(_ items: [Item], color: Color) -> some DynamicViewContent {
        ForEach(items) { item in
            HStack(spacing: 4) {
                ItemRow(item: item, isTemplate: isTemplate, color: color, reminder: reminder(of: item)) {
                    if isTemplate { model.sheet = .item(item) } else { model.toggle(item) }
                }
                if !isTemplate {
                    Button { model.sheet = .item(item) } label: {
                        Image(systemName: "info.circle")
                            .font(.title3)
                            .foregroundStyle(color)
                            .frame(minWidth: 44, minHeight: 44)
                            .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Modifier : \(item.text)")
                    // Garde 44 points à toucher sans agrandir la ligne.
                    .padding(.vertical, -11)
                    .padding(.trailing, -12)
                }
            }
                .rowActions(edit: { model.sheet = .item(item) }, delete: { model.deleteItem(item) })
        }
        .onDelete { $0.map { items[$0] }.forEach { model.deleteItem($0) } }
    }

    private var isTemplate: Bool { list.kind == .template }

    private func reminder(of item: Item) -> Alert? {
        model.nextAlerts[ReminderTarget(listID: item.listId, itemID: item.id)]
    }

    private func addBar(scrollTo: @escaping (String) -> Void) -> some View {
        HStack(spacing: 8) {
            // En très grand texte, l'invite complète serait coupée.
            TextField(
                "Ajouter un élément",
                text: $newText,
                prompt: textSize.isAccessibilitySize ? Text("Ajouter") : Text("Ajouter un élément")
            )
                .accessibilityLabel("Ajouter un élément")
                .focused($addFieldFocused)
                .submitLabel(.next)
                .onSubmit { add(then: scrollTo) }
                .padding(.horizontal, 14)
                .padding(.vertical, 11)
                .background(Color(.secondarySystemGroupedBackground), in: .rect(cornerRadius: 22))
                .overlay { RoundedRectangle(cornerRadius: 22).strokeBorder(Color(.systemGray2)) }
            Button { add(then: scrollTo) } label: {
                Label("Ajouter", systemImage: "plus.circle.fill")
                    .labelStyle(.iconOnly)
                    .font(.title)
                    .frame(minWidth: 44, minHeight: 44)
                    .contentShape(.rect)
            }
            .disabled(newText.isBlank)
        }
        .padding(.horizontal)
        .padding(.vertical, 8)
        .background(.bar)
    }

    private func add(then scrollTo: @escaping (String) -> Void) {
        let text = newText
        guard !text.isBlank else { return }
        newText = ""
        addFieldFocused = true
        Task {
            if let item = await model.addItem(text, to: list.id).value {
                withAnimation { scrollTo(item.id) }
            } else if newText.isEmpty {
                newText = text
            }
        }
    }
}

private struct ItemRow: View {
    let item: Item
    let isTemplate: Bool
    let color: Color
    let reminder: Alert?
    let action: () -> Void

    private var checked: Bool { item.checked && !isTemplate }

    var body: some View {
        Button(action: action) {
            HStack(alignment: .firstTextBaseline, spacing: 12) {
                if isTemplate {
                    Text(verbatim: "•").foregroundStyle(color)
                } else {
                    Image(systemName: checked ? "checkmark.circle.fill" : "circle")
                        .font(.title3)
                        .foregroundStyle(checked ? AnyShapeStyle(color) : AnyShapeStyle(.secondary))
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(item.text)
                        .strikethrough(checked)
                        .foregroundStyle(checked ? .secondary : .primary)
                    if let note = item.note {
                        Text(note).font(.subheadline).foregroundStyle(.secondary).lineLimit(2)
                    }
                    if let reminder { ReminderLabel(alert: reminder) }
                }
                Spacer(minLength: 0)
                if let quantity = item.quantity {
                    Text(quantity).foregroundStyle(.secondary)
                }
            }
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
        .accessibilityValue(isTemplate ? Text(verbatim: "") : checked ? Text("Terminé") : Text("À faire"))
        .accessibilityAddTraits(isTemplate ? [] : .isToggle)
    }

    private var label: String {
        [item.text, item.quantity, item.note, reminder?.reminderLabel]
            .compactMap(\.self).joined(separator: ", ")
    }
}
