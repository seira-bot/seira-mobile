import CompanionCore
import SwiftUI

struct AboutView: View {
    @EnvironmentObject private var session: Session
    @State private var computerVersion: String?

    private var appVersion: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
    }

    private var computer: Connection? {
        session.status == .live ? session.connection : nil
    }

    private var lines: [AboutLine] {
        AboutLine.lines(appVersion: appVersion, computerName: computer?.name, computerVersion: computerVersion)
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 8) {
                SeiraMark(size: 64)
                    .accessibilityHidden(true)
                    .padding(.bottom, 8)
                ForEach(lines, id: \.self) { line in
                    text(line)
                        .font(.seira(15))
                        .foregroundStyle(Color.seiraInk2)
                        .multilineTextAlignment(.center)
                }
            }
            .frame(maxWidth: .infinity)
            .padding(.horizontal, 16)
            .padding(.top, 36)
        }
        .navigationTitle("About Seira")
        .seiraPageChrome()
        .task(id: computer?.id) {
            computerVersion = nil
            guard computer != nil else { return }
            let environment = await session.serverEnvironment()
            guard !Task.isCancelled else { return }
            computerVersion = environment?.version
        }
    }

    private func text(_ line: AboutLine) -> Text {
        switch line {
        case let .app(version):
            return Text("Version \(version)")
        case let .computer(name, version):
            return Text("Connected to \(name) · version \(version)")
        }
    }
}
