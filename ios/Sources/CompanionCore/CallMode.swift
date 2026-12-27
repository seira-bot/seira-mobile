import Foundation

/// Why no new Live call can start from this chat now.
public enum CallModeBlock: Equatable, Sendable {
    /// This phone is on a call, or is ending one.
    case onThisPhone
    /// Another device is on this call. The computer runs one call at a time.
    case busy(LiveCallState)
    /// The computer has no key for Live calls. A phone cannot set one.
    case needsKey
    /// The bar of this chat still says why its last call stopped.
    case stopped(LiveCallNotice)
}

/// The Call mode row of the + sheet and the sheet behind it. A phone has Live
/// calls only, so there is nothing to choose: the row says so, and the sheet
/// says why a call cannot start.
public enum CallModeRules {
    /// Advanced mode, in a chat with one bot.
    public static func shows(_ chat: Chat, advanced: Bool) -> Bool { advanced && chat.isBot }

    /// `LiveCallMachine.offersCall`, the rule of the call button, decides. This
    /// only finds the reason for a "no", and a missing key, which the button does
    /// not know. `configured` is nil until the computer has said it.
    public static func block(
        machine: LiveCallMachine, threadId: String, line: LiveCallState?, configured: Bool?
    ) -> CallModeBlock? {
        if !machine.offersCall(onThread: threadId, line: line) {
            if machine.isActive { return .onThisPhone }
            if let line, line.isRunning { return .busy(line) }
            if case let .stopped(_, notice) = machine.phase {
                return notice == .needsKey ? CallModeBlock.needsKey : CallModeBlock.stopped(notice)
            }
        }
        return configured == false ? CallModeBlock.needsKey : nil
    }
}
