import Foundation
import XCTest
@testable import CompanionCore

final class DesktopSettingsTests: XCTestCase {
    private func decode(_ body: String) throws -> ConfigStatus {
        try JSONDecoder().decode(ConfigStatus.self, from: Data(body.utf8))
    }

    private func settings(_ body: String) throws -> DesktopSettings {
        DesktopSettings(try decode(body))
    }

    private func captured(_ name: String) throws -> DesktopSettings {
        let url = try XCTUnwrap(
            Bundle.module.url(forResource: name, withExtension: "json", subdirectory: "Fixtures")
                ?? Bundle.module.url(forResource: name, withExtension: "json")
        )
        return DesktopSettings(try JSONDecoder().decode(ConfigStatus.self, from: Data(contentsOf: url)))
    }

    private func notice(on: Bool, _ engine: String) throws -> BrowserNotice? {
        try settings(#"{"features":{"browser":\#(on)},"browserEngine":\#(engine)}"#).browserNotice
    }

    func testAFullAnswerFillsEveryRow() throws {
        let full = try settings(#"""
        {"features":{"browser":true,"savedSteps":false,"savedStepsHere":true},
         "browserEngine":{"kind":"engine","myChrome":true,"engine":"chrome"},
         "browserProfiles":[{"id":"work","name":"Work"},{"id":"home","name":"Home","browser":"chrome"}],
         "localVm":{"mode":"per-bot","maxInstances":4},"vps":{"configured":true},"box":{"configured":false}}
        """#)
        var expected = DesktopSettings()
        expected.builtInBrowser = true
        expected.privateDesktops = .perBot
        expected.ownServers = true
        expected.cloudVm = false
        expected.browserProfiles = ["Work", "Home"]
        expected.savedSteps = false
        XCTAssertEqual(full, expected)
        XCTAssertFalse(full.isEmpty)
    }

    func testTheCapturedAnswerHasNoCloudVmAndNoSavedStepsOffAMac() throws {
        var expected = DesktopSettings()
        expected.builtInBrowser = true
        expected.privateDesktops = .shared
        expected.ownServers = false
        expected.browserProfiles = []
        XCTAssertEqual(try captured("config-desktop-settings"), expected)
    }

    func testAnOlderAnswerHidesWhatItDoesNotSend() throws {
        var expected = DesktopSettings()
        expected.privateDesktops = .shared
        expected.ownServers = false
        expected.cloudVm = false
        XCTAssertEqual(try captured("config"), expected)
        XCTAssertTrue(try settings("{}").isEmpty)
        XCTAssertTrue(try settings(#"{"features":{"skillAuthoring":true}}"#).isEmpty)
    }

    func testAnUnknownShapeHidesItsRowAndKeepsTheConfig() throws {
        let shapes = ["null", "3", #""on""#, "[1]", #"{"later":true}"#, #"[{"id":"work"}]"#, #"[{"name":4}]"#]
        for shape in shapes {
            let features = #"{"skillAuthoring":false,"browser":\#(shape),"savedSteps":\#(shape),"savedStepsHere":\#(shape)}"#
            let config = try decode(
                #"{"features":\#(features),"browserEngine":\#(shape),"browserProfiles":\#(shape),"#
                    + #""localVm":\#(shape),"cloudHome":\#(shape)}"#
            )
            XCTAssertEqual(config.features?.skillAuthoring, false, shape)
            XCTAssertTrue(DesktopSettings(config).isEmpty, shape)
        }
        XCTAssertNil(try settings(#"{"localVm":{"mode":"later"}}"#).privateDesktops)
        XCTAssertNil(try settings(#"{"browserProfiles":[{"name":"Work"},{"id":"home"}]}"#).browserProfiles)
        XCTAssertNil(try settings(#"{"features":{"savedSteps":"on","savedStepsHere":true}}"#).savedSteps)
    }

    func testTheBrowserNoticeSaysWhyTheBrowserDoesNotRun() throws {
        let installable = #"{"kind":"unavailable","installable":true}"#
        XCTAssertEqual(try notice(on: true, installable), .installsFirst)
        XCTAssertEqual(try notice(on: false, installable), .notInstalled)
        for engine in [#"{"kind":"unavailable","installable":false}"#, #"{"kind":"unavailable"}"#] {
            XCTAssertEqual(try notice(on: true, engine), .unavailable)
        }
        XCTAssertNil(try notice(on: false, #"{"kind":"engine"}"#))
        XCTAssertNil(try notice(on: true, #"{"kind":"later","installable":true}"#))
    }

    func testRowsThatTheDesktopHidesStayHidden() throws {
        XCTAssertNil(try settings(#"{"localVm":{"mode":"shared"},"cloudHome":true}"#).privateDesktops)
        XCTAssertNil(try settings(#"{"features":{"savedSteps":true,"savedStepsHere":false}}"#).savedSteps)
        XCTAssertNil(try settings(#"{"features":{"browser":false},"browserProfiles":[]}"#).browserProfiles)
        XCTAssertEqual(
            try settings(#"{"features":{"browser":false},"browserProfiles":[{"name":"Work"}]}"#).browserProfiles,
            ["Work"]
        )
        XCTAssertEqual(try settings(#"{"localVm":{"mode":"pool"}}"#).privateDesktops, .shared)
    }
}
