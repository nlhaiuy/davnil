#!/bin/bash
# 在已经启动的模拟器里运行：安装、启动测试服务器、截图。
set -u
work="$1"
out="$work/out"
mkdir -p "$out"
python3 tools/screenshot/server.py "$work/data" "$work/server.pem" "$work/server.key" > "$out/server.log" 2>&1 &
server=$!
adb install -r app/build/outputs/apk/release/*.apk
adb shell pm grant com.nlhaiuy.davnil android.permission.POST_NOTIFICATIONS
# 固定状态栏和关掉首次进入全屏的提示，免得挡住画面
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell settings put system screen_off_timeout 600000
adb install "$work/shizuku.apk"
adb logcat -c
python3 tools/screenshot/drive.py "$out" "$work/data"
adb logcat -d -b crash > "$out/crash.txt"
adb logcat -d | grep -E "davnil|AndroidRuntime|Shizuku|shizuku" | tail -n 400 > "$out/logcat.txt"
# 应用崩溃也要算失败
grep -qE "Fatal signal|FATAL EXCEPTION" "$out/crash.txt" && echo "应用崩溃过，见 crash.txt" >> "$out/result.txt"
kill $server
