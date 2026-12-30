import XCTest

@MainActor
final class TempoMoiUITests: XCTestCase {
    func testCreatesListThenAddsAndChecksItem() throws {
        let app = launch()
        XCTAssert(app.staticTexts["Aucune liste"].waitForExistence(timeout: 15))
        attachScreenshot("vide")

        app.buttons["Créer une liste"].tap()
        createList("Courses", in: app) { self.attachScreenshot("edition") }
        addItems(["Lait", "Pain", "Tomates"], in: app)
        attachScreenshot("ajout")

        func order() -> String {
            ["Lait", "Pain", "Tomates"].sorted {
                row($0, "À faire", in: app).frame.minY < row($1, "À faire", in: app).frame.minY
            }.joined(separator: " ")
        }
        let top = row("Lait", "À faire", in: app).coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.1))
        row("Tomates", "À faire", in: app).coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
            .press(forDuration: 1, thenDragTo: top, withVelocity: .slow, thenHoldForDuration: 1)
        Thread.sleep(forTimeInterval: 2)
        print("AUDIT long press: \(order()) menu=\(app.buttons["Supprimer"].exists)")
        if app.buttons["Supprimer"].exists {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.05)).tap()
            Thread.sleep(forTimeInterval: 1)
        }
        app.buttons["Options"].tap()
        app.buttons["Réordonner"].tap()
        Thread.sleep(forTimeInterval: 1)
        print("AUDIT edit: " + app.buttons.allElementsBoundByIndex.map { "\($0.label) \($0.frame)" }.joined(separator: "; "))
        print("AUDIT cells: " + app.collectionViews.firstMatch.debugDescription.replacingOccurrences(of: "\n", with: " / "))
        let last = row("Tomates", "À faire", in: app).frame
        app.coordinate(withNormalizedOffset: .zero)
            .withOffset(CGVector(dx: app.frame.width - 40, dy: last.midY))
            .press(forDuration: 0.5, thenDragTo: app.coordinate(withNormalizedOffset: .zero)
                .withOffset(CGVector(dx: app.frame.width - 40, dy: row("Lait", "À faire", in: app).frame.minY)),
                   withVelocity: .slow, thenHoldForDuration: 1)
        Thread.sleep(forTimeInterval: 2)
        print("AUDIT handle: \(order())")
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
    }

    private func launch(_ arguments: String...) -> XCUIApplication {
        continueAfterFailure = false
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
            app.typeText(text + "\n")
            XCTAssert(row(text, "À faire", in: app).waitForExistence(timeout: 5))
        }
        XCTAssert(app.keyboards.firstMatch.exists)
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
            print("AUDIT \(issue.compactDescription) | \(issue.detailedDescription) | \(issue.element?.debugDescription.prefix(300) ?? "-")".replacingOccurrences(of: "\n", with: " "))
            return true
        }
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
