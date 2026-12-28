#!/usr/bin/env bash
# Gate 7 emulator upgrade journey: signed v1.4.2 -> install-over signed v1.5.0 (x86_64 splits, same release key).
# Robust by design: every step dumps the UI hierarchy, taps by visible
# text / content-description where possible, and never aborts the whole
# journey because one screen did not appear. Synthetic text only.
set -u

PKG="io.github.sudiptokumar.functionkeyboard"
IME="io.github.sudiptokumar.functionkeyboard/io.github.sudiptokumar.functionkeyboard.FlorisImeService"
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
    dump_ui
    if grep -qi "$1" /tmp/window_dump.xml 2>/dev/null; then
      echo "wait_text '$1' found (try $i)"; return 0
    fi
    sleep 2
  done
  echo "wait_text '$1' NOT found after $tries tries"; return 1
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

echo "== Gate7: install v1.4.2 signed x86_64 =="
adb install "$OLD_APK" || fail "v1.4.2 install failed"
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true
pkg_info | tee "$OUT/00-v142-package.txt"
grep -q "versionName=1.4.2" "$OUT/00-v142-package.txt" || fail "old versionName is not 1.4.2"
OLD_FIRST=$(grep firstInstallTime "$OUT/00-v142-package.txt" | head -1)
echo "old firstInstall: $OLD_FIRST"

adb shell am start -n "$ACTIVITY" || true
wait_text "Get started" 20 || true
shot 01-v142-setup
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
wait_text "Try out your setup" 10 || fail "v1.4.2 settings home not reached"
shot 02-v142-settings-home

echo "== data marker: Number row ON (default off) =="
tap_text "Keyboard" || { swipe_up; tap_text "Keyboard"; } || fail "Keyboard settings not found in v1.4.2"
sleep 3
tap_text "Number row" || { swipe_up; tap_text "Number row"; } || fail "Number row toggle not found in v1.4.2"
sleep 2
shot 03-v142-number-row-on
adb shell input keyevent BACK; sleep 2
tap_text "Try out your setup" || tap_class "EditText" || true
sleep 4
shot 04-v142-keyboard-number-row
adb shell input keyevent BACK; sleep 2

echo "== Gate7: install-over v1.5.0 signed x86_64 (no uninstall, data kept) =="
adb shell am force-stop "$PKG" || true
adb install -r "$NEW_APK" || fail "v1.5.0 install-over failed"
pkg_info | tee "$OUT/05-v150-package.txt"
grep -q "versionName=1.5.0" "$OUT/05-v150-package.txt" || fail "new versionName is not 1.5.0"
grep -q "versionCode=13" "$OUT/05-v150-package.txt" || fail "new versionCode is not 13"
NEW_FIRST=$(grep firstInstallTime "$OUT/05-v150-package.txt" | head -1)
echo "new firstInstall: $NEW_FIRST"
[ "$OLD_FIRST" = "$NEW_FIRST" ] || fail "firstInstallTime changed: data was not kept"
echo "DATA KEPT: firstInstallTime unchanged across install-over"
adb shell ime list -s | tee "$OUT/05b-ime-list.txt" || true

echo "== cold start v1.5.0 settings home =="
adb shell am force-stop "$PKG" || true
sleep 2
adb shell am start -n "$ACTIVITY" || true
sleep 4
wait_text "Try out your setup" 15 || fail "v1.5.0 cold start did not reach settings home (onboarding again = data lost?)"
shot 06-v150-settings-home-cold-start

echo "== marker persisted: keyboard shows number row, then turn it off =="
tap_text "Try out your setup" || tap_class "EditText" || fail "try-out field not found v1.5.0"
sleep 4
shot 07-v150-keyboard-number-row-persisted
adb shell input keyevent BACK; sleep 2
tap_text "Keyboard" || { swipe_up; tap_text "Keyboard"; } || fail "Keyboard settings not found v1.5.0"
sleep 3
tap_text "Number row" || { swipe_up; tap_text "Number row"; } || fail "Number row toggle not found v1.5.0"
sleep 2
shot 08-v150-number-row-off-again
adb shell input keyevent BACK; sleep 2

echo "== Voice screen list/search + downloads =="
adb shell am force-stop "$PKG" || true
sleep 2
enable_ime || fail "IME enable/set failed"
adb shell am start -n "$ACTIVITY" || true
sleep 4
wait_text "Voice input" 15 || fail "Voice input row not found"
shot 09-v150-settings-home-voice-row
tap_text "Voice input" || { swipe_up; tap_text "Voice input"; } || fail "Voice input tap failed"
sleep 3
wait_text "Offline voice" 10 || fail "voice screen did not open"
shot 10-voice-screen
swipe_up; sleep 2
shot 11-voice-languages-1
for i in 1 2 3 4 5; do adb shell input swipe 540 700 540 1900 400; sleep 1; done
tap_exact "Offline voice" || tap_text "Offline voice" || fail "Offline voice tap failed"
sleep 3
shot 12-voice-explain
tap_text "Allow microphone" || fail "explain dialog Allow microphone not found"
sleep 3
shot 13-voice-mic-permission
tap_text "While using the app" || tap_exact "Allow" || tap_text "Allow" || fail "mic permission Allow not found"
sleep 3
shot 14-voice-offline-selected

search_voice() {
  tap_text "Search voice languages" || fail "voice search box not found"
  sleep 2
  adb shell input text "$1" || fail "typing search $1 failed"
  sleep 3
  adb shell input keyevent BACK; sleep 2
}

search_voice "Bangla"
shot 15-voice-search-bangla
tap_first_exact "Download" || fail "Bangla Download button not found"
sleep 5
shot 16-voice-bangla-downloading
wait_installed_size "35.8 MB" || fail "Bangla pack did not reach Installed"
sleep 3
shot 17-voice-bangla-installed

adb shell am force-stop "$PKG" || true
sleep 2
adb shell am start -n "$ACTIVITY" || true
sleep 4
wait_text "Voice input" 15 || fail "settings home after restart not found"
opened=0
for i in 1 2 3 4 5; do
  tap_text "Voice input" || swipe_up
  sleep 3
  dump_ui
  if grep -q "Offline voice" /tmp/window_dump.xml 2>/dev/null; then opened=1; break; fi
  swipe_up; sleep 1
done
[ "$opened" = 1 ] || fail "voice screen did not reopen after restart"
wait_installed_size "35.8 MB" || fail "Bangla Installed did not persist after restart"
shot 18-voice-installed-group

search_voice "English"
shot 19-voice-search-english
swipe_up; sleep 2
shot 19b-voice-search-english-scrolled
tap_first_exact "Download" || fail "English Download button not found"
sleep 5
shot 20-voice-english-downloading
wait_installed_size "32.2 MB" || fail "English pack did not reach Installed"
sleep 3
shot 21-voice-english-installed

echo "== dictation bar + keyboard twin geometry =="
adb shell am force-stop "$PKG" || true
sleep 2
enable_ime || fail "IME enable/set failed"
adb shell am start -n "$ACTIVITY" || true
sleep 4
tap_text "Try out your setup" || tap_class "EditText" || fail "try-out field not found for dictation"
sleep 4
shot 22-keyboard-twin-geometry
adb logcat -c || true
adb shell input tap 1005 1685; sleep 3
shot 23-offline-dictation-bar
found=""
for i in $(seq 1 15); do
  if adb logcat -d 2>/dev/null | grep -q "dictation listening"; then found=1; break; fi
  sleep 2
done
[ -n "$found" ] || fail "dictation bar / listening session did not start from keyboard mic"
echo "dictation listening proven by logcat marker"
adb shell input tap 1005 1685; sleep 4
shot 24-offline-dictation-stopped
adb shell input keyevent BACK; sleep 2

echo "== Other screen: no Devtools =="
adb shell am start -n "$ACTIVITY" || true
sleep 3
wait_text "Try out your setup" 10 || true
swipe_up; sleep 1; swipe_up; sleep 2
tap_text "Other" || fail "Other row not found"
sleep 3
shot 25-other-top
dump_ui; cp /tmp/window_dump.xml "$OUT/25-other-top.xml" || true
if grep -qi "devtools" /tmp/window_dump.xml; then fail "Devtools found on Other screen (top)"; fi
swipe_up; sleep 2
shot 26-other-scrolled
dump_ui; cp /tmp/window_dump.xml "$OUT/26-other-scrolled.xml" || true
if grep -qi "devtools" /tmp/window_dump.xml; then fail "Devtools found on Other screen (scrolled)"; fi
echo "Other screen: no Devtools in UI dumps"
adb shell input keyevent BACK; sleep 2

ls -lh "$OUT"
echo "gate7 journey done"
