import Foundation

/// The computer's answer to a pause or a resume of one department: the new state, and how many bots may
/// still work because a stop failed.
public struct DepartmentPauseAnswer: Decodable, Equatable, Sendable {
    public let state: PauseState
    public let mayStillRun: Int

    private enum CodingKeys: String, CodingKey {
        case mayStillRun
    }

    public init(state: PauseState, mayStillRun: Int = 0) {
        self.state = state
        self.mayStillRun = mayStillRun
    }

    public init(from decoder: Decoder) throws {
        state = try PauseState(from: decoder)
        mayStillRun = (try? decoder.container(keyedBy: CodingKeys.self).decodeIfPresent(Int.self, forKey: .mayStillRun)) ?? 0
    }
}

/// What the person must know after a pause or a resume, beyond the row that changed.
public enum DepartmentPauseNote: Equatable, Sendable {
    /// Paused, but a stop failed or its answer was lost. The same request tries again.
    case mayStillRun
    /// Resumed, while every bot is paused.
    case everyBotPaused
    /// Resumed, while this many of its bots are paused on their own.
    case stillPaused(Int)
    case notPaused
    case notResumed
    /// The answer was lost, and the state could not be read after it.
    case unknown

    public var offersRetry: Bool { self == .mayStillRun }
}

public enum DepartmentPauseRules {
    public static func isPaused(_ department: String, _ state: PauseState) -> Bool {
        state.departments.contains(department)
    }

    /// The note for an answer of the computer; nil when it did all of it.
    public static func note(
        after answer: DepartmentPauseAnswer, department: String, paused: Bool, bots: [Bot]
    ) -> DepartmentPauseNote? {
        guard paused else { return resumed(department, answer.state, bots) }
        return answer.mayStillRun > 0 ? .mayStillRun : nil
    }

    /// The note after a request that failed. `state` is what the computer said after it, nil when that failed too.
    public static func note(
        afterFailure state: PauseState?, department: String, paused: Bool, bots: [Bot]
    ) -> DepartmentPauseNote? {
        guard let state else { return .unknown }
        guard isPaused(department, state) == paused else { return paused ? .notPaused : .notResumed }
        return paused ? .mayStillRun : resumed(department, state, bots)
    }

    private static func resumed(_ department: String, _ state: PauseState, _ bots: [Bot]) -> DepartmentPauseNote? {
        if state.everyBotPaused { return .everyBotPaused }
        let held = DepartmentRules.members(bots, department).filter(state.held).count
        return held > 0 ? .stillPaused(held) : nil
    }
}
