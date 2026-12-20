import XCTest

final class XmusicMacUITests: XCTestCase {
    override func setUpWithError() throws {
        continueAfterFailure = false
    }

    func testMainWindowShortcutsAndScreenshots() throws {
        let app = XCUIApplication()
        app.launch()

        let window = app.windows.firstMatch
        XCTAssertTrue(window.waitForExistence(timeout: 5))

        attachScreenshot(named: "01-main-search")

        // Switch through sidebar sections via Command+2/3/5
        window.typeKey("2", modifierFlags: .command)
        attachScreenshot(named: "02-songlists")

        window.typeKey("3", modifierFlags: .command)
        attachScreenshot(named: "03-leaderboards")

        window.typeKey("5", modifierFlags: .command)
        attachScreenshot(named: "04-favorites")

        // Open Raycast-style Command Palette via Command+K and dismiss via Escape
        window.typeKey("k", modifierFlags: .command)
        attachScreenshot(named: "05-command-palette")
        window.typeKey(XCUIKeyboardKey.escape.rawValue, modifierFlags: [])

        // Toggle Up Next Queue inspector via Option+Command+U
        window.typeKey("u", modifierFlags: [.option, .command])
        attachScreenshot(named: "06-queue-inspector")
    }

    func testSimplifiedChineseLocalizationLaunch() throws {
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(zh-Hans)"]
        app.launch()

        let window = app.windows.firstMatch
        XCTAssertTrue(window.waitForExistence(timeout: 5))
        attachScreenshot(named: "07-zh-hans-main")
    }

    private func attachScreenshot(named name: String) {
        let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
