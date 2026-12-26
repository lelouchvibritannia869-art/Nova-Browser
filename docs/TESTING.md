# UI tests

| Test | Tool | Location | Workflow |
|---|---|---|---|
| Home screen hides the address bar | Espresso 3.6.1 | `app/src/androidTest/java/com/nova/browser/AddressBarEspressoTest.kt` | `android-ci.yml` |
| App launches | Appium 3 | `tests/appium/test_smoke.py` | `appium.yml` |

The two workflows run in parallel on separate API 34 x86_64 emulators. The Appium workflow builds its own debug APK, so it uses extra runner minutes but does not delay Android CI.

## Run locally

Espresso (device or emulator connected):

    ./gradlew :app:connectedDebugAndroidTest

Appium (needs Node.js, Python and an x86_64 emulator):

    npm install -g appium@3
    appium driver install uiautomator2
    pip install Appium-Python-Client pytest
    ./gradlew :app:assembleDebug
    appium &
    pytest tests/appium

Neither test covers physical-device or desktop/iOS behavior.
