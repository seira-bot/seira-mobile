import Foundation

/// An answer the person confirmed in a dialog, held until the request goes out.
///
/// The dialog checks its runtime when the person taps, but the answer leaves later: the task that sends it can
/// start after the app switched computers, re-paired or changed workspace, or after the request was answered
/// elsewhere. The answer carries the runtime and the request it was confirmed for, and the sender asks
/// `authorizes(current:in:)` at the request boundary. When it says no, nothing is sent.
public struct ConfirmedAnswer: Equatable, Sendable {
    /// The runtime the confirmation was shown for.
    public let runtime: RuntimeBinding
    public let threadId: String
    public let requestId: String

    public init(runtime: RuntimeBinding, threadId: String, requestId: String) {
        self.runtime = runtime
        self.threadId = threadId
        self.requestId = requestId
    }

    /// True only while the confirmed runtime is still the active one and the same request still waits in the same
    /// thread, read from the live state. A request that was answered, dismissed, expired or removed, or that
    /// belongs to another thread, does not authorize anything.
    public func authorizes(current: RuntimeBinding, in state: CompanionState) -> Bool {
        guard runtime.isCurrent(against: current) else { return false }
        if state.visibleTranscript(forThread: threadId).contains(where: {
            $0.card?.requestId == requestId && state.waits($0.card)
        }) { return true }
        return state.listedApprovals().contains { $0.threadId == threadId && $0.message.card?.requestId == requestId }
    }
}
