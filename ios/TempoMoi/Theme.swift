import SwiftUI

extension Theme: CaseIterable {
    public static let allCases: [Theme] = [.system, .light, .dark]

    /// Copie du réglage du cœur, lue avant le premier affichage : la base s'ouvre un peu plus tard.
    static var saved: Theme {
        get {
            switch UserDefaults.standard.string(forKey: "theme") {
            case "light": .light
            case "dark": .dark
            default: .system
            }
        }
        set {
            let name: String? = switch newValue {
            case .system: nil
            case .light: "light"
            case .dark: "dark"
            }
            UserDefaults.standard.set(name, forKey: "theme")
        }
    }

    var label: LocalizedStringKey {
        switch self {
        case .system: "Système"
        case .light: "Clair"
        case .dark: "Sombre"
        }
    }

    fileprivate var style: UIUserInterfaceStyle {
        switch self {
        case .system: .unspecified
        case .light: .light
        case .dark: .dark
        }
    }
}

/// Règle la fenêtre entière, feuilles ouvertes comprises.
/// `preferredColorScheme` ne remet pas une feuille ouverte sur « Système ».
struct WindowTheme: UIViewRepresentable {
    let theme: Theme

    func makeUIView(context: Context) -> Probe { Probe() }

    func updateUIView(_ view: Probe, context: Context) { view.theme = theme }

    final class Probe: UIView {
        var theme = Theme.system {
            didSet { apply() }
        }

        /// Avant la première image, donc sans éclair.
        override func didMoveToWindow() {
            super.didMoveToWindow()
            apply()
        }

        private func apply() {
            if let window, window.overrideUserInterfaceStyle != theme.style {
                window.overrideUserInterfaceStyle = theme.style
            }
        }
    }
}
