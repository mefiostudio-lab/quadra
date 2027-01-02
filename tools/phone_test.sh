#!/bin/bash
# Runs on the virtual phone: closed-app notifications with live prices, then the same with the app killed by Android.
P=app.quadra.charts
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w $P.test/androidx.test.runner.AndroidJUnitRunner | tee result.txt
adb logcat -d -s QTEST:I | sed 's/.*QTEST *: //'
echo "== app killed, phone asleep, then Android runs the scheduled check"
adb shell am kill $P; sleep 3
echo "running process: [$(adb shell pidof $P)]"
adb shell input keyevent KEYCODE_SLEEP
ID=$(adb shell dumpsys jobscheduler | grep -oE "JOB #u0a[0-9]+/[0-9]+: [0-9a-f]+ $P" | head -1 | sed -E 's#.*/([0-9]+):.*#\1#')
echo "scheduled job: [$ID]"
adb shell cmd jobscheduler run -f $P $ID
sleep 100
adb shell dumpsys notification --noredact | grep -E "android.title=|android.text=" | grep -iE "trading|signal|stop|alert|bitcoin" | head -20
adb shell run-as $P cat shared_prefs/strategy.xml | grep '"status"'
mkdir -p shots && adb pull /sdcard/Android/data/$P/files/. shots/
grep -q "OK (1 test)" result.txt
