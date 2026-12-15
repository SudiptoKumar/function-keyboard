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
nodes = re.findall(r"<node [^>]+>", data)
# Exact text/desc match first (e.g. "Start customizing" button vs the
# summary sentence containing the same words), substring as fallback.
for exact in (True, False):
  for node in nodes:
    text = re.search(r'text="([^"]*)"', node)
    desc = re.search(r'content-desc="([^"]*)"', node)
    tv = (text.group(1) if text else "").lower()
    dv = (desc.group(1) if desc else "").lower()
    label = tv + " " + dv
    if (needle in (tv, dv)) if exact else (needle in label):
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

# wait_text <substring> [tries]: poll UI dump until text appears (splash-safe)
wait_text() {
  local tries="${2:-15}"
  for i in $(seq 1 "$tries"); do
    dump_ui
    if grep -qi "$1" /tmp/window_dump.xml 2>/dev/null; then
      echo "wait_text '$1' found (try $i)"; return 0
    fi
    sleep 2
  done
  echo "wait_text '$1' NOT found after $tries tries"; return 1
}

echo "== install =="
adb install -r "$APK" || adb install "$APK"
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true

echo "== 01 launcher =="
adb shell input keyevent HOME; sleep 2
swipe_up                      # open app drawer
sleep 2
wait_text "Function Ke" 3 || { swipe_up; sleep 2; }
shot 01-launcher
adb shell input keyevent HOME; sleep 1

echo "== 02 setup / onboarding =="
# Order proven by Phase 0 baseline journey: launch, Get started, then
# enable+select IME via adb, then walk Skip/Start customizing.
adb shell am start -n "$ACTIVITY" || true
wait_text "Get started" 20 || true
shot 02-setup
tap_text "Get started" || true
sleep 3

echo "== enable + select IME =="
adb shell ime enable "$IME" || true
adb shell ime set "$IME" || true
adb shell ime list -s || true
sleep 2

for i in 1 2 3 4 5 6; do
  if tap_text "Skip for now"; then sleep 2
  elif tap_text "Start customizing"; then sleep 2; break
  elif wait_text "Try out your setup" 2; then break
  else sleep 2; fi
done
wait_text "Try out your setup" 10 || true

echo "== 03 settings home =="
shot 03-settings-home

echo "== 04 about =="
# About is visible at the bottom of the settings home list (Phase 0 shot).
tap_text "About" || { swipe_up; tap_text "About" || true; }
sleep 3
shot 04-about
adb shell input keyevent BACK; sleep 2
wait_text "Try out your setup" 10 || true

echo "== 05 keyboard + smartbar =="
tap_text "Try out your setup" || tap_class "EditText" || true
sleep 4
adb shell input text "hello%sfunction%skeyboard" || true
sleep 2
shot 05-keyboard-smartbar

# The IME window is not in uiautomator dumps, so smartbar panel taps use
# coordinates for the 1080x2400 emulator profile (from Phase 0 keyboard
# screenshot): smartbar row y=1625, clipboard icon x=645, overflow x=885.
echo "== 06 emoji panel (via smartbar overflow) =="
adb shell input tap 885 1625; sleep 3
shot 06a-smartbar-overflow
# Media/emoji is the first hidden dynamic action in the overflow grid.
adb shell input tap 135 1780; sleep 3
shot 06-emoji-panel

echo "== 07 clipboard panel =="
# ABC key (bottom-left of emoji panel) returns to the keyboard, then tap
# the clipboard smartbar icon. (BACK would hide the IME entirely.)
adb shell input tap 70 2220; sleep 3
adb shell input tap 645 1625; sleep 3
shot 07-clipboard-panel

ls -lh "$OUT"
echo "journey done"
