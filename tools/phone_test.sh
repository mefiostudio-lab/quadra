#!/bin/bash
# Runs on the virtual phone: closed-app notifications with live prices, then the same with the app killed by Android.
P=app.quadra.charts
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell settings put global hide_error_dialogs 1
adb logcat -c
adb shell am instrument -w $P.test/androidx.test.runner.AndroidJUnitRunner | tee result.txt
adb logcat -d -s QTEST:I | sed 's/.*QTEST *: //'
echo "== opened normally, left, shut down by Android, then its regular check falls due"
adb shell am start -n $P/.MainActivity > /dev/null; sleep 25
adb shell input keyevent KEYCODE_HOME; sleep 3
adb shell am kill $P; sleep 2
echo "running: [$(adb shell pidof $P)]"
adb shell input keyevent KEYCODE_SLEEP
adb root > /dev/null; adb wait-for-device; sleep 3
adb shell "cat /data/data/$P/shared_prefs/strategy.xml" | tr '>' '\n' | grep -i "background check" || echo "no check has run since"
adb shell "rm -f /data/local/tmp/x; date -s @$(( $(date +%s) + 3720 ))" 
J=$(adb shell dumpsys jobscheduler | grep -oE "JOB #u0a[0-9]+/[0-9]+:[^\n]*$P[^\n]*" | head -5); echo "$J"
for n in $(echo "$J" | sed -E 's#^JOB \#u0a[0-9]+/([0-9]+):.*#\1#'); do adb shell cmd jobscheduler run -f $P $n; done
for i in $(seq 1 30); do
  sleep 6
  N=$(adb shell "cat /data/data/$P/shared_prefs/strategy.xml" | tr '>' '\n' | grep -i "background check")
  [ -n "$N" ] && break
done
echo "after $((i * 6)) seconds: $N"
adb shell dumpsys notification --noredact | grep -E "android.(title|text)=" | head -12
mkdir -p shots && adb pull /sdcard/Android/data/$P/files/. shots/
for f in shots/files/*.png shots/*.png; do [ -f "$f" ] && echo "SHOT $(basename "$f") $(python3 -c "import sys,io,base64;from PIL import Image;i=Image.open(sys.argv[1]).convert('RGB');i=i.resize((360,360*i.height//i.width));b=io.BytesIO();i.save(b,'JPEG',quality=60);print(base64.b64encode(b.getvalue()).decode())" "$f")"; done
grep -q "OK (1 test)" result.txt
