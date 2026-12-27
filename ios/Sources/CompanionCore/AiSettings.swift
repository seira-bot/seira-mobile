import Foundation

public enum AiProviderState: Hashable, Sendable {
    case ready, needsSignIn, notSetUp, off
}

/// A nil name means that the computer sent none that is safe to show.
public struct AiProvider: Hashable, Sendable {
    public let name: String?
    public let state: AiProviderState

    public init(name: String?, state: AiProviderState) {
        self.name = name
        self.state = state
    }
}

/// One AI in an ordered list. A nil `name` or `model` has no text that is safe to show.
public struct AiChoice: Hashable, Sendable {
    public let name: String?
    public let model: String?

    public init(name: String?, model: String?) {
        self.name = name
        self.model = model
    }
}

public enum AiPoolMode: String, Hashable, Sendable {
    case even, turns, inOrder
}

/// The services behind the helper models and image making. A nil `product` has a name in the language of the app.
public enum AiService: String, Hashable, Sendable {
    case jev, workersai, openrouter, gemini, openai, codex, xai, elevenlabs, custom
    case cloudPlan
    /// The computer sent an id that this app does not know.
    case other

    /// `cloudPlan` and `other` are not ids of the computer.
    init(id: String) {
        let known = AiService(rawValue: id)
        self = known == .cloudPlan ? .other : known ?? .other
    }

    public var product: String? {
        switch self {
        case .jev: return "TypeSafe Jev"
        case .workersai: return "Cloudflare Workers AI"
        case .openrouter: return "OpenRouter"
        case .gemini: return "Gemini"
        case .openai: return "OpenAI"
        case .codex: return "Codex"
        case .xai: return "Grok (xAI)"
        case .elevenlabs: return "ElevenLabs"
        case .custom, .cloudPlan, .other: return nil
        }
    }
}

public enum AiHelperState: Hashable, Sendable {
    case notSetUp, on, off
}

/// `backupOnly` means that the backup provider makes the images, because the base one has no key.
public enum AiImagesState: Hashable, Sendable {
    case notSetUp, ready, backupOnly
}

/// How detailed the images of a model that takes a detail level are.
public enum AiImageDetail: String, Hashable, Sendable {
    case low, medium, high
}

/// A nil `service` means that the person set none. A nil `model` has no text that is safe to show.
public struct AiImageChoice: Hashable, Sendable {
    public let service: AiService?
    public let model: String?

    public init(service: AiService?, model: String?) {
        self.service = service
        self.model = model
    }
}

/// What the phone shows of the desktop's AI page. Nil means that the computer did not send the value,
/// or sent a shape that this app does not know: its row stays hidden.
///
/// Security invariant: `GET /api/instances` and `GET /api/config` can hold a part of a key, an email, a
/// base URL, an account id, a sign-in link and a path. `AiConfigAnswer` and `AiInstancesAnswer` decode
/// only the named fields, and every text goes through `AiSettingsText`, so none of those can reach this
/// type.
public struct AiSettings: Hashable, Sendable {
    public var providers: [AiProvider] = []
    public var pool: Bool?
    public var poolMode: AiPoolMode?
    public var poolMembers: [AiChoice]?
    public var continueAfterLimit: Bool?
    public var savedResets: Bool?
    /// How many saved resets the bots always leave. Nil while `savedResets` is not on.
    public var savedResetsKept: Int?
    public var recovery: Bool?
    /// In the order that they are tried. Nil while `recovery` is not on.
    public var backups: [AiChoice]?
    public var accountRotation: Bool?
    public var helpers: AiHelperState?
    /// The service that decides now. Nil while `helpers` is not set up.
    public var helperService: AiService?
    /// As it takes effect: false while `helpers` is not on.
    public var roomRouting: Bool?
    public var images: AiImagesState?
    public var imagePrimary: AiImageChoice?
    public var imageFallback: AiImageChoice?
    public var imagesPerTurn: Int?
    /// Nil while no image provider uses a model that takes a detail level.
    public var imageDetail: AiImageDetail?

    public init() {}

    init(config: AiConfigAnswer, instances: AiInstancesAnswer) {
        let listed = instances.listed ?? []
        let turnedOff = instances.turnedOff
        var known: [String: AiInstancesAnswer.Entry] = [:]
        for entry in listed + turnedOff where known[entry.id] == nil { known[entry.id] = entry }

        func choices(_ selections: [AiConfigAnswer.Selection]?) -> [AiChoice]? {
            selections?.map { selection in
                let entry = known[selection.instanceId]
                let label = entry?.models.first { $0.id == selection.model }?.label
                return AiChoice(
                    name: entry?.name,
                    model: AiSettingsText.safe(label) ?? AiSettingsText.safe(selection.model)
                )
            }
        }

        providers = Self.providers(listed: listed, turnedOff: turnedOff)
        pool = config.pool
        if pool == true {
            poolMode = config.poolMode
            poolMembers = choices(config.poolMembers)
        }
        continueAfterLimit = config.continueAfterLimit
        // The desktop shows saved resets only where Codex is in its list.
        if instances.listed == nil || instances.hasCodex {
            savedResets = config.savedResets
            if savedResets == true { savedResetsKept = config.savedResetsKept }
        }
        // The desktop from the Mac App Store has none of the settings from the backup model on.
        if !config.macAppStore {
            recovery = config.recovery
            if recovery == true { backups = choices(config.backups) }
            accountRotation = config.accountRotation
            helpers = config.helpers
            helperService = config.helperService
            roomRouting = config.roomRouting
            images = config.images
            imagePrimary = config.imagePrimary
            imageFallback = config.imageFallback
            imagesPerTurn = config.imagesPerTurn
            imageDetail = config.imageDetail
        }
    }

    public var isEmpty: Bool { self == AiSettings() }

    /// The desktop's order: the AIs that are ready or take a sign-in, the other ones, then those turned off.
    private static func providers(
        listed: [AiInstancesAnswer.Entry], turnedOff: [AiInstancesAnswer.Entry]
    ) -> [AiProvider] {
        var featured: [AiProvider] = []
        var others: [AiProvider] = []
        for entry in listed {
            guard let state = entry.state else { continue }
            let provider = AiProvider(name: entry.name, state: state)
            if state == .ready || entry.takesSignIn { featured.append(provider) } else { others.append(provider) }
        }
        return featured + others + turnedOff.map { AiProvider(name: $0.name, state: .off) }
    }
}

private extension KeyedDecodingContainer {
    /// Nil for an absent value and for an unknown shape.
    func lenient<T: Decodable>(_ type: T.Type, _ key: Key) -> T? {
        try? decode(type, forKey: key)
    }

    func text(_ key: Key) -> String? {
        guard let text = lenient(String.self, key),
              !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        else { return nil }
        return text
    }

    /// Whether the computer sent something other than null.
    func sends(_ key: Key) -> Bool {
        guard contains(key) else { return false }
        return (try? decodeNil(forKey: key)) != true
    }

    func whole(_ key: Key, in range: ClosedRange<Double>) -> Int? {
        guard let number = lenient(Double.self, key), range.contains(number), number == number.rounded()
        else { return nil }
        return Int(number)
    }

    func object<Nested: CodingKey>(_ key: Key, _ keys: Nested.Type) -> KeyedDecodingContainer<Nested>? {
        try? nestedContainer(keyedBy: keys, forKey: key)
    }
}

/// The part of `GET /api/config` that the AI page may read.
struct AiConfigAnswer: Decodable {
    struct Selection: Decodable {
        let instanceId: String
        let model: String

        private enum CodingKeys: String, CodingKey {
            case instanceId, model
        }

        init(from decoder: Decoder) throws {
            let values = try decoder.container(keyedBy: CodingKeys.self)
            guard let instanceId = values.text(.instanceId), let model = values.text(.model) else {
                throw DecodingError.dataCorrupted(
                    DecodingError.Context(codingPath: decoder.codingPath, debugDescription: "No model selection")
                )
            }
            self.instanceId = instanceId
            self.model = model
        }
    }

    let macAppStore: Bool
    let pool: Bool?
    let poolMode: AiPoolMode?
    /// Nil when one entry has an unknown shape, because the order would be wrong.
    let poolMembers: [Selection]?
    let continueAfterLimit: Bool?
    let savedResets: Bool?
    let savedResetsKept: Int?
    let recovery: Bool?
    let backups: [Selection]?
    let accountRotation: Bool?
    let helpers: AiHelperState?
    let helperService: AiService?
    let roomRouting: Bool?
    let images: AiImagesState?
    let imagePrimary: AiImageChoice?
    let imageFallback: AiImageChoice?
    let imagesPerTurn: Int?
    let imageDetail: AiImageDetail?

    private enum CodingKeys: String, CodingKey {
        case macAppStore, aiPool, continueAfterLimit, savedCodexResets
        case automaticRecovery, automaticRecoveryLaterBackups, accountRotation
        case decider, imageGen
    }

    private enum PoolKeys: String, CodingKey { case enabled, mode, members }
    private enum SwitchKeys: String, CodingKey { case enabled }
    private enum ResetKeys: String, CodingKey { case enabled, keep }
    private enum RecoveryKeys: String, CodingKey { case enabled, backup }
    private enum RotationKeys: String, CodingKey { case enabled, accepted }
    private enum DeciderKeys: String, CodingKey { case configured, enabled, provider, included, jobs }
    private enum JobKeys: String, CodingKey { case roomRouting }
    private enum ImageKeys: String, CodingKey { case ready, primary, fallback, maxPerTurn, complexity }
    private enum ImageChoiceKeys: String, CodingKey { case provider, model, configured }

    /// The version of the desktop's rotation warning that this app knows.
    private static let rotationWarning = 1.0

    init(from decoder: Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        macAppStore = values.lenient(Bool.self, .macAppStore) == true
        let sharing = values.object(.aiPool, PoolKeys.self)
        pool = sharing?.lenient(Bool.self, .enabled)
        poolMode = sharing?.text(.mode).flatMap(AiPoolMode.init(rawValue:))
        poolMembers = sharing?.lenient([Selection].self, .members)
        continueAfterLimit = values.object(.continueAfterLimit, SwitchKeys.self)?.lenient(Bool.self, .enabled)
        let resets = values.object(.savedCodexResets, ResetKeys.self)
        savedResets = resets?.lenient(Bool.self, .enabled)
        savedResetsKept = resets.flatMap(Self.kept)
        recovery = values.object(.automaticRecovery, RecoveryKeys.self)?.lenient(Bool.self, .enabled)
        backups = Self.backups(values)
        accountRotation = values.object(.accountRotation, RotationKeys.self).flatMap(Self.rotation)
        let decider = values.object(.decider, DeciderKeys.self)
        let helpers = decider.flatMap(Self.helpers)
        self.helpers = helpers
        helperService = decider.flatMap(Self.helperService)
        let routing = decider?.object(.jobs, JobKeys.self)?.lenient(Bool.self, .roomRouting)
        roomRouting = routing == true ? helpers.map { $0 == .on } : routing
        let images = values.object(.imageGen, ImageKeys.self)
        self.images = images.flatMap(Self.imagesState)
        let primary = images.flatMap { Self.imageChoice($0, .primary) }
        let fallback = images.flatMap(Self.imageFallback)
        imagePrimary = primary
        imageFallback = fallback
        let takesDetail = [primary, fallback].contains { Self.takesDetail($0) }
        imageDetail = takesDetail ? images.flatMap(Self.imageDetail) : nil
        imagesPerTurn = images?.whole(.maxPerTurn, in: 1...100)
    }

    private static func helpers(_ decider: KeyedDecodingContainer<DeciderKeys>) -> AiHelperState? {
        guard let configured = decider.lenient(Bool.self, .configured) else { return nil }
        guard configured else { return .notSetUp }
        return decider.lenient(Bool.self, .enabled).map { $0 ? .on : .off }
    }

    /// Without a key the computer sends a default that nobody picked, so the service shows only once it is set up.
    private static func helperService(_ decider: KeyedDecodingContainer<DeciderKeys>) -> AiService? {
        guard decider.lenient(Bool.self, .configured) == true else { return nil }
        let included = decider.lenient(Bool.self, .included)
        if included == nil, decider.sends(.included) { return nil }
        // The Cloud plan decides through a provider that the person has no account with.
        return included == true ? .cloudPlan : decider.text(.provider).map(AiService.init(id:))
    }

    private static func imagesState(_ images: KeyedDecodingContainer<ImageKeys>) -> AiImagesState? {
        guard let ready = images.lenient(Bool.self, .ready) else { return nil }
        guard ready else { return .notSetUp }
        let base = images.object(.primary, ImageChoiceKeys.self)?.lenient(Bool.self, .configured)
        return base == false ? .backupOnly : .ready
    }

    /// Only the GPT-Image-2.6 models of OpenAI take a detail level.
    private static func takesDetail(_ choice: AiImageChoice?) -> Bool {
        guard let choice, choice.service == .openai, let model = choice.model else { return false }
        return model.hasPrefix("gpt-image-2.6-")
    }

    /// The computer leaves the level out until a person picks one, and then uses the highest.
    private static func imageDetail(_ images: KeyedDecodingContainer<ImageKeys>) -> AiImageDetail? {
        guard images.sends(.complexity) else { return .high }
        return images.text(.complexity).flatMap(AiImageDetail.init(rawValue:))
    }

    private static func imageFallback(_ images: KeyedDecodingContainer<ImageKeys>) -> AiImageChoice? {
        guard images.contains(.fallback) else { return nil }
        guard images.sends(.fallback) else { return AiImageChoice(service: nil, model: nil) }
        return imageChoice(images, .fallback)
    }

    /// A custom model can name a private server, and so can that of a service that this app does not know.
    private static func imageChoice(
        _ images: KeyedDecodingContainer<ImageKeys>, _ key: ImageKeys
    ) -> AiImageChoice? {
        guard let choice = images.object(key, ImageChoiceKeys.self), let id = choice.text(.provider) else { return nil }
        let service = AiService(id: id)
        let model = service.product == nil ? nil : AiSettingsText.safe(choice.text(.model))
        return AiImageChoice(service: service, model: model)
    }

    private static func kept(_ resets: KeyedDecodingContainer<ResetKeys>) -> Int? {
        guard resets.sends(.keep) else { return 0 }
        return resets.whole(.keep, in: 0...100)
    }

    private static func backups(_ values: KeyedDecodingContainer<CodingKeys>) -> [Selection]? {
        guard let recovery = values.object(.automaticRecovery, RecoveryKeys.self) else { return nil }
        guard recovery.sends(.backup) else { return [] }
        guard let first = recovery.lenient(Selection.self, .backup) else { return nil }
        guard values.sends(.automaticRecoveryLaterBackups) else { return [first] }
        guard let later = values.lenient([Selection].self, .automaticRecoveryLaterBackups) else { return nil }
        return [first] + later
    }

    /// As on the desktop, it is on only after the person agreed to the warning. Another version of it is unknown here.
    private static func rotation(_ rotation: KeyedDecodingContainer<RotationKeys>) -> Bool? {
        guard let enabled = rotation.lenient(Bool.self, .enabled) else { return nil }
        guard enabled, rotation.sends(.accepted) else { return false }
        return rotation.lenient(Double.self, .accepted) == rotationWarning ? true : nil
    }
}

/// The part of `GET /api/instances` that the AI page may read.
struct AiInstancesAnswer: Decodable {
    struct Model: Decodable {
        let id: String?
        let label: String?

        private enum CodingKeys: String, CodingKey { case id, label }

        init(from decoder: Decoder) throws {
            let values = try decoder.container(keyedBy: CodingKeys.self)
            id = values.text(.id)
            label = values.text(.label)
        }
    }

    struct Entry: Decodable {
        let id: String
        /// Nil when the computer sends no name that is safe to show.
        let name: String?
        /// Nil for a state that this app does not know.
        let state: AiProviderState?
        let takesSignIn: Bool
        let models: [Model]

        private enum CodingKeys: String, CodingKey {
            case instanceId, driverKind, displayName, access, authentication, snapshot, models
        }

        private enum SnapshotKeys: String, CodingKey { case state, authenticated }
        private enum ModelKeys: String, CodingKey { case options }
        /// Only whether the object is there matters. Nothing in it is read.
        private enum AuthenticationKeys: String, CodingKey { case method }

        init(from decoder: Decoder) throws {
            let values = try decoder.container(keyedBy: CodingKeys.self)
            guard let id = values.text(.instanceId) else {
                throw DecodingError.dataCorruptedError(forKey: .instanceId, in: values, debugDescription: "No id")
            }
            self.id = id
            let driver = values.text(.driverKind)
            name = AiSettingsText.safeName(values.text(.displayName)) ?? driver.flatMap { Self.productNames[$0] }
            state = Self.state(
                values.object(.snapshot, SnapshotKeys.self), driver: driver, custom: values.text(.access) == "custom"
            )
            takesSignIn = values.object(.authentication, AuthenticationKeys.self) != nil
            let options = values.object(.models, ModelKeys.self)?.lenient([Lossy<Model>].self, .options)
            models = options?.compactMap(\.value) ?? []
        }

        private static func state(
            _ snapshot: KeyedDecodingContainer<SnapshotKeys>?, driver: String?, custom: Bool
        ) -> AiProviderState? {
            guard let snapshot else { return nil }
            let signedIn = snapshot.lenient(Bool.self, .authenticated)
            if signedIn == nil, snapshot.sends(.authenticated) { return nil }
            switch snapshot.text(.state) {
            case "unavailable":
                return .notSetUp
            case "available":
                // Cline is ready only after it says that it is signed in.
                if signedIn == nil, driver == "clineAgent" { return .notSetUp }
                // A custom endpoint brings its own credential, so its sign-in state does not count.
                return signedIn == false && !custom ? .needsSignIn : .ready
            default:
                return nil
            }
        }

        private static let productNames = [
            "claudeAgent": "Claude",
            "codex": "Codex",
            "antigravityAgent": "Google Gemini (Antigravity)",
            "grokAgent": "Grok",
            "cursorAgent": "Cursor",
            "copilotAgent": "GitHub Copilot",
            "commandCodeAgent": "Command Code",
            "opencodeGo": "OpenCode",
        ]
    }

    private struct Driver: Decodable {
        let driverKind: String?

        private enum CodingKeys: String, CodingKey { case driverKind }

        init(from decoder: Decoder) throws {
            driverKind = try decoder.container(keyedBy: CodingKeys.self).text(.driverKind)
        }
    }

    /// Nil when the computer sends no list.
    let listed: [Entry]?
    let hasCodex: Bool
    let turnedOff: [Entry]

    private enum CodingKeys: String, CodingKey { case instances, hidden }

    init(from decoder: Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        listed = values.lenient([Lossy<Entry>].self, .instances)?.compactMap(\.value)
        let drivers = values.lenient([Lossy<Driver>].self, .instances) ?? []
        hasCodex = drivers.contains { $0.value?.driverKind == "codex" }
        turnedOff = values.lenient([Lossy<Entry>].self, .hidden)?.compactMap(\.value) ?? []
    }
}

/// A person types the name of an account or an endpoint, and a local model can be named by its file. Such a
/// text can hold an email, an address, a path or a part of a key: then none of it is shown.
enum AiSettingsText {
    private static let maxLength = 120

    private static let privateText = [
        // An email. A model id such as claude@20250514 is none.
        #"\S@\S*[A-Za-z]"#,
        // A URL, a host with a port, an IP address, or a host name.
        #"://"#,
        #"\S:\d{2,5}(?!\w)"#,
        #"\d{1,3}(\.\d{1,3}){3}"#,
        #"([\w-]+\.){2,}[A-Za-z]{2,}(?![\w-])"#,
        #"\w\.(com|net|org|io|local|lan|internal)(?![\w-])"#,
        // An absolute path.
        #"(^|[^\w])(~?/\w|[A-Za-z]:/)"#,
        #"\\"#,
        // A key, or the end of one after dots.
        #"\b(sk|rk|xai|gsk|csk|hf|pplx|ghp|gho|npm)[-_]\w[\w-]{7,}"#,
        #"\bAIza[\w-]{10,}"#,
        #"(…|\.{3}|[•*]{2,})\s*\w{4}(?!\w)"#,
    ]

    /// A computer names an AI with an address of its own after the host in that address.
    private static let hostName =
        #"^(localhost|[\w-]+(\.[\w-]+)*\.[a-z][\w-]*\.?|\[?[\da-f:.]*:[\da-f:.]*:[\da-f:.]*(%\w+)?\]?)$"#

    /// The name of an AI. A model can have the form of a host name, so `safe` lets one pass.
    static func safeName(_ text: String?) -> String? {
        guard let shown = safe(text),
              shown.range(of: hostName, options: [.regularExpression, .caseInsensitive]) == nil
        else { return nil }
        return shown
    }

    static func safe(_ text: String?) -> String? {
        let shown = text?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard !shown.isEmpty, shown.utf16.count <= maxLength,
              !shown.unicodeScalars.contains(where: { $0.properties.generalCategory == .control })
        else { return nil }
        let isPrivate = privateText.contains { pattern in
            shown.range(of: pattern, options: [.regularExpression, .caseInsensitive]) != nil
        }
        return isPrivate ? nil : shown
    }
}

extension CompanionClient {
    public func aiSettings() async throws -> AiSettings {
        async let config = uncached("/api/config", as: AiConfigAnswer.self)
        async let instances = uncached("/api/instances", as: AiInstancesAnswer.self)
        return AiSettings(config: try await config, instances: try await instances)
    }

    /// Both answers can hold private values, so neither may enter the shared HTTP cache.
    private func uncached<T: Decodable>(_ path: String, as type: T.Type) async throws -> T {
        var request = try makeRequest("GET", path)
        request.cachePolicy = .reloadIgnoringLocalCacheData
        let transport = privateReportSession()
        defer { transport.invalidateAndCancel() }
        let answer: (data: Data, response: URLResponse)
        do {
            answer = try await transport.data(for: request, delegate: RejectRedirects())
        } catch {
            throw APIError.transport(error.localizedDescription)
        }
        try Self.check(answer.response, answer.data)
        do {
            return try JSONDecoder().decode(type, from: answer.data)
        } catch {
            throw APIError.transport("The computer sent something this app couldn't read.")
        }
    }
}
