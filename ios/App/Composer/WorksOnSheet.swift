import CompanionCore
import SwiftUI

extension WorksOnPlace {
    var title: LocalizedStringKey {
        switch self {
        case .auto: return "Auto"
        case .cloudDesktop: return "Cloud desktop"
        case .ownServer: return "Your own server"
        case .privateDesktop: return "Private desktop"
        case .thisComputer: return "This computer"
        case .browser: return "Browser"
        case .off: return "Off"
        }
    }
}

extension Session {
    /// This pairing may move a bot: a change goes to the server itself, with the admin scope.
    var mayChangeWorksOn: Bool { canAdminister && connection?.pairedWithServer == true }

    /// What the Works on row of the + sheet shows. Without `config`, or on a phone that may not change it, only the value.
    func worksOnRow(bot: Bot, threadId: String, config: ConfigStatus?) -> WorksOnRow? {
        WorksOnChoice.row(
            bot: state.bot(bot.id) ?? bot, threadId: threadId, canAdminister: mayChangeWorksOn,
            editPending: state.pendingEdits[threadId] != nil, config: config
        )
    }
}

/// Asks the computer, each time the + sheet opens, if it takes the change from this phone, and presents the choices.
struct WorksOnSupport: ViewModifier {
    @EnvironmentObject private var session: Session
    /// Nil in a group and in Basic mode.
    let bot: Bot?
    let threadId: String
    let plusOpen: Bool
    @Binding var config: ConfigStatus?
    /// The runtime the row was tapped on. The sheet is shown for it and for no other.
    @Binding var shownRuntime: RuntimeBinding?

    private var asks: Bool { plusOpen && bot != nil && session.mayChangeWorksOn }

    private var isPresented: Binding<Bool> {
        Binding(get: { shownRuntime != nil }, set: { if !$0 { shownRuntime = nil } })
    }

    func body(content: Content) -> some View {
        content
            .task(id: "\(asks)|\(session.runtimeGeneration)") { await ask() }
            .onValueChange(of: session.runtimeGeneration) { _ in
                config = nil
                shownRuntime = nil
            }
            .sheet(isPresented: isPresented) {
                if let bot, let runtime = shownRuntime {
                    WorksOnSheet(bot: bot, threadId: threadId, config: config, runtime: runtime)
                        .environmentObject(session)
                        .presentationDetents([.medium, .large])
                }
            }
    }

    private func ask() async {
        guard asks else { return }
        let answer = await session.configStatus()
        guard !Task.isCancelled, let answer else { return }
        config = answer
    }
}

/// The place a bot works now and the two changes a phone may make. It stays open after a change and shows the new place.
struct WorksOnSheet: View {
    let bot: Bot
    let threadId: String
    let config: ConfigStatus?
    let runtime: RuntimeBinding
    @EnvironmentObject private var session: Session
    @State private var changing = false
    @State private var refusal: WorksOnRefusal?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                Text("Where \(bot.name) works")
                    .font(.seira(17, .semibold))
                    .foregroundStyle(Color.seiraInk)
                    .accessibilityAddTraits(.isHeader)
                    .padding(.bottom, 8)
                if let row = shown {
                    current(row.place)
                    if row.offer.withoutComputer {
                        choice("Work without a computer", ownServer: false, disabled: row.working)
                    }
                    if row.offer.ownServer {
                        choice("Use your own server", ownServer: true, disabled: row.working)
                    }
                    notes(row)
                }
            }
            .padding(24)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(Color.seiraApp)
        .accessibilityIdentifier("works-on-sheet")
        // The sheet stays until the computer answered, so a refusal is seen.
        .interactiveDismissDisabled(changing)
        .onValueChange(of: shown?.place) { _ in refusal = nil }
        .onValueChange(of: shown?.working) { _ in refusal = nil }
    }

    private var shown: WorksOnRow? { session.worksOnRow(bot: bot, threadId: threadId, config: config) }

    private func current(_ place: WorksOnPlace) -> some View {
        HStack(spacing: 14) {
            Text(place.title)
                .font(.seira(16, .medium))
            Spacer(minLength: 0)
            Image(systemName: "checkmark")
                .font(.system(size: 15, weight: .semibold))
                .accessibilityHidden(true)
        }
        .foregroundStyle(Color.seiraInk)
        .frame(minHeight: 56)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isSelected)
        .accessibilityIdentifier("works-on-now")
    }

    private func choice(_ title: LocalizedStringKey, ownServer: Bool, disabled: Bool) -> some View {
        Button {
            Haptics.selection()
            change(ownServer: ownServer)
        } label: {
            Text(title)
                .font(.seira(16, .medium))
                .foregroundStyle(disabled || changing ? Color.seiraInk3 : Color.seiraInk)
                .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(disabled || changing)
        .accessibilityIdentifier(ownServer ? "works-on.own-server" : "works-on.off")
    }

    @ViewBuilder private func notes(_ row: WorksOnRow) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            switch refusal {
            case .forbidden: note(Text("Change this on the computer."), color: .seiraDangerText)
            case let .server(sentence): note(Text(verbatim: sentence), color: .seiraDangerText)
            case .failed: note(Text("Couldn't change where this bot works. Try again."), color: .seiraDangerText)
            case nil: EmptyView()
            }
            if row.working {
                note(Text("\(bot.name) is working. You can change where it works when it is done."))
            }
            if row.offer.withoutComputer || row.offer.ownServer {
                note(Text("This changes the bot, not only this chat."))
            }
            if row.canChange && row.keepsPlace {
                note(Text("This chat keeps the place that was chosen for it, except while the bot is off."))
            }
            note(Text("Other places are changed on the computer."))
        }
        .padding(.top, 8)
    }

    private func note(_ text: Text, color: Color = .seiraInk2) -> some View {
        text
            .font(.seira(13, .regular))
            .foregroundStyle(color)
            .fixedSize(horizontal: false, vertical: true)
    }

    private func change(ownServer: Bool) {
        guard !changing, session.isCurrent(runtime) else { return }
        changing = true
        refusal = nil
        Task {
            let outcome = await session.setWorksOn(botId: bot.id, ownServer: ownServer)
            changing = false
            if case let .refused(reason) = outcome { refusal = reason }
        }
    }
}
