import SwiftUI

struct ListDetailView: View {
    let model: AppModel
    let list: ListSummary

    @State private var newText = ""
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
        .tint(color)
    }

    private func items(color: Color) -> some View {
        let items = model.detail?.items ?? []
        let open = items.filter { !$0.checked }
        let done = items.filter(\.checked)
        return List {
            if !open.isEmpty {
                Section {
                    rows(open, color: color).onMove { model.moveItem(from: $0, to: $1) }
                }
            }
            if !done.isEmpty {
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
            if model.detail != nil, items.isEmpty {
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
            ItemRow(item: item, color: color, reminder: reminder(of: item)) { model.toggle(item) }
                .rowActions(edit: { model.sheet = .item(item) }, delete: { model.deleteItem(item) })
        }
        .onDelete { $0.map { items[$0] }.forEach { model.deleteItem($0) } }
    }

    private func reminder(of item: Item) -> Date? {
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
            Button("Ajouter", systemImage: "plus.circle.fill") { add(then: scrollTo) }
                .labelStyle(.iconOnly)
                .font(.title)
                .frame(minWidth: 44, minHeight: 44)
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
    let color: Color
    let reminder: Date?
    let toggle: () -> Void

    var body: some View {
        Button(action: toggle) {
            HStack(alignment: .firstTextBaseline, spacing: 12) {
                Image(systemName: item.checked ? "checkmark.circle.fill" : "circle")
                    .font(.title3)
                    .foregroundStyle(item.checked ? AnyShapeStyle(color) : AnyShapeStyle(.secondary))
                VStack(alignment: .leading, spacing: 2) {
                    Text(item.text)
                        .strikethrough(item.checked)
                        .foregroundStyle(item.checked ? .secondary : .primary)
                    if let note = item.note {
                        Text(note).font(.subheadline).foregroundStyle(.secondary).lineLimit(2)
                    }
                    if let reminder, !item.checked { ReminderLabel(date: reminder) }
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
        .accessibilityValue(item.checked ? Text("Terminé") : Text("À faire"))
        .accessibilityAddTraits(.isToggle)
    }

    private var label: String {
        [item.text, item.quantity, item.note, item.checked ? nil : reminder?.reminderLabel]
            .compactMap(\.self).joined(separator: ", ")
    }
}
