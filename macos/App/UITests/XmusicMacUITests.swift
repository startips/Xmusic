import XCTest

final class XmusicMacUITests: XCTestCase {
    override func setUpWithError() throws {
        continueAfterFailure = false
    }

    func testLaunchAndToggleQueueInspector() throws {
        let app = XCUIApplication()
        app.launch()

        let window = app.windows.firstMatch
        XCTAssertTrue(window.waitForExistence(timeout: 5))

        let mainShot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        mainShot.name = "main-window"
        mainShot.lifetime = .keepAlways
        add(mainShot)

        // Toggle Up Next Queue inspector via Option+Command+U
        window.typeKey("u", modifierFlags: [.option, .command])
        let inspectorShot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        inspectorShot.name = "main-window-with-queue-inspector"
        inspectorShot.lifetime = .keepAlways
        add(inspectorShot)
    }
}
