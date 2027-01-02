import Combine
import Foundation

/// The uploads of one message that has a video, until the message itself goes out.
@MainActor
final class AttachmentUpload: ObservableObject {
    /// The attachment that uploads now with a known progress.
    @Published private(set) var current: UUID?
    @Published private(set) var fraction = 0.0
    private(set) var isCancelled = false
    private var stop: (() -> Void)?

    func onCancel(_ stop: @escaping () -> Void) { self.stop = stop }

    func began(_ id: UUID) {
        fraction = 0
        current = id
    }

    func moved(_ id: UUID, to value: Double) {
        guard current == id, value > fraction else { return }
        fraction = value
    }

    /// Call it right before the message goes out. Nobody could tell after that whether a cancel was in time.
    func finished() {
        current = nil
        stop = nil
    }

    func cancel() {
        guard let stop, !isCancelled else { return }
        isCancelled = true
        stop()
    }
}
