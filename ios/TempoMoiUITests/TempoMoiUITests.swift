import XCTest

@MainActor
final class TempoMoiUITests: XCTestCase {
    func testCreatesListThenAddsAndChecksItem() {
        let app = launch()
        XCTAssert(app.staticTexts["Aucune liste"].waitForExistence(timeout: 15))
        attachScreenshot("vide")

        app.buttons["Créer une liste"].tap()
        createList("Courses", in: app) { self.attachScreenshot("edition") }
        addItems(["Lait", "Pain", "Tomates"], in: app)
        attachScreenshot("ajout")

        row("Pain", "À faire", in: app).tap()
        XCTAssert(row("Pain", "Terminé", in: app).waitForExistence(timeout: 5))
        XCTAssert(app.staticTexts["Terminés"].exists)

        row("Lait", "À faire", in: app).swipeLeft()
        app.buttons["Supprimer"].firstMatch.tap()
        XCTAssert(app.buttons["Annuler"].waitForExistence(timeout: 5))
        XCTAssertFalse(row("Lait", "À faire", in: app).exists)
        attachScreenshot("annuler")
        app.buttons["Annuler"].tap()
        XCTAssert(row("Lait", "À faire", in: app).waitForExistence(timeout: 5))
        attachInBothAppearances("detail")

        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssert(app.staticTexts["1 sur 3"].waitForExistence(timeout: 5))
        app.buttons["Nouvelle liste"].tap()
        createList("Valise", type: "Modèle", in: app)
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssert(app.staticTexts["Aucun élément"].waitForExistence(timeout: 5))
        attachInBothAppearances("listes")
    }

    func testStaysUsableWithLargeText() {
        let app = launch("-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXL")
        XCTAssert(app.buttons["Créer une liste"].waitForExistence(timeout: 15))
        app.buttons["Créer une liste"].tap()
        createList("Courses", in: app)
        addItems(["Lait"], in: app)
        XCTAssert(row("Lait", "À faire", in: app).isHittable)
        attachScreenshot("grand-texte")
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

    private func attachInBothAppearances(_ name: String) {
        attachScreenshot("\(name)-clair")
        XCUIDevice.shared.appearance = .dark
        attachScreenshot("\(name)-sombre")
        XCUIDevice.shared.appearance = .light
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
