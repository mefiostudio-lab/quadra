#!/bin/bash
# Runs on the virtual phone: closed-app notifications with live prices, then the same with the app killed by Android.
P=app.quadra.charts
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w $P.test/androidx.test.runner.AndroidJUnitRunner | tee result.txt
adb logcat -d -s QTEST:I | sed 's/.*QTEST *: //'
echo "== app shut down and phone asleep. Android has to wake Quadra by itself"
adb shell am kill $P
echo "running: [$(adb shell pidof $P)]"
adb shell input keyevent KEYCODE_SLEEP
for i in $(seq 1 30); do
  sleep 6
  N=$(adb shell dumpsys notification --noredact | grep -A3 "android.title=String (Ticker check works)" | head -4)
  [ -n "$N" ] && break
done
echo "after $((i * 6)) seconds: $N"
adb shell "run-as $P cat /data/data/$P/shared_prefs/strategy.xml" | tr '>' '\n' | grep -i "background check"
mkdir -p shots && adb pull /sdcard/Android/data/$P/files/. shots/
for f in shots/files/*.png shots/*.png; do [ -f "$f" ] && echo "SHOT $(basename "$f") $(convert "$f" -resize 360x -quality 55 jpg:- | base64 -w0)"; done
grep -q "OK (1 test)" result.txt
