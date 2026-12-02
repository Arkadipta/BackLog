import SwiftUI

/// The main window: the app once the database is open, or why it isn't.
struct RootView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.openWindow) private var openWindow

    var body: some View {
        content
            .onAppear {
                let openWindow = openWindow
                app.openMainWindow = { openWindow(id: "main") }
            }
    }

    @ViewBuilder
    private var content: some View {
        switch app.phase {
        case .opening:
            // Opening takes a few milliseconds, so a spinner would only flash.
            Color.clear
        case .ready(let models):
            MainView(models: models)
        case .failed(let message):
            ContentUnavailableView {
                Label("Can’t open your tasks", systemImage: "exclamationmark.triangle")
            } description: {
                Text(message).textSelection(.enabled)
            } actions: {
                Button("Try Again") { Task { await app.open() } }
            }
        }
    }
}
