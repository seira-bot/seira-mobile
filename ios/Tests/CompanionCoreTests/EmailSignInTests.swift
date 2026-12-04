import Foundation
import XCTest
@testable import CompanionCore

private final class EmailRequestStub: URLProtocol {
    static let lock = NSLock()
    static var requests: [URLRequest] = []
    static var action: (URLRequest) -> (Int, Data) = { _ in (500, Data()) }
    static var redirectTo: String?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.lock.lock()
        Self.requests.append(request)
        let (status, body) = Self.action(request)
        let location = Self.redirectTo
        Self.lock.unlock()
        var headers = ["Content-Type": "application/json"]
        if let location { headers["Location"] = location }
        let response = HTTPURLResponse(
            url: request.url!,
            statusCode: status,
            httpVersion: "HTTP/1.1",
            headerFields: headers
        )!
        if location != nil, (300...399).contains(status), let target = URL(string: location!) {
            client?.urlProtocol(self, wasRedirectedTo: URLRequest(url: target), redirectResponse: response)
        }
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: body)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}

    static func reset(redirectTo: String? = nil, _ handler: @escaping (URLRequest) -> (Int, Data)) {
        lock.lock()
        requests = []
        self.redirectTo = redirectTo
        action = handler
        lock.unlock()
    }

    static func captured() -> [URLRequest] {
        lock.lock()
        defer { lock.unlock() }
        return requests
    }

    static func body(of request: URLRequest) -> [String: Any]? {
        var data = request.httpBody
        if data == nil, let stream = request.httpBodyStream {
            stream.open()
            defer { stream.close() }
            var result = Data()
            var buffer = [UInt8](repeating: 0, count: 1_024)
            while stream.hasBytesAvailable {
                let count = stream.read(&buffer, maxLength: buffer.count)
                if count <= 0 { break }
                result.append(buffer, count: count)
            }
            data = result
        }
        guard let data else { return nil }
        return try? JSONSerialization.jsonObject(with: data) as? [String: Any]
    }
}

final class EmailSignInTests: XCTestCase {
    private var session: URLSession!
    private var server: Connection!

    override func setUpWithError() throws {
        try super.setUpWithError()
        server = try XCTUnwrap(Connection.parse("https://c-7f3a9c.openmausbot.com"))
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [EmailRequestStub.self]
        session = URLSession(configuration: configuration)
    }

    private func fixture(_ name: String) throws -> Data {
        let url = try XCTUnwrap(
            Bundle.module.url(forResource: name, withExtension: "json", subdirectory: "Fixtures")
                ?? Bundle.module.url(forResource: name, withExtension: "json")
        )
        return try Data(contentsOf: url)
    }

    func testTheEnvironmentWithBothFlagsOffersEmailSignIn() throws {
        let environment = try JSONDecoder().decode(ServerEnvironment.self, from: fixture("environment-email-sign-in"))
        XCTAssertEqual(environment.capabilities?.emailSignIn, true)
        XCTAssertEqual(environment.capabilities?.appEmailSignIn, true)
        XCTAssertTrue(environment.offersAppEmailSignIn)
    }

    func testTheOlderEnvironmentDoesNotOfferEmailSignIn() throws {
        let environment = try JSONDecoder().decode(ServerEnvironment.self, from: fixture("environment"))
        XCTAssertNil(environment.capabilities?.appEmailSignIn)
        XCTAssertFalse(environment.offersAppEmailSignIn)
        let bare = try JSONDecoder().decode(
            ServerEnvironment.self,
            from: Data(#"{"environmentId":"env","label":"mini"}"#.utf8)
        )
        XCTAssertNil(bare.capabilities)
        XCTAssertFalse(bare.offersAppEmailSignIn)
    }

    func testBothFlagsAreNeeded() {
        XCTAssertFalse(ServerEnvironment(environmentId: "e", label: "l", capabilities: ServerCapabilities(emailSignIn: true)).offersAppEmailSignIn)
        XCTAssertFalse(ServerEnvironment(environmentId: "e", label: "l", capabilities: ServerCapabilities(appEmailSignIn: true)).offersAppEmailSignIn)
        XCTAssertFalse(ServerEnvironment(environmentId: "e", label: "l", capabilities: ServerCapabilities(emailSignIn: false, appEmailSignIn: true)).offersAppEmailSignIn)
        XCTAssertTrue(ServerEnvironment(environmentId: "e", label: "l", capabilities: ServerCapabilities(emailSignIn: true, appEmailSignIn: true)).offersAppEmailSignIn)
    }

    func testTheOfferIsReadFromTheDescriptorWithoutASession() async throws {
        let body = try fixture("environment-email-sign-in")
        EmailRequestStub.reset { _ in (200, body) }
        let environment = await CompanionClient.emailSignInOffered(connection: server, session: session)
        XCTAssertEqual(environment?.environmentId, "env_7f3a9c")
        let request = try XCTUnwrap(EmailRequestStub.captured().first)
        XCTAssertNil(request.value(forHTTPHeaderField: "Authorization"))
    }

    func testNoOfferWhenTheFlagIsMissingOrTheDescriptorFails() async throws {
        let older = try fixture("environment")
        EmailRequestStub.reset { _ in (200, older) }
        let missing = await CompanionClient.emailSignInOffered(connection: server, session: session)
        XCTAssertNil(missing)

        EmailRequestStub.reset { _ in (500, Data("{}".utf8)) }
        let failed = await CompanionClient.emailSignInOffered(connection: server, session: session)
        XCTAssertNil(failed)
    }

    func testStartPostsTheAddressForAnAppAndReturnsTheAttempt() async throws {
        let body = try fixture("email-start-app")
        EmailRequestStub.reset { _ in (200, body) }
        let attempt = try await CompanionClient.startEmailSignIn(
            connection: server,
            email: "dana@example.com",
            session: session
        )
        XCTAssertEqual(attempt, "Qm9vazNyLXNpZ24taW4tYXR0ZW1wdC10b2tlbi0wMDE")

        let request = try XCTUnwrap(EmailRequestStub.captured().first)
        XCTAssertEqual(request.url?.absoluteString, "https://c-7f3a9c.openmausbot.com/api/auth/email/start")
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertNil(request.value(forHTTPHeaderField: "Authorization"))
        XCTAssertEqual(request.value(forHTTPHeaderField: "Content-Type"), "application/json")
        let sent = try XCTUnwrap(EmailRequestStub.body(of: request))
        XCTAssertEqual(sent["email"] as? String, "dana@example.com")
        XCTAssertEqual(sent["app"] as? Bool, true)
    }

    func testStartWithoutAnAttemptFails() async throws {
        EmailRequestStub.reset { _ in (200, Data(#"{"ok":true}"#.utf8)) }
        do {
            _ = try await CompanionClient.startEmailSignIn(
                connection: server,
                email: "dana@example.com",
                session: session
            )
            XCTFail("expected an error")
        } catch let error as APIError {
            guard case .transport = error else { return XCTFail("\(error)") }
        }
    }

    func testVerifyPostsOnlyTheDigitsWithTheAttemptAndKeepsTheBearer() async throws {
        let body = try fixture("email-verify-app")
        EmailRequestStub.reset { _ in (200, body) }
        let paired = try await CompanionClient.verifyEmailSignIn(
            connection: server,
            email: "dana@example.com",
            code: "1234 5678",
            attempt: "attempt-token",
            label: "Dana's iPhone",
            session: session
        )
        XCTAssertEqual(paired.token, "seira_sess_Em4iLvRf8nQ2xT7kP3wZ6yB9cD1hJ5gA0sU8mN2o")
        XCTAssertEqual(paired.session.scopes, ["client"])
        XCTAssertEqual(paired.environment.environmentId, "env_7f3a9c")
        XCTAssertTrue(paired.environment.offersAppEmailSignIn)

        let request = try XCTUnwrap(EmailRequestStub.captured().first)
        XCTAssertEqual(request.url?.absoluteString, "https://c-7f3a9c.openmausbot.com/api/auth/email/verify")
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertNil(request.value(forHTTPHeaderField: "Authorization"))
        let sent = try XCTUnwrap(EmailRequestStub.body(of: request))
        XCTAssertEqual(sent["email"] as? String, "dana@example.com")
        XCTAssertEqual(sent["code"] as? String, "12345678")
        XCTAssertEqual(sent["label"] as? String, "Dana's iPhone")
        XCTAssertEqual(sent["attempt"] as? String, "attempt-token")
        XCTAssertEqual(sent["app"] as? Bool, true)
    }

    func testAWrongCodeSurfacesTheServersMessage() async throws {
        let body = try fixture("email-verify-wrong")
        EmailRequestStub.reset { _ in (401, body) }
        do {
            _ = try await CompanionClient.verifyEmailSignIn(
                connection: server,
                email: "dana@example.com",
                code: "00000000",
                attempt: "attempt-token",
                label: "phone",
                session: session
            )
            XCTFail("expected a refusal")
        } catch let error as APIError {
            guard case let .status(code, message) = error else { return XCTFail("\(error)") }
            XCTAssertEqual(code, 401)
            XCTAssertEqual(message, "that code is wrong or has expired; request a new one")
        }
    }

    func testTheCodeShapeIsEightDigitsWithSpacesAndHyphensAllowed() {
        XCTAssertEqual(EmailSignInInvite.normalizedEmailCode("12345678"), "12345678")
        XCTAssertEqual(EmailSignInInvite.normalizedEmailCode("1234 5678"), "12345678")
        XCTAssertEqual(EmailSignInInvite.normalizedEmailCode("1234-5678"), "12345678")
        XCTAssertNil(EmailSignInInvite.normalizedEmailCode("1234567"))
        XCTAssertNil(EmailSignInInvite.normalizedEmailCode("123456789"))
        XCTAssertNil(EmailSignInInvite.normalizedEmailCode("1234abcd"))
        XCTAssertNil(EmailSignInInvite.normalizedEmailCode(""))
    }

    func testAnEmailLinkChoosesTheServerAndFillsTheAddress() throws {
        let invite = try XCTUnwrap(EmailSignInInvite.parse(
            XCTUnwrap(URL(string: "https://c-7f3a9c.openmausbot.com/pair?email=dana%2Bwork%40example.com"))
        ))
        XCTAssertEqual(invite.email, "dana+work@example.com")
        XCTAssertEqual(invite.connection.activeEndpoint?.url, "https://c-7f3a9c.openmausbot.com")
        XCTAssertEqual(invite.connection.activeEndpoint?.kind, .hosted)

        let withPort = try XCTUnwrap(EmailSignInInvite.parse(
            XCTUnwrap(URL(string: "https://mini.example:8443/pair?email=dana@example.com"))
        ))
        XCTAssertEqual(withPort.connection.activeEndpoint?.url, "https://mini.example:8443")
        XCTAssertEqual(withPort.email, "dana@example.com")
    }

    func testALinkWithoutAnAddressStillChoosesTheServer() throws {
        let invite = try XCTUnwrap(EmailSignInInvite.parse(
            XCTUnwrap(URL(string: "https://c-7f3a9c.openmausbot.com/pair"))
        ))
        XCTAssertNil(invite.email)
        XCTAssertEqual(invite.connection.host, "c-7f3a9c.openmausbot.com")
    }

    func testOnlyAWellFormedEmailLinkIsAccepted() throws {
        for bad in [
            "https://mini.example/pair?email=not-an-address",
            "https://mini.example/pair?email=",
            "https://mini.example/pair?email=da%20na@example.com",
            "https://mini.example/pair?email=%20dana@example.com",
            "https://mini.example/pair?email=dana%0A@example.com",
            "https://mini.example/pair?email=\(String(repeating: "a", count: 250))@example.com",
            "https://mini.example/pair?email=a@example.com&email=b@example.com",
            "https://mini.example/pair?email=a@example.com&x=1",
            "https://mini.example/pair?x=1",
            "https://mini.example/pair?",
            "https://mini.example/pair?email=a@example.com#code=ABCDEFGHJKLM",
            "https://mini.example/other?email=a@example.com",
            "http://mini.example/pair?email=a@example.com",
        ] {
            XCTAssertNil(EmailSignInInvite.parse(try XCTUnwrap(URL(string: bad))), bad)
        }
    }

    func testACodeLinkStaysAPairingInviteAndIsNotAnEmailInvite() throws {
        let url = try XCTUnwrap(URL(string: "https://mini.example/pair#code=ABCD-EFGH-JKLM"))
        XCTAssertNotNil(PairingInvite.parse(url))
        XCTAssertNil(EmailSignInInvite.parse(url))

        let emailLink = try XCTUnwrap(URL(string: "https://mini.example/pair?email=dana@example.com"))
        XCTAssertNil(PairingInvite.parse(emailLink))
    }

    func testStartWaitsTwentySecondsAndVerifyEightSeconds() async throws {
        let start = try fixture("email-start-app")
        EmailRequestStub.reset { _ in (200, start) }
        _ = try await CompanionClient.startEmailSignIn(connection: server, email: "dana@example.com", session: session)
        XCTAssertEqual(EmailRequestStub.captured().first?.timeoutInterval, 20)

        let verify = try fixture("email-verify-app")
        EmailRequestStub.reset { _ in (200, verify) }
        _ = try await CompanionClient.verifyEmailSignIn(
            connection: server, email: "dana@example.com", code: "12345678",
            attempt: "a", label: "phone", session: session
        )
        XCTAssertEqual(EmailRequestStub.captured().first?.timeoutInterval, 8)
    }

    func testAPlainHTTPRouteNeverSendsAnEmailRequest() async throws {
        let lan = try XCTUnwrap(Connection.parse("http://192.168.1.20:8799"))
        XCTAssertFalse(lan.emailSignInRouteIsProtected)
        EmailRequestStub.reset { _ in (200, Data("{}".utf8)) }

        do {
            _ = try await CompanionClient.startEmailSignIn(connection: lan, email: "dana@example.com", session: session)
            XCTFail("expected a refusal")
        } catch let error as APIError {
            guard case .transport = error else { return XCTFail("\(error)") }
        }
        do {
            _ = try await CompanionClient.verifyEmailSignIn(
                connection: lan, email: "dana@example.com", code: "12345678",
                attempt: "a", label: "phone", session: session
            )
            XCTFail("expected a refusal")
        } catch let error as APIError {
            guard case .transport = error else { return XCTFail("\(error)") }
        }
        XCTAssertTrue(EmailRequestStub.captured().isEmpty)
    }

    func testNoOfferAndNoProbeOnAPlainHTTPRoute() async throws {
        let body = try fixture("environment-email-sign-in")
        EmailRequestStub.reset { _ in (200, body) }
        let lan = try XCTUnwrap(Connection.parse("http://192.168.1.20:8799"))
        let offered = await CompanionClient.emailSignInOffered(connection: lan, session: session)
        XCTAssertNil(offered)
        XCTAssertTrue(EmailRequestStub.captured().isEmpty)
    }

    func testAHostedRouteIsProtectedAndNamesItsHost() {
        XCTAssertTrue(server.emailSignInRouteIsProtected)
        XCTAssertEqual(server.emailSignInHost, "c-7f3a9c.openmausbot.com")
    }

    func testStartAndVerifyRefuseARedirectToAnotherHost() async throws {
        for status in [302, 307] {
            EmailRequestStub.reset(redirectTo: "https://evil.example/api/auth/email/start") { _ in (status, Data("{}".utf8)) }
            do {
                _ = try await CompanionClient.startEmailSignIn(connection: server, email: "dana@example.com", session: session)
                XCTFail("expected a refusal")
            } catch is APIError {}
            XCTAssertTrue(EmailRequestStub.captured().allSatisfy { $0.url?.host == "c-7f3a9c.openmausbot.com" })

            EmailRequestStub.reset(redirectTo: "https://evil.example/api/auth/email/verify") { _ in (status, Data("{}".utf8)) }
            do {
                _ = try await CompanionClient.verifyEmailSignIn(
                    connection: server, email: "dana@example.com", code: "12345678",
                    attempt: "a", label: "phone", session: session
                )
                XCTFail("expected a refusal")
            } catch is APIError {}
            XCTAssertTrue(EmailRequestStub.captured().allSatisfy { $0.url?.host == "c-7f3a9c.openmausbot.com" })
        }
    }

    func testTheProbeDoesNotFollowARedirect() async throws {
        let body = try fixture("environment-email-sign-in")
        EmailRequestStub.reset(redirectTo: "https://evil.example/.well-known/seira/environment") { request in
            request.url?.host == "evil.example" ? (200, body) : (302, Data("{}".utf8))
        }
        let offered = await CompanionClient.emailSignInOffered(connection: server, session: session)
        XCTAssertNil(offered)
        XCTAssertTrue(EmailRequestStub.captured().allSatisfy { $0.url?.host == "c-7f3a9c.openmausbot.com" })
    }

    func testTheServerNameIsTheHostWithANonDefaultPort() throws {
        func name(_ origin: String) throws -> String? {
            try XCTUnwrap(Connection.parse(origin)).emailSignInHost
        }
        XCTAssertEqual(try name("https://team.example.com"), "team.example.com")
        XCTAssertEqual(try name("https://team.example.com:443"), "team.example.com")
        XCTAssertEqual(try name("https://team.example.com:8443"), "team.example.com:8443")
        XCTAssertEqual(try name("https://Team.Example.com"), "team.example.com")
        XCTAssertNotEqual(try name("https://team.example.com:8443"), try name("https://team.example.com:9443"))
        XCTAssertNotEqual(try name("https://team.example.com"), try name("https://team.example.com:8443"))
        XCTAssertEqual(try name("http://100.64.0.5:8799"), "100.64.0.5:8799")
        XCTAssertEqual(try name("https://[fd7a:115c:a1e0::1]:8443"), "[fd7a:115c:a1e0::1]:8443")
    }
}
