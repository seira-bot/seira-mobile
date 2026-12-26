import CompanionCore
import UIKit

/// Push alerts for the closed app. The build setting `SEIRA_REMOTE_PUSH` turns them on. A build with `YES` also needs
/// the `aps-environment` entitlement, or Apple gives no token.
@MainActor
struct RemotePush {
    let registrar: PushRegistrar
    private let ask: @MainActor () -> Void
    private let giveBack: @MainActor () -> Void

    /// Set by `Session`. Gets the token each time Apple gives one.
    static var tokenHandler: ((PushToken) -> Void)?

    static var isOn: Bool { Bundle.main.object(forInfoDictionaryKey: "SeiraRemotePush") as? String == "YES" }

    init(
        registrar: PushRegistrar,
        ask: @escaping @MainActor () -> Void = { UIApplication.shared.registerForRemoteNotifications() },
        giveBack: @escaping @MainActor () -> Void = { UIApplication.shared.unregisterForRemoteNotifications() }
    ) {
        self.registrar = registrar
        self.ask = ask
        self.giveBack = giveBack
    }

    static func ofThisBuild() -> RemotePush {
        #if DEBUG
        let environment = PushEnvironment.sandbox
        #else
        let environment = PushEnvironment.production
        #endif
        return RemotePush(registrar: PushRegistrar(
            isOn: isOn, environment: environment, defaults: .standard, switches: { PushSwitches.stored }
        ))
    }

    /// Asks Apple for the token of this phone. Apple can give another one at any launch.
    func askForToken() {
        guard registrar.isOn else { return }
        ask()
    }

    /// No computer is left. A computer that could not be reached at its removal then has a dead token.
    func giveTokenBack() {
        guard registrar.isOn else { return }
        registrar.hold(nil)
        giveBack()
    }
}

extension PushSwitches {
    static var stored: PushSwitches {
        func isOn(_ key: String) -> Bool { UserDefaults.standard.object(forKey: key) as? Bool ?? true }
        return PushSwitches(approvals: isOn(PrefKey.notifyApprovals), updates: isOn(PrefKey.notifyUpdates))
    }
}

/// UIKit gives the push token only to an app delegate.
final class PushAppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data
    ) {
        guard let token = PushToken(deviceToken) else { return }
        RemotePush.tokenHandler?(token)
    }
}
