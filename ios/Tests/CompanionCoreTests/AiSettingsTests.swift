import Foundation
import XCTest
@testable import CompanionCore

private final class AiSettingsStub: URLProtocol {
    static var answers: [String: (status: Int, body: Data)] = [:]

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let answer = Self.answers[request.url?.path ?? ""] ?? (404, Data())
        let response = HTTPURLResponse(
            url: request.url!,
            statusCode: answer.status,
            httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: answer.body)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

final class AiSettingsTests: XCTestCase {
    private var transport: URLSession!
    private var client: CompanionClient!

    override func setUp() {
        super.setUp()
        AiSettingsStub.answers = [:]
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [AiSettingsStub.self]
        transport = URLSession(configuration: configuration)
        client = CompanionClient(
            connection: Connection(name: "Test", host: "127.0.0.1", port: 8810),
            token: "paired-token",
            session: transport
        )
    }

    override func tearDown() {
        transport?.invalidateAndCancel()
        transport = nil
        client = nil
        super.tearDown()
    }

    private func fixture(_ name: String) throws -> Data {
        let url = try XCTUnwrap(
            Bundle.module.url(forResource: name, withExtension: "json", subdirectory: "Fixtures")
        )
        return try Data(contentsOf: url)
    }

    private func settings(config: Data, instances: Data) throws -> AiSettings {
        AiSettings(
            config: try JSONDecoder().decode(AiConfigAnswer.self, from: config),
            instances: try JSONDecoder().decode(AiInstancesAnswer.self, from: instances)
        )
    }

    private func settings(_ config: String = "{}", _ instances: String = "{}") throws -> AiSettings {
        try settings(config: Data(config.utf8), instances: Data(instances.utf8))
    }

    private func provider(_ fields: String) throws -> AiProvider? {
        let providers = try settings("{}", #"{"instances":[{\#(fields)}]}"#).providers
        return providers.count == 1 ? providers[0] : nil
    }

    private var full: AiSettings {
        var full = AiSettings()
        full.providers = [
            AiProvider(name: "Claude", state: .ready),
            AiProvider(name: "Claude", state: .needsSignIn),
            AiProvider(name: "Codex", state: .ready),
            AiProvider(name: "Studio server", state: .notSetUp),
            AiProvider(name: "Cursor", state: .off),
        ]
        full.pool = true
        full.poolMode = .even
        full.poolMembers = [
            AiChoice(name: "Claude", model: "Claude Large"),
            AiChoice(name: "Codex", model: "Codex Large"),
        ]
        full.continueAfterLimit = true
        full.savedResets = true
        full.savedResetsKept = 1
        full.recovery = true
        full.backups = [
            AiChoice(name: "Codex", model: "Codex Large"),
            AiChoice(name: "Claude", model: "Claude Small"),
            AiChoice(name: nil, model: "older-model"),
        ]
        full.accountRotation = true
        return full
    }

    func testAFullAnswerFillsEveryRowInTheOrderOfTheDesktop() throws {
        let read = try settings(config: fixture("ai-settings-config"), instances: fixture("ai-settings-instances"))
        XCTAssertEqual(read, full)
    }

    func testNoPrivateValueOfTheAnswersReachesThePage() throws {
        let config = try fixture("ai-settings-config")
        let instances = try fixture("ai-settings-instances")
        let sent = String(decoding: config, as: UTF8.self) + String(decoding: instances, as: UTF8.self)
        let configAnswer = try JSONDecoder().decode(AiConfigAnswer.self, from: config)
        let instancesAnswer = try JSONDecoder().decode(AiInstancesAnswer.self, from: instances)
        var kept = ""
        dump(configAnswer, to: &kept)
        dump(instancesAnswer, to: &kept)
        dump(AiSettings(config: configAnswer, instances: instancesAnswer), to: &kept)
        XCTAssertTrue(kept.contains("Studio server"))
        for secret in ["Zq9X", "example.com", "/opt/tools", "http", "login"] {
            XCTAssertTrue(sent.contains(secret), secret)
            XCTAssertFalse(kept.contains(secret), secret)
        }
    }

    func testAnOlderAnswerHidesTheRowsThatItDoesNotSend() throws {
        var expected = AiSettings()
        expected.providers = [AiProvider(name: "Ghost", state: .notSetUp)]
        XCTAssertEqual(try settings(config: fixture("config"), instances: fixture("instances")), expected)
        XCTAssertTrue(try settings().isEmpty)
    }

    func testAnUnknownShapeHidesOnlyItsOwnRow() throws {
        let good: [(field: String, value: String)] = [
            ("aiPool", #"{"enabled":false,"mode":"even","members":[]}"#),
            ("continueAfterLimit", #"{"enabled":false}"#),
            ("savedCodexResets", #"{"enabled":false}"#),
            ("automaticRecovery", #"{"enabled":false}"#),
            ("accountRotation", #"{"enabled":false}"#),
        ]
        let shapes = ["null", "true", "7", #""on""#, "[1]", "{}", #"{"enabled":"true"}"#, #"{"enabled":1}"#]
        for broken in good.map(\.field) {
            var expected = AiSettings()
            expected.pool = broken == "aiPool" ? nil : false
            expected.continueAfterLimit = broken == "continueAfterLimit" ? nil : false
            expected.savedResets = broken == "savedCodexResets" ? nil : false
            expected.recovery = broken == "automaticRecovery" ? nil : false
            expected.accountRotation = broken == "accountRotation" ? nil : false
            for shape in shapes {
                let fields = good.map { entry -> String in
                    let value = entry.field == broken ? shape : entry.value
                    return "\"\(entry.field)\":\(value)"
                }
                let body = "{" + fields.joined(separator: ",") + "}"
                XCTAssertEqual(try settings(body), expected, "\(broken): \(shape)")
            }
        }
        var rotationOnly = AiSettings()
        rotationOnly.accountRotation = false
        for shape in ["null", "true", "7", #""none""#, "{}", "[7,null,[]]"] {
            let answer = try settings(
                #"{"accountRotation":{"enabled":false}}"#, #"{"instances":\#(shape),"hidden":\#(shape)}"#
            )
            XCTAssertEqual(answer, rotationOnly, shape)
        }
    }

    func testAProviderHasTheStateThatTheDesktopGivesIt() throws {
        func state(_ fields: String) throws -> AiProviderState? {
            try provider(#""instanceId":"a","displayName":"A",\#(fields)"#)?.state
        }
        XCTAssertEqual(try state(#""snapshot":{"state":"available"}"#), .ready)
        XCTAssertEqual(try state(#""snapshot":{"state":"available","authenticated":true}"#), .ready)
        XCTAssertEqual(try state(#""snapshot":{"state":"available","authenticated":false}"#), .needsSignIn)
        XCTAssertEqual(
            try state(#""access":"custom","snapshot":{"state":"available","authenticated":false}"#), .ready
        )
        XCTAssertEqual(try state(#""snapshot":{"state":"unavailable"}"#), .notSetUp)
        XCTAssertEqual(try state(#""driverKind":"clineAgent","snapshot":{"state":"available"}"#), .notSetUp)
        let unknown = ["null", "{}", "7", #"{"state":"later"}"#, #"{"state":"available","authenticated":"yes"}"#]
        for snapshot in unknown {
            XCTAssertNil(try state(#""snapshot":\#(snapshot)"#), snapshot)
        }
        XCTAssertNil(try provider(#""displayName":"A","snapshot":{"state":"available"}"#))
    }

    func testANameThatCanHoldAPrivateValueGivesWayToTheNameOfTheProduct() throws {
        let unsafe = [
            "ada@example.com", "Work (ada@example.com)", "https://gateway.example.com/v1", "gateway.example.com",
            "example.com", "localhost:8080", "192.168.1.20", "/opt/tools/bin/claude", "Claude ~/work",
            #"C:\tools\claude"#, "sk-ant-abcdefgh12345678", "Key …Zq9X", "Key ••••Zq9X", "Key ...Zq9X",
            String(repeating: "a", count: 121), "two\nlines", "  ",
            "acme.dev", "example.ai", "Localhost", "ollama.home", "[fe80::1]", "::1", "xn--e1a.xn--p1ai",
        ]
        for name in unsafe {
            let quoted = String(decoding: try JSONEncoder().encode(name), as: UTF8.self)
            let entry = #""instanceId":"a","displayName":\#(quoted),"snapshot":{"state":"available"}"#
            XCTAssertEqual(try provider(entry + #","driverKind":"claudeAgent""#)?.name, "Claude", name)
            let other = try XCTUnwrap(try provider(entry + #","driverKind":"new-engine""#), name)
            XCTAssertNil(other.name, name)
        }
        let safe = [
            "Claude (API key)", "Z.ai GLM Coding Plan", "Company · Claude", "pi", "GLM 4.5 / coding",
            "Claude Opus 4.6", "anthropic/claude-sonnet-4.5", "qwen3:14b", "claude-sonnet-4-5@20250929",
            "@cf/meta/llama-3.1-8b", "us.anthropic.claude-sonnet-4-5",
        ]
        for text in safe { XCTAssertEqual(AiSettingsText.safe(" \(text) "), text) }
        for name in safe.prefix(6) + ["Local: fast", "GLM 4.5"] { XCTAssertEqual(AiSettingsText.safeName(name), name) }
    }

    func testAModelThatCanHoldAPathShowsOnlyItsAi() throws {
        let pool = #"{"aiPool":{"enabled":true,"mode":"turns","members":[{"instanceId":"a","model":"/opt/models/a.gguf"}]}}"#
        let list = #"{"instances":[{"instanceId":"a","displayName":"Local","snapshot":{"state":"available"}}]}"#
        XCTAssertEqual(try settings(pool, list).poolMembers, [AiChoice(name: "Local", model: nil)])
    }

    func testTheBackupsShowOnlyWhenTheirWholeOrderIsKnown() throws {
        let first = #"{"instanceId":"a","model":"one"}"#
        func backups(_ recovery: String, _ later: String = "") throws -> [String?]? {
            try settings(#"{"automaticRecovery":{\#(recovery)}\#(later)}"#).backups?.map(\.model)
        }
        let on = #""enabled":true,"backup":\#(first)"#
        XCTAssertEqual(try backups(on), ["one"])
        let second = #","automaticRecoveryLaterBackups":[{"instanceId":"b","model":"two"}]"#
        XCTAssertEqual(try backups(on, second), ["one", "two"])
        XCTAssertEqual(try backups(#""enabled":true"#), [])
        XCTAssertNil(try backups(#""enabled":false,"backup":\#(first)"#))
        XCTAssertNil(try backups(#""enabled":true,"backup":7"#))
        for later in ["7", "{}", "[7]", #"[{"instanceId":"b"}]"#, #"[{"instanceId":"b","model":2}]"#] {
            XCTAssertNil(try backups(on, #","automaticRecoveryLaterBackups":\#(later)"#), later)
        }
    }

    func testAPoolShowsItsModeAndMembersOnlyWhileItIsOn() throws {
        let members = #""members":[{"instanceId":"a","model":"one"}]"#
        var off = AiSettings()
        off.pool = false
        XCTAssertEqual(try settings(#"{"aiPool":{"enabled":false,"mode":"even",\#(members)}}"#), off)
        let modes: [(String, AiPoolMode)] = [("even", .even), ("turns", .turns), ("inOrder", .inOrder)]
        for (wire, mode) in modes {
            let body = #"{"aiPool":{"enabled":true,"mode":"\#(wire)",\#(members)}}"#
            XCTAssertEqual(try settings(body).poolMode, mode)
        }
        var on = AiSettings()
        on.pool = true
        XCTAssertEqual(try settings(#"{"aiPool":{"enabled":true,"mode":"later","members":[{"instanceId":7}]}}"#), on)
    }

    func testAccountRotationIsOnOnlyAfterTheWarningThatThisAppKnows() throws {
        func rotation(_ fields: String) throws -> Bool? {
            try settings(#"{"accountRotation":{\#(fields)}}"#).accountRotation
        }
        XCTAssertEqual(try rotation(#""enabled":true,"accepted":1"#), true)
        XCTAssertEqual(try rotation(#""enabled":true"#), false)
        XCTAssertEqual(try rotation(#""enabled":false,"accepted":1"#), false)
        XCTAssertNil(try rotation(#""enabled":true,"accepted":2"#))
        XCTAssertNil(try rotation(#""enabled":true,"accepted":"1""#))
    }

    func testSavedResetsShowOnlyWithCodexAndTheNumberOnlyWhileTheyAreOn() throws {
        func saved(_ fields: String, driver: String = "codex") throws -> AiSettings {
            try settings(
                #"{"savedCodexResets":{\#(fields)}}"#,
                #"{"instances":[{"instanceId":"a","driverKind":"\#(driver)"}]}"#
            )
        }
        XCTAssertEqual(try saved(#""enabled":true,"keep":2"#).savedResets, true)
        XCTAssertEqual(try saved(#""enabled":true,"keep":2"#).savedResetsKept, 2)
        XCTAssertEqual(try saved(#""enabled":true"#).savedResetsKept, 0)
        XCTAssertEqual(try saved(#""enabled":false,"keep":2"#).savedResets, false)
        XCTAssertNil(try saved(#""enabled":false,"keep":2"#).savedResetsKept)
        for keep in ["-1", "1.5", #""1""#, "true", "1e300", "[]"] {
            let settings = try saved(#""enabled":true,"keep":\#(keep)"#)
            XCTAssertEqual(settings.savedResets, true, keep)
            XCTAssertNil(settings.savedResetsKept, keep)
        }
        XCTAssertTrue(try saved(#""enabled":true,"keep":2"#, driver: "claudeAgent").isEmpty)
    }

    func testTheMacAppStoreDesktopHasNoBackupModelAndNoRotation() throws {
        let body = #""automaticRecovery":{"enabled":false},"accountRotation":{"enabled":false},"#
            + #""continueAfterLimit":{"enabled":true}"#
        var expected = AiSettings()
        expected.continueAfterLimit = true
        XCTAssertEqual(try settings(#"{"macAppStore":true,\#(body)}"#), expected)
    }

    func testTheClientReadsBothAnswersAndOneFailureFailsTheLoad() async throws {
        let config = try fixture("ai-settings-config")
        let instances = try fixture("ai-settings-instances")
        AiSettingsStub.answers = ["/api/config": (200, config), "/api/instances": (200, instances)]
        let read = try await client.aiSettings()
        XCTAssertEqual(read, full)

        let bad: [(status: Int, body: Data)] = [(500, Data()), (403, Data("{}".utf8)), (200, Data("[]".utf8))]
        for path in ["/api/config", "/api/instances"] {
            for answer in bad {
                AiSettingsStub.answers = ["/api/config": (200, config), "/api/instances": (200, instances)]
                AiSettingsStub.answers[path] = answer
                do {
                    _ = try await client.aiSettings()
                    XCTFail("expected \(path) \(answer.status) to fail the load")
                } catch is APIError {
                } catch {
                    XCTFail("unexpected error: \(error)")
                }
            }
        }
    }
}
