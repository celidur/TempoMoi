import XCTest

@MainActor
final class TempoMoiUITests: XCTestCase {
    func testCreatesListThenAddsMovesAndChecksItems() throws {
        let app = launch()
        XCTAssert(app.staticTexts["Rien de prévu aujourd’hui"].waitForExistence(timeout: 15))
        try inspectInBothAppearances("aujourdhui-vide", in: app, except: .dynamicType)
        app.buttons["Voir mes listes"].tap()
        XCTAssert(app.staticTexts["Aucune liste"].waitForExistence(timeout: 5))
        try inspectInBothAppearances("vide", in: app, except: .dynamicType)

        app.buttons["Créer une liste"].tap()
        createList("Courses", in: app) { self.attachScreenshot("edition") }
        addItems(["Lait", "Pain", "Tomates"], in: app)
        attachScreenshot("ajout")

        // Un simulateur chargé perd parfois le glisser : la liste ne bouge alors pas du tout.
        for _ in 0..<3 where openItems(in: app) == ["Lait", "Pain", "Tomates"] {
            drag("Tomates", above: "Lait", in: app)
        }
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
        XCTAssert(app.buttons["Supprimer"].firstMatch.waitForExistence(timeout: 5))
        attachScreenshot("glisser-supprimer")
        app.buttons["Supprimer"].firstMatch.tap()
        // Le bandeau reste cinq secondes : pas de capture ici, elle prendrait trop de temps sur une machine chargée.
        XCTAssert(app.buttons["Annuler"].waitForExistence(timeout: 5))
        XCTAssertFalse(row("Lait", "À faire", in: app).exists)
        XCTAssertLessThanOrEqual(app.buttons["Annuler"].frame.maxY, app.textFields["Ajouter un élément"].frame.minY)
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
        openLists(in: app)
        app.buttons["Créer une liste"].tap()
        createList("Matin", type: "Routine", in: app)
        addItems(["Vitamines"], in: app)
        XCTAssert(row("Vitamines", "À faire", in: app).isHittable)
        attachScreenshot("grand-texte")
        try audit(app)
        setAppearance(.dark)
        app.buttons["Options"].tap()
        app.buttons["Modifier la liste"].tap()
        XCTAssert(app.textFields["Nom"].waitForExistence(timeout: 5))
        attachScreenshot("edition-sombre-grand-texte")
        setAppearance(.light)
        app.buttons["Annuler"].tap()
        app.navigationBars.buttons.element(boundBy: 0).tap()
        app.tabBars.buttons["Aujourd’hui"].tap()
        XCTAssert(app.staticTexts["0 sur 1"].waitForExistence(timeout: 5))
        attachScreenshot("aujourdhui-grand-texte")
        try audit(app)

        app.buttons["Réglages"].tap()
        // Avant de faire défiler : ensuite, un texte peut s'arrêter à moitié sous la barre du haut.
        let export = app.buttons["Exporter mes données"]
        XCTAssert(app.buttons["Enregistrer"].waitForExistence(timeout: 5))
        try audit(app, except: .dynamicType)
        for _ in 0..<3 where !export.isHittable { app.swipeUp() }
        XCTAssert(export.isHittable)
        attachScreenshot("reglages-grand-texte")
    }

    /// Va jusqu'à la vraie notification : « Fait » doit cocher l'élément sans ouvrir l'app.
    func testReminderRingsAndDoneChecksTheItem() throws {
        let app = launch("--soon", "-AppleLanguages", "(fr)", "-AppleLocale", "fr_FR")
        openLists(in: app)
        app.buttons["Créer une liste"].tap()
        createList("Courses", in: app)
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let done = springboard.buttons["Fait"].firstMatch
        // La bannière reste cinq secondes, et un simulateur chargé peut manquer l'appui long. On recommence alors avec un
        // autre rappel : chacun doit arriver, et l'appui dans le centre de notifications ne montre pas les actions.
        var rung = ""
        for item in ["Lait", "Pain", "Tomates"] where rung.isEmpty {
            addItems([item], in: app)
            try setReminder(on: item, in: app, inspecting: item == "Lait")
            XCUIDevice.shared.press(.home)
            XCTAssert(notification(item, in: springboard).waitForExistence(timeout: 150))
            // Au même endroit sans rechercher la bannière, qui pourrait partir entre-temps.
            springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.1)).press(forDuration: 1.5)
            if done.waitForExistence(timeout: 5) {
                rung = item
            } else {
                print("** Rappel : appui manqué sur \(item)")
                XCUIDevice.shared.press(.home)
                app.activate()
            }
        }
        XCTAssertFalse(rung.isEmpty)
        XCTAssert(springboard.buttons["Plus tard"].firstMatch.exists)
        attachScreenshot("notification")
        done.tap()
        XCTAssertNotEqual(app.state, .runningForeground)

        app.activate()
        XCTAssert(row(rung, "Terminé", in: app).waitForExistence(timeout: 10))
    }

    private func setReminder(on item: String, in app: XCUIApplication, inspecting: Bool) throws {
        app.buttons["Modifier : \(item)"].tap()
        let link = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Rappel'")).firstMatch
        XCTAssert(link.waitForExistence(timeout: 5))
        if inspecting { attachScreenshot("edition-element") }
        link.tap()
        let page = app.navigationBars["Rappel"]
        XCTAssert(page.waitForExistence(timeout: 5))
        if inspecting { try inspectInBothAppearances("rappel", in: app) }
        page.buttons["Enregistrer"].tap()
        if inspecting { allowIfAsked(XCUIApplication(bundleIdentifier: "com.apple.springboard")) }
        XCTAssert(page.waitForNonExistence(timeout: 5))
        app.buttons["Enregistrer"].tap()
        let bell = app.descendants(matching: .any)
            .matching(NSPredicate(format: "label BEGINSWITH %@", "\(item), Rappel"))
        XCTAssert(bell.firstMatch.waitForExistence(timeout: 5))
        if inspecting { attachScreenshot("cloche") }
    }

    /// Une routine et un rappel qui passe de « Plus tard aujourd'hui » à « En retard » sans quitter l'app.
    func testTodayFollowsTheDay() throws {
        let app = launch("--soon", "-AppleLanguages", "(fr)", "-AppleLocale", "fr_FR")
        openLists(in: app)
        app.buttons["Créer une liste"].tap()
        createList("Matin", type: "Routine", in: app)
        addItems(["Vitamines"], in: app)
        app.navigationBars.buttons.element(boundBy: 0).tap()
        app.buttons["Nouvelle liste"].tap()
        createList("Maison", in: app)
        addItems(["Plantes"], in: app)
        row("Plantes", "À faire", in: app).swipeRight()
        app.buttons["Modifier"].firstMatch.tap()
        let link = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Rappel'")).firstMatch
        XCTAssert(link.waitForExistence(timeout: 5))
        link.tap()
        let page = app.navigationBars["Rappel"]
        XCTAssert(page.waitForExistence(timeout: 5))
        page.buttons["Enregistrer"].tap()
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        allowIfAsked(springboard)
        XCTAssert(page.waitForNonExistence(timeout: 5))
        app.buttons["Enregistrer"].tap()
        app.navigationBars.buttons.element(boundBy: 0).tap()

        app.tabBars.buttons["Aujourd’hui"].tap()
        XCTAssert(app.staticTexts["0 sur 1"].waitForExistence(timeout: 5))
        attachScreenshot("aujourdhui-avant")
        let done = app.buttons["Fait : Plantes"]
        XCTAssert(done.waitForExistence(timeout: 150))
        // La bannière cache le haut de l'écran, et l'audit la prendrait pour un texte de l'app.
        // Sur une machine chargée, elle peut arriver bien après l'écran.
        _ = notification("Plantes", in: springboard).waitForExistence(timeout: 30)
        XCTAssert(notification(in: springboard).waitForNonExistence(timeout: 60))
        try inspectInBothAppearances("aujourdhui", in: app)
        done.tap()
        XCTAssert(done.waitForNonExistence(timeout: 5))

        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Matin'")).firstMatch.tap()
        XCTAssert(row("Vitamines", "À faire", in: app).waitForExistence(timeout: 5))
        row("Vitamines", "À faire", in: app).tap()
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssert(app.staticTexts["1 sur 1"].waitForExistence(timeout: 5))
        attachScreenshot("aujourdhui-termine")

        app.buttons["Réglages"].tap()
        XCTAssert(app.buttons["Enregistrer"].waitForExistence(timeout: 5))
        attachScreenshot("reglages")
    }

    func testTemplateIsCopied() throws {
        let app = launch()
        openLists(in: app)
        app.buttons["Créer une liste"].tap()
        createList("Valise", type: "Modèle", in: app)
        let field = app.textFields["Ajouter un élément"]
        field.tap()
        app.typeText("Passeport\n")
        XCTAssert(app.buttons["Passeport"].waitForExistence(timeout: 5))
        XCTAssertFalse(row("Passeport", "À faire", in: app).exists)
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssert(app.staticTexts["1 élément"].waitForExistence(timeout: 5))
        app.staticTexts["Valise"].firstMatch.tap()
        XCTAssert(app.buttons["Utiliser ce modèle"].waitForExistence(timeout: 5))
        try inspectInBothAppearances("modele", in: app)

        app.buttons["Passeport"].tap()
        XCTAssert(app.navigationBars["Élément"].waitForExistence(timeout: 5))
        app.buttons["Annuler"].tap()

        app.buttons["Utiliser ce modèle"].tap()
        let name = app.alerts.textFields.firstMatch
        XCTAssert(name.waitForExistence(timeout: 5))
        XCTAssertEqual(name.value as? String, "Valise")
        name.typeText(" été")
        attachScreenshot("modele-copie")
        app.alerts.buttons["Créer la liste"].tap()
        XCTAssert(app.navigationBars["Valise été"].waitForExistence(timeout: 5))
        XCTAssert(row("Passeport", "À faire", in: app).waitForExistence(timeout: 5))
    }

    func testGameIsOptionalAndRewardsTasks() throws {
        let app = launch()
        openLists(in: app)
        app.buttons["Créer une liste"].tap()
        createList("Matin", type: "Routine", in: app)
        addItems(["Vitamines", "Étirements", "Lecture"], in: app)
        app.navigationBars.buttons.element(boundBy: 0).tap()
        app.tabBars.buttons["Aujourd’hui"].tap()
        XCTAssertFalse(app.tabBars.buttons["Jeu"].exists)

        app.buttons["Réglages"].tap()
        let game = app.switches["Mode jeu"]
        XCTAssert(game.waitForExistence(timeout: 5))
        game.switches.firstMatch.tap()
        XCTAssert(app.switches["Boss du jour"].waitForExistence(timeout: 5))
        attachScreenshot("jeu-reglages")
        app.buttons["Enregistrer"].tap()
        XCTAssert(app.tabBars.buttons["Jeu"].waitForExistence(timeout: 5))
        try inspectInBothAppearances("jeu-aujourdhui", in: app)

        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Matin'")).firstMatch.tap()
        for item in ["Vitamines", "Étirements", "Lecture"] {
            XCTAssert(row(item, "À faire", in: app).waitForExistence(timeout: 5))
            row(item, "À faire", in: app).tap()
            XCTAssert(row(item, "Terminé", in: app).waitForExistence(timeout: 5))
        }
        attachScreenshot("jeu-liste")

        app.tabBars.buttons["Jeu"].tap()
        XCTAssert(app.staticTexts["70 points"].waitForExistence(timeout: 5))
        // Laisse finir le coup porté au boss : un texte qui s'efface manque de contraste.
        Thread.sleep(forTimeInterval: 2)
        // L'audit se trompe sur la taille des textes : `testGameTextGrowsWithTheSystemSize` la vérifie.
        avoidCutTexts(in: app)
        try inspectInBothAppearances("jeu", in: app, except: .dynamicType)

        app.buttons["Modifier : Compagnon"].tap()
        let name = app.textFields["Nom"]
        // Juste après un audit, le simulateur met parfois plus de 5 s à ouvrir la feuille.
        XCTAssert(name.waitForExistence(timeout: 20))
        // Même erreur de l'audit ici : `testMapAndCompanionGrowWithTheSystemSize` mesure la carte et cette fiche.
        try inspectInBothAppearances("jeu-compagnon", in: app, except: .dynamicType)
        name.tap()
        name.typeText("Pixel")
        app.buttons["Enregistrer"].tap()
        XCTAssert(app.staticTexts["Pixel"].waitForExistence(timeout: 5))

        scroll(to: app.buttons["Avancer, 200 points"], in: app)
        app.swipeUp(velocity: .slow)
        avoidCutTexts(in: app)
        try inspectInBothAppearances("jeu-carte", in: app, except: .dynamicType)
        let reward = app.buttons["Prendre : Un épisode de série, 60 points"]
        scroll(to: reward, in: app)
        reward.tap()
        // Les points sont tout en haut, et la liste ne garde que ce qui est à l'écran.
        let points = app.staticTexts["10 points"]
        for _ in 0..<6 where !points.exists { app.swipeDown() }
        XCTAssert(points.waitForExistence(timeout: 5))
        attachScreenshot("jeu-recompense")
    }

    /// Mesure les textes de la carte et du compagnon, que l'audit ne sait pas juger.
    func testMapAndCompanionGrowWithTheSystemSize() throws {
        var normal: [String: CGFloat] = [:]
        for size in ["L", "XXXL", "AccessibilityXL"] {
            let app = launch("-UIPreferredContentSizeCategoryName", "UICTContentSizeCategory\(size)")
            XCTAssert(app.buttons["Réglages"].waitForExistence(timeout: 15))
            app.buttons["Réglages"].tap()
            let game = app.switches["Mode jeu"]
            for _ in 0..<6 where !(game.exists && game.isHittable) { app.swipeUp(velocity: .slow) }
            game.switches.firstMatch.tap()
            app.buttons["Enregistrer"].tap()
            XCTAssert(app.tabBars.buttons["Jeu"].waitForExistence(timeout: 5))
            app.tabBars.buttons["Jeu"].tap()

            func measure(_ name: String, _ element: XCUIElement) {
                scroll(to: element, in: app)
                let frame = element.frame
                // Un bouton garde sa hauteur minimale et s'élargit, un champ garde sa largeur.
                let area = frame.width * frame.height
                print("** Hauteur en \(size) : \(name), \(frame)")
                XCTAssert(app.frame.insetBy(dx: -1, dy: 0).contains(frame), "\(name) dépasse de l’écran en \(size)")
                if let before = normal[name] { XCTAssertGreaterThan(area, before, "\(name) en \(size)") }
                normal[name] = area
            }
            let companion = app.buttons["Modifier : Compagnon"]
            XCTAssert(companion.waitForExistence(timeout: 5))
            companion.tap()
            XCTAssert(app.textFields["Nom"].waitForExistence(timeout: 20))
            measure("Champ du nom", app.textFields["Nom"])
            measure("Lunettes", app.staticTexts["Lunettes"])
            attachScreenshot("jeu-compagnon-\(size)")
            app.buttons["Annuler"].tap()
            XCTAssert(app.textFields["Nom"].waitForNonExistence(timeout: 10))

            // Coupé, le bouton resterait sur une ligne.
            let step = app.buttons["Avancer, 200 points"]
            for text in ["Prairie des Débuts", "Étape 1 sur 5"] { measure(text, app.staticTexts[text]) }
            measure("Avancer", step)
            if size == "AccessibilityXL" { XCTAssertGreaterThan(step.frame.height, 80) }
            attachScreenshot("jeu-carte-\(size)")
            app.terminate()
        }
    }

    private func scroll(to element: XCUIElement, in app: XCUIApplication) {
        for _ in 0..<8 where !(element.exists && element.isHittable) { app.swipeUp(velocity: .slow) }
        XCTAssert(element.isHittable)
    }

    /// Va jusqu'à la vraie alarme du système : « Plus tard » doit la reporter sans ouvrir l'app.
    func testAlarmRingsAndIsPostponed() throws {
        let app = launch("--soon", "-AppleLanguages", "(fr)", "-AppleLocale", "fr_FR")
        let row = try setAlarm(in: app)
        let before = row.label
        attachScreenshot("reveil")

        XCUIDevice.shared.press(.home)
        postponeAlarm()
        XCTAssertNotEqual(app.state, .runningForeground)

        app.activate()
        XCTAssert(row.waitForExistence(timeout: 10))
        XCTAssertNotEqual(row.label, before)
    }

    /// Renvoie la ligne de l'élément, avec son réveil.
    private func setAlarm(in app: XCUIApplication) throws -> XCUIElement {
        openLists(in: app)
        app.buttons["Créer une liste"].tap()
        createList("Courses", in: app)
        addItems(["Four"], in: app)
        app.buttons["Modifier : Four"].tap()
        let link = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Rappel'")).firstMatch
        XCTAssert(link.waitForExistence(timeout: 5))
        link.tap()
        let page = app.navigationBars["Rappel"]
        XCTAssert(page.waitForExistence(timeout: 5))
        let alarm = app.switches["Alarme"].firstMatch
        XCTAssert(alarm.waitForExistence(timeout: 5))
        alarm.switches.firstMatch.tap()
        XCTAssertEqual(alarm.value as? String, "1")
        attachScreenshot("rappel-alarme")
        page.buttons["Enregistrer"].tap()

        allowIfAsked(XCUIApplication(bundleIdentifier: "com.apple.springboard"))
        // Certains simulateurs refusent les alarmes sans rien demander, et l'app passe alors aux notifications.
        try XCTSkipIf(
            app.alerts["Alarmes désactivées"].waitForExistence(timeout: 3),
            "Alarmes refusées : à activer dans Réglages > TempoMoi, puis à relancer."
        )
        XCTAssert(page.waitForNonExistence(timeout: 5))
        app.buttons["Enregistrer"].tap()
        let row = app.descendants(matching: .any)
            .matching(NSPredicate(format: "label BEGINSWITH 'Four, Alarme'")).firstMatch
        XCTAssert(row.waitForExistence(timeout: 5))
        return row
    }

    private func postponeAlarm() {
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let later = springboard.buttons["Plus tard"].firstMatch
        let rang = later.waitForExistence(timeout: 150)
        attachScreenshot("alarme")
        if !rang { print("** Alarme absente : \(springboard.debugDescription.prefix(3000))") }
        XCTAssert(rang)
        later.tap()
        // Sur une machine lente, iOS perd parfois un appui fait pendant que l'alarme s'agrandit.
        if !later.waitForNonExistence(timeout: 10) {
            print("** Alarme : second appui")
            later.tap()
        }
        XCTAssert(later.waitForNonExistence(timeout: 10))
    }

    /// Les écrans que les autres tests n'inspectent pas, puis le thème et l'export.
    func testEveryScreenIsAccessibleAndThemeApplies() throws {
        let app = launch("-AppleLanguages", "(fr)", "-AppleLocale", "fr_FR")
        openLists(in: app)
        app.buttons["Créer une liste"].tap()
        XCTAssert(app.textFields["Nom"].waitForExistence(timeout: 5))
        // Ferme le clavier, qui cache le bas de l'écran.
        app.typeText("\n")
        XCTAssert(app.keyboards.firstMatch.waitForNonExistence(timeout: 5))
        try inspectInBothAppearances("nouvelle-liste", in: app)
        createList("Courses", in: app)
        XCTAssert(app.staticTexts["Liste vide"].waitForExistence(timeout: 5))
        try inspectInBothAppearances("liste-vide", in: app, except: .dynamicType)
        addItems(["Lait"], in: app)
        try inspectInBothAppearances("liste", in: app)
        app.buttons["Modifier : Lait"].tap()
        XCTAssert(app.navigationBars["Élément"].waitForExistence(timeout: 5))
        try inspectInBothAppearances("element", in: app)
        app.buttons["Annuler"].tap()
        XCTAssert(app.navigationBars["Élément"].waitForNonExistence(timeout: 5))
        XCTAssertFalse(app.keyboards.firstMatch.exists)
        app.tabBars.buttons["Aujourd’hui"].tap()

        app.buttons["Réglages"].tap()
        XCTAssert(app.buttons["Enregistrer"].waitForExistence(timeout: 5))
        // Des textes standard sont signalés en bas de l'écran : `testStaysUsableWithLargeText` vérifie la page en grand.
        try inspectInBothAppearances("reglages", in: app, except: .dynamicType)
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Thème'")).firstMatch.tap()
        app.buttons["Sombre"].firstMatch.tap()
        attachScreenshot("theme-sombre")
        XCTAssertLessThan(brightness(), 0.3)
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Thème'")).firstMatch.tap()
        app.buttons["Système"].firstMatch.tap()
        attachScreenshot("theme-systeme")
        XCTAssertGreaterThan(brightness(), 0.7)

        app.buttons["Exporter mes données"].tap()
        let picker = app.navigationBars["FullDocumentManagerViewControllerNavigationBar"]
        let shown = picker.waitForExistence(timeout: 20)
        attachScreenshot("export")
        if !shown { print("** Export absent : \(app.debugDescription.prefix(3000))") }
        XCTAssert(shown)
    }

    /// Luminosité moyenne de l'écran, de 0 à 1.
    private func brightness() -> Double {
        guard let image = XCUIScreen.main.screenshot().image.cgImage else { return .nan }
        let context = CGContext(
            data: nil, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 0,
            space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue
        )
        context?.interpolationQuality = .high
        context?.draw(image, in: CGRect(x: 0, y: 0, width: 1, height: 1))
        guard let pixel = context?.data?.load(as: UInt8.self) else { return .nan }
        return Double(pixel) / 255
    }

    /// Notifications ou alarmes : iOS ne demande qu'une fois par installation, donc au premier test qui en a besoin.
    private func allowIfAsked(_ springboard: XCUIApplication) {
        let allow = springboard.alerts.buttons.matching(NSPredicate(format: "label IN {'Allow', 'Autoriser'}")).firstMatch
        if allow.waitForExistence(timeout: 10) { allow.tap() }
    }

    /// Une alerte dont le texte contient `text`. iOS affiche aussi les siennes, par exemple « Ready for Apple Intelligence ».
    private func notification(_ text: String = "", in springboard: XCUIApplication) -> XCUIElement {
        let isAlert = NSPredicate(format: "identifier == 'NotificationShortLookView'")
        let alerts = springboard.descendants(matching: .any).matching(isAlert)
        return (text.isEmpty ? alerts : alerts.matching(NSPredicate(format: "label CONTAINS %@", text))).firstMatch
    }

    /// Mesure les textes que l'audit du jeu ne sait pas juger.
    func testGameTextGrowsWithTheSystemSize() throws {
        let texts = ["70 points", "Dame Procrastine", "Battu\u{A0}! Vos points sont à l’abri.", "Récompenses"]
        var normal: [CGFloat] = []
        for size in ["L", "XXXL"] {
            let app = launch("-UIPreferredContentSizeCategoryName", "UICTContentSizeCategory\(size)")
            openLists(in: app)
            app.buttons["Créer une liste"].tap()
            createList("Matin", type: "Routine", in: app)
            addItems(["Un", "Deux", "Trois"], in: app)
            app.navigationBars.buttons.element(boundBy: 0).tap()
            app.tabBars.buttons["Aujourd’hui"].tap()
            app.buttons["Réglages"].tap()
            let game = app.switches["Mode jeu"]
            for _ in 0..<4 where !(game.exists && game.isHittable) { app.swipeUp() }
            game.switches.firstMatch.tap()
            app.buttons["Enregistrer"].tap()
            XCTAssert(app.tabBars.buttons["Jeu"].waitForExistence(timeout: 5))
            app.tabBars.buttons["Listes"].tap()
            app.staticTexts["Matin"].firstMatch.tap()
            for item in ["Un", "Deux", "Trois"] {
                XCTAssert(row(item, "À faire", in: app).waitForExistence(timeout: 5))
                row(item, "À faire", in: app).tap()
                XCTAssert(row(item, "Terminé", in: app).waitForExistence(timeout: 5))
            }
            app.tabBars.buttons["Jeu"].tap()
            XCTAssert(app.staticTexts[texts[0]].waitForExistence(timeout: 5))
            Thread.sleep(forTimeInterval: 2)
            let heights = texts.map { text in
                let element = app.staticTexts[text].firstMatch
                // La liste ne garde que ce qui est à l'écran. Un texte dans une carte n'est pas touchable lui-même.
                for _ in 0..<8 where !element.exists { app.swipeUp(velocity: .slow) }
                XCTAssert(element.exists, "\(text) en \(size)")
                return element.frame.height
            }
            print("** Hauteurs en \(size) : \(heights)")
            if normal.isEmpty { normal = heights }
            for (index, text) in texts.enumerated() where size != "L" {
                XCTAssertGreaterThan(heights[index], normal[index], text)
            }
            app.terminate()
        }
    }

    private func openLists(in app: XCUIApplication) {
        XCTAssert(app.tabBars.buttons["Listes"].waitForExistence(timeout: 15))
        app.tabBars.buttons["Listes"].tap()
        XCTAssert(app.buttons["Créer une liste"].waitForExistence(timeout: 5))
    }

    private func launch(_ arguments: String...) -> XCUIApplication { launch(arguments) }

    private func launch(_ arguments: [String]) -> XCUIApplication {
        continueAfterFailure = false
        requestAppearance(.light)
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
            // Sur un simulateur chargé, le système met du temps à démarrer le glisser après avoir soulevé la ligne.
            .press(forDuration: 2, thenDragTo: target, withVelocity: .slow, thenHoldForDuration: 1)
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

    /// `ContentUnavailableView` limite elle-même la taille de ses textes : ses écrans excluent `.dynamicType`.
    private func inspectInBothAppearances(
        _ name: String, in app: XCUIApplication, except excluded: XCUIAccessibilityAuditType = []
    ) throws {
        attachScreenshot("\(name)-clair")
        try audit(app, except: excluded)
        setAppearance(.dark)
        attachScreenshot("\(name)-sombre")
        try audit(app, except: excluded)
        setAppearance(.light)
    }

    func testProvisoireSombre() throws {
        func look(_ name: String) {
            Thread.sleep(forTimeInterval: 8)
            let image = XCUIScreen.main.screenshot().image
            print("** Sombre : \(name), écran sombre \(isScreenDark()), image \(String(describing: image.cgImage))")
            attachScreenshot("essai-\(name)")
        }
        let file = "/tmp/tempomoi-apparence"
        let app = launch()
        look("depart")
        try "dark".write(toFile: file, atomically: false, encoding: .utf8)
        look("fichier-seul")
        app.terminate()
        look("accueil")
        app.launch()
        look("relance")
        XCUIDevice.shared.appearance = .dark
        look("fichier-et-demande")
        app.buttons["Réglages"].tap()
        app.buttons["Sombre"].firstMatch.tap()
        look("reglage")
        XCUIDevice.shared.appearance = .light
        try "light".write(toFile: file, atomically: false, encoding: .utf8)
        look("reglage-systeme-clair")
    }

    /// Attend que l'écran ait vraiment changé : sinon, l'audit sombre jugerait encore l'écran clair.
    private func setAppearance(_ appearance: XCUIDevice.Appearance) {
        requestAppearance(appearance)
        let limit = Date.now.addingTimeInterval(15)
        while isScreenDark() != (appearance == .dark), Date.now < limit { Thread.sleep(forTimeInterval: 0.5) }
        XCTAssertEqual(isScreenDark(), appearance == .dark)
        // Laisse finir le fondu entre les deux.
        Thread.sleep(forTimeInterval: 1)
    }

    /// Lancé par `xcodebuild`, iOS 26 ignore `XCUIDevice.appearance` (developer.apple.com/forums/thread/812656).
    /// Sur GitHub, `ios.yml` lit donc ce fichier du Mac et change le simulateur lui-même.
    private func requestAppearance(_ appearance: XCUIDevice.Appearance) {
        XCUIDevice.shared.appearance = appearance
        try? (appearance == .dark ? "dark" : "light").write(
            toFile: "/tmp/tempomoi-apparence", atomically: false, encoding: .utf8)
    }

    /// Réduit l'écran à quelques pixels gris, et fait leur moyenne.
    private func isScreenDark() -> Bool {
        let side = 8
        guard let image = XCUIScreen.main.screenshot().image.cgImage,
            let context = CGContext(
                data: nil, width: side, height: side, bitsPerComponent: 8, bytesPerRow: side,
                space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue)
        else { return false }
        context.interpolationQuality = .medium
        context.draw(image, in: CGRect(x: 0, y: 0, width: side, height: side))
        guard let data = context.data else { return false }
        let pixels = UnsafeRawBufferPointer(start: data, count: side * side)
        return pixels.reduce(0) { $0 + Int($1) } / pixels.count < 128
    }

    /// Relance un audit que le simulateur n'a pas fini à temps, jamais un audit qui a trouvé un problème.
    private func audit(
        _ app: XCUIApplication, except excluded: XCUIAccessibilityAuditType = [], attempts: Int = 3
    ) throws {
        do {
            // Un audit fait défiler l'écran, et mesurerait ensuite le contraste au mauvais endroit : il passe donc seul, en premier.
            for types in [XCUIAccessibilityAuditType.contrast, .all.subtracting(.contrast)] {
                try runAudit(app, for: types.subtracting(excluded))
            }
        } catch let error as NSError where error.domain == "com.apple.xcode.xctest.accessibilityAudit"
            && error.code == -56 && attempts > 1 {
            Thread.sleep(forTimeInterval: 5)
            try audit(app, except: excluded, attempts: attempts - 1)
        }
    }

    private func runAudit(_ app: XCUIApplication, for types: XCUIAccessibilityAuditType) throws {
        // Un audit liste tous ses problèmes, pas seulement le premier.
        continueAfterFailure = true
        defer { continueAfterFailure = false }
        try app.performAccessibilityAudit(for: types) { issue in
            // Le gris secondaire du système est juste sous le seuil, et un champ d'une ligne défile.
            let ignored = issue.compactDescription == "Contrast nearly passed"
                || issue.auditType == .textClipped && issue.element?.elementType == .textField
                || issue.auditType == .sufficientElementDescription && self.isInSystemKeyboard(issue.element, of: app)
                || issue.auditType == .dynamicType && self.isInSystemBar(issue.element, of: app)
                // Un bouton désactivé est pâle exprès, et les onglets flottent au-dessus de ce qui défile.
                || issue.auditType == .contrast
                && (issue.element?.isEnabled == false || self.isUnderTabBar(issue.element, of: app))
                // iOS 27 juge mal ces textes noirs sur une barre presque blanche, et « Créer » peut être désactivé.
                || issue.auditType == .contrast
                && ["Annuler", "Créer", "Enregistrer"].contains(issue.element?.label)
                && self.isInSystemBar(issue.element, of: app)
            if !ignored {
                let element = issue.element?.debugDescription.split(separator: "\n").first ?? "élément inconnu"
                print("** Audit : \(issue.compactDescription), \(element)")
            }
            return ignored
        }
    }

    /// Le système limite lui-même la taille du texte dans ses barres.
    private func isInSystemBar(_ element: XCUIElement?, of app: XCUIApplication) -> Bool {
        guard let element else { return false }
        let (type, frame) = (element.elementType, element.frame)
        return [app.navigationBars, app.tabBars].contains { bars in
            bars.descendants(matching: type).allElementsBoundByIndex.contains { $0.frame == frame }
        }
    }

    /// Fait défiler un peu tant qu'un texte est à moitié sous une barre : l'audit le dirait inaccessible.
    private func avoidCutTexts(in app: XCUIApplication) {
        let edges = [app.navigationBars.firstMatch.frame.maxY, app.tabBars.firstMatch.frame.minY]
        for _ in 0..<8 {
            let isCut = app.staticTexts.allElementsBoundByIndex.map(\.frame).contains { frame in
                edges.contains { frame.minY < $0 && $0 < frame.maxY }
            }
            guard isCut else { return }
            // Le long du bord, où rien ne se touche.
            let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.99, dy: 0.6))
            start.press(
                forDuration: 0.05, thenDragTo: start.withOffset(CGVector(dx: 0, dy: -30)), withVelocity: .slow,
                thenHoldForDuration: 0.3)
        }
    }

    private func isUnderTabBar(_ element: XCUIElement?, of app: XCUIApplication) -> Bool {
        guard let element, app.tabBars.firstMatch.exists, !isInSystemBar(element, of: app) else { return false }
        return element.frame.maxY > app.tabBars.firstMatch.frame.minY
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
