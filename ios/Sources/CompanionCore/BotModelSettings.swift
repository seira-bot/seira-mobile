import Foundation

public enum KeepWarmChoice: Hashable, Sendable {
    case followsOn, followsOff, on, off
}

/// The two model settings that a phone shows and only the computer changes.
public enum BotModelSettings {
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
        guard case let .some(.object(workspace)) = config?.cacheKeepWarm,
              case let .some(.bool(workspaceOn)) = workspace["enabled"]
        else { return nil }
        switch bot.cacheKeepWarm {
        case nil, .some(.null): return workspaceOn ? .followsOn : .followsOff
        case let .some(.bool(own)): return own ? .on : .off
        default: return nil
        }
    }

    /// The provider and the model as the catalog names them, or their ids.
    public static func label(for backup: ModelSelection, in instances: [Instance]) -> String {
        let instance = instances.first { $0.instanceId == backup.instanceId }
        let name = instance?.displayName?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let provider = name.isEmpty ? backup.instanceId : name
        let model = instance?.models.options.first { $0.id == backup.model }?.label ?? backup.model
        return "\(provider) · \(model)"
    }

    private static func text(_ value: JSONValue?) -> String? {
        guard case let .some(.string(text)) = value,
              !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        else { return nil }
        return text
    }
}
