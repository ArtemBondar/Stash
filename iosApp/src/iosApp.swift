import KotlinModules
import SwiftUI

private let groupID = "group.org.example.stash"

struct ComposeView: UIViewControllerRepresentable {
    let entries: [HandoffEnvelope]
    let queue: HandoffQueue?
    func makeUIViewController(context: Context) -> some UIViewController {
        let captures = entries.map { SharedCapture(id: $0.id.uuidString.lowercased(), text: $0.text, createdAt: $0.createdAt) }
        return ViewControllerKt.ViewController(pending: captures) { id in
            guard let queue, let entry = entries.first(where: { $0.id.uuidString.lowercased() == id }) else { return }
            // A failed removal is safe: the database import is idempotent on the next launch.
            DispatchQueue.global(qos: .utility).async { try? queue.acknowledge(entry) }
        }
    }
    func updateUIViewController(_ uiViewController: UIViewControllerType, context: Context) {}
}

struct ContentView: View {
    @State private var result: Result<[HandoffEnvelope], Error>?
    @State private var openWithoutImport = false
    private let queue: HandoffQueue? = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: groupID)
        .map { HandoffQueue(root: $0.appendingPathComponent("captures", isDirectory: true)) }
    var body: some View {
        Group {
            if openWithoutImport {
                ComposeView(entries: [], queue: nil).ignoresSafeArea()
            } else if let queue, let result {
                switch result {
                case .success(let entries): ComposeView(entries: entries, queue: queue).ignoresSafeArea()
                case .failure: importFailure("Could not read shared captures. Reopen Stash to retry.")
                }
            } else if queue == nil {
                importFailure("Shared capture storage is unavailable.")
            } else {
                ProgressView("Reading shared captures…")
            }
        }.task {
            guard let queue else { return }
            result = await Task.detached { Result { try queue.pending() } }.value
        }
    }

    private func importFailure(_ message: String) -> some View {
        VStack(spacing: 16) {
            Text(message)
            Button("Open Stash without importing") { openWithoutImport = true }
        }.padding()
    }
}

@main
struct iosApp: App {
    var body: some Scene { WindowGroup { ContentView() } }
}
