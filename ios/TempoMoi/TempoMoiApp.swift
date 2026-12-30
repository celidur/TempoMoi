import SwiftUI

@main
struct TempoMoiApp: App {
    @State private var model: AppModel

    init() {
        let model = AppModel(database: Database(url: Self.databaseURL))
        model.load()
        _model = State(initialValue: model)
    }

    var body: some Scene {
        WindowGroup {
            RootView(model: model)
        }
    }

    /// Les tests d'interface demandent une base vide avec `--temporary-database`.
    private static var databaseURL: URL {
        let folder = ProcessInfo.processInfo.arguments.contains("--temporary-database")
            ? URL.temporaryDirectory.appending(path: UUID().uuidString)
            : URL.applicationSupportDirectory
        return folder.appending(path: "tempomoi.db")
    }
}

struct RootView: View {
    @Bindable var model: AppModel
    // Sans ça, un iPad en portrait démarre avec les listes cachées.
    @State private var columns = NavigationSplitViewVisibility.all

    var body: some View {
        NavigationSplitView(columnVisibility: $columns) {
            ListsView(model: model)
        } detail: {
            if let list = model.selectedList {
                ListDetailView(model: model, list: list).id(list.id)
            } else {
                ContentUnavailableView("Choisissez une liste", systemImage: "checklist")
            }
        }
        .navigationSplitViewStyle(.balanced)
        .sheet(item: $model.sheet) { sheet in
            Group {
                switch sheet {
                case .newList: ListEditor(model: model, list: nil)
                case .list(let list): ListEditor(model: model, list: list)
                case .item(let item): ItemEditor(model: model, item: item)
                }
            }
            .errorAlert($model.errorMessage)
        }
        // Une feuille ouverte affiche elle-même l'erreur.
        .errorAlert(model.sheet == nil ? $model.errorMessage : .constant(nil))
    }
}

private extension View {
    func errorAlert(_ message: Binding<String?>) -> some View {
        alert(
            "Action impossible",
            isPresented: Binding(get: { message.wrappedValue != nil }, set: { if !$0 { message.wrappedValue = nil } }),
            presenting: message.wrappedValue
        ) { _ in
            Button("OK") {}
        } message: {
            Text($0)
        }
    }
}
