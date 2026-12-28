#if DEBUG
import Foundation

/// Answers the requests of `-workflow-preview` from made-up data. `-workflow-preview-kind` picks the answer of the
/// workflow routes: full, empty, missing, refused or offline. The kinds `words-changed`, `words-refused`, `words-missing`
/// and `words-old` are `full` with another answer to new words of a step: the workflow changed in the meantime, a
/// refusal, no route, or a computer whose version has no route. Every request is intercepted, so no computer is reached.
final class WorkflowPreviewProtocol: URLProtocol {
    private static let othersWords = "Put the digest on the website and pin it."
    private static let wordsLock = NSLock()
    private static var newWords: [String: String] = [:]

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let asked = UserDefaults.standard.string(forKey: "workflow-preview-kind") ?? "full"
        let kind = asked.hasPrefix("words-") ? "full" : asked
        let path = request.url?.path ?? ""
        if path == "/api/routines" {
            answer(200, ["routines": kind == "full" ? [Self.routine()] : [], "runs": [[String: Any]]()])
        } else if path == "/api/health", asked == "words-old" {
            answer(200, ["version": "0.1.246"])
        } else if path == "/api/workflows/preview-digest/words", kind == "full", asked != "words-missing" {
            let (status, body) = Self.wordsAnswer(asked, Self.body(of: request))
            answer(status, body)
        } else if path.hasPrefix("/api/workflow"), kind == "offline" {
            client?.urlProtocol(self, didFailWithError: URLError(.cannotConnectToHost))
        } else if path.hasPrefix("/api/workflow"), kind == "refused" {
            answer(403, ["error": "forbidden: this session lacks the client scope"])
        } else if path == "/api/workflows", kind == "empty" {
            answer(200, ["workflows": [[String: Any]]()])
        } else if kind == "full", let (status, body) = Self.fullAnswer(path) {
            answer(status, body)
        } else {
            answer(404, ["error": "no route: \(request.httpMethod ?? "GET") \(path)"])
        }
    }

    override func stopLoading() {}

    private func answer(_ status: Int, _ body: [String: Any]) {
        let response = HTTPURLResponse(
            url: request.url!, statusCode: status, httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: (try? JSONSerialization.data(withJSONObject: body)) ?? Data())
        client?.urlProtocolDidFinishLoading(self)
    }

    private static func body(of request: URLRequest) -> [String: Any] {
        var data = request.httpBody ?? Data()
        if let stream = request.httpBodyStream {
            stream.open()
            defer { stream.close() }
            var buffer = [UInt8](repeating: 0, count: 4_096)
            while true {
                let count = stream.read(&buffer, maxLength: buffer.count)
                guard count > 0 else { break }
                data.append(contentsOf: buffer[0..<count])
            }
        }
        return (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] ?? [:]
    }

    private static func wordsAnswer(_ kind: String, _ body: [String: Any]) -> (Int, [String: Any]) {
        if kind == "words-refused" {
            return (403, ["error": "You can chat with Forge, but not change it."])
        }
        if kind == "words-changed", words(of: "publish") == nil {
            keep(othersWords, for: "publish")
            return (409, ["error": "This workflow changed. Reload it and try again.", "code": "workflow_changed"])
        }
        for step in body["steps"] as? [[String: Any]] ?? [] {
            if let id = step["id"] as? String, let text = step["text"] as? String { keep(text, for: id) }
        }
        return (200, ["workflow": digest()])
    }

    private static func words(of stepId: String) -> String? {
        wordsLock.withLock { newWords[stepId] }
    }

    private static func keep(_ text: String, for stepId: String) {
        wordsLock.withLock { newWords[stepId] = text }
    }

    private static func fullAnswer(_ path: String) -> (Int, [String: Any])? {
        switch path {
        case "/api/workflows": (200, ["workflows": [digest(), review()]])
        case "/api/workflows/preview-digest": (200, ["workflow": digest()])
        case "/api/workflows/preview-digest/runs": (200, ["runs": [failedRun(), completedRun()]])
        case "/api/workflow-runs/preview-run-failed": (200, ["run": failedRun(graph: true)])
        case "/api/workflow-runs/preview-run-failed/steps/publish/run-again": (201, ["run": startedRun()])
        default: nil
        }
    }

    private static func minutesAgo(_ minutes: Double) -> Double {
        ((Date().timeIntervalSince1970 - minutes * 60) * 1000).rounded()
    }

    private static func routine() -> [String: Any] {
        let schedule: [String: Any] = ["type": "daily", "time": "09:00", "weekdays": [5]]
        return ["id": "preview-routine", "name": "Friday digest", "prompt": "", "botId": "preview-scout", "runOn": "seira",
         "enabled": true, "schedule": schedule, "durationMinutes": 30,
         "createdAt": minutesAgo(9_000), "updatedAt": minutesAgo(9_000), "workflowId": "preview-digest"]
    }

    private static func startedRun() -> [String: Any] {
        ["id": "preview-run-again", "routineId": "preview-routine", "routineName": "Friday digest",
         "botId": "preview-scout", "runOn": "seira", "scheduledFor": minutesAgo(0), "status": "queued",
         "manual": true, "createdAt": minutesAgo(0)]
    }

    private static func graph() -> [String: Any] {
        let steps: [[String: Any]] = [
            ["id": "collect", "kind": "bot", "botId": "preview-scout", "instruction": "Collect this week's bakery news."],
            ["id": "check", "kind": "check", "question": "Is there anything new this week?"],
            ["id": "pause", "kind": "wait", "minutes": 120],
            ["id": "publish", "kind": "bot", "botId": "preview-forge", "instruction": "Put the digest on the website."],
            ["id": "skip", "kind": "post", "text": "Nothing new this week."],
            ["id": "hint", "kind": "note", "text": "Runs before the Friday meeting."]
        ]
        let connections: [[String: Any]] = [
            ["id": "c1", "from": "collect", "to": "check"],
            ["id": "c2", "from": "check", "to": "pause", "branch": "yes"],
            ["id": "c3", "from": "check", "to": "skip", "branch": "no"],
            ["id": "c4", "from": "pause", "to": "publish"]
        ]
        return ["steps": steps, "connections": connections]
    }

    private static func digest() -> [String: Any] {
        var workflow = graph()
        var changed = false
        var steps = workflow["steps"] as? [[String: Any]] ?? []
        for index in steps.indices {
            guard let id = steps[index]["id"] as? String, let text = words(of: id) else { continue }
            changed = true
            switch steps[index]["kind"] as? String {
            case "check": steps[index]["question"] = text
            case "post": steps[index]["text"] = text
            default: steps[index]["instruction"] = text
            }
        }
        workflow["steps"] = steps
        workflow["id"] = "preview-digest"
        workflow["name"] = "Weekly digest"
        workflow["createdAt"] = minutesAgo(9_000)
        workflow["updatedAt"] = minutesAgo(changed ? 0 : 9_000)
        return workflow
    }

    private static func review() -> [String: Any] {
        ["id": "preview-review", "name": "Run review", "builtIn": "run-review", "createdAt": minutesAgo(9_000),
         "updatedAt": minutesAgo(9_000), "connections": [[String: Any]](),
         "steps": [["id": "review", "kind": "bot", "botId": "@run", "instruction": "Look at how the run went."]]]
    }

    private static func failedRun(graph withGraph: Bool = false) -> [String: Any] {
        var collect = stepRun("collect", "done", bot: "preview-scout", from: 180, to: 172)
        collect["output"] = "Two new breads and longer opening hours."
        var check = stepRun("check", "done", from: 172, to: 171)
        check["answer"] = "yes"
        let pause = stepRun("pause", "done", from: 171, to: 51)
        var publish = stepRun("publish", "failed", bot: "preview-forge", from: 51, to: 48)
        publish["errorCode"] = "turn_failed"
        let skip: [String: Any] = ["stepId": "skip", "status": "skipped"]

        var failed = run("preview-run-failed", "failed", startedMinutesAgo: 180)
        failed["stepRuns"] = [collect, check, pause, publish, skip]
        if withGraph { failed["graph"] = graph() }
        return failed
    }

    private static func completedRun() -> [String: Any] {
        run("preview-run-completed", "completed", startedMinutesAgo: 10_260)
    }

    private static func run(_ id: String, _ status: String, startedMinutesAgo minutes: Double) -> [String: Any] {
        ["runId": id, "workflowId": "preview-digest", "routineId": "preview-routine", "workflowName": "Weekly digest",
         "status": status, "start": ["kind": "manual", "id": "preview-routine"], "stepRuns": [[String: Any]](),
         "createdAt": minutesAgo(minutes), "updatedAt": minutesAgo(minutes)]
    }

    private static func stepRun(
        _ id: String, _ status: String, bot: String? = nil, from: Double, to: Double
    ) -> [String: Any] {
        var run: [String: Any] = [
            "stepId": id, "status": status, "startedAt": minutesAgo(from), "finishedAt": minutesAgo(to)
        ]
        if let bot {
            run["botId"] = bot
            run["threadId"] = bot.replacingOccurrences(of: "preview-", with: "preview-thread-")
        }
        return run
    }
}
#endif
