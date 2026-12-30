import XCTest

@MainActor
final class TempoMoiUITests: XCTestCase {
    func testCreatesListThenAddsMovesAndChecksItems() throws {
        let app = launch()
        XCTAssert(app.staticTexts["Aucune liste"].waitForExistence(timeout: 15))
        attachScreenshot("vide")

        app.buttons["Créer une liste"].tap()
        createList("Courses", in: app) { self.attachScreenshot("edition") }
        addItems(["Lait", "Pain", "Tomates"], in: app)
        attachScreenshot("ajout")

        drag("Tomates", above: "Lait", in: app)
        XCTAssertEqual(openItems(in: app), ["Tomates", "Lait", "Pain"])
        app.buttons["Options"].tap()
        app.buttons["Réordonner"].tap()
        XCTAssert(app.buttons["OK"].waitForExistence(timeout: 5))
        attachScreenshot("ordre")
        app.buttons["OK"].tap()

        row("Pain", "À faire", in: app).tap()
        XCTAssert(row("Pain", "Terminé", in: app).waitForExistence(timeout: 5))
        XCTAssert(app.staticTexts["Terminés"].exists)

        row("Lait", "À faire", in: app).swipeLeft()
        app.buttons["Supprimer"].firstMatch.tap()
        XCTAssert(app.buttons["Annuler"].waitForExistence(timeout: 5))
        XCTAssertFalse(row("Lait", "À faire", in: app).exists)
        XCTAssertLessThanOrEqual(app.buttons["Annuler"].frame.maxY, app.textFields["Ajouter un élément"].frame.minY)
        attachScreenshot("annuler")
        app.buttons["Annuler"].tap()
        XCTAssert(row("Lait", "À faire", in: app).waitForExistence(timeout: 5))

        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssert(app.staticTexts["1 sur 3"].waitForExistence(timeout: 5))
        app.buttons["Nouvelle liste"].tap()
        createList("Valise", type: "Modèle", in: app)
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssert(app.staticTexts["Aucun élément"].waitForExistence(timeout: 5))
        XCTAssert(app.buttons["Modifier"].exists)
        try inspectInBothAppearances("listes", in: app)

        app.staticTexts["Courses"].tap()
        XCTAssert(row("Pain", "Terminé", in: app).waitForExistence(timeout: 5))
        try inspectInBothAppearances("detail", in: app)
    }

    func testStaysUsableWithLargeText() throws {
        let app = launch("-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXL")
        XCTAssert(app.buttons["Créer une liste"].waitForExistence(timeout: 15))
        app.buttons["Créer une liste"].tap()
        createList("Courses", in: app)
        addItems(["Lait"], in: app)
        XCTAssert(row("Lait", "À faire", in: app).isHittable)
        attachScreenshot("grand-texte")
        try audit(app)
        XCUIDevice.shared.appearance = .dark
        app.buttons["Options"].tap()
        app.buttons["Modifier la liste"].tap()
        XCTAssert(app.textFields["Nom"].waitForExistence(timeout: 5))
        attachScreenshot("edition-sombre-grand-texte")
        XCUIDevice.shared.appearance = .light
    }

    /// Va jusqu'à la vraie notification : « Fait » doit cocher l'élément sans ouvrir l'app.
    func testReminderRingsAndDoneChecksTheItem() throws {
        let app = launch("--soon", "-AppleLanguages", "(fr)", "-AppleLocale", "fr_FR")
        XCTAssert(app.buttons["Créer une liste"].waitForExistence(timeout: 15))
        app.buttons["Créer une liste"].tap()
        createList("Courses", in: app)
        addItems(["Lait"], in: app)

        row("Lait", "À faire", in: app).swipeLeft()
        app.buttons["Modifier"].firstMatch.tap()
        let link = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Rappel'")).firstMatch
        XCTAssert(link.waitForExistence(timeout: 5))
        attachScreenshot("edition-element")
        link.tap()
        let page = app.navigationBars["Rappel"]
        XCTAssert(page.waitForExistence(timeout: 5))
        try inspectInBothAppearances("rappel", in: app)
        page.buttons["Enregistrer"].tap()

        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let allow = springboard.alerts.buttons.matching(NSPredicate(format: "label IN {'Allow', 'Autoriser'}")).firstMatch
        XCTAssert(allow.waitForExistence(timeout: 10))
        allow.tap()
        XCTAssert(page.waitForNonExistence(timeout: 5))
        app.buttons["Enregistrer"].tap()
        let bell = app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH 'Lait, Rappel'"))
        XCTAssert(bell.firstMatch.waitForExistence(timeout: 5))
        attachScreenshot("cloche")

        XCUIDevice.shared.press(.home)
        let banner = springboard.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier == 'NotificationShortLookView'")).firstMatch
        XCTAssert(banner.waitForExistence(timeout: 150))
        banner.press(forDuration: 1.5)
        let done = springboard.buttons["Fait"].firstMatch
        XCTAssert(done.waitForExistence(timeout: 10))
        XCTAssert(springboard.buttons["Plus tard"].firstMatch.exists)
        attachScreenshot("notification")
        done.tap()
        XCTAssertNotEqual(app.state, .runningForeground)

        app.activate()
        XCTAssert(row("Lait", "Terminé", in: app).waitForExistence(timeout: 10))
    }

    /// Mesure temporaire : quel geste rate, et la charge de la machine y est-elle pour quelque chose ?
    func testDiagDrag() throws {
        let app = launch()
        XCTAssert(app.buttons["Créer une liste"].waitForExistence(timeout: 15))
        app.buttons["Créer une liste"].tap()
        createList("Courses", in: app)
        addItems(["A", "B", "C"], in: app)
        Thread.sleep(forTimeInterval: 1)
        func order() -> [String] {
            ["A", "B", "C"].map { ($0, row($0, "À faire", in: app).frame.minY) }.sorted { $0.1 < $1.1 }.map(\.0)
        }
        for (load, threads) in [("calme", 0), ("charge", ProcessInfo.processInfo.activeProcessorCount)] {
            let stop = Flag()
            for _ in 0..<threads { Thread.detachNewThread { while !stop.isSet {} } }
            for (name, press, velocity, hold) in [
                ("actuel", 1.0, XCUIGestureVelocity.slow, 0.5),
                ("maintien", 1.0, XCUIGestureVelocity.slow, 2.0),
                ("lent", 1.0, XCUIGestureVelocity(50), 2.0),
            ] {
                var (moved, tries) = (0, 0)
                let start = Date.now
                while tries < 5, Date.now.timeIntervalSince(start) < 60 {
                    let before = order()
                    let target = row(before[0], "À faire", in: app).coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.1))
                    row(before[2], "À faire", in: app).coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
                        .press(forDuration: press, thenDragTo: target, withVelocity: velocity, thenHoldForDuration: hold)
                    Thread.sleep(forTimeInterval: 1)
                    tries += 1
                    if order() == [before[2], before[0], before[1]] { moved += 1 }
                }
                print("** DIAG \(load) \(name) : \(moved)/\(tries) en \(Int(Date.now.timeIntervalSince(start))) s")
            }
            stop.set()
        }
    }

    private func launch(_ arguments: String...) -> XCUIApplication {
        continueAfterFailure = true
        XCUIDevice.shared.appearance = .light
        let app = XCUIApplication()
        app.launchArguments = ["--temporary-database"] + arguments
        app.launch()
        return app
    }

    private func createList(
        _ name: String,
        type: String? = nil,
        in app: XCUIApplication,
        beforeSaving: () -> Void = {}
    ) {
        let field = app.textFields["Nom"]
        XCTAssert(field.waitForExistence(timeout: 5))
        field.tap()
        field.typeText(name)
        if let type { app.buttons[type].tap() }
        beforeSaving()
        app.buttons["Créer"].tap()
        XCTAssert(app.navigationBars[name].waitForExistence(timeout: 5))
    }

    /// Tape tout sans toucher le champ entre deux ajouts : le clavier doit rester ouvert.
    private func addItems(_ texts: [String], in app: XCUIApplication) {
        let field = app.textFields["Ajouter un élément"]
        XCTAssert(field.waitForExistence(timeout: 5))
        field.tap()
        for text in texts {
            let focused = expectation(for: NSPredicate(format: "hasKeyboardFocus == true"), evaluatedWith: field)
            wait(for: [focused], timeout: 10)
            app.typeText(text + "\n")
            XCTAssert(row(text, "À faire", in: app).waitForExistence(timeout: 5))
        }
        XCTAssert(app.keyboards.firstMatch.exists)
    }

    private func drag(_ text: String, above other: String, in app: XCUIApplication) {
        let target = row(other, "À faire", in: app).coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.1))
        row(text, "À faire", in: app).coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
            .press(forDuration: 1, thenDragTo: target, withVelocity: .slow, thenHoldForDuration: 0.5)
        Thread.sleep(forTimeInterval: 1)
    }

    /// Les éléments à faire, de haut en bas.
    private func openItems(in app: XCUIApplication) -> [String] {
        app.descendants(matching: .any).matching(NSPredicate(format: "value == 'À faire'"))
            .allElementsBoundByIndex.sorted { $0.frame.minY < $1.frame.minY }.map(\.label)
    }

    private func row(_ text: String, _ state: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)
            .matching(NSPredicate(format: "label == %@ AND value == %@", text, state)).firstMatch
    }

    private func inspectInBothAppearances(_ name: String, in app: XCUIApplication) throws {
        attachScreenshot("\(name)-clair")
        try audit(app)
        XCUIDevice.shared.appearance = .dark
        attachScreenshot("\(name)-sombre")
        try audit(app)
        XCUIDevice.shared.appearance = .light
    }

    private func audit(_ app: XCUIApplication) throws {
        try app.performAccessibilityAudit { issue in
            print("** DIAG audit \(issue.compactDescription) : \(issue.element?.debugDescription.prefix(400).replacingOccurrences(of: "\n", with: " / ") ?? "?")")
            // Le gris secondaire du système est juste sous le seuil, et un champ d'une ligne défile.
            return issue.compactDescription == "Contrast nearly passed"
                || issue.auditType == .textClipped && issue.element?.elementType == .textField
                || issue.auditType == .sufficientElementDescription && self.isInSystemKeyboard(issue.element, of: app)
                || issue.auditType == .dynamicType && self.isInNavigationBar(issue.element, of: app)
        }
    }

    /// Le système limite lui-même la taille du texte dans les barres de navigation.
    private func isInNavigationBar(_ element: XCUIElement?, of app: XCUIApplication) -> Bool {
        guard let element else { return false }
        let (type, frame) = (element.elementType, element.frame)
        return app.navigationBars.descendants(matching: type).allElementsBoundByIndex.contains { $0.frame == frame }
    }

    /// Le clavier d'Apple a sa propre fenêtre, et certains de ses éléments n'ont pas de description.
    private func isInSystemKeyboard(_ element: XCUIElement?, of app: XCUIApplication) -> Bool {
        guard let element, app.keyboards.firstMatch.exists else { return false }
        let (type, frame) = (element.elementType, element.frame)
        return app.windows.containing(.keyboard, identifier: nil).descendants(matching: type)
            .allElementsBoundByIndex.contains { $0.frame == frame }
    }

    private func attachScreenshot(_ name: String) {
        // Laisse finir l'animation en cours.
        Thread.sleep(forTimeInterval: 1)
        let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}

private final class Flag: @unchecked Sendable {
    private let lock = NSLock()
    private var value = false
    var isSet: Bool { lock.withLock { value } }
    func set() { lock.withLock { value = true } }
}
