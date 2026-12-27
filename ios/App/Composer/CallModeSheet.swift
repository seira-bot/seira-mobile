import CompanionCore
import SwiftUI

/// Presents the sheet behind the Call mode row of the + sheet.
struct CallModeSupport: ViewModifier {
    @EnvironmentObject private var session: Session
    @EnvironmentObject private var liveCall: LiveCallController
    /// False in a group, which has no calls.
    let isBot: Bool
    let threadId: String
    /// The runtime the row was tapped on. The sheet is shown for it and for no other.
    @Binding var shownRuntime: RuntimeBinding?

    private var isPresented: Binding<Bool> {
        Binding(get: { shownRuntime != nil }, set: { if !$0 { shownRuntime = nil } })
    }

    func body(content: Content) -> some View {
        content
            .onValueChange(of: session.runtimeGeneration) { _ in shownRuntime = nil }
            .sheet(isPresented: isPresented) {
                if isBot {
                    CallModeSheet(threadId: threadId)
                        .environmentObject(session)
                        .environmentObject(liveCall)
                        .presentationDetents([.medium, .large])
                }
            }
    }
}

/// The two call modes: Live, which a phone uses, and Take turns, which only the
/// computer has. There is nothing to choose here.
struct CallModeSheet: View {
    let threadId: String
    @EnvironmentObject private var session: Session
    @EnvironmentObject private var liveCall: LiveCallController
    /// Nil until the computer has said whether Live calls are set up there.
    @State private var configured: Bool?
    @State private var showingSettings = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                Text("Call mode")
                    .font(.seira(17, .semibold))
                    .foregroundStyle(Color.seiraInk)
                    .accessibilityAddTraits(.isHeader)
                    .padding(.bottom, 8)
                liveRow
                if let block { reason(block) }
                turnsRow
                settingsRow
            }
            .padding(24)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(Color.seiraApp)
        .accessibilityIdentifier("call-mode-sheet")
        .task { configured = await session.configStatus()?.live?.configured }
        .sheet(isPresented: $showingSettings) {
            LiveCallSettingsSheet()
                .environmentObject(session)
                .environmentObject(liveCall)
        }
    }

    private var block: CallModeBlock? {
        CallModeRules.block(
            machine: liveCall.machine, threadId: threadId, line: session.state.liveCall, configured: configured
        )
    }

    private var liveRow: some View {
        HStack(spacing: 14) {
            VStack(alignment: .leading, spacing: 2) {
                title("Live")
                note(Text("Used on this phone."))
                note(Text("Talk naturally and interrupt any time; the bot still does the work."))
            }
            Spacer(minLength: 0)
            Image(systemName: "checkmark")
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(Color.seiraInk)
                .accessibilityHidden(true)
        }
        .frame(minHeight: 56)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isSelected)
        .accessibilityIdentifier("call-mode-live")
    }

    private var turnsRow: some View {
        VStack(alignment: .leading, spacing: 2) {
            title("Take turns (calls)")
            note(Text("In Seira on the computer."))
        }
        .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("call-mode-turns")
    }

    private var settingsRow: some View {
        Button {
            Haptics.selection()
            showingSettings = true
        } label: {
            HStack(spacing: 14) {
                title("Live call settings")
                Spacer(minLength: 0)
                Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(Color.seiraInk3)
                    .accessibilityHidden(true)
            }
            .frame(minHeight: 56)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("call-mode-settings")
    }

    @ViewBuilder private func reason(_ block: CallModeBlock) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            switch block {
            case .onThisPhone:
                note(Text("This phone is on a call now."), color: .seiraInk)
            case let .busy(call):
                note(
                    LiveCallNotice.busy(client: call.client, botName: session.state.bot(call.botId)?.name).text,
                    color: .seiraInk
                )
            case .needsKey:
                note(Text("The computer has no key for Live calls."), color: .seiraInk)
                note(LiveCallNotice.needsKey.text, color: .seiraInk)
            case let .stopped(notice):
                note(notice.text, color: .seiraInk)
            }
        }
        .padding(.vertical, 4)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("call-mode-reason")
    }

    private func title(_ key: LocalizedStringKey) -> some View {
        Text(key)
            .font(.seira(16, .medium))
            .foregroundStyle(Color.seiraInk)
    }

    private func note(_ text: Text, color: Color = .seiraInk2) -> some View {
        text
            .font(.seira(13, .regular))
            .foregroundStyle(color)
            .fixedSize(horizontal: false, vertical: true)
    }
}
