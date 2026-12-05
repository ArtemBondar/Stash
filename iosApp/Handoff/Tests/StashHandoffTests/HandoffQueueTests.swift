import Foundation
import XCTest
@testable import StashHandoff

final class HandoffQueueTests: XCTestCase {
    func testUndoSurvivesCaptureAcknowledgementAndInterruptedPublication() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let queue = HandoffQueue(root: root)
        let capture = HandoffEnvelope(id: UUID(), text: "offline", createdAt: 1)
        let command = HandoffUndo(id: UUID(), capture: capture)
        try queue.publish(capture)
        let stale = try queue.pending()
        try queue.publishUndo(command)
        try queue.acknowledge(try XCTUnwrap(stale.first))
        XCTAssertEqual(try queue.pendingUndo(), [command])
        XCTAssertEqual(try queue.recoverySnapshot().count, 1)
        try queue.acknowledgeUndo(command)
        try JSONEncoder().encode(command).write(to: root.appendingPathComponent(".undo-stage-" + command.id.uuidString.lowercased()))
        XCTAssertEqual(try queue.pendingUndo(), [command])
        try queue.publishUndo(command)
        try queue.acknowledgeUndo(command)
        try queue.acknowledgeUndo(command)
        XCTAssertTrue(try queue.pendingUndo().isEmpty)
    }

    func testConcurrentCaptureAcknowledgementCannotRemoveUndo() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let queue = HandoffQueue(root: root)
        let capture = HandoffEnvelope(id: UUID(), text: "offline", createdAt: 1)
        let command = HandoffUndo(id: UUID(), capture: capture)
        try queue.publish(capture)
        let lock = NSLock()
        var failures: [Error] = []
        DispatchQueue.concurrentPerform(iterations: 2) { index in
            do {
                if index == 0 { try queue.acknowledge(capture) }
                else { try queue.publishUndo(command) }
            } catch {
                lock.lock(); failures.append(error); lock.unlock()
            }
        }
        XCTAssertTrue(failures.isEmpty)
        XCTAssertEqual(try queue.pendingUndo(), [command])
        XCTAssertTrue(try queue.pending().isEmpty)
    }

    func testRecoverySnapshotPreservesRawPendingAndQuarantinedBytes() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        let contents = ["item-unknown": Data("{\"version\":99}".utf8), ".stage-partial": Data([0xff, 0x00]), ".quarantine-bad": Data("broken".utf8)]
        for (name, data) in contents { try data.write(to: root.appendingPathComponent(name)) }
        let snapshot = try HandoffQueue(root: root).recoverySnapshot()
        XCTAssertEqual(Dictionary(uniqueKeysWithValues: snapshot.map { ($0.name, $0.bytes) }), contents)
        XCTAssertEqual(try Data(contentsOf: root.appendingPathComponent("item-unknown")), contents["item-unknown"])
    }

    func testRecoveryDocumentCombinesDatabaseAndRawFiles() throws {
        let database = "{\"format\":\"stash-native-export\",\"version\":1,\"tables\":{}}"
        let queue = "[{\"name\":\".quarantine-x\",\"bytes\":\"/wA=\"}]"
        let data = try RecoveryExport.document(databaseJSON: database, handoffJSON: queue)
        let document = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
        XCTAssertEqual(document["format"] as? String, "stash-native-export")
        let files = try XCTUnwrap(document["handoffFiles"] as? [[String: String]])
        XCTAssertEqual(files.first?["name"], ".quarantine-x")
        XCTAssertEqual(Data(base64Encoded: try XCTUnwrap(files.first?["bytes"])), Data([0xff, 0]))
        XCTAssertThrowsError(try RecoveryExport.document(databaseJSON: "not json", handoffJSON: queue))
    }

    func testRecoverySnapshotSurvivesAcknowledgementAfterSnapshot() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let queue = HandoffQueue(root: root)
        let entry = HandoffEnvelope(id: UUID(), text: "offline", createdAt: 123)
        try queue.publish(entry)
        let snapshot = try queue.recoverySnapshot()
        try queue.acknowledge(entry)
        XCTAssertTrue(try queue.recoverySnapshot().isEmpty)
        XCTAssertEqual(try JSONDecoder().decode(HandoffEnvelope.self, from: XCTUnwrap(snapshot.first).bytes), entry)
    }

    func testUnsupportedVersionRemainsAvailableForANewerApp() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        for prefix in ["item-", ".stage-"] {
            let file = root.appendingPathComponent(prefix + UUID().uuidString.lowercased())
            let bytes = Data("{\"version\":2}".utf8)
            try bytes.write(to: file)
            let queue = HandoffQueue(root: root)
            for _ in 0..<2 {
                XCTAssertThrowsError(try queue.pending()) { error in
                    guard case HandoffError.unsupportedVersion = error else { return XCTFail("Unexpected error: \(error)") }
                }
                XCTAssertEqual(try Data(contentsOf: file), bytes)
            }
            try FileManager.default.removeItem(at: file)
        }
    }
    func testConcurrentPublishersPreserveDistinctCapturesAndDeduplicateRetries() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let entries = (0..<20).map { HandoffEnvelope(id: UUID(), text: "capture \($0)", createdAt: Int64($0)) }
        let attempts = entries + entries
        let lock = NSLock()
        var failures: [Error] = []

        DispatchQueue.concurrentPerform(iterations: attempts.count) { index in
            do {
                try HandoffQueue(root: root).publish(attempts[index])
            } catch {
                lock.lock()
                failures.append(error)
                lock.unlock()
            }
        }

        XCTAssertTrue(failures.isEmpty, "Concurrent publishes failed: \(failures)")
        let pending = try HandoffQueue(root: root).pending()
        XCTAssertEqual(pending.count, entries.count)
        XCTAssertEqual(Set(pending.map(\.id)), Set(entries.map(\.id)))
        for entry in entries { XCTAssertTrue(pending.contains(entry)) }
    }

    func testCorruptPublishedEntryDoesNotPermanentlyBlockStageRecovery() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        let item = HandoffEnvelope(id: UUID(), text: "recover", createdAt: 7)
        let suffix = item.id.uuidString.lowercased()
        let corrupt = Data("incomplete".utf8)
        try corrupt.write(to: root.appendingPathComponent("item-" + suffix))
        try JSONEncoder().encode(item).write(to: root.appendingPathComponent(".stage-" + suffix))
        let queue = HandoffQueue(root: root)

        XCTAssertThrowsError(try queue.pending())
        let quarantine = try XCTUnwrap(FileManager.default.contentsOfDirectory(at: root, includingPropertiesForKeys: nil).first { $0.lastPathComponent.hasPrefix(".quarantine-") })
        XCTAssertEqual(try Data(contentsOf: quarantine), corrupt)
        XCTAssertEqual(try queue.pending(), [item])
    }
    func testMarkdownDocumentPreservesTextAndUnicodeBytes() throws {
        let markdown = "# Stash export\n\n```text\nПривіт 🌍\n```\n"
        let data = MarkdownExport.document(markdown: markdown)
        XCTAssertEqual(data, Data(markdown.utf8))
        XCTAssertEqual(String(data: data, encoding: .utf8), markdown)
    }

    func testSharedTextNormalizesProviderRepresentations() {
        XCTAssertEqual(sharedText(from: "plain"), "plain")
        XCTAssertEqual(sharedText(from: NSAttributedString(string: "attributed")), "attributed")
        XCTAssertEqual(sharedText(from: URL(string: "https://example.com")!), "https://example.com")
        XCTAssertEqual(sharedText(from: NSURL(string: "https://example.com")!), "https://example.com")
        XCTAssertNil(sharedText(from: URL(fileURLWithPath: "/tmp/shared.txt")))
        XCTAssertNil(sharedText(from: NSURL(fileURLWithPath: "/tmp/shared.txt")))
        XCTAssertEqual(sharedText(from: "file:///tmp/shared.txt"), "file:///tmp/shared.txt")
        XCTAssertEqual(sharedText(from: Data("hello 🌍".utf8)), "hello 🌍")
        XCTAssertNil(sharedText(from: Data([0xff])))
        XCTAssertNil(sharedText(from: nil))
    }

    func testPublishIsIdempotentAndRejectsConflictingContent() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let queue = HandoffQueue(root: root)
        let id = UUID()
        let item = HandoffEnvelope(id: id, text: "A link and https://example.com", createdAt: 42)
        try queue.publish(item)
        try queue.publish(item)
        XCTAssertEqual(try queue.pending(), [item])
        XCTAssertThrowsError(try queue.publish(HandoffEnvelope(id: id, text: "different", createdAt: 42)))
        XCTAssertEqual(try queue.pending(), [item])
    }

    func testRemovalAndCorruptEntriesPreserveOtherData() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let queue = HandoffQueue(root: root)
        let first = HandoffEnvelope(id: UUID(), text: "first", createdAt: 1)
        let second = HandoffEnvelope(id: UUID(), text: "second", createdAt: 2)
        try queue.publish(first)
        try queue.publish(second)
        try Data("bad".utf8).write(to: root.appendingPathComponent("item-\(UUID().uuidString.lowercased())"))
        XCTAssertThrowsError(try queue.pending())
        XCTAssertEqual(Set(try queue.pending().map(\.id)), Set([first.id, second.id]))
        XCTAssertTrue(try FileManager.default.contentsOfDirectory(atPath: root.path).contains { $0.hasPrefix(".quarantine-") })
    }
    func testRecoversStagedEntryAndAcknowledgesOnlyMatchingContent() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        let item = HandoffEnvelope(id: UUID(), text: "recover", createdAt: 7)
        let stage = root.appendingPathComponent(".stage-" + item.id.uuidString.lowercased())
        try JSONEncoder().encode(item).write(to: stage)
        let queue = HandoffQueue(root: root)
        XCTAssertEqual(try queue.pending(), [item])
        XCTAssertThrowsError(try queue.acknowledge(HandoffEnvelope(id: item.id, text: "different", createdAt: 7)))
        XCTAssertEqual(try queue.pending(), [item])
        try queue.acknowledge(item)
        XCTAssertTrue(try queue.pending().isEmpty)
    }

    func testCorruptStageIsPreservedForInspection() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        let bytes = Data("incomplete".utf8)
        try bytes.write(to: root.appendingPathComponent(".stage-" + UUID().uuidString.lowercased()))
        let queue = HandoffQueue(root: root)
        XCTAssertThrowsError(try queue.pending())
        let quarantined = try XCTUnwrap(FileManager.default.contentsOfDirectory(at: root, includingPropertiesForKeys: nil).first { $0.lastPathComponent.hasPrefix(".quarantine-") })
        XCTAssertEqual(try Data(contentsOf: quarantined), bytes)
        XCTAssertTrue(try queue.pending().isEmpty)
    }

}
