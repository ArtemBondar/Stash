#if canImport(UIKit)
import UIKit
import UniformTypeIdentifiers

final class ShareController: UIViewController {
    private let status = UILabel()
    private let retry = UIButton(type: .system)
    private let done = UIButton(type: .system)
    private var entry: HandoffEnvelope?
    private var started = false
    private var saved = false
    private var cancelled = false
    private var publicationUncertain = false
    private var pendingProviders: [NSItemProvider]?
    private var readValues: [String?] = []
    var providers: (() -> [NSItemProvider])?
    var loadProvider: (NSItemProvider, String, @escaping (NSSecureCoding?, Error?) -> Void) -> Void = { provider, type, completion in
        provider.loadItem(forTypeIdentifier: type, options: nil, completionHandler: completion)
    }
    var sharedFolder: () -> URL? = { FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: "group.org.example.stash") }
    var publish: (HandoffEnvelope, URL) throws -> Void = { entry, folder in
        try HandoffQueue(root: folder.appendingPathComponent("captures", isDirectory: true)).publish(entry)
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemBackground
        status.text = "Reading shared content…"
        status.numberOfLines = 0
        retry.setTitle("Retry", for: .normal)
        retry.addTarget(self, action: #selector(retryFailedOperation), for: .touchUpInside)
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
        readSharedContent()
    }

    private func readSharedContent() {
        retry.isHidden = true
        done.setTitle("Cancel", for: .normal)
        done.isHidden = false
        status.text = "Reading shared content…"
        let providers = pendingProviders ?? (providers?() ?? (extensionContext?.inputItems as? [NSExtensionItem] ?? []).flatMap { $0.attachments ?? [] })
        let supported = providers.filter { $0.hasItemConformingToTypeIdentifier(UTType.text.identifier) || $0.hasItemConformingToTypeIdentifier(UTType.url.identifier) }
        guard !supported.isEmpty, supported.count == providers.count else {
            status.text = "This content cannot be saved to Stash."
            done.setTitle("Done", for: .normal)
            done.isHidden = false
            return
        }
        if pendingProviders == nil {
            pendingProviders = supported
            readValues = Array(repeating: nil, count: supported.count)
        }
        let group = DispatchGroup()
        var containsFile = false
        for (index, provider) in supported.enumerated() where readValues[index] == nil {
            group.enter()
            let type = provider.hasItemConformingToTypeIdentifier(UTType.text.identifier) ? UTType.text.identifier : UTType.url.identifier
            loadProvider(provider, type) { [weak self] value, error in
                let text = error == nil ? sharedText(from: value) : nil
                let isFile = error == nil && (value as? URL)?.isFileURL == true
                DispatchQueue.main.async {
                    containsFile = containsFile || isFile
                    self?.readValues[index] = text
                    group.leave()
                }
            }
        }
        group.notify(queue: .main) { [weak self] in
            guard let self, !self.cancelled else { return }
            if containsFile {
                self.status.text = "Files cannot be saved to Stash yet."
                self.done.setTitle("Done", for: .normal)
                self.done.isHidden = false
                return
            }
            guard self.readValues.allSatisfy({ $0 != nil }) else {
                self.status.text = "Could not read shared content. Please retry."
                self.retry.isHidden = false
                self.done.setTitle("Cancel", for: .normal)
                self.done.isHidden = false
                return
            }
            let text = self.readValues.compactMap { $0 }.joined(separator: "\n")
            guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                self.status.text = "Shared content is empty."
                self.done.setTitle("Done", for: .normal)
                self.done.isHidden = false
                return
            }
            self.entry = HandoffEnvelope(id: UUID(), text: text, createdAt: Int64(Date().timeIntervalSince1970 * 1000))
            self.save()
        }
    }

    @objc func retryFailedOperation() {
        if entry == nil { readSharedContent() } else { save() }
    }

    private func save() {
        guard let entry else { return }
        guard let folder = sharedFolder() else {
            if publicationUncertain {
                showUncertainPublication()
            } else {
                status.text = "Shared storage is unavailable. Please retry."
                retry.isHidden = false
                done.setTitle("Cancel", for: .normal)
                done.isHidden = false
            }
            return
        }
        retry.isHidden = true; done.isHidden = true; status.text = "Saving…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                try self.publish(entry, folder)
                DispatchQueue.main.async {
                    self.saved = true
                    self.done.setTitle("Done", for: .normal)
                    self.status.text = "Saved to Stash"
                    self.done.isHidden = false
                }
            } catch {
                DispatchQueue.main.async {
                    self.publicationUncertain = true
                    self.showUncertainPublication()
                }
            }
        }
    }
    private func showUncertainPublication() {
        status.text = "This may have been saved. Retry to confirm, or close."
        retry.isHidden = false
        done.setTitle("Close", for: .normal)
        done.isHidden = false
    }

    @objc func finish() {
        if saved {
            extensionContext?.completeRequest(returningItems: nil)
        } else {
            cancelled = true
            done.isHidden = true
            status.text = "Cancelled."
            extensionContext?.cancelRequest(withError: NSError(domain: NSCocoaErrorDomain, code: NSUserCancelledError))
        }
    }
}

#endif
