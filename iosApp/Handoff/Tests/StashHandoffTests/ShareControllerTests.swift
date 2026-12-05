#if canImport(UIKit)
import Foundation
import UIKit
import UniformTypeIdentifiers
import XCTest
@testable import StashHandoff

final class ShareControllerTests: XCTestCase {
    @MainActor
    func testUndoReportsRequestAndRetriesSameCommand() throws {
        let controller = ShareController()
        let item = NSExtensionItem()
        item.attributedContentText = NSAttributedString(string: "Shared note")
        controller.inputItems = { [item] }
        controller.sharedFolder = { FileManager.default.temporaryDirectory }
        controller.publish = { _, _ in }
        var commands: [HandoffUndo] = []
        controller.publishUndo = { command, _ in
            commands.append(command)
            if commands.count == 1 { throw HandoffError.conflict }
        }
        controller.loadViewIfNeeded()
        controller.beginAppearanceTransition(true, animated: false)
        controller.endAppearanceTransition()
        let stack = try XCTUnwrap(controller.view.subviews.compactMap { $0 as? UIStackView }.first)
        let status = try XCTUnwrap(stack.arrangedSubviews[0] as? UILabel)
        let retry = try XCTUnwrap(stack.arrangedSubviews[1] as? UIButton)
        let undo = try XCTUnwrap(stack.arrangedSubviews[2] as? UIButton)
        expectation(for: NSPredicate { _, _ in status.text == "Saved to Stash" }, evaluatedWith: nil)
        waitForExpectations(timeout: 5)
        XCTAssertFalse(undo.isHidden)
        controller.requestUndo()
        expectation(for: NSPredicate { _, _ in !retry.isHidden }, evaluatedWith: nil)
        waitForExpectations(timeout: 5)
        controller.retryFailedOperation()
        expectation(for: NSPredicate { _, _ in status.text == "Undo requested. Open Stash to move this item to Trash." }, evaluatedWith: nil)
        waitForExpectations(timeout: 5)
        XCTAssertEqual(commands.count, 2)
        if commands.count == 2 { XCTAssertEqual(commands[0], commands[1]) }
    }

    @MainActor
    func testMultipleURLsAreSavedTogetherInShareOrder() throws {
        let controller = ShareController()
        let first = NSItemProvider(object: URL(string: "https://example.com/first")! as NSURL)
        let second = NSItemProvider(object: URL(string: "https://example.com/second?q=two")! as NSURL)
        controller.providers = { [first, second] }
        var callbacks: [(NSSecureCoding?, Error?) -> Void] = []
        controller.loadProvider = { _, _, completion in callbacks.append(completion) }
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        controller.sharedFolder = { root }
        let published = expectation(description: "batch published")
        controller.publish = { entry, folder in
            try HandoffQueue(root: folder).publish(entry)
            published.fulfill()
        }
        controller.loadViewIfNeeded()
        controller.beginAppearanceTransition(true, animated: false)
        controller.endAppearanceTransition()
        XCTAssertEqual(callbacks.count, 2)
        guard callbacks.count == 2 else { return }
        callbacks[1](URL(string: "https://example.com/second?q=two")! as NSURL, nil)
        callbacks[0](URL(string: "https://example.com/first")! as NSURL, nil)
        wait(for: [published], timeout: 5)
        let entries = try HandoffQueue(root: root).pending()
        XCTAssertEqual(entries.count, 1)
        XCTAssertEqual(entries.first?.text, "https://example.com/first\nhttps://example.com/second?q=two")
    }

    @MainActor
    func testTextOnlyExtensionItemIsCaptured() {
        let controller = ShareController()
        let item = NSExtensionItem()
        item.attributedContentText = NSAttributedString(string: "Shared note")
        controller.inputItems = { [item] }
        controller.sharedFolder = { FileManager.default.temporaryDirectory }
        let saved = expectation(description: "text saved")
        controller.publish = { entry, _ in
            XCTAssertEqual(entry.text, "Shared note")
            saved.fulfill()
        }
        controller.loadViewIfNeeded()
        controller.beginAppearanceTransition(true, animated: false)
        controller.endAppearanceTransition()
        wait(for: [saved], timeout: 5)
    }

    @MainActor
    func testExtensionItemTextAndAttachmentsPreserveOrder() {
        let controller = ShareController()
        let first = NSExtensionItem()
        first.attributedContentText = NSAttributedString(string: "Comment")
        first.attachments = [NSItemProvider(object: "https://example.com" as NSString)]
        let second = NSExtensionItem()
        second.attributedContentText = NSAttributedString(string: "Second")
        second.attachments = [NSItemProvider(object: "tail" as NSString)]
        controller.inputItems = { [first, second] }
        controller.sharedFolder = { FileManager.default.temporaryDirectory }
        let saved = expectation(description: "ordered content saved")
        controller.publish = { entry, _ in
            XCTAssertEqual(entry.text, "Comment\nhttps://example.com\nSecond\ntail")
            saved.fulfill()
        }
        controller.loadViewIfNeeded()
        controller.beginAppearanceTransition(true, animated: false)
        controller.endAppearanceTransition()
        wait(for: [saved], timeout: 5)
    }

    @MainActor
    func testItemTextWithUnsupportedAttachmentIsNotPublished() throws {
        let controller = ShareController()
        let item = NSExtensionItem()
        item.attributedContentText = NSAttributedString(string: "Comment")
        item.attachments = [NSItemProvider(item: Data() as NSData, typeIdentifier: UTType.image.identifier)]
        controller.inputItems = { [item] }
        controller.publish = { _, _ in XCTFail("A partial share must not be published") }
        controller.loadViewIfNeeded()
        controller.beginAppearanceTransition(true, animated: false)
        controller.endAppearanceTransition()
        let stack = try XCTUnwrap(controller.view.subviews.compactMap { $0 as? UIStackView }.first)
        let status = try XCTUnwrap(stack.arrangedSubviews[0] as? UILabel)
        XCTAssertEqual(status.text, "This content cannot be saved to Stash.")
    }

    @MainActor
    func testFileURLInMixedShareDoesNotPublishPartialContent() throws {
        let controller = ShareController()
        let text = NSItemProvider(object: "keep this" as NSString)
        let file = NSItemProvider(object: "placeholder" as NSString)
        controller.providers = { [text, file] }
        controller.loadProvider = { provider, _, completion in
            completion(provider === text ? "keep this" as NSString : URL(fileURLWithPath: "/tmp/shared.txt") as NSURL, nil)
        }
        controller.sharedFolder = { FileManager.default.temporaryDirectory }
        controller.publish = { _, _ in XCTFail("A file URL must not be published as captured content") }
        controller.loadViewIfNeeded()
        controller.beginAppearanceTransition(true, animated: false)
        controller.endAppearanceTransition()
        let stack = try XCTUnwrap(controller.view.subviews.compactMap { $0 as? UIStackView }.first)
        let status = try XCTUnwrap(stack.arrangedSubviews[0] as? UILabel)
        let retry = try XCTUnwrap(stack.arrangedSubviews[1] as? UIButton)
        let done = try XCTUnwrap(stack.arrangedSubviews[3] as? UIButton)
        let failure = expectation(for: NSPredicate { _, _ in status.text == "Files cannot be saved to Stash yet." }, evaluatedWith: nil)
        wait(for: [failure], timeout: 5)
        XCTAssertTrue(retry.isHidden)
        XCTAssertEqual(done.title(for: .normal), "Done")
        XCTAssertFalse(done.isHidden)
    }

    @MainActor
    func testRetryReadsOnlyFailedProviderAndPreservesOriginalOrder() throws {
        let controller = ShareController()
        let first = NSItemProvider(object: "first" as NSString)
        let second = NSItemProvider(object: "second" as NSString)
        controller.providers = { [first, second] }
        var firstReads = 0
        var secondReads = 0
        controller.loadProvider = { provider, _, completion in
            if provider === first {
                firstReads += 1
                completion(firstReads == 1 ? "original" as NSString : "changed" as NSString, nil)
            } else {
                secondReads += 1
                if secondReads == 1 { completion(nil, NSError(domain: "test", code: 1)) }
                else { completion("link https://example.com" as NSString, nil) }
            }
        }
        controller.sharedFolder = { FileManager.default.temporaryDirectory }
        let saved = expectation(description: "complete original share saved")
        controller.publish = { entry, _ in
            XCTAssertEqual(entry.text, "original\nlink https://example.com")
            saved.fulfill()
        }
        controller.loadViewIfNeeded()
        controller.beginAppearanceTransition(true, animated: false)
        controller.endAppearanceTransition()
        let stack = try XCTUnwrap(controller.view.subviews.compactMap { $0 as? UIStackView }.first)
        let retry = try XCTUnwrap(stack.arrangedSubviews[1] as? UIButton)
        let failure = expectation(for: NSPredicate { _, _ in !retry.isHidden }, evaluatedWith: nil)
        wait(for: [failure], timeout: 5)
        controller.retryFailedOperation()
        wait(for: [saved], timeout: 5)
        XCTAssertEqual(firstReads, 1)
        XCTAssertEqual(secondReads, 2)
    }

    @MainActor
    func testUnsupportedContentOffersDismissal() throws {
        let controller = ShareController()
        controller.providers = { [] }
        controller.loadViewIfNeeded()
        controller.beginAppearanceTransition(true, animated: false)
        controller.endAppearanceTransition()
        let stack = try XCTUnwrap(controller.view.subviews.compactMap { $0 as? UIStackView }.first)
        let done = try XCTUnwrap(stack.arrangedSubviews[3] as? UIButton)
        XCTAssertFalse(done.isHidden)
    }

    @MainActor
    func testEmptyContentOffersDismissal() throws {
        let controller = ShareController()
        controller.providers = { [NSItemProvider(object: "  " as NSString)] }
        controller.loadViewIfNeeded()
        controller.beginAppearanceTransition(true, animated: false)
        controller.endAppearanceTransition()
        let stack = try XCTUnwrap(controller.view.subviews.compactMap { $0 as? UIStackView }.first)
        let done = try XCTUnwrap(stack.arrangedSubviews[3] as? UIButton)
        let shown = expectation(for: NSPredicate { _, _ in !done.isHidden }, evaluatedWith: nil)
        wait(for: [shown], timeout: 5)
    }

    @MainActor
    func testReadFailureCanRetryAndSaveOriginalContent() throws {
        let controller = ShareController()
        var attempts = 0
        let provider = NSItemProvider()
        provider.registerDataRepresentation(forTypeIdentifier: UTType.text.identifier, visibility: .all) { completion in
            attempts += 1
            if attempts == 1 {
                completion(nil, NSError(domain: "test", code: 1))
            } else {
                completion(Data("original https://example.com".utf8), nil)
            }
            return nil
        }
        controller.providers = { [provider] }
        controller.sharedFolder = { FileManager.default.temporaryDirectory }
        let saved = expectation(description: "original content saved")
        controller.publish = { entry, _ in
            XCTAssertEqual(entry.text, "original https://example.com")
            saved.fulfill()
        }
        controller.loadViewIfNeeded()
        controller.beginAppearanceTransition(true, animated: false)
        controller.endAppearanceTransition()
        let stack = try XCTUnwrap(controller.view.subviews.compactMap { $0 as? UIStackView }.first)
        let status = try XCTUnwrap(stack.arrangedSubviews[0] as? UILabel)
        let retry = try XCTUnwrap(stack.arrangedSubviews[1] as? UIButton)
        let failure = expectation(for: NSPredicate { _, _ in !retry.isHidden }, evaluatedWith: nil)
        wait(for: [failure], timeout: 5)
        XCTAssertEqual(status.text, "Could not read shared content. Please retry.")
        let done = try XCTUnwrap(stack.arrangedSubviews[3] as? UIButton)
        XCTAssertFalse(done.isHidden)
        XCTAssertEqual(done.title(for: .normal), "Cancel")
        XCTAssertTrue(retry.actions(forTarget: controller, forControlEvent: .touchUpInside)?.contains("retryFailedOperation") == true)
        controller.retryFailedOperation()
        wait(for: [saved], timeout: 5)
        XCTAssertEqual(attempts, 2)
    }

    @MainActor
    func testStorageFailureRetryKeepsEnvelopeIdentity() throws {
        let controller = ShareController()
        let provider = NSItemProvider(object: "original" as NSString)
        controller.providers = { [provider] }
        controller.sharedFolder = { FileManager.default.temporaryDirectory }
        var entries: [HandoffEnvelope] = []
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let queue = HandoffQueue(root: root)
        let saved = expectation(description: "retry saved")
        controller.publish = { entry, _ in
            entries.append(entry)
            try queue.publish(entry)
            if entries.count == 1 { throw NSError(domain: "test", code: 1) }
            saved.fulfill()
        }
        controller.loadViewIfNeeded()
        controller.beginAppearanceTransition(true, animated: false)
        controller.endAppearanceTransition()
        let stack = try XCTUnwrap(controller.view.subviews.compactMap { $0 as? UIStackView }.first)
        let retry = try XCTUnwrap(stack.arrangedSubviews[1] as? UIButton)
        let failure = expectation(for: NSPredicate { _, _ in !retry.isHidden }, evaluatedWith: nil)
        wait(for: [failure], timeout: 5)
        let done = try XCTUnwrap(stack.arrangedSubviews[3] as? UIButton)
        XCTAssertFalse(done.isHidden)
        XCTAssertEqual(done.title(for: .normal), "Close")
        let status = try XCTUnwrap(stack.arrangedSubviews[0] as? UILabel)
        XCTAssertEqual(status.text, "This may have been saved. Retry to confirm, or close.")
        XCTAssertEqual(try queue.pending(), entries)
        XCTAssertTrue(retry.actions(forTarget: controller, forControlEvent: .touchUpInside)?.contains("retryFailedOperation") == true)
        controller.sharedFolder = { nil }
        controller.retryFailedOperation()
        XCTAssertEqual(done.title(for: .normal), "Close")
        XCTAssertEqual(status.text, "This may have been saved. Retry to confirm, or close.")
        controller.sharedFolder = { FileManager.default.temporaryDirectory }
        controller.retryFailedOperation()
        wait(for: [saved], timeout: 5)
        XCTAssertEqual(entries.count, 2)
        if entries.count == 2 { XCTAssertEqual(entries[0], entries[1]) }
    }

    @MainActor
    func testCancelWhileReadingIgnoresLateProviderCompletion() throws {
        let controller = ShareController()
        let provider = NSItemProvider(object: "content" as NSString)
        controller.providers = { [provider] }
        var completion: ((NSSecureCoding?, Error?) -> Void)?
        controller.loadProvider = { _, _, callback in completion = callback }
        controller.sharedFolder = { FileManager.default.temporaryDirectory }
        var publications = 0
        controller.publish = { _, _ in publications += 1 }
        controller.loadViewIfNeeded()
        controller.beginAppearanceTransition(true, animated: false)
        controller.endAppearanceTransition()
        let stack = try XCTUnwrap(controller.view.subviews.compactMap { $0 as? UIStackView }.first)
        let status = try XCTUnwrap(stack.arrangedSubviews[0] as? UILabel)
        let done = try XCTUnwrap(stack.arrangedSubviews[3] as? UIButton)
        XCTAssertFalse(done.isHidden)
        XCTAssertEqual(done.title(for: .normal), "Cancel")
        let callback = try XCTUnwrap(completion)
        controller.finish()
        callback("late content" as NSString, nil)
        let drained = expectation(description: "late callback processed")
        DispatchQueue.main.async { DispatchQueue.main.async { drained.fulfill() } }
        wait(for: [drained], timeout: 5)
        XCTAssertEqual(publications, 0)
        XCTAssertEqual(status.text, "Cancelled.")
    }

}
#endif
