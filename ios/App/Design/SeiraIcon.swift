import SwiftUI
import UIKit

/// The prototype's own line icons, drawn on a 24-point grid with a round 1.8-point stroke. Generated from the
/// design's SVG paths: arcs are cubic curves, every point is absolute.
enum SeiraIcon: String, CaseIterable {
    case chat, inbox, clock, laptop, plus, back, close, right, downc, camera, image, file, calendar, monitor, thread, compose, sliders, share, code, goal, teach, shield, board, folder, globe, map, book, plug, gauge, layers, check, copy, retry, pin, trash, pencil, up, bell, help, logout, users, user, qr, search, more, crown, mic, phone, stop, pause, play, key, eye, speaker, swap

    /// Commands as numbers: 0 move x y, 1 line x y, 2 curve x1 y1 x2 y2 x y, 3 close.
    fileprivate var commands: [Double] {
        switch self {
        case .chat: return [0, 21, 11.5, 2, 21.005, 14.463, 19.449, 17.209, 16.905, 18.727, 2, 14.361, 20.245, 11.205, 20.311, 8.6, 18.9, 1, 3.5, 20.5, 1, 5.1, 15.9, 2, 3.597, 12.867, 4.062, 9.229, 6.278, 6.671, 2, 8.494, 4.113, 12.029, 3.134, 15.245, 4.189, 2, 18.461, 5.244, 20.73, 8.126, 21, 11.5, 3]
        case .inbox: return [0, 3.5, 13, 1, 8, 13, 1, 9.5, 16, 1, 14.5, 16, 1, 16, 13, 1, 20.5, 13, 0, 5.5, 5, 1, 18.5, 5, 1, 21, 13, 1, 21, 18.5, 1, 3, 18.5, 1, 3, 13, 3]
        case .clock: return [0, 12, 21, 2, 16.971, 21, 21, 16.971, 21, 12, 2, 21, 7.029, 16.971, 3, 12, 3, 2, 7.029, 3, 3, 7.029, 3, 12, 2, 3, 16.971, 7.029, 21, 12, 21, 3, 0, 12, 7.5, 1, 12, 12, 1, 15, 14]
        case .laptop: return [0, 5, 6.5, 2, 5, 5.672, 5.672, 5, 6.5, 5, 1, 17.5, 5, 2, 18.328, 5, 19, 5.672, 19, 6.5, 1, 19, 15, 1, 5, 15, 3, 0, 3, 18.5, 1, 21, 18.5]
        case .plus: return [0, 12, 5, 1, 12, 19, 0, 5, 12, 1, 19, 12]
        case .back: return [0, 15, 5, 1, 8, 12, 1, 15, 19]
        case .close: return [0, 6, 6, 1, 18, 18, 0, 18, 6, 1, 6, 18]
        case .right: return [0, 9, 5, 1, 16, 12, 1, 9, 19]
        case .downc: return [0, 5, 9, 1, 12, 16, 1, 19, 9]
        case .camera: return [0, 4, 8, 1, 7, 8, 1, 8.5, 5.5, 1, 15.5, 5.5, 1, 17, 8, 1, 20, 8, 1, 20, 19, 1, 4, 19, 3, 0, 12, 16, 2, 13.657, 16, 15, 14.657, 15, 13, 2, 15, 11.343, 13.657, 10, 12, 10, 2, 10.343, 10, 9, 11.343, 9, 13, 2, 9, 14.657, 10.343, 16, 12, 16, 3]
        case .image: return [0, 4, 5, 1, 20, 5, 1, 20, 19, 1, 4, 19, 3, 0, 4, 16, 1, 9, 11, 1, 13, 15, 1, 15, 13, 1, 20, 18, 0, 15, 9.5, 1, 15.01, 9.5]
        case .file: return [0, 6, 3, 1, 14, 3, 1, 18, 7, 1, 18, 21, 1, 6, 21, 3, 0, 14, 3, 1, 14, 7, 1, 18, 7]
        case .calendar: return [0, 4, 6, 1, 20, 6, 1, 20, 20, 1, 4, 20, 3, 0, 4, 10, 1, 20, 10, 0, 8, 3, 1, 8, 8, 0, 16, 3, 1, 16, 8]
        case .monitor: return [0, 3, 5, 1, 21, 5, 1, 21, 16, 1, 3, 16, 3, 0, 9, 20, 1, 15, 20, 0, 12, 16, 1, 12, 20]
        case .thread: return [0, 4, 6, 1, 20, 6, 0, 4, 12, 1, 20, 12, 0, 4, 18, 1, 13, 18]
        case .compose: return [0, 5, 20, 1, 19, 20, 0, 5, 16, 1, 5, 13, 1, 15, 3.5, 1, 18, 6.5, 1, 8, 16, 3]
        case .sliders: return [0, 4, 7, 1, 13, 7, 0, 17, 7, 1, 20, 7, 0, 4, 17, 1, 7, 17, 0, 11, 17, 1, 20, 17, 0, 15, 5, 1, 15, 9, 0, 9, 15, 1, 9, 19]
        case .share: return [0, 12, 15, 1, 12, 4, 0, 8, 8, 1, 12, 4, 1, 16, 8, 0, 5, 13, 1, 5, 20, 1, 19, 20, 1, 19, 13]
        case .code: return [0, 8, 8, 1, 4, 12, 1, 8, 16, 0, 16, 8, 1, 20, 12, 1, 16, 16]
        case .goal: return [0, 12, 21, 2, 16.971, 21, 21, 16.971, 21, 12, 2, 21, 7.029, 16.971, 3, 12, 3, 2, 7.029, 3, 3, 7.029, 3, 12, 2, 3, 16.971, 7.029, 21, 12, 21, 3, 0, 12, 16, 2, 14.209, 16, 16, 14.209, 16, 12, 2, 16, 9.791, 14.209, 8, 12, 8, 2, 9.791, 8, 8, 9.791, 8, 12, 2, 8, 14.209, 9.791, 16, 12, 16, 3]
        case .teach: return [0, 3, 9, 1, 12, 5, 1, 21, 9, 1, 12, 13, 3, 0, 7, 11, 1, 7, 16, 2, 10, 18, 14, 18, 17, 16, 1, 17, 11]
        case .shield: return [0, 12, 3, 1, 20, 6, 1, 20, 12, 2, 20, 16.5, 16.6, 19.8, 12, 21, 2, 7.4, 19.8, 4, 16.5, 4, 12, 1, 4, 6, 3]
        case .board: return [0, 4, 4, 1, 8.5, 4, 1, 8.5, 20, 1, 4, 20, 3, 0, 10, 4, 1, 14.5, 4, 1, 14.5, 14, 1, 10, 14, 3, 0, 16, 4, 1, 20, 4, 1, 20, 17, 1, 16, 17, 3]
        case .folder: return [0, 3, 6, 1, 9, 6, 1, 11, 8.5, 1, 21, 8.5, 1, 21, 19, 1, 3, 19, 3]
        case .globe: return [0, 12, 21, 2, 16.971, 21, 21, 16.971, 21, 12, 2, 21, 7.029, 16.971, 3, 12, 3, 2, 7.029, 3, 3, 7.029, 3, 12, 2, 3, 16.971, 7.029, 21, 12, 21, 3, 0, 3, 12, 1, 21, 12, 0, 12, 3, 2, 15, 6, 15, 18, 12, 21, 0, 12, 3, 2, 9, 6, 9, 18, 12, 21]
        case .map: return [0, 9, 4, 1, 15, 4, 1, 15, 9, 1, 9, 9, 3, 0, 3, 15, 1, 9, 15, 1, 9, 20, 1, 3, 20, 3, 0, 15, 15, 1, 21, 15, 1, 21, 20, 1, 15, 20, 3, 0, 12, 9, 1, 12, 12, 0, 6, 15, 1, 6, 12, 1, 18, 12, 1, 18, 15]
        case .book: return [0, 5, 4, 1, 15, 4, 2, 17.209, 4, 19, 5.791, 19, 8, 1, 19, 20, 1, 9, 20, 2, 6.791, 20, 5, 18.209, 5, 16, 3, 0, 5, 16, 2, 5, 13.791, 6.791, 12, 9, 12, 1, 19, 12]
        case .plug: return [0, 9, 3, 1, 9, 8, 0, 15, 3, 1, 15, 8, 0, 6, 8, 1, 18, 8, 1, 18, 11, 2, 18, 14.314, 15.314, 17, 12, 17, 2, 8.686, 17, 6, 14.314, 6, 11, 3, 0, 12, 17, 1, 12, 21]
        case .gauge: return [0, 4.5, 17, 2, 2.593, 13.424, 3.476, 8.998, 6.61, 6.428, 2, 9.744, 3.857, 14.256, 3.857, 17.39, 6.428, 2, 20.524, 8.998, 21.407, 13.424, 19.5, 17, 0, 12, 15, 1, 16, 10]
        case .layers: return [0, 12, 3, 1, 21, 8, 1, 12, 13, 1, 3, 8, 3, 0, 3, 13, 1, 12, 18, 1, 21, 13]
        case .check: return [0, 5, 12.5, 1, 9.5, 17, 1, 19, 7]
        case .copy: return [0, 9, 9, 1, 20, 9, 1, 20, 20, 1, 9, 20, 3, 0, 5, 15, 1, 4, 15, 1, 4, 4, 1, 15, 4, 1, 15, 5]
        case .retry: return [0, 20, 12, 2, 20.004, 15.797, 17.339, 19.074, 13.621, 19.843, 2, 9.903, 20.613, 6.156, 18.663, 4.653, 15.176, 2, 3.15, 11.689, 4.306, 7.626, 7.418, 5.452, 2, 10.53, 3.277, 14.743, 3.59, 17.5, 6.2, 0, 20, 4, 1, 20, 9, 1, 15, 9]
        case .pin: return [0, 9, 4, 1, 15, 4, 1, 14, 10, 1, 17, 13, 1, 7, 13, 1, 10, 10, 3, 0, 12, 13, 1, 12, 20]
        case .trash: return [0, 5, 7, 1, 19, 7, 0, 10, 7, 1, 10, 4, 1, 14, 4, 1, 14, 7, 0, 7, 7, 1, 8, 20, 1, 16, 20, 1, 17, 7]
        case .pencil: return [0, 4, 20, 1, 8, 19, 1, 19, 8, 1, 16, 5, 1, 5, 16, 3]
        case .up: return [0, 12, 19, 1, 12, 5, 0, 6, 11, 1, 12, 5, 1, 18, 11]
        case .bell: return [0, 6, 17, 1, 6, 11, 2, 6, 7.686, 8.686, 5, 12, 5, 2, 15.314, 5, 18, 7.686, 18, 11, 1, 18, 17, 1, 20, 19, 1, 4, 19, 3, 0, 10, 21.5, 1, 14, 21.5]
        case .help: return [0, 12, 21, 2, 16.971, 21, 21, 16.971, 21, 12, 2, 21, 7.029, 16.971, 3, 12, 3, 2, 7.029, 3, 3, 7.029, 3, 12, 2, 3, 16.971, 7.029, 21, 12, 21, 3, 0, 9.5, 9.5, 2, 9.504, 8.253, 10.428, 7.199, 11.664, 7.031, 2, 12.9, 6.864, 14.071, 7.633, 14.407, 8.834, 2, 14.744, 10.035, 14.143, 11.301, 13, 11.8, 2, 12.3, 12.1, 12, 12.7, 12, 13.5, 0, 12, 17, 1, 12.01, 17]
        case .logout: return [0, 10, 4, 1, 5, 4, 1, 5, 20, 1, 10, 20, 0, 15, 8, 1, 19, 12, 1, 15, 16, 0, 19, 12, 1, 9, 12]
        case .users: return [0, 9, 11, 2, 10.933, 11, 12.5, 9.433, 12.5, 7.5, 2, 12.5, 5.567, 10.933, 4, 9, 4, 2, 7.067, 4, 5.5, 5.567, 5.5, 7.5, 2, 5.5, 9.433, 7.067, 11, 9, 11, 3, 0, 3, 20, 2, 3, 16.686, 5.686, 14, 9, 14, 2, 12.314, 14, 15, 16.686, 15, 20, 0, 16, 4.5, 2, 17.329, 5.031, 18.201, 6.319, 18.201, 7.75, 2, 18.201, 9.181, 17.329, 10.469, 16, 11, 0, 18, 14.5, 2, 19.954, 15.624, 21.113, 17.749, 21, 20]
        case .user: return [0, 12, 12, 2, 14.209, 12, 16, 10.209, 16, 8, 2, 16, 5.791, 14.209, 4, 12, 4, 2, 9.791, 4, 8, 5.791, 8, 8, 2, 8, 10.209, 9.791, 12, 12, 12, 3, 0, 4.5, 20, 2, 4.5, 15.858, 7.858, 12.5, 12, 12.5, 2, 16.142, 12.5, 19.5, 15.858, 19.5, 20]
        case .qr: return [0, 4, 4, 1, 10, 4, 1, 10, 10, 1, 4, 10, 3, 0, 14, 4, 1, 20, 4, 1, 20, 10, 1, 14, 10, 3, 0, 4, 14, 1, 10, 14, 1, 10, 20, 1, 4, 20, 3, 0, 14, 14, 1, 16, 14, 1, 16, 16, 1, 14, 16, 3, 0, 18, 18, 1, 20, 18, 1, 20, 20, 1, 18, 20, 3, 0, 18, 14, 1, 20, 14, 0, 14, 20, 1, 16, 20]
        case .search: return [0, 11, 18, 2, 14.866, 18, 18, 14.866, 18, 11, 2, 18, 7.134, 14.866, 4, 11, 4, 2, 7.134, 4, 4, 7.134, 4, 11, 2, 4, 14.866, 7.134, 18, 11, 18, 3, 0, 20, 20, 1, 16, 16]
        case .more: return [0, 6, 12, 1, 6.01, 12, 0, 12, 12, 1, 12.01, 12, 0, 18, 12, 1, 18.01, 12]
        case .crown: return [0, 3, 8, 1, 7.5, 12, 1, 12, 5, 1, 16.5, 12, 1, 21, 8, 1, 19, 18, 1, 5, 18, 3]
        case .mic: return [0, 12, 15, 2, 13.657, 15, 15, 13.657, 15, 12, 1, 15, 6, 2, 15, 4.343, 13.657, 3, 12, 3, 2, 10.343, 3, 9, 4.343, 9, 6, 1, 9, 12, 2, 9, 13.657, 10.343, 15, 12, 15, 3, 0, 6, 11.5, 2, 6, 14.814, 8.686, 17.5, 12, 17.5, 2, 15.314, 17.5, 18, 14.814, 18, 11.5, 0, 12, 17.5, 1, 12, 21]
        case .phone: return [0, 6, 3, 1, 10, 3, 1, 11.5, 8, 1, 9, 9.5, 2, 10.102, 11.942, 12.058, 13.898, 14.5, 15, 1, 16, 12.5, 1, 21, 14, 1, 21, 18, 2, 21, 19.657, 19.657, 21, 18, 21, 2, 9.716, 21, 3, 14.284, 3, 6, 2, 3, 4.343, 4.343, 3, 6, 3, 3]
        case .stop: return [0, 8, 8, 1, 16, 8, 1, 16, 16, 1, 8, 16, 3]
        case .pause: return [0, 9, 6, 1, 9, 18, 0, 15, 6, 1, 15, 18]
        case .play: return [0, 8, 5, 1, 19, 12, 1, 8, 19, 3]
        case .key: return [0, 14, 10, 2, 13.987, 8.339, 12.949, 6.859, 11.392, 6.281, 2, 9.835, 5.703, 8.083, 6.148, 6.99, 7.397, 2, 5.896, 8.647, 5.689, 10.443, 6.468, 11.909, 2, 7.248, 13.375, 8.852, 14.208, 10.5, 14, 1, 13, 16.5, 1, 15.5, 16.5, 1, 15.5, 19, 1, 18, 19, 1, 18, 16.5, 3]
        case .eye: return [0, 2.5, 12, 2, 2.5, 12, 6, 5.5, 12, 5.5, 2, 18, 5.5, 21.5, 12, 21.5, 12, 2, 21.5, 12, 18, 18.5, 12, 18.5, 2, 6, 18.5, 2.5, 12, 2.5, 12, 3, 0, 12, 15, 2, 13.657, 15, 15, 13.657, 15, 12, 2, 15, 10.343, 13.657, 9, 12, 9, 2, 10.343, 9, 9, 10.343, 9, 12, 2, 9, 13.657, 10.343, 15, 12, 15, 3]
        case .speaker: return [0, 4, 10, 1, 4, 14, 1, 8, 14, 1, 13, 18, 1, 13, 6, 1, 8, 10, 3, 0, 16.5, 9, 2, 17.361, 9.759, 17.854, 10.852, 17.854, 12, 2, 17.854, 13.148, 17.361, 14.241, 16.5, 15]
        case .swap: return [0, 8, 3, 1, 4, 7, 1, 8, 11, 0, 4, 7, 1, 20, 7, 0, 16, 21, 1, 20, 17, 1, 16, 13, 0, 20, 17, 1, 4, 17]
        }
    }
}

extension SeiraIcon {
    /// The icon on a `side`-point square.
    func path(in rect: CGRect) -> Path {
        let scale = min(rect.width, rect.height) / 24
        let origin = CGPoint(x: rect.midX - 12 * scale, y: rect.midY - 12 * scale)
        func point(_ x: Double, _ y: Double) -> CGPoint {
            CGPoint(x: origin.x + CGFloat(x) * scale, y: origin.y + CGFloat(y) * scale)
        }
        let values = commands
        var path = Path()
        var index = 0
        while index < values.count {
            let code = Int(values[index])
            index += 1
            switch code {
            case 0:
                path.move(to: point(values[index], values[index + 1]))
                index += 2
            case 1:
                path.addLine(to: point(values[index], values[index + 1]))
                index += 2
            case 2:
                path.addCurve(
                    to: point(values[index + 4], values[index + 5]),
                    control1: point(values[index], values[index + 1]),
                    control2: point(values[index + 2], values[index + 3])
                )
                index += 6
            default:
                path.closeSubpath()
            }
        }
        return path
    }
}

/// One icon as a shape, stroked like the design: 1.8 on the 24 grid, round ends and joins.
struct SeiraIconShape: Shape {
    let icon: SeiraIcon

    func path(in rect: CGRect) -> Path { icon.path(in: rect) }
}

/// An icon at `size` points in the current foreground colour. `filled` adds the soft fill of a chosen tab.
struct SeiraGlyph: View {
    let icon: SeiraIcon
    var size: CGFloat = 22
    var filled = false
    var weight: CGFloat = 1.8

    var body: some View {
        let shape = SeiraIconShape(icon: icon)
        let line = (filled ? 2 : weight) * size / 24
        ZStack {
            if filled { shape.fill(ForegroundStyle().opacity(0.24)) }
            shape.stroke(style: StrokeStyle(lineWidth: line, lineCap: .round, lineJoin: .round))
        }
        .frame(width: size, height: size)
    }
}

extension SeiraIcon {
    private static var cache: [String: UIImage] = [:]

    /// The icon as a template image, for the places that take only an image, such as system menus.
    @MainActor
    func menuImage(size: CGFloat = 21) -> Image {
        let key = "\(rawValue)-\(size)"
        if let cached = Self.cache[key] {
            return Image(uiImage: cached).renderingMode(.template)
        }
        let format = UIGraphicsImageRendererFormat()
        format.scale = UITraitCollection.current.displayScale > 0 ? UITraitCollection.current.displayScale : 3
        let rendered = UIGraphicsImageRenderer(size: CGSize(width: size, height: size), format: format).image { context in
            let cg = context.cgContext
            cg.setStrokeColor(UIColor.black.cgColor)
            cg.setLineWidth(1.8 * size / 24)
            cg.setLineCap(.round)
            cg.setLineJoin(.round)
            cg.addPath(path(in: CGRect(x: 0, y: 0, width: size, height: size)).cgPath)
            cg.strokePath()
        }.withRenderingMode(.alwaysTemplate)
        Self.cache[key] = rendered
        return Image(uiImage: rendered).renderingMode(.template)
    }
}

extension SeiraIcon {
    /// The design's icon for an SF Symbol name the app already uses, or nil where the design has none.
    init?(symbol: String) {
        let base = symbol.replacingOccurrences(of: ".fill", with: "")
        guard let icon = Self.symbols[base] else { return nil }
        self = icon
    }

    private static let symbols: [String: SeiraIcon] = [
        "bubble.left": .chat, "bubble.left.and.bubble.right": .chat, "text.bubble": .chat, "captions.bubble": .chat,
        "tray": .inbox, "clock": .clock, "clock.arrow.circlepath": .clock, "laptopcomputer": .laptop,
        "desktopcomputer": .laptop, "display": .monitor, "plus": .plus, "chevron.left": .back, "xmark": .close,
        "chevron.right": .right, "chevron.down": .downc, "camera": .camera, "photo": .image, "doc": .file,
        "doc.text": .file, "arrow.down.doc": .file, "calendar": .calendar, "calendar.badge.clock": .calendar,
        "square.and.pencil": .compose, "slider.horizontal.3": .sliders, "cpu": .sliders,
        "square.and.arrow.up": .share, "chevron.left.forwardslash.chevron.right": .code, "target": .goal,
        "graduationcap": .teach, "shield": .shield, "hand.raised": .shield, "lock": .shield, "folder": .folder,
        "globe": .globe, "point.3.connected.trianglepath.dotted": .map, "book": .book, "brain": .book,
        "powerplug": .plug, "link": .plug, "gauge.with.dots.needle.50percent": .gauge, "chart.bar": .gauge,
        "square.stack": .layers, "square.stack.3d.up": .layers, "checkmark": .check, "doc.on.doc": .copy,
        "arrow.clockwise": .retry, "pin": .pin, "trash": .trash, "pencil": .pencil, "arrow.up": .up,
        "bell": .bell, "questionmark.circle": .help, "rectangle.portrait.and.arrow.right": .logout,
        "person.2": .users, "person.crop.square": .users, "person": .user, "person.badge.plus": .user,
        "qrcode": .qr, "magnifyingglass": .search, "ellipsis": .more, "crown": .crown, "mic": .mic,
        "phone": .phone, "stop": .stop, "pause": .pause, "play": .play, "key": .key, "eye": .eye,
        "speaker.wave.2": .speaker, "plus.square.on.square": .compose, "phone.down": .phone,
    ]
}

/// A design icon where there is one, the SF Symbol otherwise.
struct DesignSymbol: View {
    let symbol: String
    var size: CGFloat = 22

    var body: some View {
        if let icon = SeiraIcon(symbol: symbol) {
            SeiraGlyph(icon: icon, size: size)
        } else {
            Image(systemName: symbol)
                .font(.system(size: size * 0.8, weight: .regular))
                .frame(width: size, height: size)
        }
    }
}

extension Image {
    /// For a system menu: the design icon for `symbol` where there is one.
    @MainActor
    static func design(_ symbol: String) -> Image {
        SeiraIcon(symbol: symbol)?.menuImage() ?? Image(systemName: symbol)
    }
}
