import CompanionCore
import SwiftUI
import UIKit

struct BugReportScope: Hashable {
    let access: AccessBinding
    let generation: Int
    let reset: Int
    let thread: String
    let message: String
    let offer: BugOffer

    func hash(into hasher: inout Hasher) {
        hasher.combine(access.identity)
        hasher.combine(generation)
        hasher.combine(reset)
        hasher.combine(thread)
        hasher.combine(message)
        hasher.combine(offer)
    }
}

struct BugReportCard: View {
    let scope: BugReportScope
    let actions: TranscriptActions
    @Environment(\.scenePhase) private var scenePhase
    @State private var visible = false
    @State private var preview: BugDraft?
    @State private var result: BugReportOutcome?
    @State private var failed = false
    @State private var openingForm = false
    @State private var work: Task<Void, Never>?

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if visible {
                if let outcome = result ?? scope.offer.outcome {
                    notice(outcome)
                } else if scope.offer.canReview {
                    Text("Report a problem").font(.headline)
                    if failed { Text("Check the report again before you continue.").font(.footnote) }
                    Button("Review") { review() }
                        .buttonStyle(.bordered)
                        .disabled(work != nil)
                    if work != nil && preview == nil { ProgressView() }
                }
            }
        }
        .task(id: scope) {
            guard let flow = actions.reportFlow(scope) else { return }
            let allowed = await flow.visible()
            if !Task.isCancelled { visible = allowed }
        }
        .onValueChange(of: scenePhase) { phase in
            if phase == .background {
                preview = nil
                if !openingForm {
                    work?.cancel()
                    work = nil
                }
            }
        }
        .onDisappear {
            work?.cancel()
            work = nil
            visible = false
            preview = nil
        }
        .sheet(isPresented: Binding(
            get: { preview != nil },
            set: { if !$0 { preview = nil } }
        )) {
            if let preview {
                BugReportReview(draft: preview, busy: work != nil) { action in
                    confirm(action, draft: preview)
                }
                .interactiveDismissDisabled(work != nil)
            }
        }
    }

    @ViewBuilder
    private func notice(_ outcome: BugReportOutcome) -> some View {
        switch outcome {
        case .saved: Text("Queued on the computer. It will send the report later.")
        case .sent: Text("Report sent.")
        case .joined: Text("Added to an existing report.")
        case .opened: Text("Form opened. Submit it on GitHub.")
        case .dismissed: EmptyView()
        }
    }

    @MainActor
    private func review() {
        guard work == nil, let flow = actions.reportFlow(scope) else { return }
        failed = false
        work = Task { @MainActor in
            do {
                let draft = try await flow.review()
                if !Task.isCancelled, scenePhase == .active { preview = draft }
            } catch let receipt as BugReportReceipt {
                if !Task.isCancelled { result = receipt.outcome }
            } catch {
                if !Task.isCancelled { await recover(flow) }
            }
            if !Task.isCancelled { work = nil }
        }
    }

    @MainActor
    private func confirm(_ action: BugReportAction, draft: BugDraft) {
        guard work == nil, scenePhase == .active, preview == draft, let flow = actions.reportFlow(scope) else { return }
        work = Task { @MainActor in
            defer { openingForm = false }
            do {
                let outcome = try await flow.confirm(action, reviewed: draft) { url in
                    guard scenePhase == .active, !Task.isCancelled else { return false }
                    openingForm = true
                    return await UIApplication.shared.open(url, options: [:])
                }
                guard !Task.isCancelled else { return }
                preview = nil
                result = outcome
            } catch let receipt as BugReportReceipt {
                guard !Task.isCancelled else { return }
                preview = nil
                result = receipt.outcome
            } catch {
                guard !Task.isCancelled else { return }
                await recover(flow)
            }
            if !Task.isCancelled { work = nil }
        }
    }

    @MainActor
    private func recover(_ flow: BugReportFlow) async {
        preview = nil
        let allowed = await flow.visible()
        guard !Task.isCancelled else { return }
        failed = true
        visible = allowed
    }
}

private struct BugReportReview: View {
    let draft: BugDraft
    let busy: Bool
    let confirm: (BugReportAction) -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text("This report is public on GitHub.").font(.headline)
                    if let same = draft.same {
                        Text("This may be added to an existing report.")
                        if let issue = same.issue { Text(verbatim: "#\(issue)") }
                        if let title = same.title { Text(verbatim: title) }
                    }
                    field("Title", draft.title)
                    field("What happened", draft.description)
                    field("Diagnostics", draft.diagnostics)
                    field("Version", draft.included.version)
                    field("Platform", draft.included.platform)
                    if let model = draft.included.model { field("Model", model) }
                    field("Activity", String(draft.included.activity))
                    if let form = draft.form {
                        Text("Your browser receives the fields below. Some text may be shorter. Submit the form on GitHub.")
                        ForEach(form.fields.keys.sorted(), id: \.self) { name in
                            VStack(alignment: .leading, spacing: 4) {
                                Text(verbatim: name).font(.headline)
                                Text(verbatim: form.fields[name] ?? "")
                            }
                        }
                    }
                    if busy { ProgressView() }
                    HStack {
                        Button("Dismiss", role: .destructive) { confirm(.dismiss) }
                        Spacer()
                        if draft.direct {
                            Button("Send report") { confirm(.send) }.buttonStyle(.borderedProminent)
                        } else {
                            Button("Open form") { confirm(.openForm) }.buttonStyle(.borderedProminent)
                        }
                    }
                    .disabled(busy)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .fixedSize(horizontal: false, vertical: true)
                .padding()
            }
            .privacySensitive()
            .navigationTitle("Review")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close") { dismiss() }.disabled(busy)
                }
            }
        }
    }

    private func field(_ name: LocalizedStringKey, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(name).font(.headline)
            Text(verbatim: value)
        }
    }
}
