#if DEBUG
import Foundation

/// Answers the requests of `-board-preview` from made-up data. `-board-preview-kind` picks the answer of the Board:
/// full, goals, empty, missing, refused or offline. A move of the full Board or of a part of a goal lasts until the app ends, and so
/// does a new todo of the full Board. A todo with the title "Refuse" is refused. Estates answers for
/// full and empty, and refuses a delete. Every request is intercepted, so no computer is reached.
final class BoardPreviewProtocol: URLProtocol {
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    private static var moved: [String: String] = [:]
    private static var added: [[String: Any]] = []

    override func startLoading() {
        let kind = UserDefaults.standard.string(forKey: "board-preview-kind") ?? "full"
        switch (request.url?.path ?? "", kind) {
        case ("/api/board", "offline"):
            client?.urlProtocol(self, didFailWithError: URLError(.cannotConnectToHost))
        case ("/api/board", "refused"):
            answer(403, ["error": "forbidden: this session lacks the client scope"])
        case ("/api/board", "empty"):
            answer(200, ["cards": [[String: Any]]()])
        case ("/api/board", "full"):
            answer(200, ["cards": Self.cards()])
        case ("/api/board", "goals"):
            answer(200, ["cards": Self.goalCards()])
        case ("/api/board/move", "full"), ("/api/board/move", "goals"):
            move()
        case ("/api/todos", "full"):
            addTodo()
        case ("/api/published-apps", "full"):
            answer(200, ["apps": Self.estates(), "included": ["used": 1, "max": 3]])
        case ("/api/published-apps", "empty"):
            answer(200, ["apps": [[String: Any]]()])
        case ("/api/published-apps/delete", _):
            answer(403, ["error": "This app isn't yours to delete.", "code": "forbidden"])
        case ("/api/routines", _):
            answer(200, ["routines": [[String: Any]](), "runs": [[String: Any]]()])
        case let (path, _):
            answer(404, ["error": "no route: \(request.httpMethod ?? "GET") \(path)"])
        }
    }

    override func stopLoading() {}

    private func addTodo() {
        guard let todos = sentBody()?["todos"] as? [[String: String]], let todo = todos.first,
              let title = todo["title"], let bot = todo["botId"] else {
            answer(400, ["error": "From a phone, add one todo at a time, with only a title, a note and a bot."])
            return
        }
        if title == "Refuse" {
            answer(403, ["error": "You cannot give work to this bot."])
            return
        }
        Self.added.append(Self.card("todo:new-\(Self.added.count)", "todo", "open", title, bot: bot, minutes: 0))
        answer(200, ["todos": [todo]])
    }

    private func sentBody() -> [String: Any]? {
        var data = request.httpBody ?? Data()
        if data.isEmpty, let stream = request.httpBodyStream {
            stream.open()
            defer { stream.close() }
            var buffer = [UInt8](repeating: 0, count: 1_024)
            while case let count = stream.read(&buffer, maxLength: buffer.count), count > 0 {
                data.append(contentsOf: buffer.prefix(count))
            }
        }
        return (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
    }

    private func move() {
        let body = sentBody()
        guard let id = body?["cardId"] as? String, let column = body?["column"] as? String else {
            answer(400, ["error": "cardId and a column of the Board are required, and reason is at most 200 characters"])
            return
        }
        if id == "handoff:3" {
            answer(409, ["error": "Forge is still working on it."])
            return
        }
        Self.moved[id] = column
        answer(200, ["ok": true])
    }

    private func answer(_ status: Int, _ body: [String: Any]) {
        let response = HTTPURLResponse(
            url: request.url!, statusCode: status, httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: (try? JSONSerialization.data(withJSONObject: body)) ?? Data())
        client?.urlProtocolDidFinishLoading(self)
    }

    private static func estates() -> [[String: Any]] {
        let at = (Date().timeIntervalSince1970 - 3_600) * 1000
        return [
            ["id": "page-menu", "source": "page", "title": "Bakery menu", "url": "https://example.com/",
             "bot": ["id": "preview-pixel", "name": "Pixel"], "publishedAt": at, "access": "link", "canDelete": true],
            ["id": "included-shop", "source": "included", "title": "Shop", "url": "", "publishedAt": at,
             "access": "unknown", "status": "not_live", "canDelete": false]
        ]
    }

    private static func cards() -> [[String: Any]] {
        let scout = "preview-scout", pixel = "preview-pixel", forge = "preview-forge"
        return added + [
            card("handoff:1", "todo", "queued", "Draft the launch post", bot: pixel, minutes: 6),
            card("todo:1", "todo", "open", "Find a venue for the team day", bot: "", minutes: 40),
            card("todo:2", "todo", "scheduled", "Renew the domain", bot: scout, minutes: 55),
            card("thread:1", "working", "running", "Release build", bot: forge, thread: "preview-thread-forge", minutes: 2),
            card("handoff:2", "needs-you", "needs-input", "App Store screenshots", bot: pixel, thread: "preview-thread-pixel",
                 minutes: 9, more: ["question": "Light or dark background?"]),
            card("handoff:3", "needs-you", "failed", "Upload the press kit", bot: forge, minutes: 25,
                 more: ["error": "The folder is full."]),
            card("handoff:4", "done", "completed", "Compare hotel prices", bot: scout, thread: "preview-thread-scout", minutes: 70),
            card("todo:3", "done", "completed", "Write the plan", bot: pixel, minutes: 80),
            card("handoff:5", "done", "closed", "Collect the invoices", bot: scout, minutes: 95,
                 more: ["closedBy": ["kind": "person", "name": "Ada"]])
        ]
    }

    private static func goalCards() -> [[String: Any]] {
        let scout = "preview-scout", pixel = "preview-pixel", forge = "preview-forge"
        let launch = ["parentCardId": "goal:1"]
        return [
            card("goal:1", "needs-you", "needs-input", "Launch the bakery site", bot: forge, thread: "preview-thread-forge",
                 minutes: 4, more: ["children": ["done": 1, "total": 3], "statusLine": "Light or dark background?"]),
            card("handoff:11", "done", "completed", "Write the menu text", bot: scout, minutes: 50, more: launch),
            card("handoff:12", "working", "running", "Build the order form", bot: forge, thread: "preview-thread-forge",
                 minutes: 2, more: launch),
            card("handoff:13", "needs-you", "needs-input", "Draw the header", bot: pixel, thread: "preview-thread-pixel",
                 minutes: 4, more: ["parentCardId": "goal:1", "question": "Light or dark background?"]),
            card("handoff:14", "done", "completed", "Compare hotel prices", bot: scout, minutes: 70)
        ]
    }

    private static func card(
        _ id: String, _ column: String, _ state: String, _ title: String,
        bot: String, thread: String? = nil, minutes: Double, more: [String: Any] = [:]
    ) -> [String: Any] {
        let at = (Date().timeIntervalSince1970 - minutes * 60) * 1000
        var card: [String: Any] = [
            "id": id, "kind": String(id.prefix { $0 != ":" }), "column": column, "state": state,
            "title": title, "botId": bot, "createdAt": at, "updatedAt": at
        ]
        if let thread { card["threadId"] = thread }
        card.merge(more) { $1 }
        if let column = moved[id] {
            let states = ["todo": "open", "working": "running", "done": "closed"]
            card["column"] = column
            card["state"] = states[column] ?? state
        }
        return card
    }
}
#endif
