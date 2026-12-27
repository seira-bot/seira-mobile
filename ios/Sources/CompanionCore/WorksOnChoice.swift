import Foundation

public struct WorksOnOffer: Equatable, Sendable {
    public var withoutComputer: Bool
    public var ownServer: Bool
}

public enum WorksOnRefusal: Equatable, Sendable {
    case forbidden
    case server(String)
    case failed
}

/// Where a bot works. `ownServer` is the cloud desktop on the person's own server.
public enum WorksOnPlace: CaseIterable, Sendable {
    case auto, cloudDesktop, ownServer, privateDesktop, thisComputer, browser, off
}

/// The Works on row of the + sheet and the choices behind it.
public struct WorksOnRow: Equatable, Sendable {
    public var place: WorksOnPlace
    /// False on a phone that may only read the value.
    public var canChange: Bool
    /// The bot works now: the choices stay in view and are off.
    public var working: Bool
    /// Both are false on a phone that may only read the value.
    public var offer: WorksOnOffer
    /// The thread is pinned to a place that no change from a phone moves, except while the bot is off.
    public var keepsPlace = false
}

/// Where a phone that may administer can move a bot.
public enum WorksOnChoice {
    private static let notSetUp = "cc-not-set-up"

    public static func isNotice(_ tool: ToolActivity) -> Bool {
        (tool.notice == true && tool.place?.state == notSetUp) || CloudComputerNotice.matches(tool)
    }

    /// The newest notice row the transcript draws.
    public static func noticeMessageId(in messages: [Message]) -> String? {
        let repeated = CloudComputerNotice.repeatedIds(messages)
        return messages.last {
            $0.kind == .activity && !repeated.contains($0.id) && $0.tool.map(isNotice) == true
        }?.id
    }

    public static func ownServerReady(vpsAlias: String?, configured: Bool?) -> Bool {
        let alias = vpsAlias?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return !alias.isEmpty || configured == true
    }

    public static func offer(
        canAdminister: Bool, running: Bool, computer: String?, cloudBackend: String?, ownServerReady: Bool,
        phoneWorksOn: Bool?
    ) -> WorksOnOffer? {
        guard canAdminister, !running, phoneWorksOn == true else { return nil }
        let onOwnServer = computer == "cloud" && cloudBackend == "vps"
        let offer = WorksOnOffer(
            withoutComputer: computer != "off",
            ownServer: ownServerReady && !onOwnServer
        )
        return offer.withoutComputer || offer.ownServer ? offer : nil
    }

    /// Nil for a value that a newer computer added. A place that the person pinned to the thread wins over the bot's own.
    public static func place(computer: String?, cloudBackend: String?, pinned: String? = nil) -> WorksOnPlace? {
        switch effectiveComputer(computer, pinned: pinned) {
        case nil, "auto": return .auto
        case "cloud": return cloudBackend == "vps" ? .ownServer : .cloudDesktop
        case "vm": return .privateDesktop
        case "local": return .thisComputer
        case "browser": return .browser
        case "off": return .off
        default: return nil
        }
    }

    /// Nil when the value has no name on this phone. `bot` is the bot's own record, with all its threads.
    public static func row(
        bot: Bot, threadId: String, canAdminister: Bool, editPending: Bool, config: ConfigStatus?
    ) -> WorksOnRow? {
        let tasks = bot.tasks ?? []
        let task = tasks.first { $0.threadId == threadId }
        let pinned = task?.surfaceAuto == true ? nil : task?.surface
        guard let shown = place(computer: bot.computer, cloudBackend: bot.cloudBackend, pinned: pinned) else { return nil }
        let choices = offer(
            canAdminister: canAdminister, running: false,
            computer: effectiveComputer(bot.computer, pinned: pinned), cloudBackend: bot.cloudBackend,
            ownServerReady: ownServerReady(vpsAlias: bot.vpsAlias, configured: config?.vps?.configured),
            phoneWorksOn: config?.phoneWorksOn
        )
        // The bot's own server is a cloud desktop: a thread pinned to another place does not move there.
        let keepsPlace = pinned != nil && pinned != "cloud"
        return WorksOnRow(
            place: shown,
            canChange: canAdminister && config?.phoneWorksOn == true,
            working: editPending || bot.busy == true || tasks.contains { $0.busy == true },
            offer: WorksOnOffer(
                withoutComputer: choices?.withoutComputer == true,
                ownServer: choices?.ownServer == true && (!keepsPlace || bot.computer == "off")
            ),
            keepsPlace: keepsPlace
        )
    }

    /// Off is for the whole bot, so no pin wins over it.
    private static func effectiveComputer(_ computer: String?, pinned: String?) -> String? {
        computer == "off" ? computer : pinned ?? computer
    }

    public static func refusal(_ error: Error) -> WorksOnRefusal {
        guard let api = error as? APIError, case let .status(code, message) = api else { return .failed }
        if code == 403 { return .forbidden }
        guard let message, !message.trimmingCharacters(in: .whitespaces).isEmpty else { return .failed }
        return .server(message)
    }
}
