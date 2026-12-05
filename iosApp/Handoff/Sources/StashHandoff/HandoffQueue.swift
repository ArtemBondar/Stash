import Darwin
import Foundation

/// Converts supported item-provider representations without losing their text.
func sharedText(from value: Any?) -> String? {
    switch value {
    case let text as String: return text
    case let text as NSAttributedString: return text.string
    case let url as URL: return url.isFileURL ? nil : url.absoluteString
    case let data as Data: return String(data: data, encoding: .utf8)
    default: return nil
    }
}

/// The identifier and creation time are retained when an entry is imported into Room.
public struct HandoffEnvelope: Codable, Equatable {
    public let version: Int
    public let id: UUID
    public let text: String
    public let createdAt: Int64

    public init(id: UUID, text: String, createdAt: Int64) {
        self.version = 1
        self.id = id
        self.text = text
        self.createdAt = createdAt
    }
}

/// An undo carries the original capture so it remains ordered after any stale snapshot.
public struct HandoffUndo: Codable, Equatable {
    public let version: Int
    public let id: UUID
    public let capture: HandoffEnvelope

    public init(id: UUID, capture: HandoffEnvelope) {
        self.version = 1
        self.id = id
        self.capture = capture
    }
}

public enum HandoffError: Error {
    case invalidEnvelope
    case conflict
    case corruptEntry
    case unsupportedVersion
}

public struct HandoffRecoveryFile: Codable, Equatable {
    public let name: String
    public let bytes: Data
}

public enum RecoveryExport {
    public static func document(databaseJSON: String, handoffJSON: String) throws -> Data {
        guard let databaseData = databaseJSON.data(using: .utf8),
              let handoffData = handoffJSON.data(using: .utf8),
              var document = try JSONSerialization.jsonObject(with: databaseData) as? [String: Any],
              let files = try JSONSerialization.jsonObject(with: handoffData) as? [[String: String]] else {
            throw HandoffError.invalidEnvelope
        }
        document["handoffFiles"] = files
        return try JSONSerialization.data(withJSONObject: document, options: [.sortedKeys])
    }
}

public enum MarkdownExport {
    public static func document(markdown: String) -> Data { Data(markdown.utf8) }
}

/// Cross-process file queue. Call acknowledge only after the database transaction commits.
public struct HandoffQueue {
    private let root: URL
    private let files = FileManager.default

    public init(root: URL) { self.root = root }

    public func publish(_ entry: HandoffEnvelope) throws {
        guard entry.version == 1, !entry.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw HandoffError.invalidEnvelope
        }
        try withLock {
            try recoverStages()
            let destination = url("item-", entry.id)
            if files.fileExists(atPath: destination.path) {
                guard try read(destination) == entry else { throw HandoffError.conflict }
                try flush(destination)
                try flush(root)
                return
            }
            let stage = url(".stage-", entry.id)
            let encoder = JSONEncoder()
            encoder.outputFormatting = [.sortedKeys]
            try encoder.encode(entry).write(to: stage, options: [.withoutOverwriting, .completeFileProtectionUntilFirstUserAuthentication])
            try flush(stage)
            try flush(root)
            try renameFile(stage, destination)
            try flush(root)
        }
    }

    /// Preserve even unknown or corrupt entries without parsing or mutating them.
    public func recoverySnapshot() throws -> [HandoffRecoveryFile] {
        try withLock {
            try files.contentsOfDirectory(at: root, includingPropertiesForKeys: nil)
                .filter { ["item-", ".stage-", "undo-", ".undo-stage-", ".quarantine-"].contains(where: $0.lastPathComponent.hasPrefix) }
                .sorted { $0.lastPathComponent < $1.lastPathComponent }
                .map { HandoffRecoveryFile(name: $0.lastPathComponent, bytes: try Data(contentsOf: $0)) }
        }
    }

    /// Commands are immutable and survive independently of capture acknowledgement.
    public func publishUndo(_ command: HandoffUndo) throws {
        guard command.version == 1, command.capture.version == 1,
              !command.capture.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw HandoffError.invalidEnvelope
        }
        try withLock {
            try recoverUndoStages()
            let destination = url("undo-", command.id)
            if files.fileExists(atPath: destination.path) {
                guard try readUndo(destination) == command else { throw HandoffError.conflict }
                try flush(destination); try flush(root)
                return
            }
            let stage = url(".undo-stage-", command.id)
            let encoder = JSONEncoder()
            encoder.outputFormatting = [.sortedKeys]
            try encoder.encode(command).write(to: stage, options: [.withoutOverwriting, .completeFileProtectionUntilFirstUserAuthentication])
            try flush(stage); try flush(root)
            try renameFile(stage, destination); try flush(root)
        }
    }

    public func pendingUndo() throws -> [HandoffUndo] {
        try withLock {
            try recoverUndoStages()
            return try files.contentsOfDirectory(at: root, includingPropertiesForKeys: nil)
                .filter { $0.lastPathComponent.hasPrefix("undo-") }
                .sorted { $0.lastPathComponent < $1.lastPathComponent }
                .map { file in
                    do {
                        let command = try readUndo(file)
                        guard file.lastPathComponent == url("undo-", command.id).lastPathComponent else { throw HandoffError.corruptEntry }
                        return command
                    } catch HandoffError.corruptEntry {
                        try quarantine(file); throw HandoffError.corruptEntry
                    }
                }
        }
    }

    public func acknowledgeUndo(_ command: HandoffUndo) throws {
        try withLock {
            let file = url("undo-", command.id)
            guard files.fileExists(atPath: file.path) else { return }
            guard try readUndo(file) == command else { throw HandoffError.conflict }
            try files.removeItem(at: file); try flush(root)
        }
    }

    private func readUndo(_ file: URL) throws -> HandoffUndo {
        let data = try Data(contentsOf: file)
        struct Version: Decodable { let version: Int }
        if let version = try? JSONDecoder().decode(Version.self, from: data), version.version != 1 {
            throw HandoffError.unsupportedVersion
        }
        if let command = try? JSONDecoder().decode(HandoffUndo.self, from: data), command.capture.version != 1 {
            throw HandoffError.unsupportedVersion
        }
        guard let command = try? JSONDecoder().decode(HandoffUndo.self, from: data),
              command.version == 1, command.capture.version == 1,
              !command.capture.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw HandoffError.corruptEntry
        }
        return command
    }

    private func recoverUndoStages() throws {
        for stage in try files.contentsOfDirectory(at: root, includingPropertiesForKeys: nil)
            where stage.lastPathComponent.hasPrefix(".undo-stage-") {
            let command: HandoffUndo
            do {
                command = try readUndo(stage)
                guard stage.lastPathComponent == url(".undo-stage-", command.id).lastPathComponent else { throw HandoffError.corruptEntry }
            } catch HandoffError.corruptEntry {
                try quarantine(stage); throw HandoffError.corruptEntry
            }
            let destination = url("undo-", command.id)
            if files.fileExists(atPath: destination.path) {
                let published: HandoffUndo
                do { published = try readUndo(destination) }
                catch HandoffError.corruptEntry { try quarantine(destination); throw HandoffError.corruptEntry }
                guard published == command else { throw HandoffError.conflict }
                try files.removeItem(at: stage)
            } else {
                try flush(stage); try renameFile(stage, destination)
            }
            try flush(root)
        }
    }

    public func pending() throws -> [HandoffEnvelope] {
        try withLock {
            try recoverStages()
            return try files.contentsOfDirectory(at: root, includingPropertiesForKeys: nil)
                .filter { $0.lastPathComponent.hasPrefix("item-") }
                .sorted { $0.lastPathComponent < $1.lastPathComponent }
                .map { file in
                    do {
                        let item = try read(file)
                        guard file.lastPathComponent == url("item-", item.id).lastPathComponent else { throw HandoffError.corruptEntry }
                        return item
                    } catch HandoffError.corruptEntry {
                        try quarantine(file)
                        throw HandoffError.corruptEntry
                    }
                }
        }
    }

    public func acknowledge(_ entry: HandoffEnvelope) throws {
        try withLock {
            let file = url("item-", entry.id)
            guard files.fileExists(atPath: file.path) else { return }
            guard try read(file) == entry else { throw HandoffError.conflict }
            try files.removeItem(at: file)
            try flush(root)
        }
    }

    private func recoverStages() throws {
        for stage in try files.contentsOfDirectory(at: root, includingPropertiesForKeys: nil)
            where stage.lastPathComponent.hasPrefix(".stage-") {
            let item: HandoffEnvelope
            do {
                item = try read(stage)
                guard stage.lastPathComponent == url(".stage-", item.id).lastPathComponent else { throw HandoffError.corruptEntry }
            } catch HandoffError.corruptEntry {
                try quarantine(stage)
                throw HandoffError.corruptEntry
            }
            let destination = url("item-", item.id)
            if files.fileExists(atPath: destination.path) {
                let published: HandoffEnvelope
                do {
                    published = try read(destination)
                } catch HandoffError.corruptEntry {
                    try quarantine(destination)
                    throw HandoffError.corruptEntry
                }
                guard published == item else { throw HandoffError.conflict }
                try files.removeItem(at: stage)
            } else {
                try flush(stage)
                try renameFile(stage, destination)
            }
            try flush(root)
        }
    }

    private func quarantine(_ file: URL) throws {
        try renameFile(file, root.appendingPathComponent(".quarantine-" + UUID().uuidString.lowercased()))
        try flush(root)
    }

    private func read(_ file: URL) throws -> HandoffEnvelope {
        let data = try Data(contentsOf: file)
        struct Version: Decodable { let version: Int }
        if let version = try? JSONDecoder().decode(Version.self, from: data), version.version != 1 {
            throw HandoffError.unsupportedVersion
        }
        guard let item = try? JSONDecoder().decode(HandoffEnvelope.self, from: data),
              item.version == 1, !item.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw HandoffError.corruptEntry
        }
        return item
    }

    private func url(_ prefix: String, _ id: UUID) -> URL {
        root.appendingPathComponent(prefix + id.uuidString.lowercased())
    }

    private func withLock<T>(_ action: () throws -> T) throws -> T {
        try files.createDirectory(at: root, withIntermediateDirectories: true)
        try flush(root.deletingLastPathComponent())
        let fd = open(root.appendingPathComponent(".lock").path, O_CREAT | O_RDWR, 0o600)
        guard fd >= 0 else { throw posixError() }
        defer { close(fd) }
        guard flock(fd, LOCK_EX) == 0 else { throw posixError() }
        defer { flock(fd, LOCK_UN) }
        return try action()
    }

    private func flush(_ file: URL) throws {
        let fd = open(file.path, O_RDONLY)
        guard fd >= 0 else { throw posixError() }
        defer { close(fd) }
        guard fsync(fd) == 0 else { throw posixError() }
    }

    private func renameFile(_ source: URL, _ destination: URL) throws {
        guard rename(source.path, destination.path) == 0 else { throw posixError() }
    }

    private func posixError() -> POSIXError { POSIXError(POSIXErrorCode(rawValue: errno) ?? .EIO) }
}
