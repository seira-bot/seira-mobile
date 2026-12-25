import CryptoKit
import Foundation
import Network
import XCTest
@testable import CompanionCore

private let token = "synthetic-device-token"
private let device = "device-1"
private let operation = "0123456789abcdef0123456789abcdef"
private let oldEnvironment = "env-old"
private let newEnvironment = "env-new"
private let ready = #"{"t":"ready"}"#
private let relay1 = "relay1.seira.bot"
private let relay2 = "relay2.seira.bot"

/// The phone's direct and relay routes against a computer and a relay that are written from the wire spec.
final class E2eLinkTests: XCTestCase {
    private let key = P256.KeyAgreement.PrivateKey()

    private func pinnedPsk() throws -> SymmetricKey {
        let keyId = try E2eKeys.keyId(transportPublicKey: key.publicKey.x963Representation)
        return try E2eKeys.psk(credential: token, keyId: keyId)
    }

    private func computer(
        transport: P256.KeyAgreement.PrivateKey? = nil,
        subprotocol: String? = "seira-e2e.v1",
        message2: @escaping (Data) -> Data = { $0 },
        status: String = "200 OK",
        body: Data = Data(#"{"ok":true}"#.utf8),
        reply: ((Data, Data) -> Data)? = nil,
        relay: FakeRelay? = nil
    ) async throws -> FakeComputer {
        let responder = E2eTestComputer(
            transport: transport ?? key, route: relay == nil ? .direct : .relay, psks: [try pinnedPsk()]
        )
        let computer = try FakeComputer(
            responder, subprotocol: relay == nil ? subprotocol : "seira-relay.v1", message2: message2, status: status,
            body: body, reply: reply, relay: relay
        )
        try await computer.start()
        addTeardownBlock { computer.stop() }
        return computer
    }

    private func connection(_ endpoints: [CompanionEndpoint], pinned: Bool = true) -> Connection {
        var connection = Connection(name: "Computer", host: "127.0.0.1", port: 8810, endpoints: endpoints)
        connection.transportPinSettled = true
        connection.companionDeviceId = device
        if pinned {
            connection.transportPublicKey = PhoneSecretCrypto.encodeBase64URL(key.publicKey.x963Representation)
        }
        return connection
    }

    private func open(_ endpoints: CompanionEndpoint..., token credential: String = token) async throws -> E2eLink {
        try await E2eLink.open(connection: connection(endpoints), token: credential, app: "test 1.0")
    }

    private func openError(_ connection: Connection, token credential: String = token) async -> Error? {
        do {
            _ = try await E2eLink.open(connection: connection, token: credential, app: "test 1.0")
            return nil
        } catch {
            return error
        }
    }

    private func get(_ link: E2eLink, body: [String: Any]? = nil) async throws -> Data {
        let request = try link.client.makeRequest(body == nil ? "GET" : "POST", "/api/health", body: body)
        return try await plainSession().data(for: request).0
    }

    private func plainSession() -> URLSession {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.connectionProxyDictionary = [:]
        return URLSession(configuration: configuration)
    }

    func testARequestTravelsOnlyInsideTheSession() async throws {
        let computer = try await self.computer()
        let link = try await open(try computer.endpoint())
        XCTAssertTrue(link.isOpen)
        let answer = try await get(link)
        XCTAssertEqual(String(decoding: answer, as: UTF8.self), #"{"ok":true}"#)

        let head = try XCTUnwrap(computer.heads.first)
        XCTAssertTrue(head.hasPrefix("GET /api/health HTTP/1.1"))
        XCTAssertTrue(head.contains("Authorization: Bearer \(token)"))
        XCTAssertEqual(computer.offered, [["seira-e2e.v1"]])
        XCTAssertFalse(computer.outerHeaders.contains { $0.lowercased().hasPrefix("authorization") })
        XCTAssertFalse(computer.outerHeaders.contains { $0.contains(token) })
        withExtendedLifetime(link) {}
    }

    func testALocalConnectionWithoutTheSecretOpensNoStream() async throws {
        let computer = try await self.computer()
        let link = try await open(try computer.endpoint())
        let good = try link.client.makeRequest("GET", "/api/health")
        XCTAssertNotNil(good.value(forHTTPHeaderField: E2eOrigin.header))
        for secret in [nil, "", "wrong"] {
            var request = good
            request.setValue(secret, forHTTPHeaderField: E2eOrigin.header)
            do {
                _ = try await plainSession().data(for: request)
                XCTFail("a request without the secret was answered")
            } catch {}
        }
        XCTAssertEqual(computer.streams, 0)
        _ = try await get(link)
        XCTAssertEqual(computer.heads.count, 1)
        withExtendedLifetime(link) {}
    }

    func testAComputerWithAnotherKeySeesNoStreamAndNoBearer() async throws {
        let other = try await self.computer(transport: P256.KeyAgreement.PrivateKey())
        let direct = try await self.computer()
        // It cannot read message 1, so the honest answer is 4001 and the next route is tried.
        let link = try await open(try other.endpoint(), try direct.endpoint(priority: 1))
        XCTAssertEqual(link.endpoint, try direct.endpoint(priority: 1))
        XCTAssertEqual(other.streams, 0)
        XCTAssertTrue(other.received.isEmpty)
        XCTAssertFalse(other.outerHeaders.contains { $0.contains(token) })
    }

    func testAForgedAnswerStopsAtOnceWithoutAnotherRoute() async throws {
        let forger = try await self.computer(message2: { message in
            var forged = message
            forged[forged.endIndex - 1] ^= 1
            return forged
        })
        let second = try await self.computer()
        let routes = [try forger.endpoint(), try second.endpoint(priority: 1)]
        let error = await openError(connection(routes))
        XCTAssertTrue(error is ComputerNotVerifiedError)
        await fulfillment(of: [forger.closed], timeout: 10)
        XCTAssertEqual(forger.closeCode, 4000)
        XCTAssertTrue(forger.received.isEmpty)
        XCTAssertTrue(second.offered.isEmpty)
    }

    func testAPairingWithoutAPinOpensNothing() async throws {
        let computer = try await self.computer()
        let error = await openError(connection([try computer.endpoint()], pinned: false))
        XCTAssertTrue(error is ComputerNotVerifiedError)
        XCTAssertTrue(computer.offered.isEmpty)
    }

    func testAHostedRouteIsNeverDialed() async throws {
        let hosted = try XCTUnwrap(
            CompanionEndpoint(url: "https://computer.example.com", kind: .hosted, priority: 0)
        )
        let error = await openError(connection([hosted]))
        XCTAssertEqual(error as? E2eLinkError, .noDirectRoute)
    }

    func testAServerWithoutTheSubprotocolIsRefused() async throws {
        let computer = try await self.computer(subprotocol: nil)
        let error = await openError(connection([try computer.endpoint()]))
        XCTAssertEqual(error as? E2eLinkError, .notSupported)
        XCTAssertEqual(computer.offered, [["seira-e2e.v1"]])
        XCTAssertTrue(computer.received.isEmpty)
        XCTAssertEqual(computer.streams, 0)
    }

    func testAServerWithAnotherSubprotocolIsRefused() async throws {
        let computer = try await self.computer(subprotocol: "chat")
        let error = await openError(connection([try computer.endpoint()]))
        // URLSession may refuse this answer before the channel sees it, so the exact case is not fixed.
        XCTAssertTrue(error is E2eLinkError)
        XCTAssertEqual(computer.offered, [["seira-e2e.v1"]])
        XCTAssertTrue(computer.received.isEmpty)
        XCTAssertEqual(computer.streams, 0)
    }

    func testARemovedPhoneIsToldToPairAgain() async throws {
        let computer = try await self.computer()
        let error = await openError(connection([try computer.endpoint()]), token: "another-token")
        XCTAssertTrue(error is PhoneRemovedError)
        XCTAssertEqual(error?.localizedDescription, "This phone was removed from your computer. Pair again.")

        let live = try await self.computer()
        let link = try await open(try live.endpoint())
        live.goAway(Yamux.GoAway.removed)
        await fulfillment(of: [live.closed], timeout: 10)
        XCTAssertTrue(link.failure is PhoneRemovedError)
        XCTAssertFalse(link.isOpen)
    }

    func testABadRecordClosesTheSessionAndTheClient() async throws {
        let computer = try await self.computer()
        let link = try await open(try computer.endpoint())
        computer.sendRaw(Data(count: 40))
        await fulfillment(of: [computer.closed], timeout: 10)
        XCTAssertEqual(computer.closeCode, 4000)
        XCTAssertFalse(link.isOpen)
        XCTAssertThrowsError(try link.client.makeRequest("GET", "/api/health")) { error in
            XCTAssertEqual(error as? E2eLinkError, .protocolViolation)
        }
    }

    func testARedirectNeverLeavesTheSession() async throws {
        let outside = try OutsideServer()
        let port = try await outside.start()
        addTeardownBlock { outside.stop() }
        let computer = try await self.computer(status: "302 Found\r\nLocation: http://127.0.0.1:\(port)/elsewhere")
        let link = try await open(try computer.endpoint())

        let request = try link.client.makeRequest("GET", "/api/health")
        await assertRedirectIsAnError { try await link.client.send(request) }
        await assertRedirectIsAnError { for try await _ in try link.client.events(since: nil) {} }
        let browser = BrowserLiveClient(client: link.client)
        await assertRedirectIsAnError { for try await _ in browser.live(botId: "bot") {} }
        try? await link.client.probeRoute()
        XCTAssertEqual(computer.heads.count, 4)
        XCTAssertEqual(outside.connections, 0)

        // A session that follows redirects does reach the other server, so the zero above means something.
        _ = try? await get(link)
        XCTAssertGreaterThan(outside.connections, 0)
        withExtendedLifetime(link) {}
    }

    private func assertRedirectIsAnError(
        _ work: () async throws -> Void, file: StaticString = #filePath, line: UInt = #line
    ) async {
        do {
            try await work()
            XCTFail("the redirect was accepted", file: file, line: line)
        } catch {
            guard case APIError.status(code: 302, message: _) = error else {
                return XCTFail("got \(error)", file: file, line: line)
            }
        }
    }

    func testLargeBodiesPassTheWindowInBothDirections() async throws {
        let answer = Data((0..<5 * 1024 * 1024).map { UInt8($0 % 251) })
        let computer = try await self.computer(body: answer)
        let link = try await open(try computer.endpoint())
        // Nothing is consumed on the fake computer, so this stays below its receive window of 2 MiB.
        let upload = String(repeating: "a", count: 1024 * 1024)
        let received = try await get(link, body: ["text": upload])
        XCTAssertTrue(received == answer)
        link.close()
        await fulfillment(of: [computer.closed], timeout: 10)
        XCTAssertEqual(computer.closeCode, 1000)
        XCTAssertGreaterThan(computer.received.count, upload.utf8.count)
    }

    // MARK: - Through a relay

    private let hostId = Data(0..<16)

    /// A pairing that is not on the computer's network, so only a relay can reach the computer.
    private func away(
        _ relays: [String], localOnly: Bool = false, direct: CompanionEndpoint? = nil
    ) throws -> Connection {
        let hosted = CompanionEndpoint(url: "https://computer.example.com", kind: .hosted, priority: 0)
        var away = connection([try direct ?? XCTUnwrap(hosted)])
        away.relayRoute = E2eRelayRoute(
            hostId: PhoneSecretCrypto.encodeBase64URL(hostId), relays: relays, localOnly: localOnly
        )
        return away
    }

    private func openThrough(_ connection: Connection, _ relays: [String: FakeComputer]) async throws -> E2eLink {
        let urls = try relays.mapValues { try $0.relayURL() }
        return try await E2eLink.open(connection: connection, token: token, app: "test 1.0") { urls[$0] }
    }

    private func errorThrough(_ connection: Connection, _ relays: [String: FakeComputer]) async -> Error? {
        do {
            _ = try await openThrough(connection, relays)
            return nil
        } catch {
            return error
        }
    }

    private func closing(_ code: UInt16, _ reason: String? = nil) async throws -> FakeComputer {
        try await computer(relay: FakeRelay(answer: { $0.close(code, reason) }))
    }

    private static func withLastByteChanged(_ bytes: Data) -> Data {
        var changed = bytes
        changed[changed.endIndex - 1] ^= 1
        return changed
    }

    func testARelayCarriesTheSessionAndSeesOnlyCiphertext() async throws {
        let computer = try await self.computer(relay: FakeRelay())
        let link = try await openThrough(away([relay1]), [relay1: computer])
        XCTAssertNil(link.endpoint)
        let answer = try await get(link)
        XCTAssertEqual(String(decoding: answer, as: UTF8.self), #"{"ok":true}"#)
        XCTAssertTrue(try XCTUnwrap(computer.heads.first).contains("Authorization: Bearer \(token)"))

        XCTAssertEqual(computer.hellos.count, 1)
        let text = try XCTUnwrap(computer.hellos.first)
        let hello = try XCTUnwrap(try JSONSerialization.jsonObject(with: Data(text.utf8)) as? [String: Any])
        XCTAssertEqual(Set(hello.keys), ["t", "v", "hid", "adm"])
        XCTAssertEqual(hello["hid"] as? String, PhoneSecretCrypto.encodeBase64URL(hostId))
        let admission = try E2eKeys.admission(credential: token, hostId: hostId)
        XCTAssertEqual(hello["adm"] as? String, PhoneSecretCrypto.encodeBase64URL(admission))
        XCTAssertEqual(computer.offered, [["seira-relay.v1"]])

        let psk = try pinnedPsk().e2eBytes
        var outside = Data((computer.outerHeaders.joined(separator: "\n") + text).utf8)
        computer.seen.forEach { outside.append($0) }
        XCTAssertGreaterThanOrEqual(computer.seen.count, 4)
        let secrets = [token, PhoneSecretCrypto.encodeBase64URL(psk), "/api/health", "HTTP/1.1"].map { Data($0.utf8) }
        for secret in secrets + [psk] {
            XCTAssertNil(outside.range(of: secret))
        }
        withExtendedLifetime(link) {}
    }

    func testARelayThatChangesARecordEndsTheSession() async throws {
        let isChanging = Kept(false)
        let change: (Data) -> Data = { isChanging.value ? Self.withLastByteChanged($0) : $0 }
        let toPhone = try await computer(relay: FakeRelay(toPhone: change))
        let first = try await openThrough(away([relay1]), [relay1: toPhone])
        _ = try await get(first)
        isChanging.value = true
        await assertNoAnswer(first)
        await fulfillment(of: [toPhone.closed], timeout: 10)
        XCTAssertEqual(toPhone.closeCode, 4000)
        XCTAssertFalse(first.isOpen)

        isChanging.value = false
        let toComputer = try await computer(relay: FakeRelay(toComputer: change))
        let second = try await openThrough(away([relay1]), [relay1: toComputer])
        isChanging.value = true
        await assertNoAnswer(second)
        XCTAssertFalse(second.isOpen)
        XCTAssertTrue(toComputer.heads.isEmpty)
        withExtendedLifetime((first, second)) {}
    }

    private func assertNoAnswer(_ link: E2eLink) async {
        do {
            _ = try await get(link)
            XCTFail("a changed record was accepted")
        } catch {}
    }

    func testARelayThatForgesTheComputerStopsWithoutAnotherRelay() async throws {
        let forger = try await computer(relay: FakeRelay(toPhone: Self.withLastByteChanged))
        let second = try await computer(relay: FakeRelay())
        let error = await errorThrough(try away([relay1, relay2]), [relay1: forger, relay2: second])
        XCTAssertTrue(error is ComputerNotVerifiedError)
        XCTAssertTrue(second.offered.isEmpty)
    }

    func testTheHandshakeWaitsForTheRelay() async throws {
        let early = Kept(-1)
        let slow = try await computer(relay: FakeRelay(answer: { computer in
            computer.later(0.2) {
                early.value = $0.seenOnQueue
                $0.sendText(ready)
            }
        }))
        let link = try await openThrough(away([relay1]), [relay1: slow])
        XCTAssertEqual(early.value, 0)
        withExtendedLifetime(link) {}
    }

    func testOnlyReadyStartsTheHandshake() async throws {
        let answers: [(FakeComputer) -> Void] = [
            { $0.sendText("ready") },
            { $0.sendText(#"{"t":"READY"}"#) },
            { $0.sendText(#"{"t":"plain"}"#) },
            { $0.sendRaw(Data(count: 120)) },
        ]
        for answer in answers {
            let computer = try await self.computer(relay: FakeRelay(answer: answer))
            let error = await errorThrough(try away([relay1]), [relay1: computer])
            XCTAssertEqual((error as? RelayError)?.reason, .unreachable)
            await fulfillment(of: [computer.closed], timeout: 10)
            XCTAssertEqual(computer.closeCode, 4000)
            XCTAssertTrue(computer.seen.isEmpty)
        }
    }

    func testAnUnencryptedMessageAfterReadyEndsTheSession() async throws {
        let computer = try await self.computer(relay: FakeRelay(answer: {
            $0.sendText(ready)
            $0.sendText(ready)
        }))
        let error = await errorThrough(try away([relay1]), [relay1: computer])
        XCTAssertEqual((error as? RelayError)?.reason, .unconfirmed)
        XCTAssertTrue(computer.heads.isEmpty)
    }

    func testTheNextRelayIsTriedUntilNoneKnowsTheComputer() async throws {
        let both = try away([relay1, relay2])
        let computer = try await self.computer(relay: FakeRelay())
        let link = try await openThrough(both, [relay1: closing(4404), relay2: computer])
        _ = try await get(link)
        withExtendedLifetime(link) {}

        let offline = await errorThrough(both, [relay1: try await closing(4404), relay2: try await closing(4404)])
        XCTAssertEqual((offline as? RelayError)?.reason, .computerOffline)
        XCTAssertEqual(offline?.localizedDescription, "Your computer is asleep or offline.")

        let unknown = await errorThrough(both, [relay1: try await closing(4999), relay2: try await closing(4404)])
        XCTAssertEqual((unknown as? RelayError)?.reason, .unconfirmed)
    }

    func testARelayDecidesOnlyWhenToTryAgain() async throws {
        let both = try away([relay1, relay2])
        let cases: [(relay: FakeComputer, attempts: Int, wait: Int64?)] = [
            (try await closing(4408), 2, nil),
            (try await closing(4429), 1, 30_000),
            (try await closing(4503, #"{"retryInMs":60000}"#), 1, 60_000),
        ]
        for (relay, attempts, wait) in cases {
            let second = try await computer(relay: FakeRelay())
            let error = await errorThrough(both, [relay1: relay, relay2: second])
            let refusal = try XCTUnwrap(error as? RelayError)
            XCTAssertEqual(refusal.retryInMilliseconds, wait)
            XCTAssertEqual(relay.offered.count, attempts)
            XCTAssertTrue(second.offered.isEmpty)
        }
        let restarting = try await closing(4503, #"{"retryInMs":0}"#)
        let next = try await computer(relay: FakeRelay())
        let link = try await openThrough(both, [relay1: restarting, relay2: next])
        withExtendedLifetime(link) {}
    }

    func testARelayCannotSayThatThePhoneWasRemoved() async throws {
        let refused = await errorThrough(try away([relay1]), [relay1: try await closing(4001)])
        XCTAssertEqual((refused as? RelayError)?.reason, .unconfirmed)

        let forged = try await computer(relay: FakeRelay())
        let link = try await openThrough(away([relay1]), [relay1: forged])
        forged.closeOutside(4001)
        await fulfillment(of: [forged.closed], timeout: 10)
        // URLSession answers the close before the channel hears of it, and it does not always report the code.
        for _ in 0..<100 where link.isOpen { try await Task.sleep(nanoseconds: 100_000_000) }
        XCTAssertNotNil(link.failure)
        XCTAssertFalse(link.failure is PhoneRemovedError)
        for code in [0, 1000, 1006, 4001, 4404, 4999] {
            let cause = E2eChannel.cause(ofClose: code, reason: nil, throughRelay: true)
            XCTAssertFalse(cause is PhoneRemovedError, "\(code)")
        }
        XCTAssertTrue(E2eChannel.cause(ofClose: 4001, reason: nil, throughRelay: false) is PhoneRemovedError)

        let honest = try await computer(relay: FakeRelay())
        let removed = try await openThrough(away([relay1]), [relay1: honest])
        honest.goAway(Yamux.GoAway.removed)
        await fulfillment(of: [honest.closed], timeout: 10)
        XCTAssertTrue(removed.failure is PhoneRemovedError)
    }

    func testADirectRouteComesFirstAndItsRefusalCounts() async throws {
        let direct = try await computer()
        let relay = try await computer(relay: FakeRelay())
        let link = try await openThrough(away([relay1], direct: direct.endpoint()), [relay1: relay])
        XCTAssertEqual(link.endpoint, try direct.endpoint())
        XCTAssertTrue(relay.offered.isEmpty)

        let refusing = try await computer(transport: P256.KeyAgreement.PrivateKey())
        let nearby = try away([relay1], direct: refusing.endpoint())
        let error = await errorThrough(nearby, [relay1: try await closing(4404)])
        XCTAssertTrue(error is PhoneRemovedError)
        let elsewhere = try await openThrough(nearby, [relay1: relay])
        XCTAssertNil(elsewhere.endpoint)
        withExtendedLifetime((link, elsewhere)) {}
    }

    func testARelayThatThePairingDoesNotAllowIsNeverDialed() async throws {
        let relay = try await computer(relay: FakeRelay())
        let foreign = "relay.example.com"
        for connection in [try away([relay1], localOnly: true), try away([foreign]), try away([])] {
            let error = await errorThrough(connection, [relay1: relay, foreign: relay])
            XCTAssertEqual(error as? E2eLinkError, .noDirectRoute)
        }
        XCTAssertTrue(relay.offered.isEmpty)
    }

    // MARK: - The proof of a workspace switch

    private let finished = PhoneWorkspaceSwitch(
        id: operation, workspaceId: "work", environmentId: newEnvironment, state: "done"
    )

    /// What the computer signs for the switch it finished, with the fields that `change` makes of it.
    private func proof(
        signer: P256.KeyAgreement.PrivateKey? = nil,
        change: @escaping (inout PhoneWorkspaceSwitchProof) -> Void = { _ in }
    ) -> (Data, Data) -> Data {
        let pin = key.publicKey.x963Representation
        let signingKey = signer ?? key
        return { body, handshakeHash in
            guard let request = try? JSONDecoder().decode([String: String].self, from: body),
                  let nonce = request["nonce"].flatMap(PhoneSecretCrypto.canonicalBase64URL)
            else { return Data() }
            let challenge = E2eSwitchChallenge(
                transportPublicKey: pin, handshakeHash: handshakeHash, deviceId: device, now: { 0 }, nonce: nonce
            )
            var fields = PhoneWorkspaceSwitchProof(
                v: 1,
                operationId: operation,
                fromWorkspaceId: "local",
                fromEnvironmentId: oldEnvironment,
                workspaceId: "work",
                environmentId: newEnvironment,
                issuedAt: 1_000,
                expiresAt: 121_000,
                signature: ""
            )
            change(&fields)
            guard let signed = try? challenge.signed(fields, by: signingKey),
                  let answer = try? JSONEncoder().encode(PhoneWorkspaceSwitchProofAnswer(proof: signed))
            else { return Data() }
            return answer
        }
    }

    /// The guard of a switch that this phone started and the computer accepted.
    private func startedGuard() -> WorkspaceSwitchGuard {
        let pinGuard = WorkspaceSwitchGuard(initialPin: oldEnvironment, now: { 0 })
        _ = pinGuard.begin(pairingId: "pairing", workspaceId: "work", targetEnvironmentId: newEnvironment)
        XCTAssertTrue(pinGuard.bind(
            pairingId: "pairing", operationId: operation, workspaceId: "work", environmentId: newEnvironment
        ))
        return pinGuard
    }

    func testAProofOfThePairedComputerMovesThePinOnceAndCarriesNoBearer() async throws {
        let computer = try await self.computer(reply: proof())
        let link = try await open(try computer.endpoint())
        let pinGuard = startedGuard()
        let completion = await link.proveWorkspaceSwitch(finished)
        XCTAssertEqual(pinGuard.pin, oldEnvironment)
        XCTAssertEqual(
            pinGuard.complete(pairingId: "pairing", completion: completion), .repinned(environmentId: newEnvironment)
        )
        XCTAssertEqual(pinGuard.pin, newEnvironment)
        XCTAssertEqual(pinGuard.complete(pairingId: "pairing", completion: completion), .rejected(.noPendingSwitch))

        XCTAssertEqual(computer.heads.count, 1)
        let head = try XCTUnwrap(computer.heads.first)
        XCTAssertTrue(head.hasPrefix("POST /api/phones/self/workspaces/switch/\(operation)/proof HTTP/1.1"))
        XCTAssertFalse(head.lowercased().contains("authorization"))
        XCTAssertNil(computer.received.range(of: Data(token.utf8)))
        withExtendedLifetime(link) {}
    }

    func testAServerThatOnlyCopiesTheEnvironmentGetsNoPinChange() async throws {
        let computer = try await self.computer(reply: proof(signer: P256.KeyAgreement.PrivateKey()))
        let link = try await open(try computer.endpoint())
        let completion = await link.proveWorkspaceSwitch(finished)
        XCTAssertNil(completion)
        XCTAssertEqual(computer.heads.count, 1)
        let pinGuard = startedGuard()
        XCTAssertEqual(
            pinGuard.complete(pairingId: "pairing", completion: completion), .rejected(.verificationFailed)
        )
        XCTAssertEqual(pinGuard.pin, oldEnvironment)
        withExtendedLifetime(link) {}
    }

    func testARepeatedProofIsRefusedInTheSameSessionAndInAnother() async throws {
        let answer = proof()
        let kept = Kept<Data?>(nil)
        let replay: (Data, Data) -> Data = { body, handshakeHash in
            let first = kept.value ?? answer(body, handshakeHash)
            kept.value = first
            return first
        }
        let computer = try await self.computer(reply: replay)
        let link = try await open(try computer.endpoint())
        let first = await link.proveWorkspaceSwitch(finished)
        XCTAssertNotNil(first)
        let again = await link.proveWorkspaceSwitch(finished)
        XCTAssertNil(again)

        let other = try await self.computer(reply: replay)
        let otherLink = try await open(try other.endpoint())
        let elsewhere = await otherLink.proveWorkspaceSwitch(finished)
        XCTAssertNil(elsewhere)
        XCTAssertEqual(other.heads.count, 1)
        withExtendedLifetime((link, otherLink)) {}
    }

    func testAProofThatComesAfterItExpiredIsRefused() async throws {
        let answer = proof()
        let clock = Kept<Int64>(0)
        let computer = try await self.computer(reply: { body, handshakeHash in
            clock.value = 120_000
            return answer(body, handshakeHash)
        })
        let link = try await open(try computer.endpoint())
        let completion = await link.proveWorkspaceSwitch(finished, now: { clock.value })
        XCTAssertNil(completion)
        XCTAssertEqual(computer.heads.count, 1)
        withExtendedLifetime(link) {}
    }

    func testASignedProofOfAnotherSwitchKeepsThePin() async throws {
        let others: [(WorkspaceSwitchRejection, (inout PhoneWorkspaceSwitchProof) -> Void)] = [
            (.wrongOperation, { $0.operationId = String(repeating: "f", count: 32) }),
            (.wrongWorkspace, { $0.workspaceId = "other" }),
            (.wrongEnvironment, { $0.environmentId = "env-other" }),
        ]
        for (reason, change) in others {
            let computer = try await self.computer(reply: proof(change: change))
            let link = try await open(try computer.endpoint())
            let pinGuard = startedGuard()
            let completion = await link.proveWorkspaceSwitch(finished)
            XCTAssertEqual(pinGuard.complete(pairingId: "pairing", completion: completion), .rejected(reason))
            XCTAssertEqual(pinGuard.pin, oldEnvironment)
            withExtendedLifetime(link) {}
        }
    }

    func testAnAnswerWithoutAProofIsNoProof() async throws {
        let answers = [
            ("409 Conflict", #"{"error":"proof_used"}"#),
            ("200 OK", "{}"),
            ("200 OK", #"{"proof":{"v":1,"environmentId":"env-new"}}"#),
        ]
        for (status, body) in answers {
            let computer = try await self.computer(status: status, body: Data(body.utf8))
            let link = try await open(try computer.endpoint())
            let completion = await link.proveWorkspaceSwitch(finished)
            XCTAssertNil(completion, body)
            XCTAssertEqual(computer.heads.count, 1, body)
            withExtendedLifetime(link) {}
        }
        let computer = try await self.computer(reply: proof())
        let link = try await open(try computer.endpoint())
        link.close()
        let completion = await link.proveWorkspaceSwitch(finished)
        XCTAssertNil(completion)
    }

    func testAPairingWithoutADeviceIdAsksNothing() async throws {
        for id in [nil, ""] {
            let computer = try await self.computer(reply: proof())
            var unnamed = connection([try computer.endpoint()])
            unnamed.companionDeviceId = id
            let link = try await E2eLink.open(connection: unnamed, token: token, app: "test 1.0")
            let completion = await link.proveWorkspaceSwitch(finished)
            XCTAssertNil(completion)
            XCTAssertEqual(computer.streams, 0)
            withExtendedLifetime(link) {}
        }
    }

    /// A computer that moves to the workspace "work" when the switch is done. `states` has the state of the switch for
    /// each request in turn, and a request whose body has a nonce gets the proof.
    private func switching(
        _ states: [String], signer: P256.KeyAgreement.PrivateKey? = nil
    ) async throws -> FakeComputer {
        let prove = proof(signer: signer)
        let left = Kept(states)
        return try await computer(reply: { body, handshakeHash in
            if (try? JSONDecoder().decode([String: String].self, from: body))?["nonce"] != nil {
                return prove(body, handshakeHash)
            }
            let state = left.value.first ?? "done"
            left.value = Array(left.value.dropFirst())
            let isOpen = state == "done"
            // One answer that serves the list, the start and the status of a switch.
            return Data("""
            {"workspaces":[{"id":"local","environmentId":"\(oldEnvironment)","current":\(!isOpen)},\
            {"id":"work","environmentId":"\(newEnvironment)","current":\(isOpen)}],\
            "switch":{"id":"\(operation)","workspaceId":"work","environmentId":"\(newEnvironment)","state":"\(state)"}}
            """.utf8)
        })
    }

    @MainActor
    func testAPhoneFinishesASwitchAndKeepsItsLink() async throws {
        let computer = try await switching(["pending", "pending", "done"])
        let link = try await open(try computer.endpoint())
        let flow = WorkspaceSwitchFlow()
        let started = try await flow.start(workspaceId: "work", link: link)
        guard case .waiting = started else { return XCTFail("got \(started)") }
        let result = try await flow.finish(link: link)
        XCTAssertEqual(result, .switched(environmentId: newEnvironment))
        XCTAssertTrue(link.isOpen)
        let listed = try await link.client.workspaces()
        XCTAssertEqual(listed?.first { $0.current }?.environmentId, newEnvironment)
        XCTAssertEqual(computer.offered.count, 1)
        withExtendedLifetime(link) {}
    }

    @MainActor
    func testASwitchThatWaitsFinishesOnANewLinkOfTheSamePairingOnly() async throws {
        let first = try await switching(["pending", "pending"])
        let pairing = connection([try first.endpoint()])
        let flow = WorkspaceSwitchFlow()
        let lost = try await E2eLink.open(connection: pairing, token: token, app: "test 1.0")
        _ = try await flow.start(workspaceId: "work", link: lost)
        lost.close()
        do {
            let result = try await flow.finish(link: lost)
            XCTFail("got \(result)")
        } catch {}

        let second = try await switching(["done", "pending", "pending"])
        var moved = pairing
        moved.endpoints = [try second.endpoint()]
        let link = try await E2eLink.open(connection: moved, token: token, app: "test 1.0")
        let result = try await flow.finish(link: link)
        XCTAssertEqual(result, .switched(environmentId: newEnvironment))

        _ = try await flow.start(workspaceId: "work", link: link)
        moved.companionDeviceId = "device-2"
        moved.endpoints = [try await switching([]).endpoint()]
        let other = try await E2eLink.open(connection: moved, token: token, app: "test 1.0")
        let refused = try await flow.finish(link: other)
        XCTAssertEqual(refused, .rejected(.pairingChanged))
        withExtendedLifetime((link, other)) {}
    }

    @MainActor
    func testAProofThatAnotherKeySignedGivesNoSwitch() async throws {
        let stranger = P256.KeyAgreement.PrivateKey()
        let computer = try await switching(["pending", "pending", "done"], signer: stranger)
        let link = try await open(try computer.endpoint())
        let flow = WorkspaceSwitchFlow()
        _ = try await flow.start(workspaceId: "work", link: link)
        let result = try await flow.finish(link: link)
        XCTAssertEqual(result, .rejected(.verificationFailed))
        withExtendedLifetime(link) {}
    }

    // MARK: - The route of a pairing

    @MainActor
    private func route(_ connection: Connection) -> EncryptedRoute {
        EncryptedRoute(connection: connection, token: token, app: "test 1.0")
    }

    @MainActor
    private func routeError(_ route: EncryptedRoute) async -> Error? {
        do {
            _ = try await route.open()
            return nil
        } catch {
            return error
        }
    }

    @MainActor
    private func ended(_ route: EncryptedRoute) async {
        for _ in 0..<100 where (try? route.client.makeRequest("GET", "/api/health")) != nil {
            try? await Task.sleep(nanoseconds: 100_000_000)
        }
        XCTAssertThrowsError(try route.client.makeRequest("GET", "/api/health"))
    }

    func testOnlyAPairingWithAPinNeedsTheSession() throws {
        let direct = try XCTUnwrap(CompanionEndpoint.direct(host: "127.0.0.1", port: 1, kind: .lan, priority: 0))
        XCTAssertTrue(connection([direct]).needsEncryptedSession)
        XCTAssertFalse(connection([direct], pinned: false).needsEncryptedSession)
        var server = connection([direct])
        server.serverEnvironmentId = "env"
        XCTAssertFalse(server.needsEncryptedSession)
    }

    @MainActor
    func testARouteSendsNothingBeforeItsSession() async throws {
        let computer = try await self.computer()
        let route = self.route(connection([try computer.endpoint()]))
        XCTAssertThrowsError(try route.client.makeRequest("GET", "/api/health")) { error in
            XCTAssertEqual(error as? E2eLinkError, .closed)
        }
        XCTAssertThrowsError(try route.client.events(since: nil))
        XCTAssertNil(route.endpoint)
        XCTAssertTrue(route.client.protectsCredentials)
        XCTAssertTrue(computer.offered.isEmpty)
    }

    @MainActor
    func testEverythingOfARouteRunsInOneSession() async throws {
        let computer = try await self.computer()
        let endpoint = try computer.endpoint()
        let route = self.route(connection([endpoint]))
        let client = try await route.open()
        XCTAssertEqual(route.endpoint, endpoint)

        try await client.send(try client.makeRequest("POST", "/api/bots/bot/read", body: [:]))
        _ = try? await client.events(since: nil).first { _ in true }
        _ = try? await BrowserLiveClient(client: route.client).live(botId: "bot").first { _ in true }
        let again = try await route.open()
        try await again.send(try again.makeRequest("GET", "/api/health"))

        XCTAssertEqual(computer.offered.count, 1)
        XCTAssertEqual(computer.heads.count, 4)
        XCTAssertTrue(computer.heads.allSatisfy { $0.contains("Authorization: Bearer \(token)") })
        XCTAssertFalse(computer.outerHeaders.contains { $0.contains(token) })
        let port = try XCTUnwrap(client.makeRequest("GET", "/api/health").url?.port)
        XCTAssertNotEqual(port, endpoint.port)
        route.close()
    }

    @MainActor
    func testALostSessionComesBackOnTheNextOpen() async throws {
        let first = try await self.computer()
        var pairing = connection([try first.endpoint()])
        let route = self.route(pairing)
        _ = try await route.open()
        first.closeOutside(4002)
        await ended(route)
        guard case .retry = route.failure(after: URLError(.networkConnectionLost), isOffline: false) else {
            return XCTFail("a lost session must be tried again")
        }

        let second = try await self.computer()
        pairing.endpoints = [try second.endpoint()]
        route.update(pairing)
        let client = try await route.open()
        try await client.send(try client.makeRequest("GET", "/api/health"))
        XCTAssertEqual(second.heads.count, 1)
        route.close()
    }

    @MainActor
    func testAComputerThatIsNotThePinnedOneIsNeverDialedAgain() async throws {
        let forger = try await self.computer(message2: { message in
            var forged = message
            forged[forged.endIndex - 1] ^= 1
            return forged
        })
        var pairing = connection([try forger.endpoint()])
        let route = self.route(pairing)
        let error = await routeError(route)
        XCTAssertTrue(error is ComputerNotVerifiedError)
        XCTAssertEqual(route.failure(after: ComputerNotVerifiedError(), isOffline: false), .notVerified)
        XCTAssertTrue(forger.received.isEmpty)

        let honest = try await self.computer()
        pairing.endpoints = [try honest.endpoint()]
        route.update(pairing)
        let second = await routeError(route)
        XCTAssertTrue(second is ComputerNotVerifiedError)
        XCTAssertTrue(honest.offered.isEmpty)
    }

    @MainActor
    func testAnUpdateCannotChangeThePin() async throws {
        let computer = try await self.computer()
        let elsewhere = try await self.computer()
        let pairing = connection([try computer.endpoint()])
        let route = self.route(pairing)
        var changed = pairing
        changed.endpoints = [try elsewhere.endpoint()]
        changed.transportPublicKey = PhoneSecretCrypto.encodeBase64URL(
            P256.KeyAgreement.PrivateKey().publicKey.x963Representation
        )
        route.update(changed)
        _ = try await route.open()
        XCTAssertEqual(computer.offered.count, 1)
        XCTAssertTrue(elsewhere.offered.isEmpty)
        route.close()
    }

    @MainActor
    func testARemovalInsideTheSessionExplainsTheBrokenStream() async throws {
        let computer = try await self.computer()
        let route = self.route(connection([try computer.endpoint()]))
        _ = try await route.open()
        computer.goAway(Yamux.GoAway.removed)
        await ended(route)
        XCTAssertEqual(route.failure(after: URLError(.networkConnectionLost), isOffline: true), .removed)
        let again = await routeError(route)
        XCTAssertTrue(again is PhoneRemovedError)
        XCTAssertEqual(computer.offered.count, 1)
    }

    @MainActor
    func testASessionThatOpensAfterTheRouteClosedIsNotUsed() async throws {
        let computer = try await self.computer()
        let late = Kept<E2eLink?>(nil)
        let closing = Kept<EncryptedRoute?>(nil)
        let route = EncryptedRoute(connection: connection([try computer.endpoint()]), token: token) { connection, token in
            let link = try await E2eLink.open(connection: connection, token: token, app: "test 1.0")
            late.value = link
            await closing.value?.close()
            return link
        }
        closing.value = route
        let error = await routeError(route)
        closing.value = nil
        XCTAssertTrue(error is CancellationError)
        XCTAssertEqual(late.value?.isOpen, false)
        XCTAssertThrowsError(try route.client.makeRequest("GET", "/api/health"))
    }

    @MainActor
    func testARetiredRouteLetsTheLastRequestFinishAndTakesNoOther() async throws {
        let computer = try await self.computer()
        let route = self.route(connection([try computer.endpoint()]))
        let last = try await route.open()
        route.retire()
        XCTAssertThrowsError(try route.client.makeRequest("GET", "/api/health"))
        let error = await routeError(route)
        XCTAssertTrue(error is CancellationError)
        try await last.send(try last.makeRequest("POST", "/api/bots/bot/read", body: [:]))
        XCTAssertEqual(computer.heads.count, 1)
        await fulfillment(of: [computer.closed], timeout: 15)
        XCTAssertThrowsError(try last.makeRequest("GET", "/api/health"))
    }

    @MainActor
    func testARequestOpensTheSessionAndSharesTheAttempt() async throws {
        let computer = try await self.computer()
        let route = self.route(connection([try computer.endpoint()]))
        async let first = route.ready()
        async let second = route.ready()
        for client in await [first, second] {
            try await client.send(try client.makeRequest("GET", "/api/health"))
        }
        XCTAssertEqual(computer.offered.count, 1)
        XCTAssertEqual(computer.heads.count, 2)
        route.retire()
        let without = await route.ready()
        XCTAssertThrowsError(try without.makeRequest("GET", "/api/health"))
    }

    @MainActor
    func testARequestKeepsTheWaitThatARelayAskedFor() async throws {
        let direct = try XCTUnwrap(CompanionEndpoint.direct(host: "127.0.0.1", port: 1, kind: .lan, priority: 0))
        let dials = Kept(0)
        let route = EncryptedRoute(connection: connection([direct]), token: token) { _, _ in
            dials.value += 1
            throw RelayError(.busy, retryInMilliseconds: 30_000)
        }
        _ = await route.ready(within: 0.5)
        XCTAssertEqual(dials.value, 1)
        _ = await route.ready(within: 0.5)
        XCTAssertEqual(dials.value, 1)
        // The event stream does its own waiting.
        _ = await routeError(route)
        XCTAssertEqual(dials.value, 2)
    }

    @MainActor
    func testARequestDoesNotWaitAfterAFailedAttempt() async throws {
        let direct = try XCTUnwrap(CompanionEndpoint.direct(host: "127.0.0.1", port: 1, kind: .lan, priority: 0))
        let dials = Kept(0)
        let route = EncryptedRoute(connection: connection([direct]), token: token) { _, _ in
            dials.value += 1
            throw E2eLinkError.timedOut
        }
        let start = Date()
        _ = await route.ready(within: 60)
        _ = await route.ready(within: 60)
        XCTAssertLessThan(Date().timeIntervalSince(start), 30)
        XCTAssertEqual(dials.value, 2)
    }

    // MARK: - The widgets and the share extension

    private func shortLived(_ connection: Connection, _ route: EncryptedRoute?) -> ShortLivedComputer {
        ShortLivedComputer(connection: connection, token: token, encrypted: route, isOn: true)
    }

    private let read: @Sendable (CompanionClient) async throws -> Void = { client in
        try await client.send(try client.makeRequest("GET", "/api/health"))
    }

    @MainActor
    func testAWidgetActionRunsAllItsRequestsInOneSession() async throws {
        let computer = try await self.computer()
        let pairing = connection([try computer.endpoint()])
        let widget = shortLived(pairing, route(pairing))
        try await widget.perform(replay: .onlyWhenUndelivered) { client in
            try await client.send(try client.makeRequest("POST", "/api/bots/bot/messages", body: ["text": "Hi"]))
        }
        try await widget.perform(operation: read)
        XCTAssertEqual(computer.offered.count, 1)
        XCTAssertEqual(computer.heads.count, 2)
        XCTAssertTrue(computer.heads.allSatisfy { $0.contains("Authorization: Bearer \(token)") })
        XCTAssertFalse(computer.outerHeaders.contains { $0.contains(token) })
        await widget.close()
        await fulfillment(of: [computer.closed], timeout: 15)
    }

    @MainActor
    func testAWriteOfAWidgetIsSentOnceInTheSession() async throws {
        let first = try await self.computer(status: "521 Web Server Is Down")
        let second = try await self.computer()
        let pairing = connection([try first.endpoint(), try second.endpoint(priority: 1)])
        let widget = shortLived(pairing, route(pairing))
        do {
            try await widget.perform(replay: .onlyWhenUndelivered) { client in
                try await client.send(try client.makeRequest("POST", "/api/bots/bot/messages", body: ["text": "Hi"]))
            }
            XCTFail("the refusal must reach the widget")
        } catch let APIError.status(code, _) {
            XCTAssertEqual(code, 521)
        }
        XCTAssertEqual(first.heads.count, 1)
        XCTAssertTrue(second.offered.isEmpty)
        await widget.close()
    }

    @MainActor
    func testAWidgetSendsNothingToAnotherComputer() async throws {
        let forger = try await self.computer(message2: { message in
            var forged = message
            forged[forged.endIndex - 1] ^= 1
            return forged
        })
        let pairing = connection([try forger.endpoint()])
        let widget = shortLived(pairing, route(pairing))
        for _ in 0..<2 {
            do {
                try await widget.perform(operation: read)
                XCTFail("a computer without the pinned key was used")
            } catch {
                XCTAssertTrue(error is ComputerNotVerifiedError)
            }
        }
        XCTAssertEqual(forger.offered.count, 1)
        XCTAssertTrue(forger.received.isEmpty)
        XCTAssertFalse(forger.outerHeaders.contains { $0.contains(token) })
    }

    @MainActor
    func testARequestWithALimitGivesUpAndClosesTheSession() async throws {
        let computer = try await self.computer()
        let route = self.route(connection([try computer.endpoint()]))
        do {
            try await route.perform(within: .seconds(3), requestTimeout: 5) { client in
                try await client.send(try client.makeRequest("GET", "/api/health"))
                try await Task.sleep(for: .seconds(4))
                try await client.send(try client.makeRequest("GET", "/api/health"))
            }
            XCTFail("the limit did not end the request")
        } catch {
            XCTAssertEqual(error as? E2eLinkError, .timedOut)
        }
        XCTAssertEqual(computer.heads.count, 1)
        XCTAssertNil(route.endpoint)
    }

    @MainActor
    func testTheLimitAlsoEndsAnAttemptToOpenTheSession() async throws {
        let direct = try XCTUnwrap(CompanionEndpoint.direct(host: "127.0.0.1", port: 1, kind: .lan, priority: 0))
        let route = EncryptedRoute(connection: connection([direct]), token: token) { _, _ in
            try await Task.sleep(for: .seconds(60))
            throw E2eLinkError.closed
        }
        let start = Date()
        do {
            try await route.perform(within: .seconds(1), requestTimeout: 5, read)
            XCTFail("the limit did not end the attempt")
        } catch {
            XCTAssertEqual(error as? E2eLinkError, .timedOut)
        }
        XCTAssertLessThan(Date().timeIntervalSince(start), 30)
    }

    @MainActor
    func testAPairingInTheEncryptedSessionGetsNoPlainClient() async throws {
        let direct = try XCTUnwrap(CompanionEndpoint.direct(host: "127.0.0.1", port: 1, kind: .lan, priority: 0))
        let pinned = connection([direct])
        let unpinned = connection([direct], pinned: false)
        XCTAssertThrowsError(try pinned.plainClient(dialing: direct, token: token, requestTimeout: 5, isOn: true))
        XCTAssertNoThrow(try pinned.plainClient(dialing: direct, token: token, requestTimeout: 5, isOn: false))
        XCTAssertNoThrow(try unpinned.plainClient(dialing: direct, token: token, requestTimeout: 5, isOn: true))

        do {
            try await shortLived(pinned, nil).perform { _ -> Void in XCTFail("a widget got a plain client") }
            XCTFail("a widget without a session was not refused")
        } catch {
            XCTAssertEqual(error as? E2eLinkError, .closed)
        }
        let client = try await shortLived(unpinned, nil).perform { $0 }
        XCTAssertEqual(client.connection.activeEndpoint, direct)
        XCTAssertNil(EncryptedRoute.ifUsed(by: unpinned, token: token))
        XCTAssertEqual(EncryptedRoute.ifUsed(by: pinned, token: token) != nil, EncryptedTransport.isOn)
    }

    func testAnUndeliveredWriteOfAWidgetMovesToTheNextPlainRouteAndAnotherDoesNot() async throws {
        let first = try XCTUnwrap(CompanionEndpoint(url: "https://one.example.com", kind: .hosted, priority: 0))
        let second = try XCTUnwrap(CompanionEndpoint(url: "https://two.example.com", kind: .hosted, priority: 1))
        let pairing = connection([first, second], pinned: false)
        let undelivered = Kept(0)
        try? await shortLived(pairing, nil).perform(replay: .onlyWhenUndelivered) { _ -> Void in
            undelivered.value += 1
            throw APIError.status(code: 521, message: nil)
        }
        XCTAssertEqual(undelivered.value, 2)
        let ambiguous = Kept(0)
        try? await shortLived(pairing, nil).perform(replay: .onlyWhenUndelivered) { _ -> Void in
            ambiguous.value += 1
            throw APIError.status(code: 504, message: nil)
        }
        XCTAssertEqual(ambiguous.value, 1)
    }

    /// They reach the computer through `ShortLivedComputer`, `EncryptedRoute` or `plainClient`, which keep the bearer
    /// of a pinned pairing inside the session.
    func testTheExtensionsMakeNoClientThemselves() throws {
        let ios = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
        for folder in ["Shared", "Widgets", "ShareExtension", "AppShared"] {
            let all = FileManager.default.enumerator(
                at: ios.appendingPathComponent(folder), includingPropertiesForKeys: nil
            )
            let files = (all?.allObjects as? [URL] ?? []).filter { $0.pathExtension == "swift" }
            XCTAssertFalse(files.isEmpty, folder)
            for file in files {
                let source = try String(contentsOf: file, encoding: .utf8)
                let made = source.range(
                    of: #"(CompanionClient|BrowserLiveClient)\s*(\.init)?\s*\("#, options: .regularExpression
                )
                XCTAssertNil(made, file.lastPathComponent)
            }
        }
    }

    func testAChannelThatHeardNothingForLongIsNotOpen() async throws {
        let computer = try await self.computer()
        let clock = Kept(Date())
        let handshake = try E2ePhoneHandshake(
            transportPublicKey: key.publicKey.x963Representation, psk: try pinnedPsk(), route: .direct, app: "test 1.0"
        )
        let channel = E2eChannel(handshake: handshake, now: { clock.value })
        let port = try computer.endpoint().port
        try await channel.connect(to: try XCTUnwrap(URL(string: "ws://127.0.0.1:\(port)/v1/e2e")))
        XCTAssertTrue(channel.isOpen)
        clock.value += 34
        XCTAssertTrue(channel.isOpen)
        clock.value += 1
        XCTAssertFalse(channel.isOpen)
        channel.shutdown()
    }

    @MainActor
    func testEachFailureHasItsLine() throws {
        let hosted = try XCTUnwrap(
            CompanionEndpoint(url: "https://computer.example.com", kind: .hosted, priority: 0)
        )
        let route = self.route(connection([hosted]))
        func line(_ error: Error, isOffline: Bool = false) -> EncryptedRouteFailure {
            route.failure(after: error, isOffline: isOffline)
        }
        XCTAssertEqual(
            line(APIError.status(code: 426, message: nil)),
            .retry(message: "Update the Seira app to connect to this computer.", waitSeconds: 0)
        )
        XCTAssertEqual(
            line(E2eLinkError.noDirectRoute), .retry(message: "Can't reach your computer. Trying again…", waitSeconds: 0)
        )
        XCTAssertEqual(
            line(CancellationError()), .retry(message: "Can't reach your computer. Trying again…", waitSeconds: 0)
        )
        XCTAssertEqual(line(RelayError(.unreachable), isOffline: true), .retry(message: "You're offline.", waitSeconds: 0))
        let busy = "Seira Relay is busy. Trying again…"
        XCTAssertEqual(
            line(RelayError(.busy, retryInMilliseconds: 30_000)), .retry(message: busy, waitSeconds: 30)
        )
        XCTAssertEqual(line(RelayError(.busy, retryInMilliseconds: .max)), .retry(message: busy, waitSeconds: 60))
        XCTAssertEqual(line(RelayError(.busy, retryInMilliseconds: -1)), .retry(message: busy, waitSeconds: 0))

        let home = self.route(try away([relay1], localOnly: true))
        XCTAssertEqual(
            home.failure(after: E2eLinkError.timedOut, isOffline: false),
            .retry(message: "This phone is set to Wi-Fi and Tailscale only.", waitSeconds: 0)
        )
    }
}

/// A value that the queue of a fake computer and a test share.
private final class Kept<Value>: @unchecked Sendable {
    private let lock = NSLock()
    private var current: Value

    init(_ value: Value) {
        current = value
    }

    var value: Value {
        get { lock.withLock { current } }
        set { lock.withLock { current = newValue } }
    }
}

/// Counts the connections that arrive outside the session, and closes them.
private final class OutsideServer: @unchecked Sendable {
    private let queue = DispatchQueue(label: "outside-server")
    private let listener: NWListener
    private var count = 0

    init() throws {
        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = .hostPort(host: .ipv4(.loopback), port: .any)
        listener = try NWListener(using: parameters)
    }

    var connections: Int { queue.sync { count } }

    func start() async throws -> UInt16 {
        let ready = XCTestExpectation(description: "the outside server listens")
        listener.stateUpdateHandler = { if case .ready = $0 { ready.fulfill() } }
        listener.newConnectionHandler = { [weak self] connection in
            self?.count += 1
            connection.cancel()
        }
        listener.start(queue: queue)
        let result = await XCTWaiter().fulfillment(of: [ready], timeout: 10)
        guard result == .completed, let port = listener.port else {
            throw E2eTestFailure(message: "the outside server did not start")
        }
        return port.rawValue
    }

    func stop() {
        listener.cancel()
    }
}

/// What stands between the phone and a `FakeComputer`. It can read, change and close, but it holds no key.
private struct FakeRelay {
    var toPhone: (Data) -> Data = { $0 }
    var toComputer: (Data) -> Data = { $0 }
    /// What the relay does with the first message of the phone.
    var answer: (FakeComputer) -> Void = { $0.sendText(ready) }
}

/// One computer that answers each request with `body`, or with what `reply` makes of it. With `relay` it is behind one.
/// Everything is confined to `queue`.
private final class FakeComputer: @unchecked Sendable {
    let closed = XCTestExpectation(description: "the phone closed the session")

    private final class Upgrades: @unchecked Sendable {
        var offers: [[String]] = []
        var headerLines: [String] = []
    }

    private let queue = DispatchQueue(label: "fake-computer")
    private let upgrades = Upgrades()
    private let listener: NWListener
    private let responder: E2eTestComputer
    private let message2: (Data) -> Data
    /// The status line after the version, and any header lines below it.
    private let status: String
    private let body: Data
    /// Makes the answer of the request body and the handshake hash, in place of `body`.
    private let reply: ((Data, Data) -> Data)?
    private var socket: NWConnection?
    private var session: E2eSession?
    private var mux = YamuxMux(role: .computer)
    private var requests: [UInt32: Data] = [:]
    private var outgoing: [UInt32: Data] = [:]
    private var requestHeads: [String] = []
    private var streamBytes = Data()
    private var openedStreams = 0
    private var code: UInt16?
    private let relay: FakeRelay?
    private var relayTexts: [String] = []
    private var relayBytes: [Data] = []

    init(
        _ responder: E2eTestComputer, subprotocol: String?, message2: @escaping (Data) -> Data, status: String,
        body: Data, reply: ((Data, Data) -> Data)?, relay: FakeRelay?
    ) throws {
        self.responder = responder
        self.message2 = message2
        self.status = status
        self.body = body
        self.reply = reply
        self.relay = relay
        let options = NWProtocolWebSocket.Options()
        // The listener copies the options, so the handler must be there before it exists.
        options.setClientRequestHandler(queue) { [upgrades] subprotocols, headers in
            upgrades.offers.append(subprotocols)
            upgrades.headerLines += headers.map { "\($0.name): \($0.value)" }
            return NWProtocolWebSocket.Response(status: .accept, subprotocol: subprotocol, additionalHeaders: nil)
        }
        let parameters = NWParameters.tcp
        parameters.defaultProtocolStack.applicationProtocols.insert(options, at: 0)
        parameters.requiredLocalEndpoint = .hostPort(host: .ipv4(.loopback), port: .any)
        listener = try NWListener(using: parameters)
    }

    var offered: [[String]] { queue.sync { upgrades.offers } }
    var outerHeaders: [String] { queue.sync { upgrades.headerLines } }
    var heads: [String] { queue.sync { requestHeads } }
    var received: Data { queue.sync { streamBytes } }
    var streams: Int { queue.sync { openedStreams } }
    var closeCode: UInt16? { queue.sync { code } }
    /// The unencrypted messages that the relay got from the phone.
    var hellos: [String] { queue.sync { relayTexts } }
    /// Every binary message that passed through the relay, before it changed any.
    var seen: [Data] { queue.sync { relayBytes } }
    /// The count of `seen`, for a block that already runs on `queue`.
    var seenOnQueue: Int { relayBytes.count }

    func endpoint(priority: Int = 0) throws -> CompanionEndpoint {
        let port = Int(try XCTUnwrap(listener.port).rawValue)
        return try XCTUnwrap(CompanionEndpoint.direct(host: "127.0.0.1", port: port, kind: .lan, priority: priority))
    }

    func relayURL() throws -> URL {
        let port = try XCTUnwrap(listener.port).rawValue
        return try XCTUnwrap(URL(string: "ws://127.0.0.1:\(port)/v1/phone"))
    }

    func start() async throws {
        let ready = XCTestExpectation(description: "the fake computer listens")
        listener.stateUpdateHandler = { if case .ready = $0 { ready.fulfill() } }
        listener.newConnectionHandler = { [weak self] connection in
            guard let self else { return }
            self.socket = connection
            connection.start(queue: self.queue)
            self.receiveNext(connection)
        }
        listener.start(queue: queue)
        let result = await XCTWaiter().fulfillment(of: [ready], timeout: 10)
        guard result == .completed else { throw E2eTestFailure(message: "the fake computer did not start") }
    }

    func stop() {
        queue.async {
            self.listener.cancel()
            self.socket?.cancel()
        }
    }

    func goAway(_ code: UInt32) {
        queue.async {
            self.mux.goAway(code)
            self.drain()
        }
    }

    func sendRaw(_ bytes: Data) {
        queue.async { self.send(bytes) }
    }

    func closeOutside(_ code: UInt16) {
        queue.async { self.close(code) }
    }

    func later(_ seconds: Double, _ work: @escaping (FakeComputer) -> Void) {
        queue.asyncAfter(deadline: .now() + seconds) { work(self) }
    }

    private func receiveNext(_ connection: NWConnection) {
        connection.receiveMessage { [weak self] data, context, _, error in
            guard let self else { return }
            let metadata = context?.protocolMetadata(definition: NWProtocolWebSocket.definition)
            if let socket = metadata as? NWProtocolWebSocket.Metadata, socket.opcode == .close {
                self.code = Self.number(socket.closeCode)
                self.closed.fulfill()
                return
            }
            guard error == nil, let data else { return }
            if let relay = self.relay {
                if (metadata as? NWProtocolWebSocket.Metadata)?.opcode == .text {
                    self.relayTexts.append(String(decoding: data, as: UTF8.self))
                    relay.answer(self)
                } else {
                    self.relayBytes.append(data)
                    self.receive(relay.toComputer(data))
                }
            } else {
                self.receive(data)
            }
            self.receiveNext(connection)
        }
    }

    private static func number(_ code: NWProtocolWebSocket.CloseCode) -> UInt16 {
        switch code {
        case .protocolCode(let defined): return defined.rawValue
        case .applicationCode(let value), .privateCode(let value): return value
        @unknown default: return 0
        }
    }

    private func receive(_ bytes: Data) {
        do {
            if let session {
                try mux.receive(session.open(bytes))
                drain()
                pump()
            } else if let accepted = try responder.accept(bytes) {
                session = accepted.session
                sendToPhone(message2(accepted.message2))
            } else {
                close(4001)
            }
        } catch is E2eError where relay != nil {
            close(4000)
        } catch {
            XCTFail("the fake computer got \(error)")
        }
    }

    private func drain() {
        for event in mux.takeEvents() {
            switch event {
            case .send(let frame):
                if let record = try? session?.seal(frame) { sendToPhone(record) }
            case .opened(let id):
                openedStreams += 1
                mux.accept(id)
                drain()
            case .data(let id, let data):
                streamBytes.append(data)
                request(id, data)
            default:
                break
            }
        }
    }

    private func request(_ id: UInt32, _ data: Data) {
        guard outgoing[id] == nil else { return }
        var bytes = requests[id] ?? Data()
        bytes.append(data)
        requests[id] = bytes
        guard let end = bytes.range(of: Data("\r\n\r\n".utf8)) else { return }
        let head = String(decoding: bytes[..<end.lowerBound], as: UTF8.self)
        guard bytes.count - end.upperBound >= Self.contentLength(head) else { return }
        requestHeads.append(head)
        requests[id] = nil
        var answer = body
        if let reply, let session { answer = reply(Data(bytes[end.upperBound...]), session.handshakeHash) }
        outgoing[id] = Data("HTTP/1.1 \(status)\r\nContent-Length: \(answer.count)\r\n\r\n".utf8) + answer
    }

    private static func contentLength(_ head: String) -> Int {
        for line in head.components(separatedBy: "\r\n") where line.lowercased().hasPrefix("content-length:") {
            return Int(line.dropFirst("content-length:".count).trimmingCharacters(in: .whitespaces)) ?? 0
        }
        return 0
    }

    private func pump() {
        for (id, bytes) in outgoing {
            var left = bytes
            while !left.isEmpty {
                let taken = mux.write(id, left)
                if taken == 0 { break }
                left = Data(left.dropFirst(taken))
            }
            outgoing[id] = left.isEmpty ? nil : left
        }
        drain()
    }

    private func sendToPhone(_ bytes: Data) {
        guard let relay else { return send(bytes) }
        relayBytes.append(bytes)
        send(relay.toPhone(bytes))
    }

    func sendText(_ text: String) {
        send(Data(text.utf8), opcode: .text)
    }

    private func send(_ bytes: Data, opcode: NWProtocolWebSocket.Opcode = .binary) {
        let context = NWConnection.ContentContext(
            identifier: "message", metadata: [NWProtocolWebSocket.Metadata(opcode: opcode)]
        )
        socket?.send(content: bytes, contentContext: context, isComplete: true, completion: .idempotent)
    }

    func close(_ code: UInt16, _ reason: String? = nil) {
        let metadata = NWProtocolWebSocket.Metadata(opcode: .close)
        metadata.closeCode = .privateCode(code)
        let context = NWConnection.ContentContext(identifier: "close", metadata: [metadata])
        let content = reason.map { Data($0.utf8) }
        socket?.send(content: content, contentContext: context, isComplete: true, completion: .idempotent)
    }
}
