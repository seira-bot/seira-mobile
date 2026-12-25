import CompanionCore
import SwiftUI

/// The desktop's Desktops & browser page, to read only: the computer changes these settings.
struct DesktopSettingsView: View {
    @EnvironmentObject private var session: Session
    @State private var loaded: Loaded?
    @State private var failed = false
    @State private var attempt = 0

    private struct Loaded {
        let connectionId: String
        let settings: DesktopSettings
    }

    private struct Request: Equatable {
        let connectionId: String?
        let live: Bool
        let attempt: Int
    }

    private var request: Request {
        Request(connectionId: session.connection?.id, live: session.status == .live, attempt: attempt)
    }

    private var settings: DesktopSettings? {
        loaded?.connectionId == session.connection?.id ? loaded?.settings : nil
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 0) { content }
                .padding(.horizontal, 16)
                .padding(.bottom, 32)
        }
        .navigationTitle("Desktops & browser")
        .seiraPageChrome()
        .task(id: request) { await load() }
    }

    @ViewBuilder private var content: some View {
        if failed {
            VStack(alignment: .leading, spacing: 12) {
                Label("These settings could not be loaded.", systemImage: "exclamationmark.triangle")
                    .foregroundStyle(Color.seiraWarningText)
                Button("Try again") { attempt += 1 }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.top, 16)
        } else if let settings {
            if settings.isEmpty {
                SettingsCaption(text: Text("This computer does not send these settings. Update Seira on the computer to see them."))
            } else {
                SettingsCaption(text: Text("To change these settings, open Settings → Desktops & browser in Seira on the computer."))
                browserSection(settings)
                desktopsSection(settings)
                profilesSection(settings)
                automationSection(settings)
            }
        } else {
            ProgressView().padding(.top, 36)
        }
    }

    @ViewBuilder private func browserSection(_ settings: DesktopSettings) -> some View {
        if let on = settings.builtInBrowser {
            SettingsSectionHeader(title: "Browser")
            SettingsCard { ReadOnlySettingRow(title: Text("Built-in browser"), value: onOff(on)) }
            if let notice = settings.browserNotice { SettingsCaption(text: text(notice)) }
        }
    }

    @ViewBuilder private func desktopsSection(_ settings: DesktopSettings) -> some View {
        if settings.privateDesktops != nil || settings.ownServers != nil || settings.cloudVm != nil {
            SettingsSectionHeader(title: "Desktops")
            SettingsCard {
                if let mode = settings.privateDesktops {
                    ReadOnlySettingRow(title: Text("Private desktops"), value: text(mode))
                }
                if let configured = settings.ownServers {
                    if settings.privateDesktops != nil { SettingsDivider() }
                    ReadOnlySettingRow(title: Text("Your own servers"), value: setUp(configured))
                }
                if let configured = settings.cloudVm {
                    if settings.privateDesktops != nil || settings.ownServers != nil { SettingsDivider() }
                    ReadOnlySettingRow(title: Text("Cloud VM"), value: setUp(configured))
                }
            }
        }
    }

    @ViewBuilder private func profilesSection(_ settings: DesktopSettings) -> some View {
        if let names = settings.browserProfiles {
            SettingsSectionHeader(title: "Browser profiles")
            SettingsCard {
                if names.isEmpty { ReadOnlySettingRow(title: Text("No shared profiles yet.")) }
                ForEach(Array(names.enumerated()), id: \.offset) { index, name in
                    if index > 0 { SettingsDivider() }
                    ReadOnlySettingRow(title: Text(verbatim: name))
                }
            }
        }
    }

    @ViewBuilder private func automationSection(_ settings: DesktopSettings) -> some View {
        if let on = settings.savedSteps {
            SettingsSectionHeader(title: "Automation")
            SettingsCard { ReadOnlySettingRow(title: Text("Repeat computer tasks without AI"), value: onOff(on)) }
        }
    }

    private func onOff(_ on: Bool) -> Text { on ? Text("Turned on") : Text("Turned off") }

    private func setUp(_ configured: Bool) -> Text { configured ? Text("Set up") : Text("Not set up") }

    private func text(_ mode: PrivateDesktops) -> Text {
        switch mode {
        case .shared: return Text("Shared")
        case .perBot: return Text("Per bot")
        }
    }

    private func text(_ notice: BrowserNotice) -> Text {
        switch notice {
        case .installsFirst: return Text("Installs the first time a bot opens a website.")
        case .notInstalled: return Text("Not installed yet.")
        case .unavailable: return Text("The browser is not available on this computer.")
        }
    }

    private func load() async {
        failed = false
        let connectionId = session.connection?.id
        let config = await session.configStatus()
        guard !Task.isCancelled else { return }
        if let config, let connectionId {
            loaded = Loaded(connectionId: connectionId, settings: DesktopSettings(config))
        } else {
            failed = true
        }
    }
}

private struct ReadOnlySettingRow: View {
    let title: Text
    var value: Text?

    var body: some View {
        HStack(spacing: 14) {
            title
                .font(.seira(16, .medium))
                .foregroundStyle(Color.seiraInk)
                .frame(maxWidth: .infinity, alignment: .leading)
            if let value {
                value
                    .font(.seira(15))
                    .foregroundStyle(Color.seiraInk2)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .frame(minHeight: 56)
        .accessibilityElement(children: .combine)
    }
}
