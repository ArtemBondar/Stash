import KotlinModules
import SwiftUI
import UIKit

private let groupID = "group.org.example.stash"

struct ComposeView: UIViewControllerRepresentable {
    let entries: [HandoffEnvelope]
    let undos: [HandoffUndo]
    let revision: Int
    let queue: HandoffQueue?

    class Coordinator {
        let imports = HandoffImports()
        var submittedRevision: Int?
        weak var controller: UIViewController?

        static func prepare(database: String, queue: String) -> String? {
            guard let data = try? RecoveryExport.document(databaseJSON: database, handoffJSON: queue) else { return nil }
            return prepare(data: data, name: "Stash-export.json")
        }

        static func prepare(data: Data, name: String) -> String? {
            let directory = FileManager.default.temporaryDirectory.appendingPathComponent("stash-export-" + UUID().uuidString, isDirectory: true)
            do {
                try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: false, attributes: [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication])
                let file = directory.appendingPathComponent(name)
                try data.write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
                return file.path
            } catch {
                try? FileManager.default.removeItem(at: directory)
                return nil
            }
        }

        func share(path: String) -> Bool {
            let file = URL(fileURLWithPath: path)
            let directory = file.deletingLastPathComponent()
            guard let controller, controller.presentedViewController == nil else {
                try? FileManager.default.removeItem(at: directory)
                return false
            }
            let activity = UIActivityViewController(activityItems: [file], applicationActivities: nil)
            activity.completionWithItemsHandler = { _, _, _, _ in try? FileManager.default.removeItem(at: directory) }
            if let popover = activity.popoverPresentationController {
                popover.sourceView = controller.view
                popover.sourceRect = CGRect(x: controller.view.bounds.midX, y: controller.view.bounds.midY, width: 1, height: 1)
            }
            controller.present(activity, animated: true)
            return true
        }
    }
    func makeCoordinator() -> Coordinator { Coordinator() }
    func makeUIViewController(context: Context) -> some UIViewController {
        submit(context.coordinator)
        let coordinator = context.coordinator
        let queue = queue
        let controller = ViewControllerKt.ViewController(imports: coordinator.imports, snapshotQueue: {
            guard let queue, let files = try? queue.recoverySnapshot(),
                  let bytes = try? JSONEncoder().encode(files) else { return nil }
            return String(data: bytes, encoding: .utf8)
        }, prepareExport: { database, queue in
            Coordinator.prepare(database: database, queue: queue)
        }, prepareMarkdown: { markdown in
            Coordinator.prepare(data: MarkdownExport.document(markdown: markdown), name: "Stash-export.md")
        }, shareExport: { [weak coordinator] path in
            KotlinBoolean(value: coordinator?.share(path: path) ?? false)
        })
        coordinator.controller = controller
        return controller
    }
    func updateUIViewController(_ uiViewController: UIViewControllerType, context: Context) {
        submit(context.coordinator)
    }
    private func submit(_ coordinator: Coordinator) {
        guard coordinator.submittedRevision != revision else { return }
        coordinator.submittedRevision = revision
        let captures = entries.map { SharedCapture(id: $0.id.uuidString.lowercased(), text: $0.text, createdAt: $0.createdAt) }
        let commands = undos.map { SharedUndo(id: $0.id.uuidString.lowercased(), capture: SharedCapture(id: $0.capture.id.uuidString.lowercased(), text: $0.capture.text, createdAt: $0.capture.createdAt)) }
        coordinator.imports.submit(entries: captures, undos: commands, acknowledge: { id in
            guard let queue, let entry = entries.first(where: { $0.id.uuidString.lowercased() == id }) else { return }
            // A failed removal is safe: the database import is idempotent on the next attempt.
            DispatchQueue.global(qos: .utility).async { try? queue.acknowledge(entry) }
        }, acknowledgeUndo: { id in
            guard let queue, let command = undos.first(where: { $0.id.uuidString.lowercased() == id }) else { return }
            DispatchQueue.global(qos: .utility).async { try? queue.acknowledgeUndo(command) }
        })
    }
}

struct ContentView: View {
    @Environment(\.scenePhase) private var scenePhase
    @State private var entries: [HandoffEnvelope] = []
    @State private var undos: [HandoffUndo] = []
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
                    ComposeView(entries: entries, undos: undos, revision: revision, queue: queue).ignoresSafeArea(.keyboard)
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
            let result = await Task.detached { Result { (try queue.pending(), try queue.pendingUndo()) } }.value
            guard current == request else { return }
            switch result {
            case .success(let pending):
                entries = pending.0
                undos = pending.1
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
