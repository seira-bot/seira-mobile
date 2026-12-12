#if !targetEnvironment(macCatalyst)
import AppIntents

/// Puts Seira in the list of voice apps for the side button of the iPhone.
/// iOS offers that list only in Japan, and only to an app with the
/// `com.apple.developer.side-button-access.allow` entitlement.
@available(iOS 26.2, *)
@AppIntent(schema: .assistant.activate)
struct ActivateSeiraIntent {
    static let supportedModes: IntentModes = .foreground

    @MainActor
    func perform() async throws -> some IntentResult {
        AppRouter.shared.pending = .talk(confirmed: true)
        return .result()
    }
}
#endif
