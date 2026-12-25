import CompanionCore
import SwiftUI
import UIKit

/// Pause or Resume in a department's menu.
struct DepartmentPauseRow {
    let paused: Bool
    let running: Bool
    let action: () -> Void
}

/// What the home screen knows about paused departments. A row changes only after the computer answers.
@MainActor
final class DepartmentPauseModel: ObservableObject {
    struct Target: Equatable {
        let name: String
        let access: AccessBinding
    }

    struct Notice: Equatable {
        let note: DepartmentPauseNote
        let target: Target
    }

    private struct Loaded {
        let state: PauseState
        let access: AccessBinding
    }

    private struct Running {
        let id = UUID()
        let access: AccessBinding
    }

    @Published var confirming: Target?
    @Published var notice: Notice?
    @Published private var loaded: Loaded?
    @Published private var running: Running?
    private var changes = 0

    /// Nil while the row must be hidden: no admin access, or a computer that did not say what is paused.
    func row(_ name: String, session: Session) -> DepartmentPauseRow? {
        guard !name.isEmpty, let access = session.departmentPauseAccess,
              let loaded, loaded.access == access else { return nil }
        let paused = DepartmentPauseRules.isPaused(name, loaded.state)
        let target = Target(name: name, access: access)
        return DepartmentPauseRow(paused: paused, running: running?.access == access) { [weak self] in
            Haptics.selection()
            if paused {
                Task { await self?.change(target, paused: false, session: session) }
            } else {
                self?.confirming = target
            }
        }
    }

    /// What the held state depends on. A rename moves a pause to the new name, so a change of the names needs a new read.
    struct Subject: Equatable {
        let access: AccessBinding
        let departments: [String]
    }

    static func subject(_ session: Session) -> Subject? {
        session.departmentPauseAccess.map { Subject(access: $0, departments: session.state.declaredSections) }
    }

    func load(session: Session) async {
        guard let access = session.departmentPauseAccess, running?.access != access else { return }
        let started = changes
        let state = await session.loadDepartmentPause(for: access)
        guard !Task.isCancelled, started == changes, session.isServing(access) else { return }
        loaded = state.map { Loaded(state: $0, access: access) }
    }

    /// One request at a time for one access. A request that still waits on another computer does not count.
    func change(_ target: Target, paused: Bool, session: Session) async {
        guard session.departmentPauseAccess == target.access else {
            // The phone lost the connection while a question or a note was open. The alert that asked closes first,
            // because a note that comes in the same update is not shown.
            guard session.isServing(target.access), session.status != .live else { return }
            try? await Task.sleep(nanoseconds: 400_000_000)
            guard session.isServing(target.access) else { return }
            let held = loaded.map { $0.access == target.access && DepartmentPauseRules.isPaused(target.name, $0.state) } ?? false
            notice = Notice(note: !paused ? .notResumed : held ? .mayStillRun : .notPaused, target: target)
            return
        }
        guard running?.access != target.access else { return }
        let request = Running(access: target.access)
        changes += 1
        running = request
        let result = await session.setDepartmentPaused(name: target.name, paused: paused, expected: target.access)
        guard running?.id == request.id else { return }
        running = nil
        guard let result else { return }
        loaded = result.state.map { Loaded(state: $0, access: target.access) }
        if let note = result.note {
            notice = Notice(note: note, target: target)
        } else {
            Haptics.success()
            UIAccessibility.post(
                notification: .announcement,
                argument: paused ? String(localized: "Department paused") : String(localized: "Department resumed")
            )
        }
    }

    /// A question or a note about a computer that the phone left must not stay on the screen.
    func closeStale(session: Session) {
        if let target = confirming, target.access != session.departmentPauseAccess { confirming = nil }
        if let shown = notice, !session.isServing(shown.target.access) { notice = nil }
    }
}

extension DepartmentPauseNote {
    func text(_ department: String) -> String {
        switch self {
        case .mayStillRun: return String(localized: "Paused. Some work may still be running.")
        case .everyBotPaused: return String(localized: "\(department) is resumed, but every bot is still paused.")
        case let .stillPaused(count):
            return String(localized: "\(department) is resumed. Bots still paused on their own: \(count).")
        case .notPaused: return String(localized: "Could not pause the department.")
        case .notResumed: return String(localized: "Could not resume the department.")
        case .unknown: return String(localized: "Could not check if the department is paused.")
        }
    }
}

/// Reads the state while the home screen is in front, asks before a pause, and shows how it ended.
struct DepartmentPauseDialogs: ViewModifier {
    @ObservedObject var model: DepartmentPauseModel
    let covered: Bool

    @EnvironmentObject private var session: Session
    @Environment(\.scenePhase) private var scenePhase

    private var loadKey: DepartmentPauseModel.Subject? {
        !covered && scenePhase == .active ? DepartmentPauseModel.subject(session) : nil
    }

    func body(content: Content) -> some View {
        content
            .task(id: loadKey) {
                if loadKey != nil { await model.load(session: session) }
            }
            .onValueChange(of: session.departmentPauseAccess) { _ in model.closeStale(session: session) }
            .confirmationDialog(
                Text("Pause \(model.confirming?.name ?? "") department?"),
                isPresented: Binding(
                    get: { model.confirming != nil },
                    set: { if !$0 { model.confirming = nil } }
                ),
                titleVisibility: .visible,
                presenting: model.confirming
            ) { target in
                Button("Pause department", role: .destructive) {
                    Task { await model.change(target, paused: true, session: session) }
                }
                Button("Cancel", role: .cancel) {}
            } message: { _ in
                Text("Running work stops and does not come back. Its bots take no new work until you resume the department.")
            }
            .alert(
                Text(verbatim: model.notice.map { $0.note.text($0.target.name) } ?? ""),
                isPresented: Binding(
                    get: { model.notice != nil },
                    set: { if !$0 { model.notice = nil } }
                ),
                presenting: model.notice
            ) { shown in
                if shown.note.offersRetry {
                    Button("Try again") {
                        Task { await model.change(shown.target, paused: true, session: session) }
                    }
                }
                Button("OK", role: .cancel) {}
            }
    }
}
