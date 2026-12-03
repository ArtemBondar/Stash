import XCTest

final class ExportUITests: XCTestCase {
    func testExportAndKeyboardStayUsable() throws {
        let app = XCUIApplication(bundleIdentifier: "org.example.stash")
        app.launch()
        let export = app.buttons["Export JSON"]
        XCTAssertTrue(export.waitForExistence(timeout: 30))
        let statusBar = XCUIApplication(bundleIdentifier: "com.apple.springboard").statusBars.firstMatch
        XCTAssertTrue(statusBar.waitForExistence(timeout: 10))
        XCTAssertGreaterThanOrEqual(export.frame.minY, statusBar.frame.maxY, "Export must clear the status bar")
        let service = XCUIApplication(bundleIdentifier: "com.apple.SharingUIService")
        let share = service.collectionViews["activityCollectionView"]
        XCTAssertFalse(share.exists, "Share sheet should be closed before export")
        export.tap()
        XCTAssertTrue(share.waitForExistence(timeout: 15), "System share sheet should open")
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.3)).tap()
        let markdown = app.buttons["Export Markdown"]
        XCTAssertTrue(markdown.waitForExistence(timeout: 10))
        markdown.tap()
        XCTAssertTrue(share.waitForExistence(timeout: 15), "Markdown share sheet should open")
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.3)).tap()
        let draft = app.textViews.matching(NSPredicate(format: "label BEGINSWITH %@", "Link or text")).firstMatch
        XCTAssertTrue(draft.waitForExistence(timeout: 10))
        draft.tap()
        XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 10))
        let keyboard = app.keyboards.firstMatch
        XCTAssertLessThanOrEqual(draft.frame.maxY, keyboard.frame.minY, "Draft must remain above the keyboard")
        draft.typeText("unsaved draft")
        XCTAssertEqual(draft.value as? String, "unsaved draft")
    }
}
