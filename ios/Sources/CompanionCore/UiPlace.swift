import Foundation

/// The `uiPlace` field on a bot line (seira `phone-protocol/src/ui-place.ts`).
/// `id` is a place id of the computer's own map. A newer computer can send an
/// id that this build does not know. A payload this build cannot read has an
/// empty id, so the line still decodes.
public struct UiPlace: Codable, Hashable, Sendable {
    public let id: String

    public init(id: String) {
        self.id = id
    }

    private enum CodingKeys: String, CodingKey {
        case id
    }

    public init(from decoder: any Decoder) throws {
        let values = try? decoder.container(keyedBy: CodingKeys.self)
        id = (try? values?.decode(String.self, forKey: .id)) ?? ""
    }
}
