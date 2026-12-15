#!/usr/bin/env bash
# Emulator screenshot journey for Function Keyboard (debug build).
# Robust by design: every step dumps the UI hierarchy, taps by visible
# text / content-description where possible, and never aborts the whole
# journey because one screen did not appear. Synthetic text only.
set -u

PKG="io.github.sudiptokumar.functionkeyboard.debug"
IME="io.github.sudiptokumar.functionkeyboard.debug/io.github.sudiptokumar.functionkeyboard.FlorisImeService"
ACTIVITY="io.github.sudiptokumar.functionkeyboard.debug/io.github.sudiptokumar.functionkeyboard.app.FlorisAppActivity"
APK="app/build/outputs/apk/debug/app-debug.apk"
OUT="screenshots"
mkdir -p "$OUT"

shot() { # shot <name>
  adb exec-out screencap -p > "$OUT/$1.png" || true
  adb shell uiautomator dump /sdcard/window_dump.xml >/dev/null 2>&1 || true
  adb pull /sdcard/window_dump.xml "$OUT/$1.xml" >/dev/null 2>&1 || true
  echo "screenshot: $1"
}

dump_ui() {
  adb shell uiautomator dump /sdcard/window_dump.xml >/dev/null 2>&1 || true
  adb pull /sdcard/window_dump.xml /tmp/window_dump.xml >/dev/null 2>&1 || true
}

# tap_text <substring> : tap centre of first node whose text/content-desc contains it
tap_text() {
  dump_ui
  local coords
  coords=$(python3 - "$1" <<'PY'
import re, sys
needle = sys.argv[1].lower()
try:
    data = open("/tmp/window_dump.xml", encoding="utf-8", errors="ignore").read()
except OSError:
    sys.exit(1)
for node in re.findall(r"<node [^>]+>", data):
    text = re.search(r'text="([^"]*)"', node)
    desc = re.search(r'content-desc="([^"]*)"', node)
    label = ((text.group(1) if text else "") + " " + (desc.group(1) if desc else "")).lower()
    if needle in label:
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if b:
            x1, y1, x2, y2 = map(int, b.groups())
            if x2 > x1 and y2 > y1:
                print((x1 + x2) // 2, (y1 + y2) // 2)
                sys.exit(0)
sys.exit(1)
PY
) || return 1
  echo "tap '$1' at $coords"
  adb shell input tap $coords
  sleep 2
}

# tap_class <class-substring> : tap first node of that class (e.g. EditText)
tap_class() {
  dump_ui
  local coords
  coords=$(python3 - "$1" <<'PY'
import re, sys
needle = sys.argv[1]
try:
    data = open("/tmp/window_dump.xml", encoding="utf-8", errors="ignore").read()
except OSError:
    sys.exit(1)
for node in re.findall(r"<node [^>]+>", data):
    cls = re.search(r'class="([^"]*)"', node)
    if cls and needle in cls.group(1):
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if b:
            x1, y1, x2, y2 = map(int, b.groups())
            if x2 > x1 and y2 > y1:
                print((x1 + x2) // 2, (y1 + y2) // 2)
                sys.exit(0)
sys.exit(1)
PY
) || return 1
  echo "tap class '$1' at $coords"
  adb shell input tap $coords
  sleep 2
}

swipe_up() { adb shell input swipe 540 1800 540 700 400; sleep 1; }

echo "== install =="
adb install -r "$APK" || adb install "$APK"
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true

echo "== 01 launcher =="
adb shell input keyevent HOME; sleep 2
swipe_up                      # open app drawer
sleep 2
shot 01-launcher
adb shell input keyevent HOME; sleep 1

echo "== enable + select IME =="
adb shell ime enable "$IME" || true
adb shell ime set "$IME" || true
adb shell ime list -s || true

echo "== 02 setup / onboarding =="
adb shell am start -n "$ACTIVITY" || true
sleep 5
shot 02-setup
tap_text "Get started" || true
tap_text "Skip for now" || true
tap_text "Start customizing" || tap_text "Finish" || true
sleep 2

echo "== 03 settings home =="
shot 03-settings-home

echo "== 04 about =="
# About is near the bottom of the settings home list; scroll until found.
for i in 1 2 3 4 5; do
  if tap_text "About"; then break; fi
  swipe_up
done
sleep 2
shot 04-about
adb shell input keyevent BACK; sleep 2

echo "== 05 keyboard + smartbar =="
# Tap the settings preview text field if present; otherwise open a
# generic text field via the app's own search/preview area.
tap_class "EditText" || tap_text "Try" || tap_text "Type" || true
sleep 3
adb shell input text "hello%20function%20keyboard" || true
sleep 2
shot 05-keyboard-smartbar

echo "== 06 emoji panel =="
tap_text "emoji" || tap_text "Emoji" || true
sleep 2
shot 06-emoji-panel
adb shell input keyevent BACK; sleep 2

echo "== 07 clipboard panel =="
# Re-open keyboard if BACK closed it.
tap_class "EditText" || true
sleep 2
tap_text "clipboard" || tap_text "Clipboard" || true
sleep 2
shot 07-clipboard-panel

ls -lh "$OUT"
echo "journey done"
