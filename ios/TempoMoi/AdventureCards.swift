import SwiftUI

// MARK: Compagnon

extension Pet {
    fileprivate var worn: Set<String> { Set(gear.filter(\.worn).map(\.id)) }

    /// Le nom choisi, ou celui par défaut.
    fileprivate var title: String { name.isEmpty ? String(localized: "Compagnon") : name }
}

/// Les points, à côté du compagnon s'il est activé.
struct CompanionHeader: View {
    let model: AppModel
    let game: Game

    var body: some View {
        if let companion = game.companion {
            HStack(spacing: 16) {
                Button { model.sheet = .companion } label: {
                    CompanionFigure(companion: companion)
                        .frame(width: 88, height: 88)
                        .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Modifier : \(companion.title)")
                VStack(alignment: .leading, spacing: 2) {
                    points
                    Text(companion.title).font(.headline)
                    growth(of: companion).font(.subheadline).foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
            }
        } else {
            points
        }
    }

    private var points: some View {
        Text("\(Int(game.points)) points")
            .font(.largeTitle.bold())
            .monospacedDigit()
            .contentTransition(.numericText())
    }

    private func growth(of companion: Pet) -> Text {
        guard let left = companion.nextStage else { return Text("Il a fini de grandir.") }
        return companion.stage == 0
            ? Text("Encore \(Int(left)) tâches avant l’éclosion.")
            : Text("Encore \(Int(left)) tâches pour grandir.")
    }
}

private struct CompanionFigure: View {
    let companion: Pet
    /// Couleur à l'essai, pas encore enregistrée.
    var color: String?

    var body: some View {
        let drawing = CompanionDrawing(
            color: ListColor(name: color ?? companion.color).color, stage: Int(companion.stage), worn: companion.worn)
        Canvas { context, size in
            context.scaleBy(x: size.width / 100, y: size.height / 100)
            drawing.draw(in: context)
        }
        .accessibilityHidden(true)
    }
}

struct CompanionEditor: View {
    let model: AppModel
    @State private var name: String
    @State private var color: String

    private static let maxLength = 20

    init(model: AppModel) {
        self.model = model
        _name = State(initialValue: model.game?.companion?.name ?? "")
        _color = State(initialValue: model.game?.companion?.color ?? ListColor.blue.rawValue)
    }

    var body: some View {
        EditorForm(title: "Compagnon", action: "Enregistrer", canSave: true) {
            model.setCompanion(name: name, color: color)
        } fields: {
            // Relu à chaque achat.
            if let game = model.game, let companion = game.companion {
                Section {
                    CompanionFigure(companion: companion, color: color)
                        .frame(width: 120, height: 120)
                        .frame(maxWidth: .infinity)
                        .listRowBackground(Color.clear)
                }
                Section("Nom") {
                    TextField("Nom", text: $name).submitLabel(.done)
                }
                Section("Couleur") {
                    ColorChoices(selected: color) { color = $0 }
                }
                Section("Équipement") {
                    ForEach(companion.gear, id: \.id) { GearRow(model: model, gear: $0, points: game.points) }
                }
            }
        }
        .onChange(of: name) { _, new in
            // Le cœur compte les caractères Unicode, pas les emojis entiers.
            var short = new
            while short.unicodeScalars.count > Self.maxLength { short.removeLast() }
            if short != new { name = short }
        }
    }
}

/// Un nom et son prix. En gros caractères, le prix passe sous le nom : à côté, « points » serait coupé.
struct PriceRow<Content: View>: View {
    @ViewBuilder let content: Content
    @Environment(\.dynamicTypeSize) private var size

    var body: some View {
        let layout = size.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(spacing: 12))
        layout { content }
    }
}

private struct GearRow: View {
    let model: AppModel
    let gear: Gear
    let points: UInt32

    var body: some View {
        if gear.owned {
            Toggle(name, isOn: Binding(get: { gear.worn }, set: { model.wearGear(gear.id, worn: $0) }))
        } else {
            let available = points >= gear.cost
            PriceRow {
                Text(name).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                Button { model.buyGear(gear.id) } label: {
                    Text("\(Int(gear.cost)) points").monospacedDigit().fixedSize().frame(minHeight: 32)
                }
                .buttonStyle(.bordered)
                .foregroundStyle(available ? Color.primary : .secondary)
                .disabled(!available)
                .accessibilityLabel("Prendre : \(name), \(Int(gear.cost)) points")
            }
        }
    }

    private var name: String {
        switch gear.id {
        case "glasses": String(localized: "Lunettes")
        case "hat": String(localized: "Chapeau de paille")
        case "cape": String(localized: "Cape")
        case "sword": String(localized: "Épée")
        case "crown": String(localized: "Couronne")
        default: gear.id
        }
    }
}

// MARK: Carte

struct MapCard: View {
    let map: GameMap
    let companion: Pet?
    let advance: () -> Void
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            let drawing = ZoneDrawing(
                map: map,
                companion: CompanionDrawing(
                    color: ListColor(name: companion?.color ?? "blue").color,
                    stage: companion.map { Int($0.stage) } ?? 1,
                    worn: companion?.worn ?? []))
            Canvas { context, size in
                context.scaleBy(x: size.width / 320, y: size.height / 150)
                drawing.draw(in: context)
            }
            .aspectRatio(320 / 150, contentMode: .fit)
            .overlay { if scheme == .dark { Color.black.opacity(0.25) } }
            .clipped()
            .accessibilityHidden(true)
            // Sinon, en gros caractères, le bouton est coupé au lieu de passer à la ligne.
            details.padding(16).fixedSize(horizontal: false, vertical: true)
        }
    }

    private var details: some View {
        VStack(alignment: .leading, spacing: 4) {
            zoneName.font(.headline)
            Group {
                Text("Étape \(Int(map.step) + 1) sur \(Int(map.steps))")
                if let guardian = map.guardian {
                    if guardian.left > 0 {
                        LifeBar(left: Int(guardian.left), total: Int(guardian.life)).padding(.vertical, 4)
                        Text("Un gardien barre la route : encore \(Int(guardian.left)) tâches.")
                        Text("Il garde \(Int(guardian.reward)) points.")
                    } else {
                        Text("Gardien battu, la voie est libre.")
                    }
                }
            }
            .font(.subheadline)
            .foregroundStyle(.secondary)
            if map.guardian.map({ $0.left == 0 }) ?? true {
                Button(action: advance) {
                    Text("Avancer, \(Int(map.stepCost)) points").monospacedDigit().frame(minHeight: 32)
                }
                .buttonStyle(.bordered)
                .foregroundStyle(map.canAdvance ? Color.primary : .secondary)
                .disabled(!map.canAdvance)
                .padding(.top, 4)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var zoneName: Text {
        switch map.zone {
        case 0: Text("Prairie des Débuts")
        case 1: Text("Forêt des Distractions")
        case 2: Text("Marais de la Flemme")
        case 3: Text("Montagnes du Report")
        case 4: Text("Volcan du Dernier Moment")
        case 5: Text("Château de la Procrastination")
        default: Text("Château, étage \(Int(map.zone) - 5)")
        }
    }
}

private let ink: UInt32 = 0x231942
private let gold = Color(hex: 0xFFCF33)

/// Dessin de 320 sur 150. Les mêmes formes que sur Android.
private struct ZoneDrawing {
    let map: GameMap
    let companion: CompanionDrawing

    private static let colors: [UInt32] = [0x9BDB6E, 0x3F9B5C, 0x5F8F86, 0xA9B6D6, 0xD9552F, 0x4B3B7C]
    private static let heights: [CGFloat] = [122, 114, 126, 112, 120]
    /// Un décor large s'enfonce plus : le sol, dessiné devant, est en pente.
    private static let sinking: [CGFloat] = [3, 8, 6, 14, 14, 8]

    /// Bord du sol, le même que dans `draw`.
    private static func ground(at x: CGFloat) -> CGFloat {
        let t = x.truncatingRemainder(dividingBy: 160) / 160
        let (from, bend, to): (CGFloat, CGFloat, CGFloat) = x < 160 ? (84, 66, 82) : (82, 98, 78)
        return (1 - t) * (1 - t) * from + 2 * t * (1 - t) * bend + t * t * to
    }

    func draw(in context: GraphicsContext) {
        let zone = min(Int(map.zone), Self.colors.count - 1)
        let base = Self.colors[zone]
        let near = mix(base, ink, 0.32)
        context.fill(
            Path(CGRect(x: 0, y: 0, width: 320, height: 150)), with: .color(mix(base, 0xFFFFFF, 0.55)))
        for index in 0..<6 {
            let x = 20 + 58 * CGFloat(index)
            scenery(zone, x: x, y: Self.ground(at: x) + Self.sinking[zone], color: mix(base, ink, 0.18), in: context)
        }
        let ground = Path { path in
            path.move(to: CGPoint(x: 0, y: 84))
            path.addQuadCurve(to: CGPoint(x: 160, y: 82), control: CGPoint(x: 80, y: 66))
            path.addQuadCurve(to: CGPoint(x: 320, y: 78), control: CGPoint(x: 240, y: 98))
            path.addLine(to: CGPoint(x: 320, y: 150))
            path.addLine(to: CGPoint(x: 0, y: 150))
            path.closeSubpath()
        }
        context.fill(ground, with: .color(Color(hex: base)))

        let stops = (0..<Int(map.steps)).map { index in
            CGPoint(x: 32 + 64 * CGFloat(index), y: Self.heights[index % Self.heights.count])
        }
        let trail = Path { path in
            path.move(to: CGPoint(x: -10, y: 118))
            for stop in stops { path.addLine(to: stop) }
            path.addLine(to: CGPoint(x: 330, y: 116))
        }
        context.stroke(trail, with: .color(near), style: StrokeStyle(lineWidth: 4, dash: [8, 7]))
        let here = min(Int(map.step), stops.count - 1)
        for (index, stop) in stops.enumerated() {
            context.fill(circle(stop.x, stop.y, 9), with: .color(near))
            context.fill(circle(stop.x, stop.y, 6), with: .color(index <= here ? gold : .white))
        }

        // Le gardien attend sur la dernière case, et s'écarte quand il est battu.
        let left = map.guardian.map { Int($0.left) }
        if let last = stops.last, left != 0, left != nil || here < stops.count - 1 {
            let boss = Boss(rawValue: UInt8(map.zone % 7) + 1) ?? .monday
            let drawing = BossDrawing(color: boss.color, beaten: false, tired: left == 1)
            drawing.draw(in: figure(at: CGPoint(x: last.x + (left == nil ? 0 : 12), y: last.y), side: 46, in: context))
        }
        if stops.indices.contains(here) {
            let spot = CGPoint(x: stops[here].x - ((left ?? 0) > 0 ? 34 : 0), y: stops[here].y)
            companion.draw(in: figure(at: spot, side: 50, in: context))
        }
    }

    /// De quoi dessiner dans un carré de 100 sur 100, posé debout sur `spot`.
    private func figure(at spot: CGPoint, side: CGFloat, in context: GraphicsContext) -> GraphicsContext {
        var context = context
        context.translateBy(x: spot.x - side / 2, y: spot.y - side)
        context.scaleBy(x: side / 100, y: side / 100)
        return context
    }

    private func scenery(_ zone: Int, x: CGFloat, y: CGFloat, color: Color, in context: GraphicsContext) {
        func triangle(half: CGFloat, top: CGFloat, height: CGFloat, color: Color) {
            context.fill(
                polygon([(x, top), (x + half, top + height), (x - half, top + height)]), with: .color(color))
        }
        switch zone {
        case 0:
            context.stroke(polygon([(x, y), (x, y - 20)], closed: false), with: .color(color), lineWidth: 2)
            for (dx, dy) in [(-5, 0), (5, 0), (0, -5), (0, 5)] as [(CGFloat, CGFloat)] {
                context.fill(circle(x + dx, y - 22 + dy, 4), with: .color(.white))
            }
            context.fill(circle(x, y - 22, 3.5), with: .color(gold))
        case 1:
            triangle(half: 18, top: y - 34, height: 34, color: color)
            triangle(half: 14, top: y - 50, height: 28, color: color)
        case 2:
            for dx in [-8, 0, 8] as [CGFloat] {
                let tip = x + dx * 1.4
                context.stroke(
                    polygon([(x + dx, y), (tip, y - 30 - dx)], closed: false), with: .color(color), lineWidth: 2.5)
                context.fill(oval(tip - 3, y - 42 - dx, 6, 14), with: .color(color))
            }
        case 3:
            triangle(half: 36, top: y - 58, height: 58, color: color)
            triangle(half: 11, top: y - 58, height: 18, color: .white)
        case 4:
            triangle(half: 34, top: y - 48, height: 48, color: color)
            context.fill(oval(x - 8, y - 46, 16, 8), with: .color(gold))
        default:
            context.fill(Path(CGRect(x: x - 13, y: y - 46, width: 26, height: 50)), with: .color(color))
            for dx in [-13, -4, 5] as [CGFloat] {
                context.fill(Path(CGRect(x: x + dx, y: y - 53, width: 8, height: 8)), with: .color(color))
            }
            context.fill(
                Path(roundedRect: CGRect(x: x - 4, y: y - 34, width: 8, height: 12), cornerRadius: 4),
                with: .color(gold))
        }
    }
}

/// Dessin dans un carré de 100 sur 100.
private struct CompanionDrawing {
    let color: Color
    /// 0 : œuf, 1 : petit, 2 : grand.
    let stage: Int
    let worn: Set<String>

    func draw(in original: GraphicsContext) {
        var context = original
        if stage == 1 {
            // Un petit est plus petit, les pieds au même endroit.
            context.translateBy(x: 50, y: 96)
            context.scaleBy(x: 0.82, y: 0.82)
            context.translateBy(x: -50, y: -96)
        }
        if worn.contains("cape") { cape(in: context) }
        if stage == 0 { egg(in: context) } else { creature(in: context) }
        face(in: context)
        gear(in: context)
    }

    private func cape(in context: GraphicsContext) {
        let cape = Path { path in
            path.move(to: CGPoint(x: 30, y: 50))
            path.addQuadCurve(to: CGPoint(x: 8, y: 92), control: CGPoint(x: 14, y: 70))
            path.addQuadCurve(to: CGPoint(x: 92, y: 92), control: CGPoint(x: 50, y: 98))
            path.addQuadCurve(to: CGPoint(x: 70, y: 50), control: CGPoint(x: 86, y: 70))
            path.closeSubpath()
        }
        context.fill(cape, with: .color(Color(hex: 0xD00000)))
    }

    private func egg(in context: GraphicsContext) {
        let egg = Path { path in
            path.move(to: CGPoint(x: 50, y: 22))
            path.addCurve(
                to: CGPoint(x: 80, y: 66), control1: CGPoint(x: 68, y: 22), control2: CGPoint(x: 80, y: 50))
            path.addCurve(
                to: CGPoint(x: 50, y: 95), control1: CGPoint(x: 80, y: 84), control2: CGPoint(x: 67, y: 95))
            path.addCurve(
                to: CGPoint(x: 20, y: 66), control1: CGPoint(x: 33, y: 95), control2: CGPoint(x: 20, y: 84))
            path.addCurve(
                to: CGPoint(x: 50, y: 22), control1: CGPoint(x: 20, y: 50), control2: CGPoint(x: 32, y: 22))
        }
        context.fill(egg, with: .color(color))
        for (x, y, radius) in [(34, 46, 5), (68, 80, 6), (32, 80, 4), (62, 36, 4)] as [(CGFloat, CGFloat, CGFloat)] {
            context.fill(circle(x, y, radius), with: .color(.white.opacity(0.55)))
        }
    }

    private func creature(in context: GraphicsContext) {
        if stage >= 2 {
            for side in [-1, 1] as [CGFloat] {
                context.fill(
                    polygon([(50 + 28 * side, 48), (50 + 26 * side, 22), (50 + 8 * side, 33)]), with: .color(color))
            }
        }
        for x in [37, 63] as [CGFloat] {
            let foot = oval(x - 10, 86, 20, 10)
            context.fill(foot, with: .color(color))
            context.fill(foot, with: .color(Color(hex: ink).opacity(0.35)))
        }
        context.fill(circle(50, 60, 32), with: .color(color))
        context.fill(oval(34, 66, 32, 22), with: .color(.white.opacity(0.35)))
    }

    private func face(in context: GraphicsContext) {
        for x in [39, 61] as [CGFloat] {
            context.fill(circle(x, 56, 7.5), with: .color(.white))
            context.fill(circle(x, 57, 4), with: .color(Color(hex: ink)))
        }
        let smile = Path { path in
            path.move(to: CGPoint(x: 43, y: 69))
            path.addQuadCurve(to: CGPoint(x: 57, y: 69), control: CGPoint(x: 50, y: 77))
        }
        context.stroke(smile, with: .color(Color(hex: ink)), style: StrokeStyle(lineWidth: 3.5, lineCap: .round))
    }

    private func gear(in context: GraphicsContext) {
        let dark = Color(hex: ink)
        if worn.contains("glasses") {
            for x in [39, 61] as [CGFloat] { context.stroke(circle(x, 56, 10), with: .color(dark), lineWidth: 3) }
            context.stroke(polygon([(49, 56), (51, 56)], closed: false), with: .color(dark), lineWidth: 3)
        }
        if worn.contains("hat") {
            let straw = Color(hex: 0xE9B44C)
            let dome = Path { path in
                path.move(to: CGPoint(x: 32, y: 30))
                path.addQuadCurve(to: CGPoint(x: 50, y: 6), control: CGPoint(x: 34, y: 6))
                path.addQuadCurve(to: CGPoint(x: 68, y: 30), control: CGPoint(x: 66, y: 6))
                path.closeSubpath()
            }
            context.fill(dome, with: .color(straw))
            context.fill(Path(CGRect(x: 32, y: 23, width: 36, height: 6)), with: .color(Color(hex: 0xD00000)))
            context.fill(oval(18, 26, 64, 11), with: .color(straw))
        }
        if worn.contains("crown") {
            let crown = polygon([(30, 34), (27, 10), (40, 21), (50, 6), (60, 21), (73, 10), (70, 34)])
            context.fill(crown, with: .color(gold))
            context.stroke(crown, with: .color(dark), lineWidth: 2)
        }
        if worn.contains("sword") {
            func stroke(_ from: (CGFloat, CGFloat), _ to: (CGFloat, CGFloat), _ color: Color, width: CGFloat) {
                context.stroke(
                    polygon([from, to], closed: false), with: .color(color),
                    style: StrokeStyle(lineWidth: width, lineCap: .round))
            }
            stroke((86, 72), (92, 34), Color(hex: 0x8D99AE), width: 6)
            stroke((77, 71), (95, 74), gold, width: 5)
            stroke((85, 76), (84, 84), dark, width: 5)
        }
    }
}

private func circle(_ x: CGFloat, _ y: CGFloat, _ radius: CGFloat) -> Path {
    oval(x - radius, y - radius, 2 * radius, 2 * radius)
}

private func oval(_ x: CGFloat, _ y: CGFloat, _ width: CGFloat, _ height: CGFloat) -> Path {
    Path(ellipseIn: CGRect(x: x, y: y, width: width, height: height))
}

private func polygon(_ points: [(CGFloat, CGFloat)], closed: Bool = true) -> Path {
    Path { path in
        path.addLines(points.map { CGPoint(x: $0.0, y: $0.1) })
        if closed { path.closeSubpath() }
    }
}

private func mix(_ first: UInt32, _ second: UInt32, _ part: Double) -> Color {
    func channel(_ shift: UInt32) -> Double {
        let (from, to) = (Double(first >> shift & 0xFF), Double(second >> shift & 0xFF))
        return (from + (to - from) * part) / 255
    }
    return Color(.sRGB, red: channel(16), green: channel(8), blue: channel(0), opacity: 1)
}

// MARK: Concentration

struct FocusCard: View {
    let model: AppModel
    let focus: Focus
    @State private var silent = false
    @Environment(\.openURL) private var openURL

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Séance de concentration").font(.headline)
            if let millis = focus.endsAt {
                running(until: Date(timeIntervalSince1970: Double(millis) / 1000))
            } else {
                Group {
                    Text("\(Int(focus.minutes)) minutes sans interruption rapportent \(Int(focus.points)) points.")
                    if focus.doneToday > 0 { Text("\(Int(focus.doneToday)) séances terminées aujourd’hui.") }
                }
                .font(.subheadline)
                .foregroundStyle(.secondary)
                button("Démarrer") {
                    Task { silent = await model.startFocus().value == false }
                }
            }
        }
        .padding(.vertical, 4)
        // Les points arrivent quand la partie est relue.
        .task(id: focus.endsAt) {
            guard let end = focus.endsAt else { return }
            let left = Double(end) / 1000 - model.clock().timeIntervalSince1970
            guard (try? await Task.sleep(for: .seconds(max(0, left) + 0.1))) != nil else { return }
            model.load()
        }
        .alert("Notifications désactivées", isPresented: $silent) {
            Button("Ouvrir les réglages") {
                if let url = URL(string: UIApplication.openNotificationSettingsURLString) { openURL(url) }
            }
            Button("OK", role: .cancel) {}
        } message: {
            Text("La fin de la séance ne sonnera pas tant que les notifications sont désactivées.")
        }
    }

    @ViewBuilder private func running(until end: Date) -> some View {
        // Un intervalle à l'envers arrêterait l'app.
        Text(timerInterval: min(.now, end)...end, countsDown: true, showsHours: false)
            .font(.largeTitle)
            .monospacedDigit()
        Text("Les points arrivent à la fin.").font(.subheadline).foregroundStyle(.secondary)
        button("Abandonner") { model.cancelFocus() }
    }

    private func button(_ title: LocalizedStringKey, action: @escaping () -> Void) -> some View {
        Button(action: action) { Text(title).frame(minHeight: 32) }
            .buttonStyle(.bordered)
            .foregroundStyle(Color.primary)
    }
}
