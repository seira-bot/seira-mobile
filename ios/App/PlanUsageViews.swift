import CompanionCore
import SwiftUI
import UIKit

/// The paired computer's plan usage, shared by the home menu, the chats and Settings.
@MainActor
final class PlanUsageStore: ObservableObject {
    static let shared = PlanUsageStore()

    /// Changes only when a new report arrives, so an ask in flight redraws nothing.
    @Published private(set) var snapshot: PlanUsageLedger.Snapshot?
    private var ledger = PlanUsageLedger()

    func engines(for connectionId: String?) -> [EngineLimit] {
        ledger.engines(for: connectionId)
    }

    /// The plans of the paired computer, for an admin only.
    func rings(for session: Session) -> [PlanRing] {
        guard session.canAdminister else { return [] }
        return PlanUsageRules.rings(engines(for: session.connection?.id))
    }

    func accept(_ report: EngineLimitsReport, for connectionId: String?) {
        guard let connectionId else { return }
        ledger.accept(report, for: connectionId)
        publish()
    }

    /// Asks only while Live, for an admin, and while the computer shares usage.
    func refresh(_ session: Session, force: Bool = false) async {
        guard session.status == .live, session.canAdminister,
              let connectionId = session.connection?.id,
              !ledger.hidden(for: connectionId),
              ledger.begin(connectionId, now: Date(), force: force)
        else { return }
        let load = await session.loadEngineLimits()
        let outcome: PlanUsageOutcome
        if session.connection?.id != connectionId {
            outcome = .failed
        } else {
            switch load {
            case let .report(report): outcome = .report(report)
            case .unavailable: outcome = .unavailable
            case .failed: outcome = .failed
            }
        }
        ledger.finish(connectionId, outcome: outcome, now: Date())
        publish()
    }

    private func publish() {
        if snapshot != ledger.snapshot { snapshot = ledger.snapshot }
    }
}

/// Asks for plan usage when `trigger`, the computer or the connection state changes.
struct PlanUsageRefresh: ViewModifier {
    @EnvironmentObject private var session: Session
    @ObservedObject private var store = PlanUsageStore.shared
    let trigger: String

    func body(content: Content) -> some View {
        content
            .task(id: "\(trigger)|\(session.connection?.id ?? "")|\(session.status == .live)|\(session.canAdminister)") {
                await store.refresh(session)
            }
    }
}

/// `PlanUsageRefresh`, and the usage sheet.
struct PlanUsageSupport: ViewModifier {
    @EnvironmentObject private var session: Session
    let trigger: String
    @Binding var showingSheet: Bool

    func body(content: Content) -> some View {
        content
            .modifier(PlanUsageRefresh(trigger: trigger))
            .sheet(isPresented: $showingSheet) {
                PlanUsageSheet().environmentObject(session)
            }
    }
}

enum PlanUsageText {
    /// The share left in each window, for the menu row and VoiceOver.
    static func detail(_ ring: PlanRing) -> String {
        var parts: [String] = []
        if let weekly = ring.weeklyLeft { parts.append(String(localized: "\(weekly)% of the week left")) }
        if let fiveHour = ring.fiveHourLeft { parts.append(String(localized: "\(fiveHour)% of 5 hours left")) }
        if parts.isEmpty { parts.append(String(localized: "\(ring.left)% left")) }
        return parts.joined(separator: ", ")
    }

    static func color(_ tone: UsageTone, fine: Color) -> Color {
        switch tone {
        case .fine: return fine
        case .near: return Color.seiraWarningText
        case .out: return Color.seiraDangerText
        }
    }
}

extension PlanRing {
    /// The two rings as a template image, for the system menu: the outer one for the week, the inner one for 5 hours.
    @MainActor
    func menuImage(size: CGFloat = 22) -> Image {
        let format = UIGraphicsImageRendererFormat()
        format.scale = UITraitCollection.current.displayScale > 0 ? UITraitCollection.current.displayScale : 3
        let line = size / 11
        let outer = outerLeft
        let inner = innerLeft
        let rendered = UIGraphicsImageRenderer(size: CGSize(width: size, height: size), format: format).image { context in
            let cg = context.cgContext
            cg.setLineWidth(line)
            cg.setLineCap(.round)
            func drawRing(inset: CGFloat, left: Int?) {
                let rect = CGRect(x: 0, y: 0, width: size, height: size).insetBy(dx: inset, dy: inset)
                cg.setStrokeColor(UIColor.black.withAlphaComponent(0.25).cgColor)
                cg.strokeEllipse(in: rect)
                guard let left, left > 0 else { return }
                let start = -CGFloat.pi / 2
                let end = start + 2 * CGFloat.pi * CGFloat(min(left, 100)) / 100
                cg.setStrokeColor(UIColor.black.cgColor)
                cg.addArc(
                    center: CGPoint(x: rect.midX, y: rect.midY), radius: rect.width / 2,
                    startAngle: start, endAngle: end, clockwise: false
                )
                cg.strokePath()
            }
            drawRing(inset: line / 2, left: outer)
            if inner != nil { drawRing(inset: line / 2 + line * 1.7, left: inner) }
        }
        return Image(uiImage: rendered).renderingMode(.template)
    }
}

/// Two rings around the gauge: the outer one for the week, the inner one for 5 hours.
struct PlanRingMark: View {
    let ring: PlanRing

    var body: some View {
        ZStack {
            arc(left: ring.outerLeft, tone: ring.outerTone, fine: Color.seiraSuccess)
                .padding(1.5)
            if ring.innerLeft != nil {
                arc(left: ring.innerLeft, tone: ring.innerTone, fine: Color.seiraInk2)
                    .padding(6.5)
            }
            SeiraGlyph(icon: .gauge, size: 14)
                .foregroundStyle(Color.seiraInk2)
        }
        .frame(width: 36, height: 36)
        .accessibilityHidden(true)
    }

    private func arc(left: Int?, tone: UsageTone?, fine: Color) -> some View {
        let share = CGFloat(min(max(left ?? 0, 0), 100)) / 100
        let color: Color = tone.map { PlanUsageText.color($0, fine: fine) } ?? Color.seiraHairline
        return ZStack {
            Circle().stroke(Color.seiraHairline, lineWidth: 3)
            if left != nil {
                Circle()
                    .trim(from: 0, to: share)
                    .stroke(color, style: StrokeStyle(lineWidth: 3, lineCap: .round))
                    .rotationEffect(.degrees(-90))
            }
        }
    }
}

/// Every plan's 5-hour and weekly bars, from the home menu or the chat chip.
struct PlanUsageSheet: View {
    @EnvironmentObject private var session: Session
    @ObservedObject private var store = PlanUsageStore.shared
    @Environment(\.dismiss) private var dismiss

    private struct Plan: Identifiable {
        let ring: PlanRing
        let limit: EngineLimit
        var id: String { ring.engine }
    }

    private var plans: [Plan] {
        let engines = store.engines(for: session.connection?.id)
        return PlanUsageRules.rings(engines).compactMap { ring in
            engines.first { $0.engine == ring.engine }.map { Plan(ring: ring, limit: $0) }
        }
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    ForEach(plans) { plan in
                        planCard(plan)
                    }
                    Text("This list shows only the plans that you signed in to. API keys do not have a plan limit.")
                        .font(.footnote)
                        .foregroundStyle(Color.seiraInk2)
                        .padding(.horizontal, 4)
                    detailsLink
                }
                .padding(16)
            }
            .background(Color.seiraApp)
            .navigationTitle("AI usage")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Done") { dismiss() } }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .accessibilityIdentifier("plan-usage-sheet")
    }

    private func planCard(_ plan: Plan) -> some View {
        let shape = RoundedRectangle(cornerRadius: 20, style: .continuous)
        return VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 10) {
                PlanRingMark(ring: plan.ring)
                Text(verbatim: plan.ring.name)
                    .font(.headline)
                    .foregroundStyle(Color.seiraInk)
            }
            .accessibilityElement(children: .combine)
            .accessibilityLabel(Text(verbatim: "\(plan.ring.name), \(PlanUsageText.detail(plan.ring))"))
            ForEach(Array(usageRows(plan.limit).enumerated()), id: \.offset) { _, row in
                UsageRowView(row: row)
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.seiraS1, in: shape)
        .overlay(shape.strokeBorder(Color.seiraHairline, lineWidth: 1))
        .accessibilityIdentifier("plan-usage-sheet.\(plan.ring.engine)")
    }

    private var detailsLink: some View {
        NavigationLink {
            UsageView()
        } label: {
            Text("Usage details")
                .font(.seira(15, .semibold))
                .foregroundStyle(Color.seiraOnPrimary)
                .frame(maxWidth: .infinity, minHeight: 50)
                .background(Color.seiraPrimary, in: Capsule())
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("plan-usage-details")
    }
}

/// The chip above the chat field while the chat's plan is near or at its limit.
struct PlanLimitChip: View {
    let warning: PlanLimitWarning
    let action: () -> Void

    var body: some View {
        Button {
            Haptics.selection()
            action()
        } label: {
            Text(verbatim: String(localized: "\(warning.name) · \(warning.left)% left"))
                .font(.seira(13, .semibold))
                .foregroundStyle(Color.seiraWarningText)
                .lineLimit(1)
                .padding(.horizontal, 14)
                .frame(minHeight: 38)
                .background(Color.seiraWarningSoft, in: Capsule())
                .overlay(Capsule().strokeBorder(Color.seiraWarning, lineWidth: 1))
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text(verbatim: String(localized: "\(warning.name) plan almost at its limit, \(warning.left)% left. Open AI usage")))
        .accessibilityIdentifier("composer-limit-chip")
    }
}
