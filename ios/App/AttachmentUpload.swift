import Combine
import UIKit

/// The uploads of one message that has a video, until the message itself goes out.
@MainActor
final class AttachmentUpload: ObservableObject {
    /// The attachment that uploads now with a known progress.
    @Published private(set) var current: UUID?
    @Published private(set) var fraction = 0.0
    private(set) var isCancelled = false
    private var stop: (() -> Void)?
    private var isHoldingScreen = false

    /// iOS suspends the app soon after the screen locks, which ends an upload of some minutes.
    private static var holdingScreen = 0 {
        didSet { UIApplication.shared.isIdleTimerDisabled = holdingScreen > 0 }
    }

    func onCancel(_ stop: @escaping () -> Void) { self.stop = stop }

    func began(_ id: UUID) {
        fraction = 0
        current = id
        guard !isHoldingScreen else { return }
        isHoldingScreen = true
        Self.holdingScreen += 1
    }

    func moved(_ id: UUID, to value: Double) {
        guard current == id, value > fraction else { return }
        fraction = value
    }

    /// Call it when the uploads end, and always before the message goes out. Nobody could tell after that whether a cancel was in time.
    func finished() {
        current = nil
        stop = nil
        guard isHoldingScreen else { return }
        isHoldingScreen = false
        Self.holdingScreen -= 1
    }

    func cancel() {
        guard let stop, !isCancelled else { return }
        isCancelled = true
        stop()
    }
}
