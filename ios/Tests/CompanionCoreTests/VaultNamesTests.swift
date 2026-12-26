import XCTest
@testable import CompanionCore

private final class VaultStub: URLProtocol {
    static var answer: (status: Int, body: String) = (404, "{}")
    static var requests: [URLRequest] = []

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.requests.append(request)
        let response = HTTPURLResponse(
            url: request.url!, statusCode: Self.answer.status, httpVersion: nil,
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(Self.answer.body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

final class VaultNamesTests: XCTestCase {
    private var client: CompanionClient!

    override func setUp() {
        VaultStub.answer = (404, "{}")
        VaultStub.requests = []
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [VaultStub.self]
        client = CompanionClient(
            connection: Connection(name: "test", host: "computer.example", port: 8788),
            token: "device-token",
            session: URLSession(configuration: configuration)
        )
    }

    private func names(_ body: String) throws -> VaultNames? {
        VaultNames(try JSONDecoder().decode([String: JSONValue].self, from: Data(body.utf8)))
    }

    private func login(_ bots: VaultBots, managers: Bool = false) -> VaultNames {
        VaultNames(
            logins: [VaultLogin(site: "a.example", hasTwoFactorKey: false, bots: bots)], secrets: [],
            onePassword: managers, bitwarden: managers
        )
    }

    func testAFullAnswerKeepsTheOrderOfTheComputer() throws {
        let url = try XCTUnwrap(
            Bundle.module.url(forResource: "vault", withExtension: "json", subdirectory: "Fixtures")
        )
        let expected = VaultNames(
            logins: [
                VaultLogin(site: "github.com", hasTwoFactorKey: true, bots: .all),
                VaultLogin(site: "shop.example", hasTwoFactorKey: false, bots: .only(["bot_builder", "bot_scout"])),
                VaultLogin(site: "mail.example", hasTwoFactorKey: false, bots: .only([])),
            ],
            secrets: [
                VaultSecret(name: "DEPLOY_TOKEN", bots: .only(["bot_builder"])),
                VaultSecret(name: "MAPS_KEY", bots: .all),
            ],
            onePassword: true,
            bitwarden: false
        )
        XCTAssertEqual(try names(String(contentsOf: url, encoding: .utf8)), expected)
    }

    func testAnEmptyVaultIsAnAnswer() throws {
        let empty = VaultNames(logins: [], secrets: [], onePassword: false, bitwarden: false)
        XCTAssertEqual(try names(#"{"logins":[],"secrets":[],"onePassword":{"connected":false}}"#), empty)
        XCTAssertEqual(try names(#"{"logins":[],"secrets":[]}"#), empty)
    }

    func testFieldsThatThisAppDoesNotKnowAreIgnored() throws {
        let entry = #"{"id":"l1","site":"a.example","username":"ada@a.example","hasTotp":false,"source":"new","bots":"all"}"#
        let managers = #""onePassword":{"connected":true,"account":"ada@a.example"},"bitwarden":{"connected":true,"server":"b"}"#
        let answer = try names(#"{"logins":[\#(entry)],"secrets":[],\#(managers),"later":7}"#)
        XCTAssertEqual(answer, login(.all, managers: true))
        XCTAssertFalse(String(describing: answer).contains("ada"))
    }

    func testAShapeOfBotsThatThisAppDoesNotKnowIsNoClaim() throws {
        for bots in ["null", "true", "7", "{}", #""some""#, "[7]", #"["b",null]"#, #"[""]"#] {
            let body = #"{"logins":[{"site":"a.example","bots":\#(bots)}],"secrets":[]}"#
            XCTAssertEqual(try names(body), login(.unknown), bots)
        }
        XCTAssertEqual(try names(#"{"logins":[{"site":"a.example"}],"secrets":[]}"#), login(.unknown))
    }

    func testOnlyTrueIsATwoFactorKeyOrAConnection() throws {
        for value in ["null", #""true""#, "1", "{}", "false"] {
            let entry = #"{"site":"a.example","hasTotp":\#(value),"bots":"all"}"#
            let managers = #""onePassword":{"connected":\#(value)},"bitwarden":\#(value)"#
            XCTAssertEqual(try names(#"{"logins":[\#(entry)],"secrets":[],\#(managers)}"#), login(.all), value)
        }
    }

    func testAnEntryWithoutANameIsLeftOutAndIsNoEmptyVault() throws {
        for name in ["null", "7", #""""#, #"" ""#, "{}"] {
            let site = #"{"site":\#(name),"bots":"all"},4"#
            let secret = #"{"name":\#(name),"bots":"all"}"#
            let body = #"{"logins":[\#(site),{"site":"a.example","bots":"all"}],"secrets":[\#(secret)]}"#
            XCTAssertEqual(try names(body), login(.all), name)
            XCTAssertNil(try names(#"{"logins":[\#(site)],"secrets":[]}"#), name)
            XCTAssertNil(try names(#"{"logins":[],"secrets":[\#(secret)]}"#), name)
        }
    }

    func testAnAnswerWithoutBothListsIsNotRead() throws {
        let bodies = [
            "{}", #"{"logins":[]}"#, #"{"secrets":[]}"#, #"{"logins":{},"secrets":[]}"#, #"{"logins":[],"secrets":null}"#,
        ]
        for body in bodies {
            XCTAssertNil(try names(body), body)
        }
    }

    func testReadsTheComputersAnswer() async throws {
        VaultStub.answer = (200, #"{"logins":[{"site":"a.example","bots":"all"}],"secrets":[]}"#)
        let answer = try await client.vaultNames()
        XCTAssertEqual(answer, login(.all))
        let request = try XCTUnwrap(VaultStub.requests.first)
        XCTAssertEqual(request.url?.path, "/api/vault")
        XCTAssertNil(request.url?.query)
        XCTAssertEqual(request.httpMethod, "GET")
    }

    func testTellsAnOlderComputerFromAFailure() async throws {
        let older = try await client.vaultNames()
        XCTAssertNil(older)
        for status in [403, 500] {
            VaultStub.answer = (status, #"{"error":"no"}"#)
            do {
                _ = try await client.vaultNames()
                XCTFail("\(status) is not an older computer")
            } catch {}
        }
    }
}
