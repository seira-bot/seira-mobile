import Foundation

/// A question or an approval that was already answered (`GET /api/needs-you/answered`).
public struct AnsweredAsk: Decodable, Identifiable, Equatable, Sendable {
    public struct Answerer: Decodable, Equatable, Sendable {
        public let kind: String
        public let name: String?
    }

    public let id: String
    /// When the bot asked, not when the answer came.
    public let at: Double
    public let botId: String
    public let threadId: String
    public let kind: String
    public let title: String
    /// An approval: the tool's name, never what it was called with.
    public let tool: String?
    /// "answer", "allow" or "deny".
    public let answer: String
    /// A question: the answer's words.
    public let text: String?
    public let answeredBy: Answerer?
}

struct AnsweredAsksResponse: Decodable {
    let items: [AnsweredAsk]
}

public enum AnsweredAsksResult: Equatable, Sendable {
    case loaded([AnsweredAsk])
    /// The computer has no such list, or this pairing may not read it.
    case unavailable
    case failed
}
