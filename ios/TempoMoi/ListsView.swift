import SwiftUI

struct ListsView: View {
    @Bindable var model: AppModel
    /// À côté d'une liste ouverte, donc avec une ligne choisie à montrer.
    var sidebar = false
    @State private var editMode = EditMode.inactive

    var body: some View {
        content
            .background(Color(.systemGroupedBackground), ignoresSafeAreaEdges: .all)
            .navigationTitle("Listes")
            .toolbar {
                if model.lists?.isEmpty == false {
                    ToolbarItem(placement: .topBarLeading) { EditButton() }
                    ToolbarItem(placement: .primaryAction) {
                        Button("Nouvelle liste", systemImage: "plus") { model.sheet = .newList }
                    }
                }
            }
            .environment(\.editMode, $editMode)
            .onChange(of: model.lists?.isEmpty) { _, isEmpty in
                if isEmpty == true { editMode = .inactive }
            }
            .safeAreaInset(edge: .bottom) {
                UndoBanner(model: model, listID: nil)
            }
    }

    private var isPad: Bool { UIDevice.current.userInterfaceIdiom == .pad }

    @ViewBuilder private var content: some View {
        if let lists = model.lists {
            if lists.isEmpty {
                ContentUnavailableView {
                    Label("Aucune liste", systemImage: "checklist")
                } description: {
                    Text("Courses, valise, routine du matin : commencez par une première liste.")
                } actions: {
                    ProminentButton(title: "Créer une liste") { model.sheet = .newList }
                }
            } else {
                ScrollViewReader { proxy in
                    List(selection: $model.selection) {
                        ForEach(lists) { list in
                            ListRow(list: list, reminder: model.nextAlerts[ReminderTarget(listID: list.id)])
                                .modifier(SidebarRow(enabled: sidebar, selected: model.selection == list.id))
                                .rowActions(edit: { model.sheet = .list(list) }, delete: { model.deleteList(list) })
                        }
                        .onMove { model.moveList(from: $0, to: $1) }
                        .onDelete { $0.map { lists[$0] }.forEach { model.deleteList($0) } }
                    }
                    .listStyle(.insetGrouped)
                    // Sur iPad, une fenêtre rétrécie garde sinon la marge droite de la barre latérale : la liste est recréée.
                    .id(sidebar && isPad)
                    .onChange(of: sidebar) {
                        if isPad, let selection = model.selection { proxy.scrollTo(selection) }
                    }
                }
            }
        } else if model.loadFailed {
            LoadFailedView(model: model)
        } else {
            Color(.systemGroupedBackground).ignoresSafeArea()
        }
    }
}

/// La sélection du système est un bleu plein, où l'icône et la progression disparaissent.
private struct SidebarRow: ViewModifier {
    let enabled: Bool
    let selected: Bool

    // Sans `if` autour de `content` : une fenêtre rétrécie recréerait toutes les lignes.
    func body(content: Content) -> some View {
        content
            .environment(\.backgroundProminence, .standard)
            .listRowBackground(enabled ? background : nil)
    }

    private var background: some View {
        Color(.secondarySystemGroupedBackground)
            .overlay { if selected { Color.accentColor.opacity(0.15) } }
    }
}

private struct ListRow: View {
    let list: ListSummary
    let reminder: Alert?

    var body: some View {
        NavigationLink(value: list.id) {
            ListLabel(list: list, reminder: reminder)
        }
    }
}

/// Icône, nom et progression d'une liste.
struct ListLabel: View {
    let list: ListSummary
    let reminder: Alert?
    /// Pour une routine terminée.
    var muted = false
    @ScaledMetric private var iconSize = 36

    var body: some View {
        let color = muted ? Color.secondary : ListColor(name: list.color).color
        HStack(spacing: 12) {
            Image(systemName: ListIcon(name: list.icon).symbol)
                .foregroundStyle(color)
                .frame(width: iconSize, height: iconSize)
                .background(color.opacity(0.15), in: .rect(cornerRadius: iconSize / 4))
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(list.name).foregroundStyle(muted ? Color.secondary : .primary)
                Group {
                    if list.total == 0 {
                        Text("Aucun élément")
                    } else if list.kind == .template {
                        Text("\(Int(list.total)) éléments")
                    } else {
                        Text("\(Int(list.done)) sur \(Int(list.total))").monospacedDigit()
                    }
                }
                .font(.subheadline)
                // Le style `.secondary` blanchit sur une ligne choisie au clavier.
                .foregroundStyle(Color(.secondaryLabel))
                if let reminder { ReminderLabel(alert: reminder) }
            }
        }
        .padding(.vertical, 2)
    }
}

extension View {
    /// Un geste par action : côte à côte, « Modifier » n'apparaissait qu'en glissant loin.
    /// Pas de menu contextuel : l'appui long sert à déplacer la ligne.
    func rowActions(edit: @escaping () -> Void, delete: @escaping () -> Void) -> some View {
        swipeActions(edge: .leading) {
            Button("Modifier", systemImage: "pencil", action: edit).tint(.gray)
        }
        .swipeActions(edge: .trailing) {
            Button("Supprimer", systemImage: "trash", role: .destructive, action: delete)
                // La couleur de la liste remplacerait le rouge du système.
                .tint(.red)
        }
    }
}
