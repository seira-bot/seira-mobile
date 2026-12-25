import Foundation
import XCTest
@testable import CompanionCore

private final class DepartmentPauseStub: URLProtocol {
    static var status = 200
    static var reply = ""
    static var requests: [URLRequest] = []
    static var bodies: [Data] = []

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.requests.append(request)
        Self.bodies.append(request.httpBody ?? Self.read(request.httpBodyStream))
        let response = HTTPURLResponse(
            url: request.url!, statusCode: Self.status, httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(Self.reply.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}

    private static func read(_ stream: InputStream?) -> Data {
        guard let stream else { return Data() }
        stream.open()
        defer { stream.close() }
        var data = Data()
        var buffer = [UInt8](repeating: 0, count: 1_024)
        while true {
            let count = stream.read(&buffer, maxLength: buffer.count)
            guard count > 0 else { return data }
            data.append(buffer, count: count)
        }
    }
}

final class DepartmentPauseTests: XCTestCase {
    private var session: URLSession!
    private var client: CompanionClient!

    override func setUp() {
        super.setUp()
        DepartmentPauseStub.status = 200
        DepartmentPauseStub.reply = ""
        DepartmentPauseStub.requests = []
        DepartmentPauseStub.bodies = []
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [DepartmentPauseStub.self]
        session = URLSession(configuration: configuration)
        client = CompanionClient(
            connection: Connection(name: "Mac", host: "127.0.0.1", port: 8810), token: "paired-token", session: session
        )
    }

    override func tearDown() {
        session.invalidateAndCancel()
        session = nil
        client = nil
        super.tearDown()
    }

    // MARK: - Requests

    func testReadsWhichDepartmentsArePaused() async throws {
        DepartmentPauseStub.reply = #"{"departments":["Sales"],"bots":[],"heldBots":["b1"],"all":false}"#

        let state = try await client.departmentPauseState()

        let request = try XCTUnwrap(DepartmentPauseStub.requests.first)
        XCTAssertEqual(request.httpMethod, "GET")
        XCTAssertEqual(request.url?.path, "/api/sidebar-sections/paused")
        XCTAssertEqual(request.value(forHTTPHeaderField: "x-seira-companion"), "1")
        XCTAssertTrue(DepartmentPauseRules.isPaused("Sales", state))
        XCTAssertFalse(DepartmentPauseRules.isPaused("Work", state))
        XCTAssertFalse(state.everyBotPaused)
    }

    func testAComputerWithoutTheRouteIsAnError() async {
        DepartmentPauseStub.status = 404
        DepartmentPauseStub.reply = #"{"error":"no route"}"#
        do {
            _ = try await client.departmentPauseState()
            XCTFail("a computer without the route must not look like one with nothing paused")
        } catch {}
    }

    func testPauseIsOneRequestForTheDepartment() async throws {
        DepartmentPauseStub.reply =
            #"{"departments":["R+D"],"bots":[],"heldBots":["b1","b2"],"all":false,"stopped":3,"mayStillRun":2}"#

        let answer = try await client.setDepartmentPaused(name: "R+D", paused: true)

        XCTAssertEqual(DepartmentPauseStub.requests.count, 1)
        let request = try XCTUnwrap(DepartmentPauseStub.requests.first)
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(request.url?.path, "/api/sidebar-sections/paused")
        XCTAssertNil(request.url?.query)
        XCTAssertEqual(request.value(forHTTPHeaderField: "x-seira-companion"), "1")
        let body = try XCTUnwrap(
            JSONSerialization.jsonObject(with: XCTUnwrap(DepartmentPauseStub.bodies.first)) as? [String: Any]
        )
        XCTAssertEqual(Set(body.keys), ["name", "paused"], "the computer refuses any other field")
        XCTAssertEqual(body["name"] as? String, "R+D")
        XCTAssertEqual(body["paused"] as? Bool, true)
        XCTAssertEqual(answer.state.departments, ["R+D"])
        XCTAssertEqual(answer.mayStillRun, 2)
    }

    // MARK: - Notes

    private func bot(_ id: String, section: String?) throws -> Bot {
        let place = section.map { #","section":"\#($0)""# } ?? ""
        return try JSONDecoder().decode(Bot.self, from: Data(#"""
        {"id":"\#(id)","threadId":"t-\#(id)","name":"\#(id)","title":"","description":"","notifications":true,
         "color":"green","unread":false,"createdAt":1,"modelSelection":{"instanceId":"i1","model":"m1"}\#(place)}
        """#.utf8))
    }

    private func fleet() throws -> [Bot] {
        [try bot("b1", section: "Work"), try bot("b2", section: " Work "), try bot("b3", section: "Sales"), try bot("b4", section: nil)]
    }

    private func note(_ answer: DepartmentPauseAnswer, paused: Bool) throws -> DepartmentPauseNote? {
        DepartmentPauseRules.note(after: answer, department: "Work", paused: paused, bots: try fleet())
    }

    func testAFullPauseNeedsNoNote() throws {
        let state = PauseState(departments: ["Work"], heldBots: ["b1", "b2"])
        XCTAssertNil(try note(DepartmentPauseAnswer(state: state), paused: true))
    }

    func testAPauseThatLeftWorkBehindSaysSoAndOffersARetry() throws {
        let state = PauseState(departments: ["Work"], heldBots: ["b1", "b2"])
        let shown = try note(DepartmentPauseAnswer(state: state, mayStillRun: 1), paused: true)
        XCTAssertEqual(shown, .mayStillRun)
        XCTAssertEqual(shown?.offersRetry, true)
    }

    func testAResumeCountsOnlyTheBotsOfTheDepartmentThatStayPaused() throws {
        let some = PauseState(bots: ["b1", "b3"], heldBots: ["b1", "b3"])
        XCTAssertEqual(try note(DepartmentPauseAnswer(state: some), paused: false), .stillPaused(1))
        let others = PauseState(bots: ["b3"], departments: ["Sales"], heldBots: ["b3"])
        XCTAssertNil(try note(DepartmentPauseAnswer(state: others), paused: false))
    }

    func testAResumeWhileEveryBotIsPausedSaysThatInstead() throws {
        let state = PauseState(bots: ["b1"], all: true, heldBots: ["b1", "b2", "b3", "b4"])
        XCTAssertEqual(try note(DepartmentPauseAnswer(state: state), paused: false), .everyBotPaused)
    }

    func testAFailureShowsWhatTheComputerSaysAfterIt() throws {
        let bots = try fleet()
        func after(_ state: PauseState?, paused: Bool) -> DepartmentPauseNote? {
            DepartmentPauseRules.note(afterFailure: state, department: "Work", paused: paused, bots: bots)
        }
        let pausedNow = PauseState(departments: ["Work"], heldBots: ["b1", "b2"])
        XCTAssertEqual(after(pausedNow, paused: true), .mayStillRun, "the number of unfinished stops was lost")
        XCTAssertEqual(after(PauseState(), paused: true), .notPaused)
        XCTAssertEqual(after(pausedNow, paused: false), .notResumed)
        XCTAssertNil(after(PauseState(), paused: false))
        XCTAssertEqual(after(PauseState(bots: ["b2"], heldBots: ["b2"]), paused: false), .stillPaused(1))
        XCTAssertEqual(after(nil, paused: true), .unknown)
        XCTAssertEqual(after(nil, paused: false), .unknown)
    }
}
