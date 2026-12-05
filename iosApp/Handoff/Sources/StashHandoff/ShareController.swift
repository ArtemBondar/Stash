#if canImport(UIKit)
import UIKit
import UniformTypeIdentifiers

final class ShareController: UIViewController {
    private let status = UILabel()
    private let retry = UIButton(type: .system)
    private let done = UIButton(type: .system)
    private let undo = UIButton(type: .system)
    private var undoCommand: HandoffUndo?
    private var entry: HandoffEnvelope?
    private var started = false
    private var saved = false
    private var cancelled = false
    private var publicationUncertain = false
    private enum SharePart {
        case text(String)
        case provider(NSItemProvider)
    }
    private var pendingParts: [SharePart]?
    private var readValues: [String?] = []
    var providers: (() -> [NSItemProvider])?
    var inputItems: (() -> [NSExtensionItem])?
    var loadProvider: (NSItemProvider, String, @escaping (NSSecureCoding?, Error?) -> Void) -> Void = { provider, type, completion in
        provider.loadItem(forTypeIdentifier: type, options: nil, completionHandler: completion)
    }
    var sharedFolder: () -> URL? = { FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: "group.org.example.stash") }
    var publish: (HandoffEnvelope, URL) throws -> Void = { entry, folder in
        try HandoffQueue(root: folder.appendingPathComponent("captures", isDirectory: true)).publish(entry)
    }

    var publishUndo: (HandoffUndo, URL) throws -> Void = { command, folder in
        try HandoffQueue(root: folder.appendingPathComponent("captures", isDirectory: true)).publishUndo(command)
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
        undo.setTitle("Undo", for: .normal)
        undo.addTarget(self, action: #selector(requestUndo), for: .touchUpInside)
        undo.isHidden = true
        let stack = UIStackView(arrangedSubviews: [status, retry, undo, done])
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
        let parts: [SharePart]
        if let pendingParts {
            parts = pendingParts
        } else if let providers {
            parts = providers().map { .provider($0) }
        } else {
            let items = inputItems?() ?? (extensionContext?.inputItems as? [NSExtensionItem] ?? [])
            parts = items.flatMap { item -> [SharePart] in
                var itemParts: [SharePart] = []
                if let text = item.attributedContentText?.string, !text.isEmpty {
                    itemParts.append(.text(text))
                }
                itemParts.append(contentsOf: (item.attachments ?? []).map { .provider($0) })
                return itemParts
            }
        }
        let supported = parts.allSatisfy { part in
            switch part {
            case .text: return true
            case .provider(let provider):
                return provider.hasItemConformingToTypeIdentifier(UTType.text.identifier) || provider.hasItemConformingToTypeIdentifier(UTType.url.identifier)
            }
        }
        guard !parts.isEmpty, supported else {
            status.text = "This content cannot be saved to Stash."
            done.setTitle("Done", for: .normal)
            done.isHidden = false
            return
        }
        if pendingParts == nil {
            pendingParts = parts
            readValues = parts.map { part -> String? in
                if case .text(let text) = part { return text }
                return nil
            }
        }
        let group = DispatchGroup()
        var containsFile = false
        for (index, part) in parts.enumerated() where readValues[index] == nil {
            guard case .provider(let provider) = part else { continue }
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
        if undoCommand != nil { requestUndo() } else if entry == nil { readSharedContent() } else { save() }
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
                    self.undo.isHidden = false
                }
            } catch {
                DispatchQueue.main.async {
                    self.publicationUncertain = true
                    self.showUncertainPublication()
                }
            }
        }
    }
    @objc func requestUndo() {
        guard let entry else { return }
        let command = undoCommand ?? HandoffUndo(id: UUID(), capture: entry)
        undoCommand = command
        guard let folder = sharedFolder() else {
            status.text = "Could not request undo. Please retry."
            retry.isHidden = false; undo.isHidden = true
            return
        }
        retry.isHidden = true; undo.isHidden = true; done.isHidden = true
        status.text = "Requesting undo…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                try self.publishUndo(command, folder)
                DispatchQueue.main.async {
                    self.status.text = "Undo requested. Open Stash to move this item to Trash."
                    self.done.isHidden = false
                }
            } catch {
                DispatchQueue.main.async {
                    self.status.text = "Undo may have been requested. Retry to confirm."
                    self.retry.isHidden = false; self.done.isHidden = false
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
