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
