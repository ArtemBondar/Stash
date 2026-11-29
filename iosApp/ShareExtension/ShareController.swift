import UIKit
import UniformTypeIdentifiers

final class ShareController: UIViewController {
    private let status = UILabel()
    private let retry = UIButton(type: .system)
    private let done = UIButton(type: .system)
    private var entry: HandoffEnvelope?
    private var started = false

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemBackground
        status.text = "Reading shared content…"
        status.numberOfLines = 0
        retry.setTitle("Retry", for: .normal)
        retry.addTarget(self, action: #selector(save), for: .touchUpInside)
        retry.isHidden = true
        done.setTitle("Done", for: .normal)
        done.addTarget(self, action: #selector(finish), for: .touchUpInside)
        done.isHidden = true
        let stack = UIStackView(arrangedSubviews: [status, retry, done])
        stack.axis = .vertical; stack.spacing = 16; stack.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(stack)
        NSLayoutConstraint.activate([stack.centerYAnchor.constraint(equalTo: view.centerYAnchor), stack.leadingAnchor.constraint(equalTo: view.layoutMarginsGuide.leadingAnchor), stack.trailingAnchor.constraint(equalTo: view.layoutMarginsGuide.trailingAnchor)])
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        guard !started else { return }; started = true
        let providers = (extensionContext?.inputItems as? [NSExtensionItem] ?? []).flatMap { $0.attachments ?? [] }
        let supported = providers.filter { $0.hasItemConformingToTypeIdentifier(UTType.text.identifier) || $0.hasItemConformingToTypeIdentifier(UTType.url.identifier) }
        guard !supported.isEmpty, supported.count == providers.count else {
            status.text = "This content cannot be saved to Stash."; return
        }
        let group = DispatchGroup()
        var values = Array<String?>(repeating: nil, count: supported.count)
        for (index, provider) in supported.enumerated() {
            group.enter()
            let type = provider.hasItemConformingToTypeIdentifier(UTType.text.identifier) ? UTType.text.identifier : UTType.url.identifier
            provider.loadItem(forTypeIdentifier: type, options: nil) { value, error in
                let text = error == nil ? ((value as? String) ?? (value as? URL)?.absoluteString) : nil
                DispatchQueue.main.async { values[index] = text; group.leave() }
            }
        }
        group.notify(queue: .main) { [weak self] in
            guard let self else { return }
            guard values.allSatisfy({ $0 != nil }) else { self.status.text = "Could not read shared content."; return }
            let text = values.compactMap { $0 }.joined(separator: "\n")
            guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { self.status.text = "Shared content is empty."; return }
            self.entry = HandoffEnvelope(id: UUID(), text: text, createdAt: Int64(Date().timeIntervalSince1970 * 1000))
            self.save()
        }
    }

    @objc private func save() {
        guard let entry, let folder = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: "group.org.example.stash") else { status.text = "Shared storage is unavailable."; return }
        retry.isHidden = true; status.text = "Saving…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                try HandoffQueue(root: folder.appendingPathComponent("captures", isDirectory: true)).publish(entry)
                DispatchQueue.main.async { self.status.text = "Saved to Stash"; self.done.isHidden = false }
            } catch {
                DispatchQueue.main.async { self.status.text = "Could not save. Please retry."; self.retry.isHidden = false }
            }
        }
    }
    @objc private func finish() { extensionContext?.completeRequest(returningItems: nil) }
}
