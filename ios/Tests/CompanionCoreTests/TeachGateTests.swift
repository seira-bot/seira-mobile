import Foundation
import XCTest
@testable import CompanionCore

final class TeachGateTests: XCTestCase {
    private func instance(_ id: String, agents: Bool?) throws -> Instance {
        let capabilities = agents.map { #","capabilities":{"agentsMcp":"# + ($0 ? "true" : "false") + "}" } ?? ""
        let json = #"{"instanceId":""# + id + #"","driverKind":"claudeAgent","snapshot":{"state":"available","authenticated":true},"models":{"default":"m","options":[]}"# + capabilities + "}"
        return try JSONDecoder().decode(Instance.self, from: Data(json.utf8))
    }

    private func config(_ json: String) throws -> ConfigStatus {
        try JSONDecoder().decode(ConfigStatus.self, from: Data(json.utf8))
    }

    func testTeachNeedsAnEngineThatRunsAgents() throws {
        let instances = [try instance("claude", agents: true), try instance("plain", agents: nil)]
        XCTAssertTrue(TeachGate.allows(config: nil, instances: instances, instanceIds: ["claude"]))
        XCTAssertFalse(TeachGate.allows(config: nil, instances: instances, instanceIds: ["plain"]))
        XCTAssertFalse(TeachGate.allows(config: try config(#"{"features":{"skillAuthoring":false}}"#), instances: instances, instanceIds: ["claude"]))
    }
}
