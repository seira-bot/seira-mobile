import SwiftUI
import UIKit

extension Animation {
    static func seira(_ duration: Double) -> Animation {
        .timingCurve(0.22, 1, 0.36, 1, duration: duration)
    }
}

enum SeiraMotion {
    static let fast = 0.12
    static let base = 0.2
    static let slow = 0.24
    static let sheet = 0.28

    static func animation(_ duration: Double, reduceMotion: Bool) -> Animation {
        reduceMotion ? .easeOut(duration: fast) : .seira(duration)
    }
}

struct SeiraAnimationModifier<V: Equatable>: ViewModifier {
    let duration: Double
    let value: V
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func body(content: Content) -> some View {
        content.animation(SeiraMotion.animation(duration, reduceMotion: reduceMotion), value: value)
    }
}

extension View {
    func seiraAnimation<V: Equatable>(_ duration: Double, value: V) -> some View {
        modifier(SeiraAnimationModifier(duration: duration, value: value))
    }
}

func withSeiraAnimation<R>(_ duration: Double, _ body: () throws -> R) rethrows -> R {
    let animation = SeiraMotion.animation(
        duration, reduceMotion: UIAccessibility.isReduceMotionEnabled)
    return try withAnimation(animation, body)
}

/// A press that grows the thing a little and springs back, as the design's tiles and pills do.
struct SeiraPressStyle: ButtonStyle {
    var scale: CGFloat = 1.05
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed && !reduceMotion ? scale : 1)
            .animation(.spring(response: 0.3, dampingFraction: 0.55), value: configuration.isPressed)
    }
}

/// A slow rise and fall, for a face that is talking on a call.
struct SeiraFloat: ViewModifier {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var up = false

    func body(content: Content) -> some View {
        content
            .offset(y: up ? -8 : 0)
            .onAppear {
                guard !reduceMotion else { return }
                withAnimation(.easeInOut(duration: 2).repeatForever(autoreverses: true)) { up = true }
            }
    }
}
