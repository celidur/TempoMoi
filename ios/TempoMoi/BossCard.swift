import SwiftUI

/// Du lundi au dimanche, comme dans docs/INTERFACE.md.
enum Boss: UInt8 {
    case monday = 1, tuesday, wednesday, thursday, friday, saturday, sunday

    var name: LocalizedStringResource {
        switch self {
        case .monday: "Baron Flemme"
        case .tuesday: "Comte Demain"
        case .wednesday: "Dame Procrastine"
        case .thursday: "Sire Scroll"
        case .friday: "Roi Canapé"
        case .saturday: "Capitaine Plus-Tard"
        case .sunday: "Duc Oreiller"
        }
    }

    var color: Color {
        switch self {
        case .monday: Color(hex: 0xC9184A)
        case .tuesday: Color(hex: 0x0A9396)
        case .wednesday: Color(hex: 0xD00000)
        case .thursday: Color(hex: 0x5A189A)
        case .friday: Color(hex: 0xBC4749)
        case .saturday: Color(hex: 0x3D5A80)
        case .sunday: Color(hex: 0x7B2CBF)
        }
    }
}

extension Game {
    var left: Int { max(0, Int(goalToday) - Int(doneToday)) }
}

struct BossCard: View {
    let game: Game
    /// Plus petite en haut d'une liste.
    var compact = false

    var body: some View {
        let boss = Boss(rawValue: game.boss) ?? .monday
        HStack(spacing: 16) {
            BossFigure(boss: boss, done: Int(game.doneToday), beaten: game.defeated, tired: game.left == 1)
                .frame(width: compact ? 44 : 80, height: compact ? 44 : 80)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 4) {
                Text(boss.name).font(.headline)
                if !game.defeated { LifeBar(left: game.left, total: Int(game.goalToday)) }
                Group {
                    if !game.defeated {
                        Text("Encore \(game.left) tâches pour le battre.")
                    } else if game.settings.losses {
                        Text("Battu ! Vos points sont à l’abri.")
                    } else {
                        Text("Battu pour aujourd’hui !")
                    }
                }
                .font(.subheadline)
                .foregroundStyle(.secondary)
                if game.threat > 0, !compact {
                    Text("Sinon, il mangera \(Int(game.threat)) points.")
                        .font(.subheadline)
                        .foregroundStyle(ListColor.red.color)
                }
                if !compact { lootText?.font(.subheadline) }
            }
            Spacer(minLength: 0)
        }
        .padding(.vertical, compact ? 0 : 4)
        .accessibilityElement(children: .combine)
    }

    /// Ce que le boss a laissé, ou ce que gardent les butins d'avant.
    private var lootText: Text? {
        guard let loot = game.loot else { return nil }
        switch loot.found {
        case .treasure: return Text("Butin : \(Int(loot.treasure)) points de plus.")
        case .shield: return Text("Butin : un bouclier contre la prochaine morsure.")
        case .potion: return Text("Butin : une potion, un coup d’avance demain.")
        case nil:
            if game.defeated { return nil }
            if game.settings.losses, loot.shields > 0 { return Text("Un bouclier protège vos points aujourd’hui.") }
            return loot.headStart ? Text("La potion d’hier vous donne un coup d’avance.") : nil
        }
    }
}

/// Muette : le texte à côté dit déjà combien de tâches il reste.
struct LifeBar: View {
    let left: Int
    let total: Int
    @ScaledMetric private var height = 6

    var body: some View {
        GeometryReader { area in
            Capsule().fill(Color(.systemGray5))
            Capsule()
                .fill(ListColor.red.color)
                .frame(width: area.size.width * CGFloat(left) / CGFloat(max(1, total)))
        }
        .frame(height: height)
        .accessibilityHidden(true)
    }
}

/// N'existe que pendant son envol : un texte transparent resterait lu et signalé par les outils d'accessibilité.
private struct FlyingHit: View {
    let ended: () -> Void
    @State private var progress = 0.0

    var body: some View {
        Text(verbatim: "−1")
            .font(.title2.bold())
            .foregroundStyle(ListColor.red.color)
            .offset(y: -28 * progress)
            .opacity(1 - progress)
            .accessibilityHidden(true)
            .onAppear {
                withAnimation(.linear(duration: 0.9)) { progress = 1 } completion: { ended() }
            }
    }
}

/// Tremble quand une tâche de plus est faite, même si elle l'a été sur un autre écran.
private struct BossFigure: View {
    let boss: Boss
    let done: Int
    let beaten: Bool
    let tired: Bool

    @State private var seen: Int?
    @State private var visible = false
    @State private var strikes = 0
    /// Coup dont le « −1 » s'envole.
    @State private var hit: Int?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        Canvas { context, size in
            context.scaleBy(x: size.width / 100, y: size.height / 100)
            BossDrawing(color: boss.color, beaten: beaten, tired: tired).draw(in: context)
        }
        .keyframeAnimator(initialValue: 0.0, trigger: strikes) { figure, shift in
            figure.offset(x: shift).rotationEffect(.degrees(shift))
        } keyframes: { _ in
            LinearKeyframe(-7, duration: 0.08)
            LinearKeyframe(7, duration: 0.1)
            LinearKeyframe(-5, duration: 0.1)
            LinearKeyframe(4, duration: 0.1)
            LinearKeyframe(0, duration: 0.12)
        }
        .overlay(alignment: .topTrailing) {
            if let hit {
                FlyingHit { if self.hit == hit { self.hit = nil } }
                    .id(hit)
                    .transition(.identity)
            }
        }
        .onAppear {
            visible = true
            strike()
        }
        .onDisappear { visible = false }
        .onChange(of: done) { strike() }
    }

    private func strike() {
        guard visible else { return }
        if let seen, done > seen, !reduceMotion {
            strikes += 1
            hit = strikes
        }
        seen = done
    }
}

struct BossDrawing {
    let color: Color
    let beaten: Bool
    let tired: Bool

    /// Dessin dans un carré de 100 sur 100.
    func draw(in context: GraphicsContext) {
        let ink = Color(hex: 0x231942)
        let round = StrokeStyle(lineWidth: 4, lineCap: .round)
        let horns = Path { path in
            path.move(to: CGPoint(x: 20, y: 36))
            path.addQuadCurve(to: CGPoint(x: 20, y: 6), control: CGPoint(x: 8, y: 18))
            path.addQuadCurve(to: CGPoint(x: 40, y: 24), control: CGPoint(x: 28, y: 18))
            path.closeSubpath()
            path.move(to: CGPoint(x: 80, y: 36))
            path.addQuadCurve(to: CGPoint(x: 80, y: 6), control: CGPoint(x: 92, y: 18))
            path.addQuadCurve(to: CGPoint(x: 60, y: 24), control: CGPoint(x: 72, y: 18))
            path.closeSubpath()
        }
        context.fill(horns, with: .color(Color(hex: 0xFFCF33)))
        context.stroke(horns, with: .color(ink), lineWidth: 2.5)

        let body = Path { path in
            path.move(to: CGPoint(x: 50, y: 18))
            path.addCurve(
                to: CGPoint(x: 90, y: 56), control1: CGPoint(x: 76, y: 18), control2: CGPoint(x: 90, y: 34))
            path.addCurve(
                to: CGPoint(x: 50, y: 94), control1: CGPoint(x: 90, y: 82), control2: CGPoint(x: 78, y: 94))
            path.addCurve(
                to: CGPoint(x: 10, y: 56), control1: CGPoint(x: 22, y: 94), control2: CGPoint(x: 10, y: 82))
            path.addCurve(
                to: CGPoint(x: 50, y: 18), control1: CGPoint(x: 10, y: 34), control2: CGPoint(x: 24, y: 18))
        }
        context.fill(body, with: .color(color))

        for (x, inward) in [(35.0, 1.0), (65.0, -1.0)] {
            if beaten {
                context.stroke(line(x - 6, 41, x + 6, 53), with: .color(ink), style: round)
                context.stroke(line(x + 6, 41, x - 6, 53), with: .color(ink), style: round)
            } else {
                context.fill(circle(x, 47, radius: 9), with: .color(.white))
                context.fill(circle(x + 2 * inward, 48, radius: 4.5), with: .color(ink))
                // Sourcils fâchés, ou inquiets au dernier coup.
                let (outer, inner) = tired ? (35.0, 29.0) : (30.0, 37.0)
                context.stroke(
                    line(x - 12 * inward, outer, x + 8 * inward, inner),
                    with: .color(ink), style: StrokeStyle(lineWidth: 5, lineCap: .round))
            }
        }
        if beaten {
            let mouth = Path { path in
                path.move(to: CGPoint(x: 34, y: 74))
                path.addQuadCurve(to: CGPoint(x: 50, y: 74), control: CGPoint(x: 42, y: 66))
                path.addQuadCurve(to: CGPoint(x: 66, y: 74), control: CGPoint(x: 58, y: 82))
            }
            context.stroke(mouth, with: .color(ink), style: round)
        } else if tired {
            context.fill(Path(ellipseIn: CGRect(x: 41, y: 67, width: 18, height: 14)), with: .color(ink))
        } else {
            let mouth = Path { path in
                path.move(to: CGPoint(x: 28, y: 67))
                path.addLine(to: CGPoint(x: 72, y: 67))
                path.addQuadCurve(to: CGPoint(x: 50, y: 84), control: CGPoint(x: 68, y: 84))
                path.addQuadCurve(to: CGPoint(x: 28, y: 67), control: CGPoint(x: 32, y: 84))
            }
            context.fill(mouth, with: .color(ink))
            let teeth = Path { path in
                for x in [34.0, 46.0, 58.0] {
                    path.addLines([CGPoint(x: x, y: 67), CGPoint(x: x + 4, y: 74), CGPoint(x: x + 8, y: 67)])
                    path.closeSubpath()
                }
            }
            context.fill(teeth, with: .color(.white))
        }
    }

    private func line(_ x1: Double, _ y1: Double, _ x2: Double, _ y2: Double) -> Path {
        Path { path in
            path.move(to: CGPoint(x: x1, y: y1))
            path.addLine(to: CGPoint(x: x2, y: y2))
        }
    }

    private func circle(_ x: Double, _ y: Double, radius: Double) -> Path {
        Path(ellipseIn: CGRect(x: x - radius, y: y - radius, width: 2 * radius, height: 2 * radius))
    }
}
