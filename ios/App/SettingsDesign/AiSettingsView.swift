import CompanionCore
import SwiftUI

/// The desktop's AI page, to read only: the computer changes these settings. As on the desktop, only an
/// owner or an admin has it, and only in Advanced mode.
struct AiSettingsView: View {
    @EnvironmentObject private var session: Session
    @Environment(\.dismiss) private var dismiss
    @AppStorage(PrefKey.advancedMode) private var advancedMode = false
    @State private var loaded: Loaded?
    @State private var failed = false
    @State private var attempt = 0

    private struct Loaded {
        let connectionId: String
        let settings: AiSettings
    }

    private struct Request: Equatable {
        let connectionId: String?
        let live: Bool
        let attempt: Int
    }

    private var allowed: Bool { advancedMode && session.canAdminister }

    private var request: Request {
        Request(connectionId: session.connection?.id, live: session.status == .live, attempt: attempt)
    }

    private var settings: AiSettings? {
        loaded?.connectionId == session.connection?.id ? loaded?.settings : nil
    }

    var body: some View {
        List {
            if allowed { content }
        }
        .navigationTitle("AI")
        .seiraPageChrome()
        .task(id: request) { await load() }
        .task(id: allowed) { if !allowed { dismiss() } }
    }

    @ViewBuilder private var content: some View {
        if failed {
            Section {
                Label("These settings could not be loaded.", systemImage: "exclamationmark.triangle")
                    .foregroundStyle(Color.seiraWarningText)
                Button("Try again") { attempt += 1 }
            }
        } else if let settings {
            if settings.isEmpty {
                Section {
                    Text("This computer does not send these settings. Update Seira on the computer to see them.")
                }
            } else {
                AiSettingsRows(settings: settings)
            }
        } else {
            Section { HStack { Spacer(); ProgressView(); Spacer() } }
        }
    }

    private func load() async {
        failed = false
        let connectionId = session.connection?.id
        let settings = await session.loadAiSettings()
        guard !Task.isCancelled, connectionId == session.connection?.id else { return }
        if let settings, let connectionId {
            loaded = Loaded(connectionId: connectionId, settings: settings)
        } else {
            failed = true
        }
    }
}

private struct AiSettingsRows: View {
    let settings: AiSettings

    private var hasLimit: Bool { settings.continueAfterLimit != nil || settings.savedResets != nil }

    private var hasRouting: Bool {
        settings.helpers != nil || settings.helperService != nil || settings.roomRouting != nil
    }

    private var hasImages: Bool {
        settings.images != nil || settings.imagePrimary != nil || settings.imageFallback != nil
            || settings.imagesPerTurn != nil
    }

    var body: some View {
        Section {
            Text("These are changed on the computer.")
                .foregroundStyle(Color.seiraInk2)
                .listRowBackground(Color.clear)
        }
        if !settings.providers.isEmpty {
            Section("Providers") { providerRows }
        }
        if let on = settings.pool {
            Section("AI pool") { poolRows(on) }
        }
        if hasLimit {
            Section("When a limit is reached") { limitRows }
        }
        if let on = settings.recovery {
            Section("Backup model") { backupRows(on) }
        }
        if let on = settings.accountRotation {
            Section { ReadOnlySettingRow(title: "Rotate accounts at the usage limit", value: onOff(on)) }
        }
        if hasRouting {
            Section("Routing and extraction") { routingRows }
        }
        if hasImages {
            Section("Images") { imageRows }
        }
    }

    private var providerRows: some View {
        ForEach(Array(settings.providers.enumerated()), id: \.offset) { _, provider in
            LabeledContent {
                Text(provider.state.label)
            } label: {
                aiName(provider.name)
            }
        }
    }

    @ViewBuilder private func poolRows(_ on: Bool) -> some View {
        ReadOnlySettingRow(title: "Share usage across AIs", value: onOff(on))
        if let mode = settings.poolMode {
            ReadOnlySettingRow(title: "How to share", value: Text(mode.label))
        }
        ForEach(Array((settings.poolMembers ?? []).enumerated()), id: \.offset) { _, member in
            choiceRow(aiName(member.name), member)
        }
    }

    @ViewBuilder private var limitRows: some View {
        if let on = settings.continueAfterLimit {
            ReadOnlySettingRow(title: "Continue work after the limit resets", value: onOff(on))
        }
        if let on = settings.savedResets {
            ReadOnlySettingRow(title: "Bots may use a saved reset", value: onOff(on))
        }
        if let kept = settings.savedResetsKept {
            ReadOnlySettingRow(title: "Always keep", value: Text(verbatim: String(kept)))
        }
    }

    @ViewBuilder private func backupRows(_ on: Bool) -> some View {
        ReadOnlySettingRow(title: "Automatic recovery", value: onOff(on))
        ForEach(Array((settings.backups ?? []).enumerated()), id: \.offset) { index, backup in
            choiceRow(Text(verbatim: "\(index + 1). ") + aiName(backup.name), backup)
        }
    }

    @ViewBuilder private var routingRows: some View {
        if let state = settings.helpers {
            ReadOnlySettingRow(title: "Use fast decisions and extraction", value: Text(state.label))
        }
        if let service = settings.helperService {
            ReadOnlySettingRow(title: "Provider", value: serviceName(service))
        }
        if let on = settings.roomRouting {
            ReadOnlySettingRow(title: "Who answers in rooms", value: onOff(on))
        }
    }

    @ViewBuilder private var imageRows: some View {
        if let state = settings.images {
            ReadOnlySettingRow(title: "Status", value: Text(state.label))
        }
        if let primary = settings.imagePrimary {
            imageChoiceRows("Base provider", primary)
        }
        if let fallback = settings.imageFallback {
            imageChoiceRows("Backup provider", fallback)
        }
        if let count = settings.imagesPerTurn {
            ReadOnlySettingRow(title: "Images per reply", value: Text(verbatim: String(count)))
        }
        if let detail = settings.imageDetail {
            ReadOnlySettingRow(title: "Detail level", value: Text(detail.label))
        }
    }

    @ViewBuilder private func imageChoiceRows(_ title: LocalizedStringKey, _ choice: AiImageChoice) -> some View {
        ReadOnlySettingRow(title: title, value: choice.service.map(serviceName) ?? Text("None"))
        if let model = choice.model {
            ReadOnlySettingRow(title: "Model", value: Text(verbatim: model))
        }
    }

    private func serviceName(_ service: AiService) -> Text {
        if let product = service.product { return Text(verbatim: product) }
        switch service {
        case .custom: return Text("Custom endpoint")
        case .cloudPlan: return Text("Included with your Cloud plan")
        default: return Text("Other AI")
        }
    }

    private func choiceRow(_ name: Text, _ choice: AiChoice) -> some View {
        LabeledContent {
            if let model = choice.model { Text(verbatim: model) }
        } label: {
            name
        }
    }

    private func aiName(_ name: String?) -> Text { name.map { Text(verbatim: $0) } ?? Text("Other AI") }

    private func onOff(_ on: Bool) -> Text { on ? Text("Turned on") : Text("Turned off") }
}

private extension AiProviderState {
    var label: LocalizedStringKey {
        switch self {
        case .ready: return "Ready"
        case .needsSignIn: return "Needs sign-in"
        case .notSetUp: return "Not set up"
        case .off: return "Turned off"
        }
    }
}

private extension AiHelperState {
    var label: LocalizedStringKey {
        switch self {
        case .notSetUp: return "Not set up"
        case .on: return "Turned on"
        case .off: return "Turned off"
        }
    }
}

private extension AiImagesState {
    var label: LocalizedStringKey {
        switch self {
        case .notSetUp: return "Not set up"
        case .ready: return "Ready"
        case .backupOnly: return "Ready with the backup only"
        }
    }
}

private extension AiImageDetail {
    var label: LocalizedStringKey {
        switch self {
        case .low: return "Low"
        case .medium: return "Medium"
        case .high: return "High"
        }
    }
}

private extension AiPoolMode {
    var label: LocalizedStringKey {
        switch self {
        case .even: return "Balance usage"
        case .turns: return "Take turns"
        case .inOrder: return "In order"
        }
    }
}
