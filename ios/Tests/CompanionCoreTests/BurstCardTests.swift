import XCTest
@testable import CompanionCore

@MainActor
private final class Seen {
    var actions: [BurstAction] = []
}

final class BurstCardTests: XCTestCase {
    private func decode(_ json: String) throws -> Message {
        try JSONDecoder().decode(Message.self, from: Data(json.utf8))
    }

    private let preview = #"""
    {"id":"m1","role":"bot","kind":"burst","at":1,"text":"Burst ready: 4 tasks.",
     "burst":{"version":1,"burstId":"bu-1","botId":"b1","task":"Review the docs","phase":"preview",
     "total":4,"requested":6,"parallel":2,"taskLimit":4,"smallPlan":true,"modelName":"Opus","estimateMinutes":6,
     "counts":{"queued":4,"running":0,"done":0,"failed":0,"cancelled":0},"sample":["Intro","Setup","FAQ"],"extra":1}}
    """#

    // MARK: Decoding

    func testDecodesAPreview() throws {
        let message = try decode(preview)
        XCTAssertEqual(message.kind, .burst)
        let card = try XCTUnwrap(message.burst)
        XCTAssertTrue(card.isReadable)
        XCTAssertTrue(card.isPreview)
        XCTAssertEqual(card.botId, "b1")
        XCTAssertEqual(card.modelName, "Opus")
        XCTAssertEqual(card.parallel, 2)
        XCTAssertEqual(card.estimateMinutes, 6)
        XCTAssertEqual(card.total, 4)
        XCTAssertEqual(card.requested, 6)
        XCTAssertEqual(card.taskLimit, 4)
        XCTAssertEqual(card.smallPlan, true)
        XCTAssertEqual(card.sample, ["Intro", "Setup", "FAQ"])
        XCTAssertEqual(card.count("queued"), 4)
        XCTAssertNil(card.failed)
    }

    func testDecodesThePartsThatDidNotFinish() throws {
        let card = try XCTUnwrap(decode(#"""
        {"id":"m1","role":"bot","kind":"burst","at":1,"burst":{"burstId":"bu-1","phase":"done","total":9,
         "counts":{"done":3,"failed":6},"failed":[{"title":"Setup","reason":"It ended without a result."}],"failedMore":5}}
        """#).burst)
        XCTAssertEqual(card.failed, [BurstFailure(title: "Setup", reason: "It ended without a result.")])
        XCTAssertEqual(card.failedMore, 5)
    }

    func testABurstWithoutItsCardKeepsItsText() throws {
        let message = try decode(#"{"id":"m1","role":"bot","kind":"burst","at":1,"text":"Burst cancelled."}"#)
        XCTAssertEqual(message.kind, .burst)
        XCTAssertNil(message.burst)
        XCTAssertEqual(previewText(of: message), "Burst cancelled.")
    }

    func testAnUnreadableCardNeverFailsItsMessage() throws {
        for raw in [#""nonsense""#, "[]", "{}", #"{"burstId":7,"total":"four","counts":[],"sample":{}}"#] {
            let message = try decode(#"{"id":"m1","role":"bot","kind":"burst","at":1,"text":"t","burst":\#(raw)}"#)
            XCTAssertEqual(message.text, "t", raw)
            XCTAssertEqual(message.burst?.isReadable, false, raw)
        }
    }

    func testAnUnknownPhaseAndAnUnknownCountKeyStillDecode() throws {
        let message = try decode(#"""
        {"id":"m1","role":"bot","kind":"burst","at":1,"burst":{"burstId":"bu-1","phase":"polishing","total":3,
         "counts":{"running":1,"done":1,"paused":1}}}
        """#)
        let card = try XCTUnwrap(message.burst)
        XCTAssertEqual(card.phase, "polishing")
        XCTAssertFalse(card.isPreview)
        XCTAssertFalse(card.isActive)
        XCTAssertEqual(card.count("paused"), 1)
        XCTAssertEqual(BurstRules.countParts(card), [.init(status: "running", count: 1)])
    }

    func testDecodesTheTaskListWithAnUnstartedPart() throws {
        let view = try JSONDecoder().decode(BurstView.self, from: Data(#"""
        {"burstId":"bu-1","phase":"running","instructions":"Be brief","items":["a","b"],
         "children":[{"seq":1,"title":"a","status":"done","threadId":"t-1"},
         {"seq":2,"title":"b","status":"queued"},{"seq":3,"title":"c","status":"vanished","error":"x"}]}
        """#.utf8))
        XCTAssertEqual(view.items, ["a", "b"])
        XCTAssertEqual(view.children[0].thread(botId: "b1"), ThreadRef(botId: "b1", threadId: "t-1", title: "a"))
        XCTAssertNil(view.children[1].thread(botId: "b1"))
        XCTAssertNil(BurstChildRow(seq: 4, threadId: "").thread(botId: "b1"))
        XCTAssertEqual(view.children[2].status, "vanished")
    }

    // MARK: Rules

    func testTheCountsLineKeepsOnlyWhatIsNonZero() {
        let card = BurstCard(counts: ["running": 2, "queued": 0, "failed": 1, "done": 5])
        XCTAssertEqual(
            BurstRules.countParts(card), [.init(status: "running", count: 2), .init(status: "failed", count: 1)]
        )
    }

    func testRetryShowsOnlyForFailedPartsInARunningOrDoneBurst() {
        let failed = ["failed": 1]
        XCTAssertTrue(BurstCard(phase: "running", counts: failed).canRetry)
        XCTAssertTrue(BurstCard(phase: "done", counts: failed).canRetry)
        XCTAssertFalse(BurstCard(phase: "cancelled", counts: failed).canRetry)
        XCTAssertFalse(BurstCard(phase: "merging", counts: failed).canRetry)
        XCTAssertFalse(BurstCard(phase: "running", counts: ["failed": 0]).canRetry)
    }

    func testRunningAndMergingAreTheActivePhases() {
        XCTAssertTrue(BurstCard(phase: "running").isActive)
        XCTAssertTrue(BurstCard(phase: "merging").isActive)
        XCTAssertFalse(BurstCard(phase: "done").isActive)
    }

    func testTheItemsFieldIsOneTaskPerNonBlankLine() {
        XCTAssertEqual(BurstRules.parseItems(" a \n\n b c\r\n   \nd\n"), ["a", "b c", "d"])
    }

    func testSaveNeedsTwoTasksAndNoRequestInFlight() {
        XCTAssertFalse(BurstRules.canSave(["a"], busy: false))
        XCTAssertTrue(BurstRules.canSave(["a", "b"], busy: false))
        XCTAssertFalse(BurstRules.canSave(["a", "b"], busy: true))
    }

    func testATaskWithLineBreaksStaysOneTaskWhenThePlanIsSaved() {
        let view = BurstView(items: ["Read page 1\nand page 2", "Read page 3"])
        let text = BurstRules.itemsText(view.items)
        XCTAssertEqual(text, "Read page 1 and page 2\nRead page 3")
        XCTAssertEqual(BurstRules.edit(instructions: "Be brief", itemsText: text, of: view).items, view.items)
        XCTAssertEqual(
            BurstRules.edit(instructions: "", itemsText: text + " and 4", of: view).items,
            ["Read page 1\nand page 2", "Read page 3 and 4"]
        )
    }

    func testABurstIsNotReadAloud() throws {
        XCTAssertNil(Walkie.settledReply(transcript: [try decode(preview)], baseline: [], busy: false))
    }

    // MARK: Buttons

    @MainActor
    func testButtonsStayOffWhileARequestRuns() async {
        let runner = BurstActionRunner(fallback: "fallback")
        let seen = Seen()
        let (answers, answer) = AsyncStream<BurstOutcome>.makeStream()

        let first = Task { @MainActor in
            await runner.press(.run) { action in
                seen.actions.append(action)
                for await outcome in answers { return outcome }
                return .failed(nil)
            }
        }
        while seen.actions.isEmpty { await Task.yield() }
        XCTAssertTrue(runner.state.busy)
        let second = await runner.press(.cancel) { action in
            seen.actions.append(action)
            return .done
        }
        XCTAssertFalse(second)
        XCTAssertEqual(seen.actions, [.run])

        answer.yield(.done)
        let took = await first.value
        XCTAssertTrue(took)
        XCTAssertEqual(runner.state, BurstActionRunner.State())
    }

    @MainActor
    func testAFailureShowsTheComputersWordsAndTurnsTheButtonsBackOn() async {
        let runner = BurstActionRunner(fallback: "fallback")
        let took = await runner.press(.run) { _ in .failed("Already running") }
        XCTAssertFalse(took)
        XCTAssertEqual(runner.state, BurstActionRunner.State(busy: false, error: "Already running"))
    }

    @MainActor
    func testAFailureWithoutWordsShowsTheFallbackAndTheNextPressClearsIt() async {
        let runner = BurstActionRunner(fallback: "Try again")
        await runner.press(.retry) { _ in .failed("  ") }
        XCTAssertEqual(runner.state.error, "Try again")

        let took = await runner.press(.retry) { _ in .done }
        XCTAssertTrue(took)
        XCTAssertNil(runner.state.error)
    }

    @MainActor
    func testAThrowingActionIsAFailure() async {
        let runner = BurstActionRunner(fallback: "Try again")
        let took = await runner.press(.run) { _ in throw APIError.badURL }
        XCTAssertFalse(took)
        XCTAssertEqual(runner.state, BurstActionRunner.State(error: "Try again"))
    }

    @MainActor
    func testOpeningTheEditorDropsAnOlderError() async {
        let runner = BurstActionRunner(fallback: "Try again")
        await runner.press(.run) { _ in .failed("Already running") }
        runner.clearError()
        XCTAssertEqual(runner.state, BurstActionRunner.State())
    }
}
