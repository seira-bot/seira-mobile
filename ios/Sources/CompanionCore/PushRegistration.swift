import CryptoKit
import Foundation

/// The token that Apple gives this phone for push alerts, as lowercase hex.
///
/// Security invariant: whoever has it can name this phone to the push relay, so no description or dump shows it.
public struct PushToken: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible, CustomReflectable {
    let hex: String

    /// Nil for a length that the computer refuses.
    public init?(_ bytes: Data) {
        guard (32...100).contains(bytes.count) else { return nil }
        hex = bytes.map { String(format: "%02x", $0) }.joined()
    }

    public var description: String { "push token" }
    public var debugDescription: String { description }
    public var customMirror: Mirror { Mirror(self, children: [:]) }
}

/// Which of Apple's push services gave the token.
public enum PushEnvironment: String, Sendable {
    case production, sandbox
}

/// The notification switches of this phone, as the kinds of alert that the computer may push.
public struct PushSwitches: Equatable, Sendable {
    public var approvals: Bool
    public var updates: Bool

    public init(approvals: Bool, updates: Bool) {
        self.approvals = approvals
        self.updates = updates
    }

    static let threadReply = "thread-reply"

    var kinds: [String] {
        (approvals ? ["approval", "question"] : []) + (updates ? ["sign-in", "done", Self.threadReply] : [])
    }
}

/// What a computer answers about the registration of this phone. It never holds the token.
struct PushAnswer: Decodable, Equatable {
    struct Device: Decodable, Equatable {
        let platform: String
        let environment: String?
        let pairing: String?
        let kinds: [String]?
    }

    let push: String
    let device: Device?
}

extension CompanionClient {
    /// Security invariant: a redirect is refused, because the body holds the token.
    func registerPush(
        _ token: PushToken, environment: PushEnvironment, pairing: String, kinds: [String]
    ) async throws -> PushAnswer {
        var request = try makeRequest("PUT", "/api/push/device", body: [
            "platform": "apns", "token": token.hex, "environment": environment.rawValue, "pairing": pairing,
            "kinds": kinds,
        ])
        // The computer first asks the push relay, twice at most and 10 seconds each.
        request.timeoutInterval = 30
        return try await send(request, as: PushAnswer.self, followRedirects: false)
    }

    func pushDevice() async throws -> PushAnswer {
        try await send(makeRequest("GET", "/api/push/device"), as: PushAnswer.self, followRedirects: false)
    }

    func unregisterPush() async throws {
        var request = try makeRequest("DELETE", "/api/push/device")
        request.timeoutInterval = 3
        _ = try await sendOnce(request)
    }
}

/// The last registration that each computer accepted. It holds digests, never a token.
struct PushRegistrationStore {
    /// The computer may have a registration, but its answer did not arrive. It equals no digest.
    static let unknown = "unknown"
    private static let key = "companion.push.accepted.v1"
    private let defaults: UserDefaults

    init(defaults: UserDefaults) {
        self.defaults = defaults
    }

    func accepted(_ pairing: String) -> String? { all[pairing] }

    func save(_ signature: String, for pairing: String) {
        defaults.set(all.merging([pairing: signature]) { $1 }, forKey: Self.key)
    }

    func forget(_ pairing: String) {
        defaults.set(all.filter { $0.key != pairing }, forKey: Self.key)
    }

    private var all: [String: String] { defaults.dictionary(forKey: Self.key) as? [String: String] ?? [:] }
}

/// Tells each computer the push token of this phone, once for each token and each set of switches, and asks a computer
/// to forget it. One request runs at a time, in the order of the calls, so a removal is never overtaken by an older
/// registration. A failure is silent: the next live connection tries again.
///
/// With `isOn` false it holds no token and makes no request.
@MainActor
public final class PushRegistrar {
    /// Called right before the request. Nil means that the computer cannot be asked now.
    public typealias ClientSource = @MainActor () async -> CompanionClient?

    public let isOn: Bool
    private let environment: PushEnvironment
    private let store: PushRegistrationStore
    private let switches: @MainActor () -> PushSwitches
    private var token: PushToken?
    private var last: Task<Void, Never>?

    public init(
        isOn: Bool, environment: PushEnvironment, defaults: UserDefaults,
        switches: @escaping @MainActor () -> PushSwitches
    ) {
        self.isOn = isOn
        self.environment = environment
        store = PushRegistrationStore(defaults: defaults)
        self.switches = switches
    }

    /// The token this phone holds now, or nil when it holds none. Call `register` after it.
    public func hold(_ token: PushToken?) {
        guard isOn else { return }
        self.token = token
    }

    /// Registers this phone with a connected computer, unless that computer already has this token and these switches.
    public func register(pairing: String, through source: @escaping ClientSource) {
        guard isOn, token != nil else { return }
        enqueue { [self] in
            guard let token, needs(token, switches().kinds, at: pairing), let client = await source() else { return }
            // The switches can change during the wait.
            let kinds = switches().kinds
            guard needs(token, kinds, at: pairing) else { return }
            if await ask(client, token, pairing, kinds) == .refusedKinds, kinds.contains(PushSwitches.threadReply) {
                _ = await ask(client, token, pairing, kinds.filter { $0 != PushSwitches.threadReply })
            }
        }
    }

    /// Asks a computer that the person removes to forget this phone, if it can have a registration.
    public func unregister(pairing: String, through source: @escaping ClientSource) {
        guard isOn else { return }
        let hadToken = token != nil
        enqueue { [self] in
            guard hadToken || store.accepted(pairing) != nil else { return }
            store.forget(pairing)
            guard let client = await source() else { return }
            try? await client.unregisterPush()
        }
    }

    /// The pairing has a new credential, so the computer sees a new phone and has no registration for it.
    public func forget(pairing: String) {
        store.forget(pairing)
        // A registration that is on its way for the old credential can still save its answer.
        enqueue { [self] in store.forget(pairing) }
    }

    /// Returns when each request that was asked for before this call has ended.
    func settle() async { await last?.value }

    private enum Outcome { case done, refusedKinds }

    private func ask(
        _ client: CompanionClient, _ token: PushToken, _ pairing: String, _ kinds: [String]
    ) async -> Outcome {
        store.save(PushRegistrationStore.unknown, for: pairing)
        do {
            let answer = try await client.registerPush(token, environment: environment, pairing: pairing, kinds: kinds)
            // A computer with push off keeps nothing, and gets the token again at the next live connection.
            if answer.device == nil {
                store.forget(pairing)
            } else {
                store.save(signature(token, kinds, pairing), for: pairing)
            }
        } catch APIError.status(code: 400, message: _) {
            // A computer up to v0.1.236 refuses a kind that it does not know.
            return .refusedKinds
        } catch {}
        return .done
    }

    private func needs(_ token: PushToken, _ kinds: [String], at pairing: String) -> Bool {
        store.accepted(pairing) != signature(token, kinds, pairing)
    }

    private func signature(_ token: PushToken, _ kinds: [String], _ pairing: String) -> String {
        let parts = [token.hex, environment.rawValue, pairing, kinds.joined(separator: ",")]
        return SHA256.hash(data: Data(parts.joined(separator: "\n").utf8)).map { String(format: "%02x", $0) }.joined()
    }

    private func enqueue(_ work: @escaping @MainActor () async -> Void) {
        let before = last
        last = Task {
            await before?.value
            await work()
        }
    }
}
