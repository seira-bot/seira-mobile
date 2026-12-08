import XCTest
@testable import CompanionCore

final class UserBubbleTintTests: XCTestCase {
    private func name(
        advanced: Bool = true,
        on: Bool = true,
        botChat: Bool = true,
        color: String = "blue",
        webhook: Bool = false
    ) -> String? {
        UserBubbleTint.colorName(
            advancedMode: advanced, botColorOn: on, isBotChat: botChat, chatColor: color, isWebhook: webhook
        )
    }

    func testAOneToOneBotChatWithBothSwitchesOnUsesTheBotColor() {
        XCTAssertEqual(name(color: "blue"), "blue")
        XCTAssertEqual(name(color: "coral"), "coral")
    }

    func testAnUnknownBotColorReadsAsTheDefaultColor() {
        XCTAssertEqual(name(color: "mauve"), SeiraLookCatalog.defaultColor)
    }

    func testSimpleModeKeepsTheNeutralBubbleWhateverTheSwitchSays() {
        XCTAssertNil(name(advanced: false))
    }

    func testTheSwitchOffKeepsTheNeutralBubble() {
        XCTAssertNil(name(on: false))
    }

    func testARoomKeepsTheNeutralBubble() {
        XCTAssertNil(name(botChat: false))
    }

    func testAWebhookBubbleKeepsTheNeutralBubble() {
        XCTAssertNil(name(webhook: true))
    }

    func testEveryPaletteFillKeepsWhiteTextReadable() {
        for colorName in SeiraLookCatalog.colorHex.keys {
            let fill = UserBubbleTint.fill(colorName: colorName)
            XCTAssertGreaterThanOrEqual(UserBubbleTint.contrastWithWhite(fill.top), UserBubbleTint.minContrast, "\(colorName) top")
            XCTAssertGreaterThanOrEqual(UserBubbleTint.contrastWithWhite(fill.bottom), UserBubbleTint.minContrast, "\(colorName) bottom")
        }
    }

    func testTheBottomStopIsDarkerThanTheTop() {
        let fill = UserBubbleTint.fill(colorName: "purple")
        XCTAssertNotEqual(fill.top, fill.bottom)
        XCTAssertLessThan(fill.bottom & 0xFF, fill.top & 0xFF)
    }

    func testAColorThatAlreadyReadsOnWhiteKeepsItsOwnTopStop() {
        XCTAssertEqual(UserBubbleTint.fill(colorName: "purple").top, 0x8057C8)
    }

    func testSimpleModeShowsOnlyTheThemeRow() {
        XCTAssertEqual(AppearanceRow.rows(advancedMode: false), [.theme])
    }

    func testAdvancedModeAddsTheBotColorSwitchTheTextSizeAndTheComputerNote() {
        XCTAssertEqual(AppearanceRow.rows(advancedMode: true), [.theme, .botColorBubbles, .textSize, .computerNote])
    }
}
