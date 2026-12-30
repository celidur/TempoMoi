import Foundation
import Testing
@testable import TempoMoi

/// Mode jeu, avec le vrai cœur Rust.
@MainActor
struct GameTests {
    private let center = FakeAlertCenter()
    private let model: AppModel

    init() {
        let url = URL.temporaryDirectory.appending(path: "\(UUID().uuidString)/test.db")
        model = AppModel(database: Database(url: url), alertCenter: center)
    }

    @Test func staysOffUntilChosen() async {
        await model.load().value
        #expect(!model.playing)
        #expect(model.rewards.isEmpty)
        await play()
        #expect(model.playing)
        #expect(model.rewards.count == 3)
        #expect(model.sheet == nil)
    }

    @Test func tasksBeatTheBossAndPayForAReward() async throws {
        await play()
        try await makeRoutine(count: 3)
        #expect(model.game?.left == 3)
        for _ in 0..<3 { await toggleFirst() }
        #expect(model.game?.defeated == true)
        #expect(model.game?.points == 70)

        model.tab = .game
        let reward = try #require(model.rewards.first { $0.cost == 60 })
        #expect(await model.buyReward(reward).value != nil)
        #expect(model.game?.points == 10)
        #expect(model.undo?.listID == Undo.gameScreen)
        await model.undoLast()?.value
        #expect(model.game?.points == 70)
    }

    @Test func refusesARewardThatIsTooExpensive() async throws {
        await play()
        let reward = try #require(model.rewards.last)
        #expect(await model.buyReward(reward).value == nil)
        #expect(model.errorMessage != nil)
    }

    @Test func aStudyDayRaisesTheGoal() async throws {
        await play()
        try await makeRoutine(count: 1)
        await toggleFirst()
        await model.startStudyDay().value
        #expect(model.game?.goalToday == 5)
        #expect(model.game?.rewardsLocked == true)
    }

    @Test func aListCanLeaveTheGame() async throws {
        await play()
        try await makeRoutine(count: 1)
        let list = try #require(model.detail?.list)
        #expect(model.inGame.contains(list.id))
        await model.updateList(id: list.id, name: "Matin", color: "blue", icon: "sun", inGame: false).value
        #expect(!model.inGame.contains(list.id))
        await toggleFirst()
        #expect(model.game?.points == 0)
    }

    @Test func aBiteStaysUntilSeen() async throws {
        await play()
        try await makeRoutine(count: 3)
        for _ in 0..<3 { await toggleFirst() }
        // Le premier jour ne coûte rien, le deuxième si.
        model.clock = { Date.now.addingTimeInterval(2 * 24 * 3600) }
        await model.load().value
        #expect(model.game?.bite == Bite(days: 1, points: 45))
        await model.dismissBite().value
        #expect(model.game?.bite == nil)
        #expect(model.game?.points == 25)
    }

    @Test func rewardsCanBeEdited() async throws {
        await play()
        await model.saveReward(id: nil, name: "Glace", cost: 5).value
        let reward = try #require(model.rewards.first)
        #expect(reward.name == "Glace")
        await model.saveReward(id: reward.id, name: "Glace", cost: 500).value
        #expect(model.rewards.last?.cost == 500)
        await model.deleteReward(reward).value
        #expect(model.rewards.count == 3)
        await model.undoLast()?.value
        #expect(model.rewards.count == 4)
    }

    @Test func pointsMoveTheCompanionOnTheMap() async throws {
        await earn(tasks: 20)
        #expect(model.game?.points == 240)
        model.tab = .game
        await model.advance().value
        #expect(model.errorMessage == nil)
        #expect(model.game?.points == 40)
        #expect(model.game?.map?.step == 1)
        #expect(model.game?.map?.canAdvance == false)
        await model.advance().value
        #expect(model.errorMessage != nil)
        await model.undoLast()?.value
        #expect(model.game?.points == 240)
        #expect(model.game?.map?.step == 0)
    }

    @Test func theCompanionIsNamedAndDressed() async throws {
        await earn(tasks: 20)
        model.sheet = .companion
        await model.buyGear("glasses").value
        #expect(model.sheet != nil)
        await model.setCompanion(name: "Pixel", color: "green").value
        #expect(model.sheet == nil)
        let companion = try #require(model.game?.companion)
        #expect(companion.name == "Pixel" && companion.color == "green")
        #expect(companion.gear.filter(\.worn).map(\.id) == ["glasses"])
        #expect(model.game?.points == 140)
        await model.wearGear("glasses", worn: false).value
        let glasses = model.game?.companion?.gear.first { $0.id == "glasses" }
        #expect(glasses?.owned == true && glasses?.worn == false)
    }

    @Test func aFocusSessionPaysAtTheEnd() async throws {
        await play()
        #expect(await model.startFocus().value == true)
        let end = try #require(center.focusEnd)
        #expect(abs(end.timeIntervalSinceNow - 25 * 60) < 60)
        #expect(model.game?.points == 0)
        // Aussi à cheval sur la remise à zéro : seuls les points comptent ici.
        model.clock = { end.addingTimeInterval(1) }
        await model.load().value
        #expect(model.game?.points == 10)
        #expect(model.game?.focus?.endsAt == nil)
    }

    @Test func aFocusSessionCanBeCancelledOrSilent() async throws {
        await play()
        center.allowed = false
        #expect(await model.startFocus().value == false)
        #expect(center.focusEnd != nil)
        await model.cancelFocus().value
        #expect(center.focusEnd == nil)
        #expect(model.game?.focus?.endsAt == nil)
    }

    @Test func everyPartCanBeTurnedOff() async throws {
        await play()
        var settings = try #require(model.game?.settings)
        (settings.map, settings.focus, settings.loot, settings.companion) = (false, false, false, false)
        await model.setDayStart(minutes: model.dayStart, game: settings).value
        let game = try #require(model.game)
        #expect(game.map == nil && game.focus == nil && game.loot == nil && game.companion == nil)
    }

    // MARK: Outils

    private func earn(tasks: Int) async {
        await play()
        try? await makeRoutine(count: tasks)
        for _ in 0..<tasks { await toggleFirst() }
    }

    private func play() async {
        await model.load().value
        var settings = model.game?.settings
        settings?.enabled = true
        await model.setDayStart(minutes: model.dayStart, game: settings).value
    }

    private func makeRoutine(count: Int) async throws {
        let list = try #require(
            await model.createList(name: "Matin", kind: .routine, color: "blue", icon: "sun").value)
        for index in 1...count { await model.addItem("Tâche \(index)", to: list.id).value }
    }

    private func toggleFirst() async {
        guard let item = model.detail?.items.first(where: { !$0.checked }) else { return }
        await model.toggle(item).value
    }
}
