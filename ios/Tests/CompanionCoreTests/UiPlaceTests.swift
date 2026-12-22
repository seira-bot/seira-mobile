import Foundation
import XCTest
@testable import CompanionCore

final class UiPlaceTests: XCTestCase {
    private func message(_ extra: String) throws -> Message {
        let json = #"{"id":"m1","role":"bot","kind":"text","at":1,"text":"Settings → AI."\#(extra)}"#
        return try JSONDecoder().decode(Message.self, from: Data(json.utf8))
    }

    func testAPlaceKeepsItsIdAndItsText() throws {
        let line = try message(#","uiPlace":{"id":"page:ai"}"#)
        XCTAssertEqual(line.uiPlace, UiPlace(id: "page:ai"))
        XCTAssertEqual(line.kind, .text)
        XCTAssertEqual(line.text, "Settings → AI.")
        let again = try JSONDecoder().decode(Message.self, from: JSONEncoder().encode(line))
        XCTAssertEqual(again, line)
    }

    func testALineWithoutAPlaceHasNone() throws {
        XCTAssertNil(try message("").uiPlace)
        XCTAssertNil(try message(#","uiPlace":null"#).uiPlace)
    }

    func testAnUnreadablePlaceDoesNotLoseTheLine() throws {
        for raw in [#"{"id":7}"#, "{}", "true", #""page:ai""#] {
            let line = try message(#","uiPlace":\#(raw)"#)
            XCTAssertEqual(line.text, "Settings → AI.", raw)
            XCTAssertEqual(line.uiPlace?.id, "", raw)
        }
    }

    private func line(
        _ id: String?, _ text: String?, role: Message.Role = .bot, kind: Message.Kind = .text
    ) throws -> Message {
        var line = try message("")
        line.role = role
        line.kind = kind
        line.text = text
        line.uiPlace = id.map { UiPlace(id: $0) }
        return line
    }

    func testOnlyABotTextLineWithAPlaceAndWordsDrawsTheCard() throws {
        XCTAssertTrue(UiPlaceRules.drawsCard(try line("page:ai", "Settings → AI.")))
        XCTAssertTrue(UiPlaceRules.drawsCard(try line("future.place", "Somewhere new.")))
        XCTAssertTrue(UiPlaceRules.drawsCard(try line("", "Somewhere new.")))
        XCTAssertFalse(UiPlaceRules.drawsCard(try line(nil, "Settings → AI.")), "a normal message stays text")
        XCTAssertFalse(UiPlaceRules.drawsCard(try line("page:ai", "Settings → AI.", role: .user)))
        XCTAssertFalse(UiPlaceRules.drawsCard(try line("page:ai", "Settings → AI.", kind: .activity)))
        XCTAssertFalse(UiPlaceRules.drawsCard(try line("page:ai", " \n")))
        XCTAssertFalse(UiPlaceRules.drawsCard(try line("page:ai", nil)))
    }

    func testTheFixedFormsOfTheServerSplitIntoParts() {
        XCTAssertEqual(
            UiPlaceRules.copy(" Settings → AI → Other services.\n"),
            UiPlaceCopy(title: "Settings → AI → Other services")
        )
        XCTAssertEqual(
            UiPlaceRules.copy(
                "New todo: top right of the Board page, a filled button. "
                    + "Clicks: Click Board in the sidebar → Click New todo, at the top right of the page."
            ),
            UiPlaceCopy(
                title: "New todo", position: "top right of the Board page, a filled button",
                steps: ["Click Board in the sidebar", "Click New todo, at the top right of the page"]
            )
        )
        XCTAssertEqual(
            UiPlaceRules.copy("Estates: in the menu. Formerly called Published apps. Clicks: Click your name → Click Estates."),
            UiPlaceCopy(
                title: "Estates", position: "in the menu. Formerly called Published apps",
                steps: ["Click your name", "Click Estates"]
            )
        )
    }

    func testOtherTextStaysAsItCame() {
        for text in [
            "A place that only a newer computer knows.", "Note: no clicks here.",
            "No label. Clicks: Click here.", ": no name. Clicks: Click here.", "",
        ] {
            XCTAssertEqual(UiPlaceRules.copy(text), UiPlaceCopy(title: text), text)
        }
    }

    private func destination(_ id: String?, inBotChat: Bool = true, admin: Bool = false, advanced: Bool = false) -> UiPlaceDestination? {
        UiPlaceRules.destination(id: id, inBotChat: inBotChat, canAdminister: admin, advancedMode: advanced)
    }

    func testAPlaceOpensTheScreenThatThisAppHas() {
        let expected: [(UiPlaceDestination, [String])] = [
            (.search, ["sidebar.search"]),
            (.automations, ["sidebar.automations", "automations.page", "automations.list"]),
            (.routineCalendar, ["automations.calendar"]),
            (.settings, ["sidebar.settings", "page:appearance", "light-dark", "text-size", "language", "notifications"]),
        ]
        for (screen, ids) in expected {
            for id in ids {
                XCTAssertEqual(destination(id), screen, id)
                XCTAssertEqual(destination(id, inBotChat: false), screen, id)
            }
        }
    }

    func testConnectedAppsNeedAnAdminPairing() {
        for id in ["sidebar.apps", "apps.panel", "apps.connected"] {
            XCTAssertNil(destination(id), id)
            XCTAssertEqual(destination(id, admin: true), .connectedApps, id)
        }
    }

    func testEstatesNeedAdvancedMode() {
        XCTAssertNil(destination("sidebar.published-apps", admin: true))
        XCTAssertEqual(destination("sidebar.published-apps", advanced: true), .estates)
        XCTAssertEqual(destination("sidebar.published-apps", inBotChat: false, advanced: true), .estates)
    }

    func testABotsOwnPlacesOpenOnlyInItsChat() {
        let expected: [String: UiPlaceDestination] = [
            "chat.bot-name": .botProfile(.activity),
            "panel.tab-activity": .botProfile(.activity),
            "panel.settings": .botProfile(.settings),
            "panel.tab-library": .botProfile(.library),
            "panel.tab-computer": .botProfile(.computer),
            "chat.screen": .botComputer,
        ]
        for (id, screen) in expected {
            XCTAssertEqual(destination(id), screen, id)
            XCTAssertNil(destination(id, inBotChat: false, admin: true), id)
        }
    }

    func testAPlaceWithoutAScreenHereOpensNothing() {
        for id in [nil, "", "page:ai", "providers", "page:usage", "board.new-todo", "future.place"] {
            XCTAssertNil(destination(id, admin: true, advanced: true), id ?? "nil")
        }
    }
}
