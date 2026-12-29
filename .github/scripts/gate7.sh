#!/usr/bin/env bash
# Gate 7 emulator upgrade journey: signed v1.5.1 -> install-over signed v1.5.3 (x86_64 splits, same release key).
# Robust by design: every step dumps the UI hierarchy, taps by visible
# text / content-description where possible, and never aborts the whole
# journey because one screen did not appear. Synthetic text only.
set -u

PKG="io.github.sudiptokumar.functionkeyboard"
IME="io.github.sudiptokumar.functionkeyboard/.FlorisImeService"
ACTIVITY="io.github.sudiptokumar.functionkeyboard/io.github.sudiptokumar.functionkeyboard.app.FlorisAppActivity"
OLD_APK="${OLD_APK:-old/app/build/outputs/apk/release/app-x86_64-release.apk}"
NEW_APK="${NEW_APK:-app/build/outputs/apk/release/app-x86_64-release.apk}"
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

# tap_exact <text> : exact text/desc match only (no substring fallback)
tap_exact() {
  dump_ui
  local coords
  coords=$(python3 - "$1" <<'PYEOF'
import re, sys
needle = sys.argv[1].lower()
try:
    data = open("/tmp/window_dump.xml", encoding="utf-8", errors="ignore").read()
except OSError:
    sys.exit(1)
for node in re.findall(r"<node [^>]+>", data):
    text = re.search(r'text="([^"]*)"', node)
    desc = re.search(r'content-desc="([^"]*)"', node)
    tv = (text.group(1) if text else "").lower()
    dv = (desc.group(1) if desc else "").lower()
    if needle in (tv, dv):
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if b:
            x1, y1, x2, y2 = map(int, b.groups())
            if x2 > x1 and y2 > y1 and y1 > 300:
                found = ((x1 + x2) // 2, (y1 + y2) // 2)
try:
    print(found[0], found[1])
except NameError:
    sys.exit(1)
PYEOF
) || return 1
  echo "tap_exact '$1' at $coords"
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
    dismiss_launcher_anr
    dump_ui
    if grep -qi "$1" /tmp/window_dump.xml 2>/dev/null; then
      echo "wait_text '$1' found (try $i)"; return 0
    fi
    sleep 2
  done
  echo "wait_text '$1' NOT found after $tries tries"; return 1
}


# dismiss_launcher_anr: emulator Pixel Launcher ANR dialog can block the
# app window (seen run 52636832148); tap Wait so the journey can proceed.
# Only the launcher dialog is dismissed, never an app ANR dialog.
dismiss_launcher_anr() {
  dump_ui
  if grep -q "Pixel Launcher isn't responding" /tmp/window_dump.xml 2>/dev/null; then
    echo "dismissing Pixel Launcher ANR dialog (emulator environment)"
    tap_text "Wait" || true
    sleep 3
  fi
}

enable_ime() {
  for i in $(seq 1 15); do
    adb shell ime enable "$IME" && adb shell ime set "$IME" && { echo "IME enabled+selected (try $i)"; adb shell ime list -s; return 0; }
    echo "ime enable/set retry $i"
    adb shell ime list -a 2>/dev/null | grep -i -A2 -B2 functionkeyboard || true
    sleep 4
  done
  echo "IME enable failed after retries; ime list -a:"
  adb shell ime list -a || true
  return 1
}

fail() { echo "GATE7 FAIL: $1"; shot "99-gate7-fail"; exit 1; }
pkg_info() { adb shell dumpsys package "$PKG" | grep -E "versionCode=|versionName=|firstInstallTime=|lastUpdateTime=" | head -n 6; }

tap_first_exact() {
  dump_ui
  local coords
  coords=$(python3 - "$1" <<'PYEOF'
import re, sys
needle = sys.argv[1].lower()
try:
    data = open("/tmp/window_dump.xml", encoding="utf-8", errors="ignore").read()
except OSError:
    sys.exit(1)
for node in re.findall(r"<node [^>]+>", data):
    text = re.search(r'text="([^"]*)"', node)
    desc = re.search(r'content-desc="([^"]*)"', node)
    tv = (text.group(1) if text else "").lower()
    dv = (desc.group(1) if desc else "").lower()
    if needle in (tv, dv):
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if b:
            x1, y1, x2, y2 = map(int, b.groups())
            if x2 > x1 and y2 > y1 and y1 > 300:
                print((x1 + x2) // 2, (y1 + y2) // 2)
                sys.exit(0)
sys.exit(1)
PYEOF
) || return 1
  echo "tap_first_exact '$1' at $coords"
  adb shell input tap $coords
  sleep 2
}

wait_installed_size() {
  local label="Installed · $1"
  for i in $(seq 1 90); do
    dump_ui
    if grep -qF "$label" /tmp/window_dump.xml 2>/dev/null; then
      echo "installed row '$label' found (try $i)"; return 0
    fi
    sleep 2
  done
  echo "installed row '$label' NOT found after polling"
  return 1
}

echo "== Gate7: install v1.5.1 signed x86_64 =="
adb install "$OLD_APK" || fail "v1.5.1 install failed"
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true
pkg_info | tee "$OUT/00-v151-package.txt"
grep -q "versionName=1.5.1" "$OUT/00-v151-package.txt" || fail "old versionName is not 1.5.1"
OLD_FIRST=$(grep firstInstallTime "$OUT/00-v151-package.txt" | head -1)
echo "old firstInstall: $OLD_FIRST"

adb shell am start -n "$ACTIVITY" || true
wait_text "Get started" 20 || true
shot 01-v151-setup
tap_text "Get started" || true
sleep 3
enable_ime || fail "IME enable/set failed"
sleep 2
for i in 1 2 3 4 5 6; do
  if tap_text "Skip for now"; then sleep 2
  elif tap_text "Start customizing"; then sleep 2; break
  elif wait_text "Try out your setup" 2; then break
  else sleep 2; fi
done
wait_text "Try out your setup" 10 || fail "v1.5.1 settings home not reached"
shot 02-v151-settings-home

echo "== data marker: Number row ON (default off) =="
tap_text "Keyboard" || { swipe_up; tap_text "Keyboard"; } || fail "Keyboard settings not found in v1.5.1"
sleep 3
tap_text "Number row" || { swipe_up; tap_text "Number row"; } || fail "Number row toggle not found in v1.5.1"
sleep 2
shot 03-v151-number-row-on
adb shell input keyevent BACK; sleep 2
tap_text "Try out your setup" || tap_class "EditText" || true
sleep 4
shot 04-v151-keyboard-number-row
adb shell input keyevent BACK; sleep 2

echo "== Gate7: install-over v1.5.3 signed x86_64 (no uninstall, data kept) =="
adb shell am force-stop "$PKG" || true
adb install -r "$NEW_APK" || fail "v1.5.3 install-over failed"
pkg_info | tee "$OUT/05-v153-package.txt"
grep -q "versionName=1.5.3" "$OUT/05-v153-package.txt" || fail "new versionName is not 1.5.3"
grep -q "versionCode=16" "$OUT/05-v153-package.txt" || fail "new versionCode is not 16"
NEW_FIRST=$(grep firstInstallTime "$OUT/05-v153-package.txt" | head -1)
echo "new firstInstall: $NEW_FIRST"
[ "$OLD_FIRST" = "$NEW_FIRST" ] || fail "firstInstallTime changed: data was not kept"
echo "DATA KEPT: firstInstallTime unchanged across install-over"
adb shell ime list -s | tee "$OUT/05b-ime-list.txt" || true

echo "== cold start v1.5.3 settings home (first load, no refresh) =="
adb shell am force-stop "$PKG" || true
sleep 2
adb logcat -c || true
adb shell am start -n "$ACTIVITY" || true
sleep 4
wait_text "Try out your setup" 15 || fail "v1.5.3 cold start did not reach settings home (onboarding again = data lost?)"
shot 06-v153-settings-home-cold-start

echo "== marker persisted: keyboard shows number row =="
tap_text "Try out your setup" || tap_class "EditText" || fail "try-out field not found v1.5.3"
sleep 4
shot 07-v153-keyboard-number-row-persisted
adb shell input keyevent BACK; sleep 2

echo "== voice screen: compact bundle card (non-fatal navigation, shot evidence) =="
adb shell am force-stop "$PKG" || true
sleep 2
adb shell am start -n "$ACTIVITY" || true
sleep 4
if tap_text "Voice input" || { swipe_up; tap_text "Voice input"; }; then
  sleep 3
  shot 08-v153-voice-bundle-card
  dump_ui
  grep -q "English + Bangla + Hindi" /tmp/window_dump.xml && echo "BUNDLE CARD: English + Bangla + Hindi row present" || echo "BUNDLE CARD: row text not in dump (see shot 08)"
else
  shot 08-v153-voice-nav-not-found
  echo "voice navigation not found from settings home (see shot 08)"
fi

adb logcat -d > "$OUT/09-logcat.txt" 2>/dev/null || true
if grep -q "ANR in $PKG" "$OUT/09-logcat.txt"; then fail "ANR detected for $PKG"; fi
echo "NO ANR for $PKG in logcat"
echo "GATE7 PASS: v1.5.1 -> install-over v1.5.3, data kept, cold start home, no ANR"
