#if DEBUG
import CompanionCore
import Foundation
import os

/// Two made-up servers for `-department-delete-preview`. The app starts on the old one, which declares Research.
/// The first DELETE is held and moves the app to the new one, which declares Research and Archive. The next DELETE
/// first answers the held request with 401 and then removes Research from the new one. The Darwin notification
/// `accessRemoved` takes the admin scope away. Every request is intercepted, so no computer is reached.
@MainActor
enum DepartmentDeletePreview {
    private static let accessRemoved = "bot.seira.preview.admin-access-removed"
    private static weak var session: Session?

    static func start(_ session: Session) {
        self.session = session
        serve(name: "Old server", token: DepartmentDeletePreviewProtocol.oldToken, departments: ["Research"])
        DepartmentDeletePreviewProtocol.onHeldDelete = {
            serve(name: "New server", token: DepartmentDeletePreviewProtocol.newToken, departments: ["Research", "Archive"])
        }
        CFNotificationCenterAddObserver(
            CFNotificationCenterGetDarwinNotifyCenter(), nil,
            { _, _, _, _, _ in Task { @MainActor in DepartmentDeletePreview.removeAdminScope() } },
            accessRemoved as CFString, nil, .deliverImmediately
        )
    }

    private static func removeAdminScope() {
        session?.setServerScopesForTesting(["client"])
    }

    private static func serve(name: String, token: String, departments: [String]) {
        guard let session else { return }
        let server = Connection(
            id: token, name: name, host: "preview.invalid", port: 8799,
            serverEnvironmentId: token, serverScopes: ["admin"]
        )
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [DepartmentDeletePreviewProtocol.self]
        var state = session.state
        state.setDeclaredSections(departments)
        session.adoptRuntimeForTesting(
            connection: server,
            client: CompanionClient(connection: server, token: token, session: URLSession(configuration: config)),
            state: state
        )
    }
}

final class DepartmentDeletePreviewProtocol: URLProtocol {
    static let oldToken = "department-fixture-old"
    static let newToken = "department-fixture-new"
    @MainActor static var onHeldDelete: (() -> Void)?
    private static let held = OSAllocatedUnfairLock<DepartmentDeletePreviewProtocol?>(uncheckedState: nil)

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        guard request.httpMethod == "DELETE", request.url?.path == "/api/sidebar-sections" else {
            answer(404, ["error": "not in the offline fixture"])
            return
        }
        let url = request.url.flatMap { URLComponents(url: $0, resolvingAgainstBaseURL: false) }
        guard url?.queryItems?.first(where: { $0.name == "section" })?.value == "Research" else {
            answer(400, ["error": "the request names another department"])
            return
        }
        if request.value(forHTTPHeaderField: "Authorization") == "Bearer \(Self.oldToken)" {
            Self.held.withLockUnchecked { $0 = self }
            Task { @MainActor in Self.onHeldDelete?() }
            return
        }
        // Without a held request this answers with a failure, so the test cannot pass on two separate requests.
        guard let old = Self.held.withLockUnchecked({ $0 }) else {
            answer(500, ["error": "the old request is not running"])
            return
        }
        old.answer(401, ["error": "old server revoked"])
        DispatchQueue.global().asyncAfter(deadline: .now() + 1) { [self] in
            answer(200, ["sections": ["Archive"]])
        }
    }

    override func stopLoading() {
        Self.held.withLockUnchecked { if $0 === self { $0 = nil } }
    }

    private func answer(_ status: Int, _ body: [String: Any]) {
        let response = HTTPURLResponse(
            url: request.url!, statusCode: status, httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: (try? JSONSerialization.data(withJSONObject: body)) ?? Data())
        client?.urlProtocolDidFinishLoading(self)
    }
}
#endif
