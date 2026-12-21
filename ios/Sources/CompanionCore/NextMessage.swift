import Foundation

/// The suggested next message in the composer (seira#1657): the prompts on the conversation's last text line, when that
/// line is the bot's and the bot is idle. The field shows the first one in grey; Space in the empty field or a tap puts it
/// in the field, and the person presses Send. Port of Android `NextMessage`.
public enum NextMessage {
    /// The most choices listed under the first one.
    public static let othersMax = 3

    public static func choices(_ messages: [Message], busy: Bool) -> [String] {
        guard !busy, let last = messages.last(where: { $0.kind == .text }), last.role == .bot else { return [] }
        return SuggestedReplies.clean(last.suggestedReplies).map(\.prompt)
    }

    /// The draft after an edit that typed one space into the empty field: the first choice, or `nil` for any other edit.
    public static func spaceFills(previous: String, next: String, choices: [String]) -> String? {
        previous.isEmpty && next == " " ? choices.first : nil
    }
}
