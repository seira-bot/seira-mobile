import XCTest
@testable import CompanionCore

private final class SpendingStub: URLProtocol {
    static var answers: [String: (status: Int, body: String)] = [:]
    static var requests: [URLRequest] = []

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.requests.append(request)
        let answer = Self.answers[request.url?.path ?? ""] ?? (404, "{}")
        let response = HTTPURLResponse(
            url: request.url!, statusCode: answer.status, httpVersion: nil,
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(answer.body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

final class SpendingReportTests: XCTestCase {
    private var client: CompanionClient!
    /// 1 March 2026, 12:00 UTC.
    private let now = Date(timeIntervalSince1970: 1_772_366_400)

    override func setUp() {
        SpendingStub.answers = [:]
        SpendingStub.requests = []
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [SpendingStub.self]
        client = CompanionClient(
            connection: Connection(name: "test", host: "computer.example", port: 8788),
            token: "device-token",
            session: URLSession(configuration: configuration)
        )
    }

    private func sent(_ name: String) throws -> [String: JSONValue] {
        let url = try XCTUnwrap(
            Bundle.module.url(forResource: "usage", withExtension: "json", subdirectory: "Fixtures")
        )
        let answers = try JSONDecoder().decode([String: [String: JSONValue]].self, from: Data(contentsOf: url))
        return try XCTUnwrap(answers[name])
    }

    private func report(_ body: String) throws -> SpendingReport? {
        SpendingReport(try JSONDecoder().decode([String: JSONValue].self, from: Data(body.utf8)))
    }

    private func total(_ fields: String = "") -> String { #""total":{"turns":1,"input":5,"output":1\#(fields)}"# }

    func testAFullAnswerHasTheOrderAndTheNamesOfTheDesktop() throws {
        let expected = SpendingReport(
            turns: 4,
            tokens: 514_840,
            costUsd: 6,
            notBilledUsd: 1.5,
            unpricedTurns: 1,
            bots: [
                SpendingShare(name: "Scout", tokens: 311_500, costUsd: 1.75),
                SpendingShare(name: "Builder", tokens: 22_000, costUsd: 4.25),
                SpendingShare(name: "Seira", tokens: 840, costUsd: nil),
            ],
            models: [
                SpendingShare(name: "gpt-5.6", tokens: 309_000, costUsd: 1.5),
                SpendingShare(name: "Claude Opus 5.6", tokens: 24_500, costUsd: 4.5),
                SpendingShare(name: "local-model", tokens: 840, costUsd: nil),
            ],
            budget: nil
        )
        XCTAssertEqual(
            SpendingReport(try sent("full"), modelNames: ["claude-opus-5-6": "Claude Opus 5.6"]), expected
        )
    }

    func testAnEmptyPeriodHasNoRowsAndNoCost() throws {
        let expected = SpendingReport(
            turns: 0, tokens: 0, costUsd: nil, notBilledUsd: 0, unpricedTurns: 0, bots: [], models: [], budget: nil
        )
        XCTAssertEqual(SpendingReport(try sent("empty")), expected)
    }

    func testWithoutPricesTheTokensStay() throws {
        let report = try XCTUnwrap(SpendingReport(try sent("unpriced")))
        XCTAssertNil(report.costUsd)
        XCTAssertEqual(report.unpricedTurns, 1)
        XCTAssertEqual(report.bots, [SpendingShare(name: "Seira", tokens: 840, costUsd: nil)])
        XCTAssertEqual(report.models, [SpendingShare(name: "local-model", tokens: 840, costUsd: nil)])
    }

    func testTheBudgetShowsOnlyWhenTheAnswerHasAWholeOne() throws {
        let expected = SpendingBudget(spentUsd: 4.25, monthlyUsd: 5, percent: 85, nearing: true, reached: false)
        XCTAssertEqual(SpendingReport(try sent("budget"))?.budget, expected)
        let whole = [#""spentUsd":1"#, #""monthlyUsd":5"#, #""percent":20"#]
        XCTAssertNotNil(try report("{\(total()),\"budget\":{\(whole.joined(separator: ","))}}")?.budget)
        for part in whole {
            let rest = whole.filter { $0 != part }.joined(separator: ",")
            let found = try XCTUnwrap(try report("{\(total()),\"budget\":{\(rest)}}"))
            XCTAssertNil(found.budget, part)
        }
    }

    func testUnknownFieldsHideOnlyTheirOwnPart() throws {
        let report = try XCTUnwrap(SpendingReport(try sent("unknown")))
        XCTAssertEqual(report.costUsd, 4.25)
        XCTAssertEqual(report.notBilledUsd, 0)
        XCTAssertEqual(report.bots, [SpendingShare(name: "Builder", tokens: 22_000, costUsd: 4.25)])
        XCTAssertEqual(report.models, [SpendingShare(name: "claude-opus-5-6", tokens: 22_000, costUsd: 4.25)])
        XCTAssertNil(report.budget)
    }

    func testAnAnswerWithoutATotalIsNoReport() throws {
        let bodies = [
            "{}", #"{"total":7}"#, #"{"total":{"turns":1}}"#, #"{"total":{"turns":-1,"input":1,"output":1}}"#,
        ]
        for body in bodies {
            XCTAssertNil(try report(body), body)
        }
    }

    func testABrokenCostIsNoCost() throws {
        for cost in ["null", "-1", #""3""#, "true", "1e300"] {
            let found = try XCTUnwrap(try report("{\(total(",\"costUsd\":\(cost)"))}"))
            XCTAssertNil(found.costUsd, cost)
        }
    }

    func testOnlyTheEightLargestShowAndNoneThatUsedNothing() throws {
        let groups = (0...10).map {
            #"{"key":"bot:\#($0)","label":"Bot \#($0)","turns":1,"input":\#($0),"output":0,"costUsd":\#(20 - $0)}"#
        }
        let found = try XCTUnwrap(try report("{\(total()),\"groups\":[\(groups.joined(separator: ","))]}"))
        XCTAssertEqual(found.bots.map(\.name), (3...10).reversed().map { "Bot \($0)" })
        let idle = #"{"key":"bot:a","label":"Idle","turns":1,"input":0,"output":0}"#
        let busy = #"{"key":"bot:b","label":"Busy","turns":1,"input":1,"output":0}"#
        let few = try XCTUnwrap(try report("{\(total()),\"groups\":[\(idle),\(busy)]}"))
        XCTAssertEqual(few.bots.map(\.name), ["Busy"])
    }

    func testAPrivateBotIsToldFromABotWithThatName() throws {
        let groups = ["bot:private", "bot:b1"].map {
            #"{"key":"\#($0)","label":"Private bot","turns":1,"input":5,"output":0}"#
        }
        let found = try XCTUnwrap(try report("{\(total()),\"groups\":[\(groups.joined(separator: ","))]}"))
        XCTAssertEqual(found.bots.map(\.privateBot), [true, false])
    }

    func testThePeriodsHaveTheDaysOfTheDesktop() {
        let days = SpendingPeriod.allCases.map { period -> String in
            let days = period.days(now: now)
            return "\(days.from) \(days.to)"
        }
        XCTAssertEqual(days, [
            "2026-03-01 2026-03-01", "2026-02-23 2026-03-01", "2026-03-01 2026-03-01",
            "2026-02-01 2026-02-28", "2026-01-31 2026-03-01",
        ])
        // 31 January 2026, 23:59 UTC.
        let lastMonth = SpendingPeriod.lastMonth.days(now: Date(timeIntervalSince1970: 1_769_903_940))
        XCTAssertEqual("\(lastMonth.from) \(lastMonth.to)", "2025-12-01 2025-12-31")
    }

    func testTheNumbersHaveTheTextOfTheDesktopWithTheDecimalMarkOfTheLanguage() {
        let english = Locale(identifier: "en_US")
        let german = Locale(identifier: "de_DE")
        let costs: [(Double?, String)] = [
            (nil, "—"), (0, "$0"), (0.0004, "<$0.001"), (0.004, "$0.004"), (0.25, "$0.25"), (4.5, "$4.50"),
            (1234.5, "$1234.50"),
        ]
        for (usd, text) in costs {
            XCTAssertEqual(SpendingReport.cost(usd, locale: english), text)
        }
        XCTAssertEqual(SpendingReport.cost(4.5, locale: german), "$4,50")
        let tokens = [
            (0, "0"), (999, "999"), (1_000, "1k"), (12_340, "12.3k"), (311_500, "312k"), (1_250_000, "1.3M"),
            (250_000_000, "250M"),
        ]
        for (count, text) in tokens {
            XCTAssertEqual(SpendingReport.tokens(count, locale: english), text)
        }
        XCTAssertEqual(SpendingReport.tokens(12_340, locale: german), "12,3k")
        XCTAssertEqual(SpendingReport.percent(120, locale: english), "120%")
    }

    private func answerBudget() throws {
        let body = String(decoding: try JSONEncoder().encode(try sent("budget")), as: UTF8.self)
        SpendingStub.answers["/api/usage"] = (200, body)
    }

    func testAsksForOnePeriodAndNamesTheModels() async throws {
        try answerBudget()
        SpendingStub.answers["/api/instances"] = (200, """
        {"instances":[{"instanceId":"claude","driverKind":"claude","snapshot":{"state":"available"},
        "models":{"default":"claude-opus-5-6","options":[{"id":"claude-opus-5-6","label":"Claude Opus 5.6"}]}}]}
        """)
        let answer = try await client.spendingReport(.week, now: now)
        XCTAssertEqual(answer?.models.map(\.name), ["Claude Opus 5.6"])
        let request = try XCTUnwrap(SpendingStub.requests.first)
        XCTAssertEqual(request.httpMethod, "GET")
        XCTAssertEqual(request.url?.path, "/api/usage")
        XCTAssertEqual(request.url?.query, "from=2026-02-23&to=2026-03-01&groupBy=bot&splitBy=model")
        XCTAssertEqual(SpendingStub.requests.count, 2)
    }

    func testWithoutTheNamesTheModelsHaveTheirIds() async throws {
        try answerBudget()
        SpendingStub.answers["/api/instances"] = (500, "{}")
        let answer = try await client.spendingReport(.month, now: now)
        XCTAssertEqual(answer?.models.map(\.name), ["claude-opus-5-6"])
    }

    func testTellsAnOlderComputerFromAFailure() async throws {
        let answer = try await client.spendingReport(.month, now: now)
        XCTAssertNil(answer)
        for status in [403, 504] {
            SpendingStub.answers["/api/usage"] = (status, "{}")
            do {
                _ = try await client.spendingReport(.month, now: now)
                XCTFail("\(status) is not an older computer")
            } catch {}
        }
    }
}
