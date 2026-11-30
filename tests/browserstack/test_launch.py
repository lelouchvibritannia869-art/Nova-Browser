import os
import unittest

from appium import webdriver
from appium.options.android import UiAutomator2Options
from appium.webdriver.common.appiumby import AppiumBy
from selenium.webdriver.support.ui import WebDriverWait


class NovaAndroidSmokeTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        options = UiAutomator2Options()
        options.set_capability("platformName", "Android")
        options.set_capability("appium:automationName", "UiAutomator2")
        options.set_capability("appium:deviceName", os.getenv("BROWSERSTACK_DEVICE", "Google Pixel 8"))
        options.set_capability("appium:platformVersion", os.getenv("BROWSERSTACK_OS_VERSION", "14.0"))
        options.set_capability("appium:app", os.environ["BROWSERSTACK_APP_URL"])
        options.set_capability("appium:appPackage", "com.nova.browser.debug")
        options.set_capability("appium:appActivity", "com.nova.browser.MainActivity")
        options.set_capability("appium:autoGrantPermissions", True)
        options.set_capability("bstack:options", {
            "userName": os.environ["BROWSERSTACK_USERNAME"],
            "accessKey": os.environ["BROWSERSTACK_ACCESS_KEY"],
            "projectName": "Nova Browser",
            "buildName": os.getenv("GITHUB_RUN_NUMBER", "manual"),
            "sessionName": "Nova Android browser chrome smoke",
        })
        cls.driver = webdriver.Remote(
            command_executor="https://hub-cloud.browserstack.com/wd/hub",
            options=options,
        )

    @classmethod
    def tearDownClass(cls):
        if getattr(cls, "driver", None):
            cls.driver.quit()

    def test_browser_launches_with_address_bar(self):
        address_bar = WebDriverWait(self.driver, 45).until(
            lambda driver: driver.find_element(
                AppiumBy.CLASS_NAME, "android.widget.AutoCompleteTextView"
            )
        )
        self.assertTrue(address_bar.is_displayed())
        self.assertEqual("Search or enter address", address_bar.get_attribute("hint"))


if __name__ == "__main__":
    unittest.main()
