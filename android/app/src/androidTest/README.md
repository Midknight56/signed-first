# Device tests

Set ANDROID_SERIAL to your test device first (`adb devices` lists them). Without it the task stops: a device test
with no serial runs on every phone adb sees, a personal phone too, and uninstalls the app there after.

```powershell
$env:ANDROID_SERIAL = 'emulator-5554'
.\gradlew.bat :app:connectedDebugAndroidTest
```

A run that ran no test fails and names the adb port. The test engine asks the adb server on port 5037 for the
device, even when ANDROID_ADB_SERVER_PORT names another port, so a device that only another adb server lists gives 0
tests. Then install both APKs and run the test with adb on that port:

```powershell
adb -P 25037 -s emulator-5570 install -r -t app\build\outputs\apk\debug\app-debug.apk
adb -P 25037 -s emulator-5570 install -r -t app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk
adb -P 25037 -s emulator-5570 shell pm clear com.midknightltd.signedfirst
adb -P 25037 -s emulator-5570 shell am instrument -w -r com.midknightltd.signedfirst.test/androidx.test.runner.AndroidJUnitRunner
```
