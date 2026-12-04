import Foundation

/// `https://host/pair?email=<address>` or `https://host/pair`: an invitation
/// to sign in to a server with an email code. The link carries no secret.
public struct EmailSignInInvite: Equatable, Sendable {
    public let connection: Connection
    public let email: String?

    public init(connection: Connection, email: String?) {
        self.connection = connection
        self.email = email
    }

    public static func parse(_ url: URL) -> EmailSignInInvite? {
        guard let components = URLComponents(url: url, resolvingAgainstBaseURL: false),
              components.scheme?.lowercased() == "https",
              let host = components.host, !host.isEmpty,
              components.path == "/pair",
              components.fragment == nil
        else { return nil }
        var email: String?
        if components.query != nil {
            guard let items = components.queryItems,
                  items.count == 1, items[0].name == "email",
                  let value = items[0].value,
                  let valid = validEmail(value), valid == value
            else { return nil }
            email = valid
        }
        var origin = components
        origin.path = ""
        origin.query = nil
        guard let originString = origin.string,
              let connection = Connection.parse(originString)
        else { return nil }
        return EmailSignInInvite(connection: connection, email: email)
    }

    public static func validEmail(_ raw: String) -> String? {
        let text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard text.contains("@"), text.count <= 254,
              !text.unicodeScalars.contains(where: {
                  CharacterSet.whitespacesAndNewlines.contains($0) || CharacterSet.controlCharacters.contains($0)
              })
        else { return nil }
        return text
    }

    /// The 8 digits of an emailed code. Spaces and hyphens are allowed in
    /// what a person types; anything else makes the code invalid.
    public static func normalizedEmailCode(_ raw: String) -> String? {
        let stripped = raw.filter { $0 != " " && $0 != "-" }
        guard stripped.count == 8, stripped.allSatisfy({ $0.isASCII && $0.isNumber }) else { return nil }
        return stripped
    }
}

public extension Connection {
    /// The one route an email sign-in talks to: the first route a code
    /// pairing would try.
    var emailSignInRoute: Connection {
        pairingEndpoints.first.map { dialing($0) } ?? self
    }
}

public extension Connection {
    /// Email codes and the session they open never cross a cleartext route.
    var emailSignInRouteIsProtected: Bool {
        emailSignInRoute.activeEndpoint?.protectsCredentials == true
    }

    /// The host, plus the port when it is not the default for the scheme, as
    /// the sign-in email names the server.
    var emailSignInHost: String? {
        guard let endpoint = emailSignInRoute.activeEndpoint else { return nil }
        let host = endpoint.host.lowercased()
        let defaultPort = endpoint.isSecure ? 443 : 80
        return endpoint.port == defaultPort ? host : "\(host):\(endpoint.port)"
    }
}

extension CompanionClient {
    /// The server's descriptor when it offers email sign-in to an app, and
    /// `nil` when it does not or cannot be read in time.
    public static func emailSignInOffered(
        connection: Connection,
        timeout: TimeInterval = 5,
        session: URLSession = .shared
    ) async -> ServerEnvironment? {
        guard connection.activeEndpoint?.protectsCredentials == true else { return nil }
        let client = CompanionClient(connection: connection, token: nil, session: session, requestTimeout: timeout)
        guard let environment = try? await client.environment(followRedirects: false), environment.offersAppEmailSignIn else { return nil }
        return environment
    }

    /// Ask the server to email a code. The answer is the attempt token that
    /// binds the code to this app; keep it in memory only.
    public static func startEmailSignIn(
        connection: Connection,
        email: String,
        session: URLSession = .shared
    ) async throws -> String {
        try requireProtectedRoute(connection)
        let client = CompanionClient(connection: connection, token: nil, session: session)
        var request = try client.makeRequest(
            "POST",
            "/api/auth/email/start",
            body: ["email": email, "app": true]
        )
        request.timeoutInterval = 20
        let response = try await client.send(request, as: EmailStartResponse.self, followRedirects: false)
        guard let attempt = response.attempt, !attempt.isEmpty else {
            throw APIError.transport("The computer sent something this app couldn't read.")
        }
        return attempt
    }

    public static func verifyEmailSignIn(
        connection: Connection,
        email: String,
        code: String,
        attempt: String,
        label: String,
        session: URLSession = .shared
    ) async throws -> ServerPairResponse {
        try requireProtectedRoute(connection)
        let digits = code.filter { $0.isASCII && $0.isNumber }
        let client = CompanionClient(connection: connection, token: nil, session: session)
        var request = try client.makeRequest(
            "POST",
            "/api/auth/email/verify",
            body: ["email": email, "code": digits, "label": label, "app": true, "attempt": attempt]
        )
        request.timeoutInterval = 8
        return try await client.send(request, as: ServerPairResponse.self, followRedirects: false)
    }
}

private func requireProtectedRoute(_ connection: Connection) throws {
    guard connection.activeEndpoint?.protectsCredentials == true else {
        throw APIError.transport("Email sign-in needs a secure connection to the server.")
    }
}

private struct EmailStartResponse: Decodable {
    var attempt: String?
}
