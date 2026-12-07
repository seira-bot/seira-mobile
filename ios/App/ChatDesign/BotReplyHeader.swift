import CompanionCore
import SwiftUI

extension Bot {
    /// The bot as an avatar needs it: the profile only, so a long transcript
    /// or a busy flag does not make every row compare or redraw.
    var avatarFace: Bot {
        var face = self
        face.messages = nil
        face.tasks = nil
        face.projects = nil
        face.busy = nil
        face.activity = nil
        face.waitingOnTeammate = nil
        face.unread = false
        face.activeLeafId = nil
        face.hasMore = nil
        return face
    }
}
