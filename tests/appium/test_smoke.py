import os

from appium import webdriver
from appium.options.android import UiAutomator2Options

APK = "app/build/outputs/apk/debug/app-x86_64-debug.apk"


def test_app_launches():
    options = UiAutomator2Options()
    options.app = os.path.abspath(APK)
    driver = webdriver.Remote("http://127.0.0.1:4723", options=options)
    try:
        assert driver.current_package == "com.nova.browser.debug"
    finally:
        driver.quit()
