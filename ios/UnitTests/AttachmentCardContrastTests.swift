import CompanionCore
import SwiftUI
import UIKit
import XCTest
@testable import SeiraCompanion

@MainActor
final class AttachmentCardContrastTests: XCTestCase {
    func testFileNameAndHintOnTheNeutralUserBubble() {
        checkFileCard(top: BubbleColor.mineTop, bottom: BubbleColor.mineBottom, tinted: false, name: "neutral")
    }

    func testFileNameAndHintOnEveryBotTint() {
        for name in SeiraLookCatalog.colorHex.keys {
            let fill = UserBubbleTint.fill(colorName: name)
            checkFileCard(top: Color(rgb: fill.top), bottom: Color(rgb: fill.bottom), tinted: true, name: name)
        }
    }

    func testBotAndWebhookCardsKeepTheThemeColors() {
        for ink in [
            TranscriptAttachmentInk(kind: .file, mine: false, webhook: false, tinted: true),
            TranscriptAttachmentInk(kind: .file, mine: true, webhook: true, tinted: false)
        ] {
            XCTAssertEqual(ink.foreground, Color.seiraInk)
            XCTAssertEqual(ink.fileHint, Color.seiraInk.opacity(0.68))
            XCTAssertEqual(ink.fileSurface, Color.seiraInk.opacity(0.10))
        }
    }

    func testImageCaptionsKeepTheirInk() {
        let neutral = TranscriptAttachmentInk(kind: .image, mine: true, webhook: false, tinted: false)
        let tinted = TranscriptAttachmentInk(kind: .image, mine: true, webhook: false, tinted: true)
        XCTAssertEqual(neutral.foreground, Color.seiraInk)
        XCTAssertEqual(tinted.foreground, Color.white)
    }

    private func checkFileCard(top: Color, bottom: Color, tinted: Bool, name: String) {
        let ink = TranscriptAttachmentInk(kind: .file, mine: true, webhook: false, tinted: tinted)
        XCTAssertEqual(ink.foreground, Color.white, name)
        XCTAssertEqual(ink.fileHint, Color.white, name)
        XCTAssertEqual(ink.fileSurface, Color.black.opacity(0.20), name)
        let opacity = UIColor(ink.fileSurface).cgColor.alpha
        for (label, stop) in [("top", top), ("bottom", bottom)] {
            var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
            XCTAssertTrue(UIColor(stop).getRed(&r, green: &g, blue: &b, alpha: &a))
            func shaded(_ channel: CGFloat) -> UInt32 {
                UInt32((channel * (1 - opacity) * 255).rounded())
            }
            let surface = (shaded(r) << 16) | (shaded(g) << 8) | shaded(b)
            XCTAssertGreaterThanOrEqual(
                UserBubbleTint.contrastWithWhite(surface), UserBubbleTint.minContrast, "\(name) \(label)"
            )
        }
    }
}
