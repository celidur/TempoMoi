import SwiftUI

/// Couleurs partagées avec Android. Un nom inconnu s'affiche en bleu.
enum ListColor: String, CaseIterable, Identifiable {
    case blue, green, orange, red, purple, gray

    var id: Self { self }

    init(name: String) {
        self = Self(rawValue: name) ?? .blue
    }

    var color: Color {
        let (light, dark) = hex
        return Color(UIColor { UIColor(hex: $0.userInterfaceStyle == .dark ? dark : light) })
    }

    var label: LocalizedStringResource {
        switch self {
        case .blue: "Bleu"
        case .green: "Vert"
        case .orange: "Orange"
        case .red: "Rouge"
        case .purple: "Violet"
        case .gray: "Gris"
        }
    }

    private var hex: (light: UInt32, dark: UInt32) {
        switch self {
        case .blue: (0x2F6FDE, 0x7FA8F5)
        case .green: (0x2E8B57, 0x6CC592)
        case .orange: (0xD9731A, 0xF2A35E)
        case .red: (0xD0453E, 0xF08A84)
        case .purple: (0x7A54C7, 0xB59AF0)
        case .gray: (0x66707A, 0xA6AFB8)
        }
    }
}

/// Icônes partagées avec Android. Un nom inconnu s'affiche avec l'icône de liste.
enum ListIcon: String, CaseIterable, Identifiable {
    case list, cart, suitcase, sun, home, heart, book, star

    var id: Self { self }

    init(name: String) {
        self = Self(rawValue: name) ?? .list
    }

    var symbol: String {
        switch self {
        case .list: "list.bullet"
        case .cart: "cart.fill"
        case .suitcase: "suitcase.fill"
        case .sun: "sun.max.fill"
        case .home: "house.fill"
        case .heart: "heart.fill"
        case .book: "book.fill"
        case .star: "star.fill"
        }
    }

    var label: LocalizedStringResource {
        switch self {
        case .list: "Icône liste"
        case .cart: "Chariot"
        case .suitcase: "Valise"
        case .sun: "Soleil"
        case .home: "Maison"
        case .heart: "Cœur"
        case .book: "Livre"
        case .star: "Étoile"
        }
    }
}

extension ListKind {
    static let all: [ListKind] = [.simple, .template, .routine]

    var label: LocalizedStringResource {
        switch self {
        case .simple: "Liste"
        case .template: "Modèle"
        case .routine: "Routine"
        }
    }

    var defaultColor: ListColor {
        switch self {
        case .simple: .green
        case .template: .blue
        case .routine: .orange
        }
    }

    var defaultIcon: ListIcon {
        switch self {
        case .simple: .cart
        case .template: .suitcase
        case .routine: .sun
        }
    }
}

extension Color {
    init(hex: UInt32) { self.init(uiColor: UIColor(hex: hex)) }
}

extension String {
    var isBlank: Bool { allSatisfy(\.isWhitespace) }
}

private extension UIColor {
    convenience init(hex: UInt32) {
        self.init(
            red: CGFloat(hex >> 16 & 0xFF) / 255,
            green: CGFloat(hex >> 8 & 0xFF) / 255,
            blue: CGFloat(hex & 0xFF) / 255,
            alpha: 1
        )
    }
}

extension View {
    /// Centre une liste sur un écran large, au lieu d'étirer ses cartes. Ne change rien sur iPhone.
    func readableWidth() -> some View { modifier(ReadableWidth()) }
}

private struct ReadableWidth: ViewModifier {
    private static let limit: CGFloat = 700
    @State private var width: CGFloat = 0

    func body(content: Content) -> some View {
        let extra = UIDevice.current.userInterfaceIdiom == .pad ? width - Self.limit : 0
        content
            // `nil` garde la marge du système.
            .contentMargins(.horizontal, extra > 40 ? extra / 2 : nil, for: .scrollContent)
            .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
    }
}
