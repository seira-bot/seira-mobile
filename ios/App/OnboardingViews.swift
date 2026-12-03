import CompanionCore
import SwiftUI

/// The first screen of a new install: four slides about the bots, then the
/// way to a computer.
struct CompanionWelcomeView: View {
    let onConnect: () -> Void
    let onSkip: () -> Void

    @State private var slide = WelcomeSlide.team
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(spacing: 0) {
            topBar
            TabView(selection: $slide) {
                ForEach(WelcomeSlide.allCases, id: \.self) { item in
                    WelcomeSlidePage(slide: item, active: item == slide).tag(item)
                }
            }
            .tabViewStyle(.page(indexDisplayMode: .never))
            footer
        }
        .frame(maxWidth: 560)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background {
            LinearGradient(
                colors: [Color.seiraAccSoft, Color.clear],
                startPoint: .top,
                endPoint: .center
            )
            .background(Color.seiraBg)
            .ignoresSafeArea()
        }
    }

    private var topBar: some View {
        HStack(spacing: 16) {
            WelcomeProgress(current: slide) { go(to: $0) }
            Button(action: onSkip) {
                Text("Skip")
                    .font(.seira(15, .semibold, relativeTo: .subheadline))
                    .foregroundStyle(Color.seiraInk)
                    .padding(.horizontal, 16)
                    .frame(minHeight: 44)
                    .contentShape(Capsule())
            }
            .buttonStyle(.plain)
            .glassCapsule()
            .accessibilityIdentifier("welcome-skip")
        }
        .padding(.horizontal, 20)
        .padding(.top, 8)
    }

    private var footer: some View {
        VStack(spacing: 6) {
            if slide == .routines {
                Button("Connect my computer", action: onConnect)
                    .buttonStyle(SeiraPrimaryButtonStyle())
                    .accessibilityIdentifier("welcome-connect")
                Button(action: onSkip) {
                    Text("Not now")
                        .font(.seira(15, .medium, relativeTo: .subheadline))
                        .foregroundStyle(Color.seiraInk2)
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            } else {
                Button("Continue") { go(to: slide.next) }
                    .buttonStyle(SeiraPrimaryButtonStyle())
                    .accessibilityIdentifier("welcome-continue")
            }
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 12)
    }

    private func go(to target: WelcomeSlide) {
        Haptics.selection()
        guard !reduceMotion else {
            slide = target
            return
        }
        withAnimation(.seira(SeiraMotion.sheet)) { slide = target }
    }
}

private enum WelcomeSlide: Int, CaseIterable, Hashable {
    case team, computer, approval, routines

    var next: WelcomeSlide { WelcomeSlide(rawValue: rawValue + 1) ?? .routines }

    var title: LocalizedStringKey {
        switch self {
        case .team: "Your whole AI team, in one chat."
        case .computer: "Bots that work on a real computer."
        case .approval: "You answer when a bot asks."
        case .routines: "Routines that run while you’re away."
        }
    }

    var detail: LocalizedStringKey {
        switch self {
        case .team: "Tell Seira what you need. Each part goes to the right bot."
        case .computer: "They browse, build and file things, in the cloud or on your own computer."
        case .approval: "Review approvals without going back to your desk."
        case .routines: "Set it once. Your team checks in on schedule."
        }
    }
}

private struct WelcomeProgress: View {
    let current: WelcomeSlide
    let select: (WelcomeSlide) -> Void

    var body: some View {
        HStack(spacing: 6) {
            ForEach(WelcomeSlide.allCases, id: \.self) { item in
                let reached = item.rawValue <= current.rawValue
                let fill: Color = reached ? .seiraInk : .seiraS3
                Button { select(item) } label: {
                    Capsule()
                        .fill(fill)
                        .frame(height: 4)
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text(item.title))
                .accessibilityAddTraits(item == current ? .isSelected : [])
            }
        }
    }
}

private struct WelcomeSlidePage: View {
    let slide: WelcomeSlide
    let active: Bool

    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if typeSize.isAccessibilitySize {
            ScrollView { words.padding(.horizontal, 24) }
        } else {
            VStack(alignment: .leading, spacing: 0) {
                Spacer(minLength: 12)
                art
                    .frame(maxWidth: 340)
                    .frame(maxWidth: .infinity)
                    .accessibilityHidden(true)
                Spacer(minLength: 12)
                words
            }
            .padding(.horizontal, 24)
        }
    }

    private var words: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(slide.title)
                .font(.seira(32, .semibold, relativeTo: .largeTitle))
                .tracking(-0.7)
                .foregroundStyle(Color.seiraInk)
                .accessibilityAddTraits(.isHeader)
            Text(slide.detail)
                .font(.seira(17, relativeTo: .body))
                .foregroundStyle(Color.seiraInk2)
        }
        .fixedSize(horizontal: false, vertical: true)
        .padding(.bottom, 16)
    }

    @ViewBuilder private var art: some View {
        switch slide {
        case .team: WelcomeTeamArt(active: active)
        case .computer: WelcomeComputerArt()
        case .approval: WelcomeApprovalArt(active: active)
        case .routines: WelcomeRoutinesArt()
        }
    }
}

private enum WelcomeCast {
    static let research = SeiraLook(hair: "ponytail", color: "red", accessories: ["glasses"])
    static let builder = SeiraLook(hair: "short-neat", color: "teal", accessories: ["headphones"])
    static let inbox = SeiraLook(hair: "twin-tails", color: "orange", accessories: ["ribbon"])
}

private struct WelcomeFace: View {
    let look: SeiraLook
    var size: CGFloat = 46

    var body: some View {
        SeiraAvatarHead(look: look, size: size, mood: .happy)
            .background(Color.seiraS2, in: Circle())
            .clipShape(Circle())
    }
}

private struct WelcomeTeamArt: View {
    let active: Bool

    var body: some View {
        VStack(spacing: 18) {
            SeiraCharacter(look: .seira, size: 132, mood: .happy, motion: active ? .blink : .still)
            HStack(spacing: 22) {
                WelcomeFace(look: WelcomeCast.research, size: 68)
                WelcomeFace(look: WelcomeCast.builder, size: 68)
                WelcomeFace(look: WelcomeCast.inbox, size: 68)
            }
            Text("Plan our launch week")
                .font(.seira(16, .medium, relativeTo: .callout))
                .foregroundStyle(Color.seiraInk)
                .padding(.horizontal, 18)
                .padding(.vertical, 13)
                .background(Color.seiraS1, in: Capsule())
        }
    }
}

private struct WelcomeComputerArt: View {
    var body: some View {
        VStack(spacing: -24) {
            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 6) {
                    ForEach(0..<3, id: \.self) { _ in
                        Circle().fill(Color.seiraS3).frame(width: 9, height: 9)
                    }
                }
                bar(width: 150, height: 14)
                HStack(spacing: 8) {
                    ForEach(0..<3, id: \.self) { index in plan(picked: index == 1) }
                }
            }
            .padding(18)
            .padding(.bottom, 22)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color.seiraS1, in: RoundedRectangle(cornerRadius: 26, style: .continuous))

            HStack(spacing: 10) {
                WelcomeFace(look: WelcomeCast.builder, size: 40)
                Text("Building the pricing page")
                    .font(.seira(15, .medium, relativeTo: .subheadline))
                    .foregroundStyle(Color.seiraInk)
            }
            .padding(.leading, 8)
            .padding(.trailing, 20)
            .padding(.vertical, 8)
            .glassCapsule(interactive: false)
        }
    }

    private func plan(picked: Bool) -> some View {
        let stroke: Color = picked ? .seiraInk : .clear
        return VStack(alignment: .leading, spacing: 8) {
            bar(width: 36, height: 8)
            bar(width: 54, height: 12)
            bar(width: 62, height: 6)
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.seiraS2, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(stroke, lineWidth: 1.5))
    }

    private func bar(width: CGFloat, height: CGFloat) -> some View {
        Capsule().fill(Color.seiraS3).frame(maxWidth: width).frame(height: height)
    }
}

private struct WelcomeApprovalArt: View {
    let active: Bool

    @State private var approved = false

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            WelcomeFace(look: WelcomeCast.inbox, size: 52)
            Text("Send the weekly summary?")
                .font(.seira(20, .semibold, relativeTo: .title3))
                .foregroundStyle(Color.seiraInk)
            answer
        }
        .padding(20)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.seiraS1, in: RoundedRectangle(cornerRadius: 28, style: .continuous))
        .task(id: active) {
            approved = false
            guard active else { return }
            try? await Task.sleep(nanoseconds: 1_400_000_000)
            guard !Task.isCancelled else { return }
            withSeiraAnimation(SeiraMotion.slow) { approved = true }
        }
    }

    private var answer: some View {
        let fill: Color = approved ? .seiraOk : .seiraInv
        return HStack(spacing: 8) {
            if approved { Image(systemName: "checkmark") }
            Text(approved ? "Approved" : "Approve")
        }
        .font(.seira(16, .semibold, relativeTo: .callout))
        .foregroundStyle(Color.seiraOnInv)
        .frame(maxWidth: .infinity, minHeight: 50)
        .background(fill, in: Capsule())
    }
}

private struct WelcomeRoutinesArt: View {
    var body: some View {
        VStack(spacing: 0) {
            row(look: .seira, name: "Daily briefing", hour: 9)
            Divider()
            row(look: WelcomeCast.inbox, name: "Inbox summary", hour: 10)
            Divider()
            row(look: WelcomeCast.research, name: "Payment check", hour: 15)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 6)
        .background(Color.seiraS1, in: RoundedRectangle(cornerRadius: 28, style: .continuous))
    }

    private func row(look: SeiraLook, name: LocalizedStringKey, hour: Int) -> some View {
        HStack(spacing: 12) {
            WelcomeFace(look: look, size: 46)
            VStack(alignment: .leading, spacing: 2) {
                Text(name)
                    .font(.seira(16, .medium, relativeTo: .callout))
                    .foregroundStyle(Color.seiraInk)
                Text(time(hour), style: .time)
                    .font(.seira(13, relativeTo: .caption))
                    .foregroundStyle(Color.seiraInk3)
            }
            Spacer(minLength: 0)
            Image(systemName: "checkmark.circle.fill")
                .foregroundStyle(Color.seiraOk)
        }
        .frame(minHeight: 68)
    }

    private func time(_ hour: Int) -> Date {
        Calendar.current.date(bySettingHour: hour, minute: 0, second: 0, of: Date()) ?? Date()
    }
}

struct UnpairedHomeView: View {
    let onConnect: () -> Void

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 24) {
                    Spacer(minLength: 72)

                    ZStack {
                        Circle()
                            .fill(SeiraPalette.color("blue").opacity(0.12))
                            .frame(width: 112, height: 112)
                        Image(systemName: "laptopcomputer.and.iphone")
                            .font(.system(size: 42, weight: .medium))
                            .foregroundStyle(SeiraPalette.color("blue"))
                    }
                    .accessibilityHidden(true)

                    VStack(spacing: 8) {
                        Text("Connect when you're ready")
                            .font(.title2.bold())
                        Text("Pair this device with Seira to see your chats and respond to your bots.")
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                            .fixedSize(horizontal: false, vertical: true)
                    }

                    Text("On your computer, open Seira → Settings → Phone & devices.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)

                    Spacer(minLength: 30)
                }
                .padding(28)
                .frame(maxWidth: 520)
                .frame(maxWidth: .infinity)
            }
            .safeAreaInset(edge: .bottom) {
                Button(action: onConnect) {
                    Text("Connect computer")
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.large)
                .padding(.horizontal, 24)
                .padding(.vertical, 14)
                .background(.ultraThinMaterial)
            }
            .navigationTitle("Seira")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    NavigationLink {
                        SettingsView(onConnect: onConnect)
                    } label: {
                        Image(systemName: "gearshape")
                    }
                    .accessibilityLabel("Settings")
                }
            }
        }
    }
}

struct NotificationOnboardingView: View {
    @EnvironmentObject private var session: Session
    @State private var enabling = false
    let onContinue: () -> Void

    var body: some View {
        ScrollView {
            VStack(spacing: 10) {
                Spacer(minLength: 36)

                ZStack {
                    RoundedRectangle(cornerRadius: 30, style: .continuous)
                        .fill(SeiraPalette.color("green").opacity(0.12))
                        .frame(width: 132, height: 132)
                    Image(systemName: "bell.badge.fill")
                        .font(.system(size: 48, weight: .medium))
                        .foregroundStyle(SeiraPalette.color("green"))
                }
                .accessibilityHidden(true)

                VStack(spacing: 10) {
                    Text("Stay in the loop")
                        .font(.largeTitle.bold())
                    Text("Get alerts while Seira is open or was recently in the background. Alerts stop after iOS fully suspends or closes the app.")
                        .font(.title3)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .padding(.top, 18)

                VStack(alignment: .leading, spacing: 14) {
                    Label("Approvals that are waiting for you", systemImage: "checkmark.circle")
                    Label("Finished work and important updates", systemImage: "sparkles")
                }
                .font(.headline)
                .padding(.top, 18)

                Spacer(minLength: 24)
            }
            .padding(28)
            .frame(maxWidth: 560)
            .frame(maxWidth: .infinity)
        }
        .safeAreaInset(edge: .bottom) {
            VStack(spacing: 10) {
                Button {
                    enabling = true
                    Task {
                        await session.enableNotifications()
                        enabling = false
                        onContinue()
                    }
                } label: {
                    HStack {
                        if enabling { ProgressView().tint(.white) }
                        Text("Enable notifications")
                    }
                    .frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.large)
                .disabled(enabling)

                Button("Not now", action: onContinue)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 6)
                    .disabled(enabling)
            }
            .padding(.horizontal, 24)
            .padding(.vertical, 14)
            .background(.ultraThinMaterial)
        }
    }
}
