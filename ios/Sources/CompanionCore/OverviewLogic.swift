import Foundation

/// The Advanced-mode parts of the bot overview, as on the desktop Overview
/// (seira `OverviewSection.tsx`): setup ideas, "Read all" under the
/// instructions, and the prompt preview.
public enum OverviewExtrasRules {
    /// The steps still to do, in the computer's order.
    public static func remaining(_ setup: [BotSetupStep]) -> [BotSetupStep] {
        setup.filter { !$0.done }
    }

    /// "Set up with the bot" needs an admin pairing and a bot that is not busy.
    public static func canSetUp(canAdminister: Bool, busy: Bool?) -> Bool {
        canAdminister && busy != true
    }

    /// The profile tab that holds a step's settings page. Name, instructions
    /// and apps are on Settings; routines are on Activity.
    public static func tab(forSection section: String) -> ProfileTab {
        section == "routines" ? .activity : .settings
    }
}

/// Which history rows show what, as the desktop History section (seira `HistorySection.tsx`).
public enum BotHistoryRules {
    /// Newest first.
    public static func sorted(_ rows: [BotHistoryRow]) -> [BotHistoryRow] {
        rows.sorted { $0.at > $1.at }
    }

    /// Only an admin can undo, and only an instructions change the computer can restore.
    public static func canUndo(_ row: BotHistoryRow, canAdminister: Bool) -> Bool {
        canAdminister && row.field == "soul" && row.canRestore == true
    }

    /// An instructions change that cannot be restored says why.
    public static func showsReason(_ row: BotHistoryRow) -> Bool {
        row.field == "soul" && row.canRestore != true
    }
}
