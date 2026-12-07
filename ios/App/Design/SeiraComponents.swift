import CompanionCore
import SwiftUI

enum SeiraAvatarRing {
    case none, working
}

struct SeiraAvatar: View {
    let bot: Bot
    let size: CGFloat
    var ring: SeiraAvatarRing = .none
    var waiting = false
    var ringGap: Color = .seiraApp
    var mood: CharacterMood = .idle
    var motion: SeiraCharacterMotion = .still

    init(
        bot: Bot,
        size: CGFloat,
        ring: SeiraAvatarRing = .none,
        waiting: Bool = false,
        ringGap: Color = .seiraApp,
        mood: CharacterMood = .idle,
        motion: SeiraCharacterMotion = .still
    ) {
        self.bot = bot
        self.size = size
        self.ring = ring
        self.waiting = waiting
        self.ringGap = ringGap
        self.mood = mood
        self.motion = motion
    }

    var body: some View {
        face
            .overlay { workingRing }
            .overlay(alignment: .bottomTrailing) { waitingDot }
            .frame(width: size, height: size)
    }

    private var face: some View {
        ZStack {
            Circle().fill(SeiraIdentity.plate(hex: bot.color))
            portrait
        }
        .frame(width: size, height: size)
        .clipShape(Circle())
    }

    @ViewBuilder private var portrait: some View {
        if motion == .still {
            BotAvatarView(bot: bot, size: size, state: mood)
        } else {
            BotCharacterView(bot: bot, size: size, mood: mood, motion: motion)
        }
    }

    @ViewBuilder private var workingRing: some View {
        if ring == .working {
            ZStack {
                Circle().stroke(ringGap, lineWidth: 2.5).padding(-1.25)
                Circle().stroke(Color.seiraSuccess, lineWidth: 2).padding(-3.5)
            }
            .accessibilityHidden(true)
        }
    }

    @ViewBuilder private var waitingDot: some View {
        if waiting {
            Circle()
                .fill(Color.seiraWarning)
                .frame(width: 12, height: 12)
                .padding(2.5)
                .background(ringGap, in: Circle())
                .offset(x: 1, y: 1)
                .accessibilityHidden(true)
        }
    }
}

enum SeiraInitialsStyle {
    case tint, ink
}

struct SeiraInitials: View {
    let text: String
    let size: CGFloat
    let style: SeiraInitialsStyle

    var body: some View {
        Text(text)
            .font(.seira(size * 0.38, .semibold))
            .foregroundStyle(textColor)
            .frame(width: size, height: size)
            .background(fill, in: Circle())
    }

    private var fill: Color { style == .tint ? .seiraTint : .seiraPrimary }
    private var textColor: Color { style == .tint ? .seiraInk : .seiraOnPrimary }
}

struct StatusDot: View {
    let color: Color
    var size: CGFloat = 6

    init(color: Color, size: CGFloat = 6) {
        self.color = color
        self.size = size
    }

    var body: some View {
        Circle()
            .fill(color)
            .frame(width: size, height: size)
            .accessibilityHidden(true)
    }
}

struct SeiraMark: View {
    let size: CGFloat

    var body: some View {
        Image("SeiraMark")
            .resizable()
            .aspectRatio(contentMode: .fit)
            .frame(width: size, height: size)
    }
}

private struct SeiraPressEffect: ViewModifier {
    let isPressed: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func body(content: Content) -> some View {
        content
            .scaleEffect(isPressed && !reduceMotion ? 0.96 : 1)
            .opacity(isPressed ? 0.85 : 1)
            .animation(Animation.seira(SeiraMotion.fast), value: isPressed)
    }
}

struct SeiraPrimaryButtonStyle: ButtonStyle {
    var height: CGFloat = 52

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.seira(16, .semibold))
            .foregroundStyle(Color.seiraOnPrimary)
            .frame(maxWidth: .infinity, minHeight: max(height, 44))
            .background(Color.seiraPrimary, in: Capsule())
            .contentShape(Capsule())
            .modifier(SeiraPressEffect(isPressed: configuration.isPressed))
    }
}

struct SeiraControlButtonStyle: ButtonStyle {
    var height: CGFloat = 44

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .foregroundStyle(Color.seiraInk)
            .padding(.horizontal, 20)
            .frame(minWidth: 44, minHeight: max(height, 44))
            .background(Color.seiraControl, in: Capsule())
            .contentShape(Capsule())
            .modifier(SeiraPressEffect(isPressed: configuration.isPressed))
    }
}

struct SeiraCircleButtonStyle: ButtonStyle {
    var size: CGFloat = 44
    let fill: Color

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .frame(width: size, height: size)
            .background(fill, in: Circle())
            .frame(minWidth: 44, minHeight: 44)
            .contentShape(Circle())
            .modifier(SeiraPressEffect(isPressed: configuration.isPressed))
    }
}

struct SeiraToggleStyle: ToggleStyle {
    var accent = false
    var showsLabel = true

    func makeBody(configuration: Configuration) -> some View {
        Button {
            configuration.isOn.toggle()
        } label: {
            configuration.label
        }
        .buttonStyle(SeiraSwitchRowStyle(isOn: configuration.isOn, accent: accent, showsLabel: showsLabel))
        .feedback(.selection, trigger: configuration.isOn)
        .accessibilityAddTraits(.isButton)
        .accessibilityValue(configuration.isOn ? "On" : "Off")
    }
}

extension View {
    /// A toggle that draws only the switch. The label stays for VoiceOver.
    func seiraSwitchOnly(accent: Bool = false) -> some View {
        toggleStyle(SeiraToggleStyle(accent: accent, showsLabel: false))
    }
}

private struct SeiraSwitchRowStyle: ButtonStyle {
    let isOn: Bool
    let accent: Bool
    let showsLabel: Bool

    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 0) {
            if showsLabel {
                configuration.label
                Spacer(minLength: 12)
            } else {
                configuration.label
                    .frame(width: 0, height: 0)
                    .opacity(0)
            }
            SeiraSwitch(isOn: isOn, isPressed: configuration.isPressed, accent: accent)
        }
        .frame(minHeight: 48)
        .contentShape(Rectangle())
    }
}

private struct SwitchCheckShape: Shape {
    func path(in rect: CGRect) -> Path {
        let unit = rect.width / 24
        var path = Path()
        path.move(to: CGPoint(x: rect.minX + 5 * unit, y: rect.minY + 12.5 * unit))
        path.addLine(to: CGPoint(x: rect.minX + 9.5 * unit, y: rect.minY + 17 * unit))
        path.addLine(to: CGPoint(x: rect.minX + 19 * unit, y: rect.minY + 7.5 * unit))
        return path
    }
}

private struct SeiraSwitch: View {
    let isOn: Bool
    let isPressed: Bool
    let accent: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var travelAnimation: Animation {
        reduceMotion
            ? Animation.easeOut(duration: SeiraMotion.fast)
            : Animation.spring(response: 0.28, dampingFraction: 0.61)
    }

    var body: some View {
        JellyTravel(
            p: isOn ? 1 : 0,
            pressed: isPressed && !reduceMotion,
            accent: accent,
            still: reduceMotion
        )
        .animation(travelAnimation, value: isOn)
        .frame(width: 64, height: 48)
        .accessibilityHidden(true)
    }
}

private struct JellyTravel: View, Animatable {
    var p: Double
    let pressed: Bool
    let accent: Bool
    let still: Bool

    var animatableData: Double {
        get { p }
        set { p = newValue }
    }

    var body: some View {
        JellyArt(p: p, press: pressed ? 1 : 0, accent: accent, still: still)
            .animation(Animation.spring(response: 0.26, dampingFraction: 0.65), value: pressed)
    }
}

private struct JellyArt: View, Animatable {
    let p: Double
    var press: Double
    let accent: Bool
    let still: Bool

    var animatableData: Double {
        get { press }
        set { press = newValue }
    }

    private var onColour: Color { accent ? .seiraAcc : .seiraInv }
    private var knobOnColour: Color { accent ? .seiraOnAcc : .seiraOnInv }

    var body: some View {
        let settled = min(max(p, 0), 1)
        let overshoot = abs(p - settled)
        let stretch = still ? 0 : min(8, 32 * settled * (1 - settled))
        let width = max(22, 28 + 8 * press + stretch - overshoot * 40)
        let scaleY = 1 - min(0.08, stretch * 0.01) + overshoot * 0.8
        let height = 28 * scaleY
        let left = 2 + settled * (48 - width)
        return ZStack(alignment: .topLeading) {
            track(settled: settled, centre: left + width / 2)
            knob(settled: settled, width: width, height: height)
                .offset(x: left, y: 16 - height / 2)
        }
        .frame(width: 52, height: 32)
    }

    private func track(settled: Double, centre: Double) -> some View {
        let diameter = max(0.01, settled * 124)
        return Capsule()
            .fill(Color.seiraTrackOff)
            .overlay(alignment: .topLeading) {
                Circle()
                    .fill(onColour)
                    .frame(width: diameter, height: diameter)
                    .offset(x: centre - diameter / 2, y: 16 - diameter / 2)
            }
            .clipShape(Capsule())
            .overlay {
                Capsule().strokeBorder(
                    LinearGradient(
                        colors: [Color.black.opacity(0.14), Color.clear],
                        startPoint: .top,
                        endPoint: UnitPoint(x: 0.5, y: 0.3)
                    ),
                    lineWidth: 1.5
                )
            }
            .overlay { Capsule().strokeBorder(Color.seiraLine, lineWidth: 0.5) }
    }

    private func knob(settled: Double, width: Double, height: Double) -> some View {
        let checkProgress = min(max((settled - 0.45) / 0.5, 0), 1)
        return ZStack {
            Capsule().fill(Color.white)
            Capsule().fill(knobOnColour).opacity(settled)
            Capsule()
                .fill(RadialGradient(
                    colors: [Color.white.opacity(0.85), Color.white.opacity(0)],
                    center: UnitPoint(x: 0.32, y: 0.18),
                    startRadius: 0,
                    endRadius: 16
                ))
                .blendMode(.softLight)
                .opacity(0.1 + 0.45 * press)
            Capsule().strokeBorder(
                LinearGradient(
                    stops: [
                        .init(color: Color.white.opacity(0.95 - 0.75 * settled), location: 0),
                        .init(color: Color.white.opacity(0), location: 0.18),
                        .init(color: Color.black.opacity(0), location: 0.82),
                        .init(color: Color.black.opacity(0.07), location: 1)
                    ],
                    startPoint: .top,
                    endPoint: .bottom
                ),
                lineWidth: 1
            )
            Capsule().strokeBorder(Color.black.opacity(0.1), lineWidth: 0.5)
            SwitchCheckShape()
                .trim(from: 0, to: checkProgress)
                .stroke(onColour, style: StrokeStyle(lineWidth: 3, lineCap: .round, lineJoin: .round))
                .frame(width: 14, height: 14)
        }
        .frame(width: width, height: height)
        .shadow(color: Color.black.opacity(0.12), radius: 0.5, x: 0, y: 1)
        .shadow(color: Color.black.opacity(0.2 + 0.08 * press), radius: 2.5 + 3 * press, x: 0, y: 3)
    }
}

extension View {
    func seiraCard(radius: CGFloat = 22, fill: Color = .seiraTint) -> some View {
        background(fill, in: RoundedRectangle(cornerRadius: radius, style: .continuous))
    }
}

struct SeiraFade: View {
    let edge: Edge
    let height: CGFloat
    let color: Color

    var body: some View {
        LinearGradient(colors: [color, color.opacity(0)], startPoint: start, endPoint: end)
            .frame(height: height)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
    }

    private var start: UnitPoint {
        switch edge {
        case .top: return .top
        case .bottom: return .bottom
        case .leading: return .leading
        case .trailing: return .trailing
        }
    }

    private var end: UnitPoint {
        switch edge {
        case .top: return .bottom
        case .bottom: return .top
        case .leading: return .trailing
        case .trailing: return .leading
        }
    }
}

