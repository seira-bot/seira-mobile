import CompanionCore
import SwiftUI

/// A bot asking the person to sign in to a website. Done tells the bot that
/// the person signed in. Cancel tells it that the person will not. A failed
/// answer shows its error and leaves the card answerable.
struct SignInCardView: View {
    let message: Message
    let card: SignInRequestCardData
    let context: TranscriptRowContext
    let actions: TranscriptActions
    @State private var pending: SignInChoice?
    @State private var localError: String?

    private var tint: Color { SeiraPalette.color(message.from?.color ?? context.color) }
    private var botName: String { message.from?.name ?? context.name }
    private var shownError: String? { localError ?? card.error }

    @ViewBuilder
    var body: some View {
        if let closedText {
            closedLine(closedText)
        } else if let outcome = card.outcome {
            settled(outcome)
        } else {
            asking
        }
    }

    private var closedText: String? {
        if card.answeredInChat == true { return String(localized: "\(card.site) · You answered in the chat") }
        if card.superseded == true { return String(localized: "\(card.site) · Replaced by a newer request") }
        if card.stopped == true, card.outcome == nil { return String(localized: "\(card.site) · Stopped") }
        return nil
    }

    private func closedLine(_ text: String) -> some View {
        Text(text)
            .font(.system(size: 14))
            .foregroundStyle(Color.secondary)
            .padding(.horizontal, 4)
            .frame(maxWidth: .infinity, alignment: .leading)
            .fixedSize(horizontal: false, vertical: true)
    }

    // MARK: Answered

    private func settled(_ outcome: SignInRequestCardData.Outcome) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            closedLine("\(settledText(outcome)) · \(followUpText)")
            if canRetry { retryButton(outcome) }
            errorLabel
        }
    }

    private var canRetry: Bool {
        card.resumed != true && card.stopped != true && shownError != nil
    }

    private func settledText(_ outcome: SignInRequestCardData.Outcome) -> String {
        if let saved = card.savedLogin { return String(localized: "Login saved for \(saved)") }
        switch outcome {
        case .done: return String(localized: "Signed in to \(card.site)")
        case .cancelled: return String(localized: "Sign-in to \(card.site) declined")
        }
    }

    private var followUpText: String {
        if card.resumed == true { return String(localized: "\(botName) is continuing") }
        if card.stopped == true { return String(localized: "Stopped") }
        if shownError != nil { return String(localized: "Resuming failed") }
        return String(localized: "Waiting to resume")
    }

    private func retryButton(_ outcome: SignInRequestCardData.Outcome) -> some View {
        Button {
            Haptics.selection()
            answer(SignInChoice(repeating: outcome))
        } label: {
            Text("Try again")
                .font(.system(size: 14, weight: .semibold))
                .foregroundStyle(tint)
                .padding(.horizontal, 4)
                .frame(minHeight: 44, alignment: .leading)
        }
        .buttonStyle(.plain)
        .disabled(pending != nil)
    }

    // MARK: Asking

    private var asking: some View {
        VStack(alignment: .leading, spacing: 12) {
            heading
            details
            errorLabel
            buttons
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: 22, style: .continuous)
                .fill(Color.secondary.opacity(0.09))
        )
        .overlay {
            RoundedRectangle(cornerRadius: 22, style: .continuous)
                .strokeBorder(tint.opacity(0.65), lineWidth: 1.25)
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(accessibilityText)
        .modifier(SignInSpokenError(text: shownError))
    }

    private var accessibilityText: String {
        String(localized: "Sign-in request from \(botName) for \(card.site)")
    }

    private var heading: some View {
        HStack(alignment: .top, spacing: 11) {
            Image(systemName: "person.crop.circle.badge.checkmark")
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(tint)
                .frame(width: 38, height: 38)
                .background(tint.opacity(0.13), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
            VStack(alignment: .leading, spacing: 3) {
                Text("Sign in needed")
                    .font(.system(size: 12.5))
                    .foregroundStyle(Color.secondary)
                Text(card.site)
                    .font(.system(size: 16, weight: .semibold))
            }
            Spacer(minLength: 0)
        }
    }

    @ViewBuilder
    private var details: some View {
        if let reason = trimmedReason {
            detailLine(String(localized: "“\(reason)” — \(botName)"))
        }
        detailLine(whereText)
        Text("You type the password into the page yourself. Seira never sees it.")
            .font(.system(size: 12.5))
            .foregroundStyle(Color.secondary)
            .fixedSize(horizontal: false, vertical: true)
    }

    private var trimmedReason: String? {
        let reason = card.reason?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return reason.isEmpty ? nil : reason
    }

    private var whereText: String {
        switch card.signInPlace {
        case .browser: return String(localized: "Sign in using \(botName)’s built-in browser.")
        case .vm: return String(localized: "Sign in on the private desktop \(botName) works on.")
        case .cloud: return String(localized: "Sign in on the cloud desktop \(botName) works on.")
        case .local:
            return String(localized: "Sign in on the computer Seira runs on, in the browser \(botName) is using.")
        }
    }

    private func detailLine(_ text: String) -> some View {
        Text(text)
            .font(.system(size: 14.5))
            .foregroundStyle(Color.secondary)
            .fixedSize(horizontal: false, vertical: true)
    }

    @ViewBuilder
    private var errorLabel: some View {
        if let text = shownError, !text.isEmpty {
            Label(text, systemImage: "exclamationmark.triangle.fill")
                .font(.system(size: 12.5))
                .foregroundStyle(.red)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private var buttons: some View {
        HStack(spacing: 10) {
            answerButton("Cancel", choice: .cancel, filled: false)
            answerButton("Done", choice: .done, filled: true)
        }
    }

    private func answerButton(_ title: LocalizedStringKey, choice: SignInChoice, filled: Bool) -> some View {
        Button {
            Haptics.selection()
            answer(choice)
        } label: {
            Text(title)
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(filled ? Color.white : tint)
                .frame(maxWidth: .infinity)
                .frame(height: 40)
                .background(Capsule().fill(filled ? tint : Color.clear))
                .overlay(Capsule().stroke(tint, lineWidth: filled ? 0 : 1))
        }
        .buttonStyle(.plain)
        .disabled(pending != nil)
    }

    private func answer(_ choice: SignInChoice) {
        guard pending == nil else { return }
        pending = choice
        localError = nil
        Task { @MainActor in
            localError = await actions.answerSignIn(message, choice: choice)
            pending = nil
        }
    }
}

/// VoiceOver announces a failed answer when it appears.
private struct SignInSpokenError: ViewModifier {
    let text: String?

    func body(content: Content) -> some View {
        content.onValueChangePair(of: text) { _, new in
            guard let new, !new.isEmpty else { return }
            UIAccessibility.post(notification: .announcement, argument: new)
        }
    }
}
