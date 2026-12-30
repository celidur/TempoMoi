import Combine
import SwiftUI

@main
struct TempoMoiApp: App {
    @State private var model: AppModel
    @State private var alertCenter: SystemAlertCenter

    init() {
        let alertCenter = SystemAlertCenter()
        let model = AppModel(database: Database(url: Self.databaseURL), alertCenter: alertCenter)
        alertCenter.start(model: model)
        model.load()
        _model = State(initialValue: model)
        _alertCenter = State(initialValue: alertCenter)
    }

    var body: some Scene {
        WindowGroup {
            RootView(model: model)
                .background(WindowTheme(theme: model.theme))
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
    @Environment(\.scenePhase) private var scenePhase

    /// Changement de jour, d'heure ou de fuseau.
    private static let clockChanges = Publishers.MergeMany(
        [UIApplication.significantTimeChangeNotification, .NSSystemClockDidChange, .NSSystemTimeZoneDidChange]
            .map { NotificationCenter.default.publisher(for: $0) }
    ).receive(on: DispatchQueue.main)

    var body: some View {
        TabView(selection: $model.tab) {
            TodayView(model: model)
                .tabItem { Label("Aujourd’hui", systemImage: "calendar") }
                .tag(HomeTab.today)
            lists
                .tabItem { Label("Listes", systemImage: "checklist") }
                .tag(HomeTab.lists)
            if model.playing {
                GameView(model: model)
                    .tabItem { Label("Jeu", systemImage: "trophy") }
                    .tag(HomeTab.game)
            }
        }
        // Relire reprogramme aussi les alertes.
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { model.load() }
        }
        .onReceive(Self.clockChanges) { _ in model.load() }
        .sheet(item: $model.sheet) { sheet in
            Group {
                switch sheet {
                case .newList: ListEditor(model: model, list: nil)
                case .list(let list): ListEditor(model: model, list: list)
                case .item(let item): ItemEditor(model: model, item: item)
                case .newReward: RewardEditor(model: model, reward: nil)
                case .reward(let reward): RewardEditor(model: model, reward: reward)
                case .companion: CompanionEditor(model: model)
                case .settings: SettingsEditor(model: model)
                case .reminder(let list): ReminderSheet(model: model, list: list)
                }
            }
            .errorAlert($model.errorMessage)
        }
        // Une feuille ouverte affiche elle-même l'erreur.
        .errorAlert(model.sheet == nil ? $model.errorMessage : .constant(nil))
    }

    private var lists: some View {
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
