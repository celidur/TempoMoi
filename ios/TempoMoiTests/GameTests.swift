import Foundation
import Testing
@testable import TempoMoi

/// Mode jeu, avec le vrai cœur Rust.
@MainActor
struct GameTests {
    private let model: AppModel

    init() {
        let url = URL.temporaryDirectory.appending(path: "\(UUID().uuidString)/test.db")
        model = AppModel(database: Database(url: url), alertCenter: FakeAlertCenter())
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

    // MARK: Outils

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
