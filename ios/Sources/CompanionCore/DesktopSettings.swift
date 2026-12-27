import Foundation

/// Why the built-in browser does not run on the computer now.
public enum BrowserNotice: Hashable, Sendable {
    case installsFirst, notInstalled, unavailable
}

public enum PrivateDesktops: Hashable, Sendable {
    case shared, perBot
}

/// The settings of the desktop's Desktops & browser page that a phone may read. A nil field has no row:
/// the computer does not send it, or sends a shape that this app does not know.
public struct DesktopSettings: Hashable, Sendable {
    public var builtInBrowser: Bool?
    public var browserNotice: BrowserNotice?
    public var privateDesktops: PrivateDesktops?
    public var ownServers: Bool?
    /// Only an older computer sends this.
    public var cloudVm: Bool?
    /// The names of the shared browser profiles.
    public var browserProfiles: [String]?
    /// Nil also where the computer cannot repeat saved steps: the desktop hides the switch there.
    public var savedSteps: Bool?

    public init() {}

    public init(_ config: ConfigStatus) {
        let features = config.features
        builtInBrowser = Self.flag(features?.browser)
        if let on = builtInBrowser { browserNotice = Self.notice(config.browserEngine, on: on) }
        if Self.flag(config.cloudHome) != true { privateDesktops = Self.privateDesktops(config.localVm) }
        ownServers = config.vps?.configured
        cloudVm = config.box?.configured
        if let names = Self.profiles(config.browserProfiles), !names.isEmpty || builtInBrowser == true {
            browserProfiles = names
        }
        if Self.flag(features?.savedStepsHere) == true { savedSteps = Self.flag(features?.savedSteps) }
    }

    public var isEmpty: Bool { self == DesktopSettings() }

    private static func notice(_ engine: JSONValue?, on: Bool) -> BrowserNotice? {
        guard case let .some(.object(fields)) = engine, text(fields["kind"]) == "unavailable" else { return nil }
        guard flag(fields["installable"]) == true else { return .unavailable }
        return on ? .installsFirst : .notInstalled
    }

    /// The desktop shows its third mode, `pool`, as Shared.
    private static func privateDesktops(_ localVm: JSONValue?) -> PrivateDesktops? {
        guard case let .some(.object(fields)) = localVm else { return nil }
        switch text(fields["mode"]) {
        case "shared", "pool": return .shared
        case "per-bot": return .perBot
        default: return nil
        }
    }

    private static func profiles(_ raw: JSONValue?) -> [String]? {
        guard case let .some(.array(entries)) = raw else { return nil }
        var names: [String] = []
        for entry in entries {
            guard case let .object(fields) = entry, let name = text(fields["name"]) else { return nil }
            names.append(name)
        }
        return names
    }

    private static func text(_ value: JSONValue?) -> String? {
        guard case let .some(.string(text)) = value,
              !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        else { return nil }
        return text
    }

    private static func flag(_ value: JSONValue?) -> Bool? {
        guard case let .some(.bool(flag)) = value else { return nil }
        return flag
    }
}
