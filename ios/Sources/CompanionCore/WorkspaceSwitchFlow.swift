import Foundation

/// What a switch the person asked for on this phone came to.
public enum WorkspaceSwitchResult: Equatable, Sendable {
    /// The computer started it, but it waits (for a bot to finish its turn). Call `WorkspaceSwitchFlow.finish` later.
    case waiting([PhoneWorkspace])
    /// The computer ended the switch without opening the workspace.
    case ended(String)
    /// The paired computer proved that it now shows `environmentId`.
    case switched(environmentId: String)
    /// The computer did not name the identity of a workspace in advance, so nothing started. The person pairs again.
    case needsPairing
    /// The check failed. The phone keeps what it knew.
    case rejected(WorkspaceSwitchRejection)
}

/// The computer of one pairing, as a switch sees it.
///
/// Security invariant: every answer comes from the computer that holds the pinned key, so only an `E2eLink` can be
/// one. A plain client cannot: after a switch its address can show another server.
protocol WorkspaceSwitchTransport: Sendable {
    /// Differs for each computer key and for each time the phone paired.
    var pairing: String { get }

    func workspaces() async throws -> [PhoneWorkspace]?
    func startWorkspaceSwitch(_ id: String) async throws -> PhoneWorkspaceSwitchResponse
    func workspaceSwitch(_ operationId: String) async throws -> PhoneWorkspaceSwitch?
    func prove(
        _ finished: PhoneWorkspaceSwitch, now: @escaping @Sendable () -> Int64
    ) async -> WorkspaceSwitchCompletion?
}

extension Connection {
    /// Differs for each computer key and for each time the phone paired, also when the phone keeps the id of the
    /// connection.
    var switchPairing: String { "\(id) \(transportPublicKey ?? "") \(companionDeviceId ?? "")" }
}

private struct LinkSwitchTransport: WorkspaceSwitchTransport {
    let link: E2eLink

    var pairing: String { link.client.connection.switchPairing }

    func workspaces() async throws -> [PhoneWorkspace]? {
        try await link.client.workspaces()
    }

    func startWorkspaceSwitch(_ id: String) async throws -> PhoneWorkspaceSwitchResponse {
        try await link.client.startWorkspaceSwitch(id)
    }

    func workspaceSwitch(_ operationId: String) async throws -> PhoneWorkspaceSwitch? {
        try await link.client.workspaceSwitch(operationId)
    }

    func prove(
        _ finished: PhoneWorkspaceSwitch, now: @escaping @Sendable () -> Int64
    ) async -> WorkspaceSwitchCompletion? {
        await link.proveWorkspaceSwitch(finished, now: now)
    }
}

/// A workspace switch that this phone starts, inside the encrypted session with the paired computer.
///
/// The session names the computer by its pinned key and not by the workspace it shows, so the same link stays good
/// after the switch. `WorkspaceSwitchGuard` alone decides whether the switch counts, and it needs the proof of the
/// computer.
///
/// Open risk: the computer refuses the bearer of a phone on the plain local listener from the first encrypted session
/// on. Do not open a link for a switch alone: the rest of the phone must use the encrypted session too.
@MainActor
public final class WorkspaceSwitchFlow {
    private struct Attempt {
        let pinGuard: WorkspaceSwitchGuard
        let pairing: String
        let operationId: String
    }

    /// The computer forgets a switch after 30 minutes. A switch can wait that long for a bot.
    private static let operationTTLMillis: Int64 = 30 * 60_000

    private let now: @Sendable () -> Int64
    private var attempt: Attempt?
    private var isBusy = false
    private var line: [CheckedContinuation<Void, Never>] = []

    public init(now: @escaping @Sendable () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1000) }) {
        self.now = now
    }

    /// Opens `workspaceId`. An accepted switch replaces one of this phone that still waits. A request that fails throws.
    public func start(workspaceId: String, link: E2eLink) async throws -> WorkspaceSwitchResult {
        try await start(workspaceId: workspaceId, transport: LinkSwitchTransport(link: link))
    }

    /// Reads the switch that waits, once. Call it again later while it answers `waiting`. A read that fails throws and
    /// keeps the switch, so a new link of the same pairing can finish it.
    public func finish(link: E2eLink) async throws -> WorkspaceSwitchResult {
        try await finish(transport: LinkSwitchTransport(link: link))
    }

    /// One call runs at a time, in the order they came. The main actor alone lets another call in at each `await`, and
    /// then the late answer to an old request could replace the newer switch.
    private func takeTurn() async {
        if isBusy {
            await withCheckedContinuation { line.append($0) }
        } else {
            isBusy = true
        }
    }

    private func endTurn() {
        if line.isEmpty {
            isBusy = false
        } else {
            line.removeFirst().resume()
        }
    }

    func start(workspaceId: String, transport: any WorkspaceSwitchTransport) async throws -> WorkspaceSwitchResult {
        await takeTurn()
        defer { endTurn() }
        guard let listed = try await transport.workspaces() else { return .needsPairing }
        // The computer reads a request for the open workspace as a cancel of the switch that waits.
        guard let target = listed.first(where: { $0.id == workspaceId }), WorkspacePolicy.canSwitch(target) else {
            return .rejected(.wrongWorkspace)
        }
        guard let pin = listed.first(where: { $0.current })?.environmentId else { return .needsPairing }
        let pinGuard = WorkspaceSwitchGuard(initialPin: pin, now: now, ttlMillis: Self.operationTTLMillis)
        let pairing = transport.pairing
        if case .needsPairing = pinGuard.begin(
            pairingId: pairing, workspaceId: workspaceId, targetEnvironmentId: target.environmentId
        ) {
            return .needsPairing
        }
        let response = try await transport.startWorkspaceSwitch(workspaceId)
        guard let accepted = response.switchInFlight,
              pinGuard.bind(
                pairingId: pairing,
                operationId: accepted.id,
                workspaceId: accepted.workspaceId,
                environmentId: accepted.environmentId
              )
        else { return .rejected(.wrongOperation) }
        let started = Attempt(pinGuard: pinGuard, pairing: pairing, operationId: accepted.id)
        attempt = started
        return await settle(started, accepted, workspaces: response.workspaces, transport: transport)
    }

    func finish(transport: any WorkspaceSwitchTransport) async throws -> WorkspaceSwitchResult {
        await takeTurn()
        defer { endTurn() }
        guard let waiting = attempt else { return .rejected(.noPendingSwitch) }
        guard waiting.pairing == transport.pairing else {
            attempt = nil
            return .rejected(.pairingChanged)
        }
        let status = try await transport.workspaceSwitch(waiting.operationId)
        guard let status else {
            attempt = nil
            return .ended("expired")
        }
        return await settle(waiting, status, workspaces: [], transport: transport)
    }

    /// The attempt ends before the proof is asked for, because the computer answers that question once.
    private func settle(
        _ current: Attempt,
        _ status: PhoneWorkspaceSwitch,
        workspaces: [PhoneWorkspace],
        transport: any WorkspaceSwitchTransport
    ) async -> WorkspaceSwitchResult {
        guard status.isDone || status.isEnded else { return .waiting(workspaces) }
        attempt = nil
        if status.isEnded { return .ended(status.state) }
        let completion = await transport.prove(status, now: now)
        switch current.pinGuard.complete(pairingId: transport.pairing, completion: completion) {
        case let .rejected(reason): return .rejected(reason)
        case let .repinned(environmentId): return .switched(environmentId: environmentId)
        }
    }
}
