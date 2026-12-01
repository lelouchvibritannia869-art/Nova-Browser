"""Optional Nova Android launch smoke test for BrowserStack App Automate.

Run with unittest or pytest after uploading an APK and setting:
BROWSERSTACK_USERNAME, BROWSERSTACK_ACCESS_KEY, and BROWSERSTACK_APP_URL.
The test deliberately skips when external BrowserStack configuration is absent.
"""
import os
import unittest


_REQUIRED = ("BROWSERSTACK_USERNAME", "BROWSERSTACK_ACCESS_KEY")
_APP = os.getenv("BROWSERSTACK_APP_URL") or os.getenv("BROWSERSTACK_APP_ID")
_CONFIGURED = all(os.getenv(name) for name in _REQUIRED) and bool(_APP)


class BrowserStackLaunchSmokeTest(unittest.TestCase):
    @unittest.skipUnless(_CONFIGURED, "BrowserStack credentials and BROWSERSTACK_APP_URL are not configured")
    def test_nova_launches_on_android(self):
        try:
            from appium import webdriver
            from appium.options.android import UiAutomator2Options
        except ImportError:
            self.skipTest("Install appium-python-client to run the BrowserStack smoke test")

        options = UiAutomator2Options()
        options.set_capability("appium:automationName", "UiAutomator2")
        options.set_capability("appium:deviceName", os.getenv("BROWSERSTACK_DEVICE", "Google Pixel 8"))
        options.set_capability("appium:platformVersion", os.getenv("BROWSERSTACK_OS_VERSION", "15.0"))
        options.set_capability("appium:app", _APP)
        options.set_capability("appium:autoGrantPermissions", True)
        options.set_capability("bstack:options", {
            "userName": os.environ["BROWSERSTACK_USERNAME"],
            "accessKey": os.environ["BROWSERSTACK_ACCESS_KEY"],
            "projectName": "Nova Browser",
            "buildName": os.getenv("BROWSERSTACK_BUILD_NAME", "Nova Android smoke"),
            "sessionName": "Nova cold launch",
        })

        driver = webdriver.Remote(
            command_executor="https://hub-cloud.browserstack.com/wd/hub",
            options=options,
        )
        self.addCleanup(driver.quit)
        driver.activate_app("com.nova.browser")
        self.assertEqual(4, driver.query_app_state("com.nova.browser"), "Nova should be in the foreground")
        size = driver.get_window_size()
        self.assertGreater(size["width"], 0)
        self.assertGreater(size["height"], 0)


if __name__ == "__main__":
    unittest.main()
