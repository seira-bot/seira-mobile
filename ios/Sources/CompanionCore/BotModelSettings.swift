import Foundation

public enum KeepWarmChoice: Hashable, Sendable {
    case followsOn, followsOff, on, off
}

/// One change of the two settings. Each goes out alone and leaves the bot's model as it is.
public enum BotModelChange: Hashable, Sendable {
    /// The whole list, in order.
    case backups([ModelSelection])
    /// Nil follows the workspace.
    case keepWarm(Bool?)

    var body: [String: Any] {
        switch self {
        case let .backups(chain):
            return ["fallback": chain.map { ["instanceId": $0.instanceId, "model": $0.model] }]
        case let .keepWarm(own):
            return ["cacheKeepWarm": own.map { $0 as Any } ?? NSNull()]
        }
    }
}

public enum BotModelRefusal: Hashable, Sendable {
    /// The computer is older than these two settings on a phone.
    case needsUpdate
    case forbidden
    case server(String)
    case failed
}

/// What a person should know about a backup before they add it.
public enum BackupNote: Hashable, Sendable {
    case sameAccount, otherSignIn
}

/// An AI that can be added as a backup, with the model it starts on.
public struct BackupOffer: Hashable, Identifiable, Sendable {
    public var instance: Instance
    public var model: String
    public var note: BackupNote?

    public var id: String { instance.instanceId }
}

/// The backup models and the prompt-cache choice of one bot.
public enum BotModelSettings {
    public static let maxBackups = 5

    /// An older computer names the first field that it does not know.
    private static let unsupportedField = "unsupported model field:"

    /// The version of the account-rotation warning that the desktop shows now.
    private static let rotationWarning: Double = 1

    private static let subscriptionDrivers: Set<String> = [
        "claudeAgent", "codex", "grokAgent", "antigravityAgent", "opencodeGo", "commandCodeAgent",
    ]

    /// The backup models in order; empty when the bot has none. Nil when the phone cannot tell:
    /// the shape is unknown, or the list is absent for a phone without the admin scope. The server
    /// drops the field for a member of a shared desktop, so there an absent list does not mean none.
    public static func backups(of bot: Bot, canAdminister: Bool) -> [ModelSelection]? {
        switch bot.fallback {
        case nil, .some(.null):
            return canAdminister ? [] : nil
        case let .some(.array(entries)):
            var backups: [ModelSelection] = []
            for entry in entries {
                guard case let .object(fields) = entry,
                      let instanceId = text(fields["instanceId"]),
                      let model = text(fields["model"])
                else { return nil }
                backups.append(ModelSelection(instanceId: instanceId, model: model))
            }
            return backups
        default:
            return nil
        }
    }

    /// Nil when the workspace has no such setting, as on the desktop, or when a value has an unknown shape.
    public static func keepWarm(of bot: Bot, config: ConfigStatus?) -> KeepWarmChoice? {
        guard let workspaceOn = workspaceKeepsWarm(config) else { return nil }
        switch bot.cacheKeepWarm {
        case nil, .some(.null): return workspaceOn ? .followsOn : .followsOff
        case let .some(.bool(own)): return own ? .on : .off
        default: return nil
        }
    }

    /// The workspace's own setting, or nil when it has none.
    public static func workspaceKeepsWarm(_ config: ConfigStatus?) -> Bool? {
        guard case let .some(.object(workspace)) = config?.cacheKeepWarm,
              case let .some(.bool(on)) = workspace["enabled"]
        else { return nil }
        return on
    }

    /// The provider and the model as the catalog names them, or their ids.
    public static func label(for backup: ModelSelection, in instances: [Instance]) -> String {
        let instance = instances.first { $0.instanceId == backup.instanceId }
        let model = instance?.models.options.first { $0.id == backup.model }?.label ?? backup.model
        return "\(providerName(backup.instanceId, in: instances)) · \(model)"
    }

    public static func providerName(_ instanceId: String, in instances: [Instance]) -> String {
        let instance = instances.first { $0.instanceId == instanceId }
        let name = instance?.displayName?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return name.isEmpty ? instanceId : name
    }

    /// The AIs that can be added to `chain`: available, with a model that neither the bot's own model
    /// nor another backup uses. `main` is the bot's default model. Empty when the list is full.
    public static func offers(
        main: ModelSelection, chain: [ModelSelection], instances: [Instance], config: ConfigStatus?
    ) -> [BackupOffer] {
        guard chain.count < maxBackups else { return [] }
        let mainInstance = instances.first { $0.instanceId == main.instanceId }
        return instances.compactMap { instance in
            guard instance.snapshot.isAvailable, !isBlank(instance.models.default) else { return nil }
            let first = defaultOffered(instance) ? [instance.models.default] : []
            let candidates = first + offered(instance).map(\.id)
            guard let model = candidates.first(where: {
                !isBlank($0) && !taken(instance.instanceId, $0, main: main, chain: chain)
            }) else { return nil }
            return BackupOffer(
                instance: instance, model: model, note: note(main: mainInstance, backup: instance, config: config)
            )
        }
    }

    /// The models that the backup at `index` can use. Its own model comes first when the AI no longer offers it.
    public static func models(
        at index: Int, main: ModelSelection, chain: [ModelSelection], instances: [Instance]
    ) -> [ModelOption] {
        guard chain.indices.contains(index) else { return [] }
        let entry = chain[index]
        var others = chain
        others.remove(at: index)
        var seen = Set<String>()
        let options = instances.first { $0.instanceId == entry.instanceId }.map(offered) ?? []
        let free = options.filter {
            !taken(entry.instanceId, $0.id, main: main, chain: others) && seen.insert($0.id).inserted
        }
        if free.contains(where: { $0.id == entry.model }) { return free }
        return [ModelOption(id: entry.model, label: entry.model)] + free
    }

    /// `chain` with the backup at `from` one place up (-1) or down (1); unchanged at the end of the list.
    public static func moved(_ chain: [ModelSelection], from: Int, by step: Int) -> [ModelSelection] {
        let to = from + step
        guard chain.indices.contains(from), chain.indices.contains(to) else { return chain }
        var next = chain
        let entry = next.remove(at: from)
        next.insert(entry, at: to)
        return next
    }

    public static func refusal(_ error: Error) -> BotModelRefusal {
        guard let api = error as? APIError, case let .status(code, message) = api else { return .failed }
        let sentence = message?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if code == 400, sentence.hasPrefix(unsupportedField) { return .needsUpdate }
        if code == 403 { return .forbidden }
        return sentence.isEmpty ? .failed : .server(sentence)
    }

    private static func taken(
        _ instanceId: String, _ model: String, main: ModelSelection, chain: [ModelSelection]
    ) -> Bool {
        (main.instanceId == instanceId && main.model == model)
            || chain.contains { $0.instanceId == instanceId && $0.model == model }
    }

    private static func offered(_ instance: Instance) -> [ModelOption] {
        instance.models.options.filter {
            $0.orgBlocked != true && $0.needsCliUpdate == nil
                && (instance.snapshot.authenticated != false || $0.custom == true)
        }
    }

    private static func defaultOffered(_ instance: Instance) -> Bool {
        guard let listed = instance.models.options.first(where: { $0.id == instance.models.default }) else {
            return instance.snapshot.authenticated != false
        }
        return offered(instance).contains(listed)
    }

    /// The same rule as the desktop's: another sign-in to one subscription service stands in only while the main one is signed out.
    private static func note(main: Instance?, backup: Instance, config: ConfigStatus?) -> BackupNote? {
        guard let main else { return nil }
        if backup.instanceId == main.instanceId { return .sameAccount }
        let sameService = backup.driverKind == main.driverKind && subscriptionDrivers.contains(main.driverKind)
        let rotating = rotates(config) && takesTurns(main) && takesTurns(backup)
        return sameService && backup.access != "api" && !rotating ? .otherSignIn : nil
    }

    private static func rotates(_ config: ConfigStatus?) -> Bool {
        guard case let .some(.object(rotation)) = config?.accountRotation else { return false }
        return rotation["enabled"] == .bool(true) && rotation["accepted"] == .number(rotationWarning)
    }

    private static func takesTurns(_ instance: Instance) -> Bool {
        instance.access == "subscription" && instance.snapshot.billing != "metered"
            && isAbsent(instance.managed) && isAbsent(instance.trialCredit)
    }

    private static func isAbsent(_ value: JSONValue?) -> Bool {
        value == nil || value == .some(.null)
    }

    private static func isBlank(_ text: String) -> Bool {
        text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    private static func text(_ value: JSONValue?) -> String? {
        guard case let .some(.string(text)) = value,
              !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        else { return nil }
        return text
    }
}
