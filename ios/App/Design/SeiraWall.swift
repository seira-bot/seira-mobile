import SwiftUI

/// The ground every screen stands on: the app's colour with four soft lights in its corners, rose at the top
/// right, ember on the left, teal low on the right and amber at the bottom, dimmed at the top and bottom edges.
struct SeiraWall: View {
    @Environment(\.colorScheme) private var scheme

    private struct Light {
        let dark: Color
        let light: Color
        let x: CGFloat
        let y: CGFloat
        let radiusX: CGFloat
        let radiusY: CGFloat
    }

    private static let lights = [
        Light(dark: Color(red: 0.478, green: 0.071, blue: 0.188).opacity(0.62),
              light: Color(red: 0.965, green: 0.776, blue: 0.824), x: 0.88, y: 0.04, radiusX: 0.9, radiusY: 0.46),
        Light(dark: Color(red: 0.353, green: 0.165, blue: 0.110).opacity(0.46),
              light: Color(red: 0.973, green: 0.875, blue: 0.796), x: 0, y: 0.34, radiusX: 0.7, radiusY: 0.4),
        Light(dark: Color(red: 0.055, green: 0.290, blue: 0.286).opacity(0.44),
              light: Color(red: 0.812, green: 0.914, blue: 0.902), x: 1, y: 0.74, radiusX: 0.9, radiusY: 0.44),
        Light(dark: Color(red: 0.416, green: 0.227, blue: 0.071).opacity(0.42),
              light: Color(red: 0.969, green: 0.890, blue: 0.761), x: 0.08, y: 1.04, radiusX: 0.8, radiusY: 0.4),
    ]

    var body: some View {
        GeometryReader { proxy in
            let size = proxy.size
            ZStack {
                Color.seiraBg
                ForEach(Self.lights.indices, id: \.self) { index in
                    glow(Self.lights[index], in: size)
                }
                edges
            }
            .frame(width: size.width, height: size.height)
            .clipped()
            // Drawn once into one layer: a streaming chat above it never redraws the lights.
            .drawingGroup()
        }
        .ignoresSafeArea()
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    /// The design's top and bottom edges dim the lights there: the ground at 66% fading out by 120 points at the
    /// top, and at 72% over the last 150 points at the bottom.
    private var edges: some View {
        VStack(spacing: 0) {
            LinearGradient(
                stops: [
                    .init(color: Color.seiraBg.opacity(0.66), location: 0),
                    .init(color: Color.seiraBg.opacity(0.36), location: 0.45),
                    .init(color: Color.seiraBg.opacity(0), location: 1),
                ],
                startPoint: .top, endPoint: .bottom
            )
            .frame(height: 120)
            Spacer(minLength: 0)
            LinearGradient(
                stops: [
                    .init(color: Color.seiraBg.opacity(0), location: 0),
                    .init(color: Color.seiraBg.opacity(0.72), location: 0.78),
                    .init(color: Color.seiraBg.opacity(0.72), location: 1),
                ],
                startPoint: .top, endPoint: .bottom
            )
            .frame(height: 150)
        }
    }

    private func glow(_ light: Light, in size: CGSize) -> some View {
        let color = scheme == .dark ? light.dark : light.light
        let radius = max(1, light.radiusX * size.width)
        return Circle()
            .fill(RadialGradient(colors: [color, color.opacity(0)], center: .center, startRadius: 0, endRadius: radius * 0.7))
            .frame(width: radius * 2, height: radius * 2)
            .scaleEffect(x: 1, y: light.radiusY * size.height / radius)
            .position(x: light.x * size.width, y: light.y * size.height)
    }
}
