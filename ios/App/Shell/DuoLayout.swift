import CompanionCore
import SwiftUI
import UIKit

/// The screens of iPhone Duo, told apart by shape: its outer screen (466 × 678 pt) and its inner screen upright
/// (626 × 890 pt) are much wider for their height than any other iPhone, and the open inner screen
/// (890 × 626 pt) lies on its side. The iOS 26 SDK has no API that names the device.
enum DuoForm: String, Equatable {
    case none, closed, open, tall

    static func of(_ size: CGSize) -> DuoForm {
        #if DEBUG
        if let forced = Self.forced { return forced }
        #endif
        guard UIDevice.current.userInterfaceIdiom == .phone, size.width > 0, size.height > 0 else { return .none }
        let short = min(size.width, size.height)
        let long = max(size.width, size.height)
        guard short / long > 0.6 else { return .none }
        if size.width > size.height { return size.width >= 800 ? .open : .none }
        return short >= 600 ? .tall : .closed
    }

    #if DEBUG
    /// `-duo-form closed|open|tall` draws a Duo layout on any simulator, for the UI tests.
    private static let forced: DuoForm? = {
        let arguments = ProcessInfo.processInfo.arguments
        guard let index = arguments.firstIndex(of: "-duo-form"), arguments.indices.contains(index + 1) else { return nil }
        return DuoForm(rawValue: arguments[index + 1])
    }()
    #endif
}

/// The column on the right edge of iPhone Duo, as Apple's own apps lay it out there: the app's actions at the
/// top, its tabs as icons lower down, and search at the bottom.
struct HomeRail: View {
    @Binding var tab: HomeTab
    let inboxCount: Int
    let automationsNeedYou: Bool
    let updates: [ChatUpdate]
    let openUpdates: () -> Void
    let openSearch: () -> Void
    let route: (HomeRoute) -> Void
    let new: (HomeNewAction) -> Void

    static let width: CGFloat = 72

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(spacing: 14) {
            HomeActionsCapsule(vertical: true, route: route, new: new)
            if let first = updates.first {
                Button(action: openUpdates) {
                    HeadStack(colors: [first.chat.color], size: 40, overlap: 0)
                        .frame(width: 52, height: 52)
                        .contentShape(Circle())
                }
                .buttonStyle(.plain)
                .glassCapsule()
                .accessibilityLabel("Updates")
                .accessibilityIdentifier("updates-button")
            }
            Spacer(minLength: 12)
            tabs
            GlassIconButton(icon: .search, size: 56, glyph: 24, action: openSearch)
                .accessibilityLabel("Search chats and bots")
                .accessibilityIdentifier("home-search")
        }
        .padding(.top, 8)
        .padding(.bottom, 10)
        .frame(width: Self.width)
        .frame(maxHeight: .infinity)
        .background(Color.seiraPanel.ignoresSafeArea())
        .overlay(alignment: .leading) {
            Rectangle().fill(Color.seiraLine).frame(width: 0.5).ignoresSafeArea()
        }
    }

    private var tabs: some View {
        VStack(spacing: 0) {
            ForEach(HomeTab.allCases, id: \.self) { item in
                Button {
                    withAnimation(reduceMotion ? nil : .spring(response: 0.34, dampingFraction: 0.78)) { tab = item }
                } label: {
                    icon(item)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text(item.title))
                .accessibilityIdentifier("tab-\(item.rawValue)")
                .accessibilityAddTraits(tab == item ? .isSelected : [])
                .accessibilityValue(AutomationsDot.spoken(item, needsYou: automationsNeedYou))
            }
        }
        .padding(4)
        .glassCapsule(interactive: false)
        .onValueChange(of: tab) { _ in Haptics.selection() }
    }

    private func icon(_ item: HomeTab) -> some View {
        let selected = item == tab
        return SeiraGlyph(icon: item.icon, size: 23, filled: selected)
            .foregroundStyle(selected ? Color.seiraAccFg : Color.seiraInk)
            .frame(width: 48, height: 52)
            .background {
                if selected { Capsule().fill(Color.seiraInk.opacity(0.10)) }
            }
            .overlay(alignment: .topTrailing) {
                if item == .inbox, inboxCount > 0 {
                    Text(verbatim: inboxCount > 99 ? "99+" : "\(inboxCount)")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundStyle(Color.seiraOnAcc)
                        .padding(.horizontal, 4)
                        .frame(minWidth: 17, minHeight: 17)
                        .background(Color.seiraAcc, in: Capsule())
                        .offset(x: 2, y: 4)
                        .accessibilityLabel("\(inboxCount) waiting")
                }
                if item == .automations, automationsNeedYou { AutomationsDot().offset(x: -9, y: 11) }
            }
            .contentShape(Capsule())
    }
}
