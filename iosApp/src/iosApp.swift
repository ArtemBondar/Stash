import KotlinModules
import SwiftUI

private let groupID = "group.org.example.stash"

struct ComposeView: UIViewControllerRepresentable {
    let entries: [HandoffEnvelope]
    let revision: Int
    let queue: HandoffQueue?

    class Coordinator {
        let imports = HandoffImports()
        var submittedRevision: Int?
    }
    func makeCoordinator() -> Coordinator { Coordinator() }
    func makeUIViewController(context: Context) -> some UIViewController {
        submit(context.coordinator)
        return ViewControllerKt.ViewController(imports: context.coordinator.imports)
    }
    func updateUIViewController(_ uiViewController: UIViewControllerType, context: Context) {
        submit(context.coordinator)
    }
    private func submit(_ coordinator: Coordinator) {
        guard coordinator.submittedRevision != revision else { return }
        coordinator.submittedRevision = revision
        let captures = entries.map { SharedCapture(id: $0.id.uuidString.lowercased(), text: $0.text, createdAt: $0.createdAt) }
        coordinator.imports.submit(entries: captures) { id in
            guard let queue, let entry = entries.first(where: { $0.id.uuidString.lowercased() == id }) else { return }
            // A failed removal is safe: the database import is idempotent on the next attempt.
            DispatchQueue.global(qos: .utility).async { try? queue.acknowledge(entry) }
        }
    }
}

struct ContentView: View {
    @Environment(\.scenePhase) private var scenePhase
    @State private var entries: [HandoffEnvelope] = []
    @State private var revision = 0
    @State private var request = 0
    @State private var opened = false
    @State private var readFailed = false
    @State private var updateRequired = false
    private let queue: HandoffQueue? = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: groupID)
        .map { HandoffQueue(root: $0.appendingPathComponent("captures", isDirectory: true)) }

    var body: some View {
        Group {
            if opened {
                VStack(spacing: 0) {
                    if readFailed { failureMessage }
                    ComposeView(entries: entries, revision: revision, queue: queue).ignoresSafeArea()
                }
            } else if readFailed {
                VStack(spacing: 16) {
                    failureMessage
                    Button("Open Stash without importing") { opened = true }
                }.padding()
            } else {
                ProgressView("Reading shared captures…")
            }
        }
        .task { if scenePhase == .active { reload() } }
        .onChange(of: scenePhase) { phase in
            if phase == .active { reload() }
        }
    }

    private var failureMessage: some View {
        VStack {
            Text(updateRequired ? "Update Stash to import shared captures." : "Could not read shared captures.")
            Button("Retry") { reload() }
        }
    }

    private func reload() {
        request += 1
        let current = request
        guard let queue else { readFailed = true; return }
        Task {
            let result = await Task.detached { Result { try queue.pending() } }.value
            guard current == request else { return }
            switch result {
            case .success(let pending):
                entries = pending
                revision += 1
                readFailed = false
                updateRequired = false
                opened = true
            case .failure(let error):
                if case HandoffError.unsupportedVersion = error { updateRequired = true }
                else { updateRequired = false }
                readFailed = true
            }
        }
    }
}

@main
struct iosApp: App {
    var body: some Scene { WindowGroup { ContentView() } }
}
