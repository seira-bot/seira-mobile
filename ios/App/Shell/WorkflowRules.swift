import CompanionCore
import SwiftUI

/// The words of the workflow screens, as the computer and the Android app write them.
enum WorkflowRules {
    typealias BotName = (String) -> String?

    /// The longest that one run may take. The computer stops it then.
    static let runLimitHours = 12
    private static let titleLength = 60

    static func shortened(_ text: String?) -> String {
        let trimmed = (text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let line = trimmed.split(whereSeparator: \.isNewline).first.map(String.init) ?? ""
        guard line.count > titleLength else { return line }
        return String(line.prefix(titleLength)).trimmingCharacters(in: .whitespaces) + "…"
    }

    /// Whole days or hours when the wait is one, else minutes.
    static func durationText(_ minutes: Int) -> String {
        let unit: Duration.UnitsFormatStyle.Unit
        if minutes > 0, minutes % 1_440 == 0 {
            unit = .days
        } else if minutes > 0, minutes % 60 == 0 {
            unit = .hours
        } else {
            unit = .minutes
        }
        return Duration.seconds(minutes * 60).formatted(.units(allowed: [unit], width: .abbreviated))
    }

    /// How long a step took, in whole minutes and at least one, or nil while it has no end.
    static func tookMinutes(_ run: WorkflowStepRun) -> Int? {
        guard let started = run.startedAt, let finished = run.finishedAt else { return nil }
        return max(1, Int(((finished - started) / 60_000).rounded()))
    }

    static func timeText(_ millis: Double) -> String {
        Date(timeIntervalSince1970: millis / 1_000).formatted(date: .abbreviated, time: .shortened)
    }

    static func operatorText(_ wire: String?) -> String? {
        switch wire {
        case "eq": String(localized: "equals")
        case "ne": String(localized: "does not equal")
        case "gt": String(localized: "is greater than")
        case "gte": String(localized: "is at least")
        case "lt": String(localized: "is less than")
        case "lte": String(localized: "is at most")
        case "contains": String(localized: "contains")
        case "exists": String(localized: "has a value")
        case "missing": String(localized: "is empty or missing")
        default: nil
        }
    }

    static func kindText(_ kind: WorkflowStepKind?) -> String {
        switch kind {
        case .input: String(localized: "Event data")
        case .rule: String(localized: "Rule")
        case .bot: String(localized: "Bot step")
        case .check: String(localized: "AI check")
        case .wait: String(localized: "Wait")
        case .post: String(localized: "Post results")
        case .note: String(localized: "Note")
        case nil: String(localized: "A step this app doesn't know yet")
        }
    }

    static func botTitle(_ botId: String?, _ botName: BotName) -> String {
        if botId == WorkflowStep.runBot { return String(localized: "The bot that did the run") }
        return botId.flatMap(botName) ?? String(localized: "No bot chosen")
    }

    /// The one line that names a step, as the computer writes it.
    static func stepTitle(_ step: WorkflowStep, _ botName: BotName) -> String {
        switch step.knownKind {
        case .input:
            return step.botId.flatMap(botName) ?? kindText(.input)
        case .rule:
            return ruleTitle(step)
        case .bot:
            return botTitle(step.botId, botName)
        case .check:
            return filled(shortened(step.question), or: String(localized: "No question written"))
        case .wait:
            return String(localized: "For \(durationText(step.minutes ?? 0))")
        case .post:
            return postTitle(step)
        case .note:
            return filled(shortened(step.text), or: String(localized: "Empty note"))
        case nil:
            return kindText(nil)
        }
    }

    private static func filled(_ text: String, or other: String) -> String { text.isEmpty ? other : text }

    private static func ruleTitle(_ step: WorkflowStep) -> String {
        guard let field = step.field, !field.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              let comparison = operatorText(step.operator)
        else { return kindText(.rule) }
        return [field, comparison, step.valueText].compactMap { $0 }.joined(separator: " ")
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func postTitle(_ step: WorkflowStep) -> String {
        switch step.destination {
        case "board": String(localized: "Add a task to the Board")
        case "spending": String(localized: "Spending")
        default: filled(shortened(step.text), or: String(localized: "Where the routine posts results"))
        }
    }

    static func usedByText(_ workflow: Workflow, _ routines: [Routine]) -> String {
        if workflow.builtIn != nil { return String(localized: "Starts by itself for run reviews") }
        let names = workflow.routines(in: routines).map(\.name)
        guard !names.isEmpty else { return String(localized: "No routine runs it") }
        return String(localized: "Used by \(names.joined(separator: ", "))")
    }

    /// Nil for a status this build does not know.
    static func runStatusText(_ run: WorkflowRun, graph: WorkflowGraph?, _ botName: BotName) -> String? {
        switch run.knownStatus {
        case .active:
            guard let step = graph?.step(run.currentStepId) else { return String(localized: "Working…") }
            return String(localized: "Working on \(stepTitle(step, botName))…")
        case .completed:
            return String(localized: "Done")
        case .failed:
            guard let step = graph?.step(run.failedStepId) else { return String(localized: "Failed") }
            return String(localized: "Failed at \(stepTitle(step, botName))")
        case .stopped:
            return String(localized: "Stopped")
        case nil:
            return nil
        }
    }

    static func runStatusColor(_ run: WorkflowRun) -> Color {
        switch run.knownStatus {
        case .completed: .seiraOk
        case .failed: .seiraBad
        default: .seiraInk3
        }
    }

    /// Nil for a status this build does not know.
    static func stepStatusText(_ run: WorkflowRun, _ step: WorkflowStep, _ botName: BotName) -> String? {
        guard let stepRun = run.stepRun(step.id) else {
            return run.isActive ? String(localized: "Not started") : String(localized: "Didn't run")
        }
        if stepRun.carried { return String(localized: "Done in an earlier run") }
        switch stepRun.knownStatus {
        case .waiting: return waitingText(stepRun, step, botName)
        case .running: return String(localized: "Working…")
        case .done: return doneText(stepRun, step)
        case .failed:
            return stepRun.errorCode == "delivery_failed" ? String(localized: "Delivery failed") : String(localized: "Failed")
        case .skipped: return String(localized: "Not taken")
        case .notRun: return String(localized: "Didn't run")
        case nil: return nil
        }
    }

    private static func waitingText(_ stepRun: WorkflowStepRun, _ step: WorkflowStep, _ botName: BotName) -> String {
        switch stepRun.waitingFor {
        case "bot":
            return String(localized: "Waits for \(botTitle(stepRun.botId ?? step.botId, botName)) to be free")
        case "person":
            return String(localized: "Waits for your answer")
        case "time":
            guard let resumeAt = stepRun.resumeAt else { return String(localized: "Working…") }
            return String(localized: "Waits until \(timeText(resumeAt))")
        default:
            return String(localized: "Working…")
        }
    }

    private static func doneText(_ stepRun: WorkflowStepRun, _ step: WorkflowStep) -> String {
        guard step.knownKind == .check || step.knownKind == .rule else { return String(localized: "Done") }
        switch stepRun.answer {
        case "yes": return String(localized: "Answered yes")
        case "no": return String(localized: "Answered no")
        default: return String(localized: "Done")
        }
    }

    /// What went wrong in the reader's language, or the computer's own words for a reason this build does not know.
    static func stepErrorText(_ stepRun: WorkflowStepRun, _ botName: BotName) -> String? {
        let bot = botTitle(stepRun.botId, botName)
        switch stepRun.errorCode {
        case "delivery_failed":
            return String(localized: "Check the message and destination before you try again.")
        case "bot_missing":
            return String(localized: "This step's bot is gone. Choose another bot in the workflow, then run again from here.")
        case "bot_busy_too_long":
            return String(localized: "\(bot) was busy for too long. Run again from here when it's free.")
        case "turn_failed":
            return String(localized: "\(bot) couldn't finish this step. Open the chat to see why.")
        case "needs_person":
            return String(localized: "\(bot) asked you a question. Answer it in the chat, then run again from here.")
        case "check_unclear":
            return String(localized: "The answer wasn't a clear yes or no. Make the question clearer, then run again from here.")
        case "restart_cut":
            return String(localized: "Seira restarted while this step was running. Run again from here.")
        case "run_stopped":
            return String(localized: "The run was stopped before this step finished.")
        case "run_limit":
            return String(localized: "The run reached its limit of \(String(runLimitHours)) hours.")
        default:
            let words = (stepRun.error ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            return words.isEmpty ? nil : words
        }
    }

    /// Why the new words of a step are not saved.
    static func wordsProblemText(_ problem: WorkflowWordsEdit.Problem) -> String {
        switch problem {
        case .changed:
            return String(localized: "This workflow changed in the meantime. The new version is loaded and your text is still here. Save again to use your text.")
        case .changedUnread:
            return String(localized: "This workflow changed in the meantime, and the new version could not be loaded. Your text is still here. Try again.")
        case .stepGone:
            return String(localized: "This step is no longer in the workflow. Your text is still here, so you can copy it.")
        case .gone:
            return String(localized: "This workflow is gone. It may have been deleted on the computer.")
        case let .refused(reason: reason?):
            return String(localized: "Couldn't save: \(reason)")
        case .refused(reason: nil), .failed:
            return String(localized: "Couldn't save. Try again.")
        case .noRoute:
            return String(localized: "This computer can't take this change from a phone yet. Update Seira on it.")
        }
    }

    static func againText(_ outcome: WorkflowAgainOutcome, stepTitle: String) -> String {
        switch outcome {
        case .started:
            return String(localized: "Started a new run from \(stepTitle)")
        case let .conflict(reason):
            let text = String(localized: "This step can't run again now. Reload and try again.")
            let words = (reason ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            return words.isEmpty ? text : "\(text)\n\(words)"
        case .gone:
            return String(localized: "This run can't start again. Its routine or workflow was removed.")
        case .refused:
            return String(localized: "This phone has no permission to run steps again.")
        case .failed:
            return String(localized: "Couldn't start the run. Try again.")
        }
    }
}
