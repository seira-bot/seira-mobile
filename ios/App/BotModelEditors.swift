import CompanionCore
import SwiftUI

/// The rows for a bot's backup models. Every change is saved at once, as on the desktop.
struct BackupModelsEditor: View {
    /// The bot itself, not its view of one thread: the backups stand in for its default model.
    let bot: Bot
    let saved: [ModelSelection]
    let instances: [Instance]
    let loaded: Bool
    let config: ConfigStatus?

    @EnvironmentObject private var session: Session
    @State private var pending: [ModelSelection]?
    @State private var refusal: BotModelRefusal?

    private var chain: [ModelSelection] { pending ?? saved }

    var body: some View {
        Group {
            EditorHeading(
                title: "Backup models for this bot",
                note: "Used in order, with no other setting, when this bot's AI is at its usage limit or the provider proves a request never started. Work that may have run is not replayed. Only that thread switches; bot defaults and other threads stay unchanged. Backup provider charges may apply."
            )
            .accessibilityIdentifier("profile-backup-models")
            ForEach(Array(chain.enumerated()), id: \.offset) { index, backup in
                row(index, backup)
            }
            if chain.count < BotModelSettings.maxBackups {
                addMenu
            }
            if let refusal { RefusalRow(refusal: refusal) }
        }
        .disabled(pending != nil)
    }

    private func row(_ index: Int, _ backup: ModelSelection) -> some View {
        let place = "\(index + 1). \(BotModelSettings.providerName(backup.instanceId, in: instances))"
        let models = BotModelSettings.models(
            at: index, main: bot.modelSelection, chain: chain, instances: instances
        )
        return HStack(spacing: 12) {
            Picker(selection: model(at: index, now: backup)) {
                ForEach(models) { option in
                    Text(verbatim: option.label).tag(option.id)
                }
            } label: {
                Text(verbatim: place)
            }
            .pickerStyle(.menu)
            Menu {
                if chain.count > 1 {
                    Button("Move up", systemImage: "arrow.up") {
                        save(BotModelSettings.moved(chain, from: index, by: -1))
                    }
                    .disabled(index == 0)
                    Button("Move down", systemImage: "arrow.down") {
                        save(BotModelSettings.moved(chain, from: index, by: 1))
                    }
                    .disabled(index == chain.count - 1)
                }
                Button("Remove", systemImage: "trash", role: .destructive) {
                    var next = chain
                    guard next.indices.contains(index) else { return }
                    next.remove(at: index)
                    save(next)
                }
            } label: {
                Image(systemName: "ellipsis.circle")
                    .frame(minWidth: 44, minHeight: 44)
            }
            .accessibilityLabel(Text("Options for \(place)"))
        }
        .buttonStyle(.borderless)
    }

    private func model(at index: Int, now backup: ModelSelection) -> Binding<String> {
        Binding {
            backup.model
        } set: { model in
            var next = chain
            guard next.indices.contains(index), next[index].instanceId == backup.instanceId else { return }
            next[index] = ModelSelection(instanceId: backup.instanceId, model: model)
            save(next)
        }
    }

    @ViewBuilder private var addMenu: some View {
        let offers = BotModelSettings.offers(
            main: bot.modelSelection, chain: chain, instances: instances, config: config
        )
        // An empty list of AIs means that it did not load, which the page reports on its own.
        if loaded && !instances.isEmpty && offers.isEmpty {
            Text("No other AI is available")
                .foregroundStyle(.secondary)
        } else {
            Menu {
                ForEach(offers) { offer in
                    Button {
                        save(chain + [ModelSelection(instanceId: offer.instance.instanceId, model: offer.model)])
                    } label: {
                        Text(verbatim: BotModelSettings.providerName(offer.instance.instanceId, in: instances))
                        if let note = offer.note { Text(noteText(note)) }
                    }
                }
            } label: {
                Label("Add a backup AI", systemImage: "plus")
            }
            .disabled(offers.isEmpty)
            .accessibilityIdentifier("profile-backup-add")
        }
    }

    private func noteText(_ note: BackupNote) -> LocalizedStringKey {
        switch note {
        case .sameAccount:
            return "Same account as the main AI: it shares the usage limit."
        case .otherSignIn:
            return "Another sign-in to the main AI: used only while the main one is signed out, never at its usage limit (provider terms)."
        }
    }

    private func save(_ next: [ModelSelection]) {
        guard pending == nil, next != saved else { return }
        pending = next
        refusal = nil
        let botId = bot.id
        Task {
            let outcome = await session.changeBotModelSettings(botId: botId, change: .backups(next))
            pending = nil
            if case let .refused(reason) = outcome { refusal = reason }
        }
    }
}

/// Whether idle Claude threads of this bot keep their cache: as the workspace, always or never.
struct KeepWarmEditor: View {
    let botId: String
    let saved: KeepWarmChoice
    let workspaceOn: Bool

    @EnvironmentObject private var session: Session
    @State private var pending: KeepWarmChoice?
    @State private var refusal: BotModelRefusal?

    var body: some View {
        Group {
            EditorHeading(
                title: "Keep prompt cache warm",
                note: "Idle Claude threads with a big context get one cache read every 50 minutes for the window set in Settings → You and your bots → Limits."
            )
            Picker("Keep prompt cache warm", selection: choice) {
                if workspaceOn {
                    Text("Same as Settings (On)").tag(KeepWarmChoice.followsOn)
                } else {
                    Text("Same as Settings (Off)").tag(KeepWarmChoice.followsOff)
                }
                Text("On (prompt cache)").tag(KeepWarmChoice.on)
                Text("Off (prompt cache)").tag(KeepWarmChoice.off)
            }
            .pickerStyle(.menu)
            .accessibilityIdentifier("profile-keep-warm")
            if let refusal { RefusalRow(refusal: refusal) }
        }
        .disabled(pending != nil)
    }

    private var choice: Binding<KeepWarmChoice> {
        Binding {
            pending ?? saved
        } set: { next in
            guard pending == nil, next != saved else { return }
            pending = next
            refusal = nil
            Task {
                let outcome = await session.changeBotModelSettings(botId: botId, change: .keepWarm(own(next)))
                pending = nil
                if case let .refused(reason) = outcome { refusal = reason }
            }
        }
    }

    private func own(_ choice: KeepWarmChoice) -> Bool? {
        switch choice {
        case .on: return true
        case .off: return false
        case .followsOn, .followsOff: return nil
        }
    }
}

private struct EditorHeading: View {
    let title: LocalizedStringKey
    let note: LocalizedStringKey

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title)
            Text(note)
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
        .accessibilityElement(children: .combine)
    }
}

private struct RefusalRow: View {
    let refusal: BotModelRefusal

    var body: some View {
        Text(verbatim: sentence)
            .font(.footnote)
            .foregroundStyle(Color.seiraDangerText)
            .onAppear { UIAccessibility.post(notification: .announcement, argument: sentence) }
    }

    private var sentence: String {
        switch refusal {
        case .needsUpdate: return String(localized: "This computer can't take this change from a phone yet. Update Seira on it.")
        case .forbidden: return String(localized: "Change this on the computer.")
        case let .server(sentence): return sentence
        case .failed: return String(localized: "Couldn't save. Try again.")
        }
    }
}
