import Foundation

/// A bot asking the person to sign in to a website, in the place the bot works: a message of kind `signin`.
public struct SignInRequestCardData: Codable, Hashable, Sendable {
    public enum Place: Sendable { case browser, cloud, vm, local }

    public enum Outcome: Sendable { case done, cancelled }

    public var url: String
    public var site: String
    public var reason: String?
    public var place: String
    public var done: Bool?
    public var cancelled: Bool?
    public var superseded: Bool?
    public var savedLogin: String?
    public var resumed: Bool?
    public var error: String?
    public var stopped: Bool?
    public var answeredInChat: Bool?

    private enum CodingKeys: String, CodingKey {
        case url, site, reason, place, done, cancelled, superseded, savedLogin, resumed, error, stopped
        case answeredInChat
    }

    public init(
        url: String = "",
        site: String = "",
        reason: String? = nil,
        place: String = "local",
        done: Bool? = nil,
        cancelled: Bool? = nil,
        superseded: Bool? = nil,
        savedLogin: String? = nil,
        resumed: Bool? = nil,
        error: String? = nil,
        stopped: Bool? = nil,
        answeredInChat: Bool? = nil
    ) {
        self.url = url
        self.site = site
        self.reason = reason
        self.place = place
        self.done = done
        self.cancelled = cancelled
        self.superseded = superseded
        self.savedLogin = savedLogin
        self.resumed = resumed
        self.error = error
        self.stopped = stopped
        self.answeredInChat = answeredInChat
    }

    /// A payload this build cannot read is a card with no site: the message
    /// keeps its text and the rest of the page still decodes.
    public init(from decoder: any Decoder) throws {
        guard let values = try? decoder.container(keyedBy: CodingKeys.self) else {
            self.init()
            return
        }
        self.init(
            url: (try? values.decodeIfPresent(String.self, forKey: .url)) ?? "",
            site: (try? values.decodeIfPresent(String.self, forKey: .site)) ?? "",
            reason: try? values.decodeIfPresent(String.self, forKey: .reason),
            place: (try? values.decodeIfPresent(String.self, forKey: .place)) ?? "local",
            done: try? values.decodeIfPresent(Bool.self, forKey: .done),
            cancelled: try? values.decodeIfPresent(Bool.self, forKey: .cancelled),
            superseded: try? values.decodeIfPresent(Bool.self, forKey: .superseded),
            savedLogin: try? values.decodeIfPresent(String.self, forKey: .savedLogin),
            resumed: try? values.decodeIfPresent(Bool.self, forKey: .resumed),
            error: try? values.decodeIfPresent(String.self, forKey: .error),
            stopped: try? values.decodeIfPresent(Bool.self, forKey: .stopped),
            answeredInChat: try? values.decodeIfPresent(Bool.self, forKey: .answeredInChat)
        )
    }

    /// A card with no address or no site is no card: the message shows its text.
    public var isReadable: Bool { !url.isEmpty && !site.isEmpty }

    /// A place this build does not know has no screen to open, like `local`.
    public var signInPlace: Place {
        switch place {
        case "browser": return .browser
        case "cloud": return .cloud
        case "vm": return .vm
        default: return .local
        }
    }

    public var waits: Bool {
        done != true && cancelled != true && superseded != true && answeredInChat != true
    }

    public var outcome: Outcome? {
        if done == true { return .done }
        if cancelled == true { return .cancelled }
        return nil
    }
}

/// The two answers of a sign-in card. The raw value is the route.
public enum SignInChoice: String, Sendable {
    case done
    case cancel

    /// The answer that sends an earlier outcome again.
    public init(repeating outcome: SignInRequestCardData.Outcome) {
        self = outcome == .done ? .done : .cancel
    }
}

/// What a failed turn offers when its engine said when the usage limit resets.
public enum LimitResetOffer {
    /// The reset time of a failed turn, when the engine gave one.
    public static func resetDate(of message: Message) -> Date? {
        guard isFailedTurn(message), let resetsAt = message.tool?.limitResetsAt,
              resetsAt.isFinite, resetsAt > 0 else { return nil }
        return Date(timeIntervalSince1970: resetsAt / 1000)
    }
}

extension CompanionClient {
    /// Tell the bot that the person signed in (`done`) or will not (`cancel`).
    public func answerSignIn(
        botId: String, messageId: String, threadId: String, choice: SignInChoice
    ) async throws {
        guard Self.validRouteID(botId), Self.validRouteID(messageId) else { throw APIError.badURL }
        try await send(try makeRequest(
            "POST",
            "/api/bots/\(botId)/sign-in-cards/\(messageId)/\(choice.rawValue)",
            body: ["threadId": threadId]
        ))
    }

    /// Ask the computer to continue this turn when the usage limit resets.
    /// A pairing that may not do it gets 403.
    public func limitResetContinue(botId: String, threadId: String) async throws {
        guard Self.validRouteID(botId), Self.validRouteID(threadId) else { throw APIError.badURL }
        try await send(try makeRequest(
            "POST",
            "/api/limit-resets/continue",
            body: ["botId": botId, "threadId": threadId]
        ))
    }
}
