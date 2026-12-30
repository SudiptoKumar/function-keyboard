#!/usr/bin/env bash
# v1.5.5 emulator proof: Settings > Other > "Try out your
# setup" preview field fast typing (Karn hang: V popup stuck
# tall, only in app test section). Hard-fails on ANR dialog,
# ANR/crash logcat, missing field text, or dead process.
set -u
PKG="io.github.sudiptokumar.functionkeyboard.debug"
IME="$PKG/io.github.sudiptokumar.functionkeyboard.FlorisImeService"
APK="app/build/outputs/apk/debug/app-x86_64-debug.apk"
OUT="screenshots-v155"
mkdir -p "$OUT"
echo "api level: $(adb shell getprop ro.build.version.sdk)"

shot() {
  adb exec-out screencap -p > "$OUT/$1.png" || true
  adb shell uiautomator dump /sdcard/window_dump.xml >/dev/null 2>&1 || true
  adb pull /sdcard/window_dump.xml "$OUT/$1.xml" >/dev/null 2>&1 || true
  echo "screenshot: $1"
}
dump_ui() {
  adb shell uiautomator dump /sdcard/window_dump.xml >/dev/null 2>&1 || true
  adb pull /sdcard/window_dump.xml /tmp/window_dump.xml >/dev/null 2>&1 || true
}
fail() {
  echo "V155 SETTINGS FAIL: $1"
  shot "99-v155-fail"
  pid=$(adb shell pidof "$PKG" || true)
  if [ -n "$pid" ]; then adb shell kill -3 "$pid" || true; sleep 6; fi
  adb shell dumpsys dropbox --print data_app_anr > "$OUT/99-dropbox-anr.txt" 2>/dev/null || true
  adb logcat -d > "$OUT/99-v155-logcat.txt" 2>/dev/null || true
  exit 1
}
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
for exact in (True, False):
    for node in re.findall(r"<node [^>]+>", data):
        t = re.search(r'text="([^"]*)"', node)
        tv = (t.group(1) if t else "").lower()
        if (tv == needle) if exact else (needle in tv):
            b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
            if b:
                x1, y1, x2, y2 = map(int, b.groups())
                if x2 > x1 and y2 > y1:
                    print((x1 + x2) // 2, (y1 + y2) // 2); sys.exit(0)
sys.exit(1)
PY
) || return 1
  echo "tap '$1' at $coords"
  adb shell input tap $coords
  sleep 2
}
wait_text() {
  local tries="${2:-15}" i
  for i in $(seq 1 "$tries"); do
    dump_ui
    if grep -qi "isn't responding" /tmp/window_dump.xml 2>/dev/null; then
      echo "ANR dialog while waiting for '$1'"
      return 2
    fi
    if grep -qi "$1" /tmp/window_dump.xml 2>/dev/null; then
      echo "wait_text '$1' found (try $i)"; return 0
    fi
    sleep 2
  done
  echo "wait_text '$1' NOT found"; return 1
}
field_text() {
  dump_ui
  python3 - <<'PY'
import re
try:
    data = open("/tmp/window_dump.xml", encoding="utf-8", errors="ignore").read()
except OSError:
    print(""); raise SystemExit
for node in re.findall(r"<node [^>]+>", data):
    cls = re.search(r'class="([^"]*)"', node)
    if cls and cls.group(1).endswith("EditText"):
        t = re.search(r'text="([^"]*)"', node)
        print(t.group(1) if t else "")
        break
PY
}
tap_preview_field() {
  dump_ui
  local coords
  coords=$(python3 - <<'PY'
import re, sys
try:
    data = open("/tmp/window_dump.xml", encoding="utf-8", errors="ignore").read()
except OSError:
    sys.exit(1)
for node in re.findall(r"<node [^>]+>", data):
    cls = re.search(r'class="([^"]*)"', node)
    if cls and cls.group(1).endswith("EditText"):
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if b:
            x1, y1, x2, y2 = map(int, b.groups())
            print((x1 + 200), (y1 + y2) // 2); sys.exit(0)
sys.exit(1)
PY
) || return 1
  echo "tap preview field at $coords"
  adb shell input tap $coords
  sleep 3
}
# Key coordinates 1080x2400 pixel_6, proven in v154-typing.sh.
key_xy() {
  case "$1" in
    q) echo "60 1835";; w) echo "166 1835";; e) echo "272 1835";;
    r) echo "378 1835";; t) echo "484 1835";; y) echo "590 1835";;
    u) echo "696 1835";; i) echo "802 1835";; o) echo "908 1835";;
    p) echo "1014 1835";;
    a) echo "112 1958";; s) echo "218 1958";; d) echo "324 1958";;
    f) echo "430 1958";; g) echo "536 1958";; h) echo "642 1958";;
    j) echo "748 1958";; k) echo "854 1958";; l) echo "960 1958";;
    z) echo "218 2081";; x) echo "324 2081";; c) echo "430 2081";;
    v) echo "536 2081";; b) echo "642 2081";; n) echo "748 2081";;
    m) echo "854 2081";;
    space) echo "540 2204";;
  esac
}

echo "== install + onboarding + IME =="
adb install -r "$APK" || adb install "$APK" || fail "install failed"
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true
for attempt in 1 2 3; do
  adb shell am start -n "$PKG/io.github.sudiptokumar.functionkeyboard.app.FlorisAppActivity" || true
  if wait_text "Get started" 15; then tap_text "Get started" || true; break; fi
  echo "onboarding not shown (attempt $attempt), relaunch"
done
sleep 3
adb shell ime enable "$IME" || true
adb shell ime set "$IME" || true
sleep 3
for i in 1 2 3 4 5 6; do
  if tap_text "Skip for now"; then sleep 2
  elif tap_text "Start customizing"; then sleep 2; break
  elif wait_text "Voice input" 2; then break
  else sleep 2; fi
done
shot 01-home

echo "== navigate Settings Other =="
for i in 1 2 3 4 5; do
  if tap_text "Other"; then break; fi
  adb shell input swipe 540 1800 540 700 400; sleep 1
done
wait_text "Settings theme" 15 || fail "Other screen did not appear"
shot 02-other
tap_preview_field || fail "preview field tap failed"
wait_text "Try out your setup" 5 || true
shot 03-preview-keyboard-up
sleep 5

echo "== warmup one letter, clear logcat =="
adb shell "input motionevent DOWN $(key_xy a); input motionevent UP $(key_xy a)"
sleep 2
shot 04-warmup-a
adb logcat -c || true
adb shell dumpsys gfxinfo "$PKG" reset >/dev/null 2>&1 || true

echo "== fast typing burst in preview field =="
# 5x pangram words with spaces, DOWN/UP pairs in one shell so
# taps arrive faster than a human; old build saturated main.
burst=""
for round in 1 2 3 4 5; do
  for ch in t h e space q u i c k space b r o w n space f o x space v v v space; do
    xy=$(key_xy "$ch")
    burst="$burst input motionevent DOWN $xy; input motionevent UP $xy;"
  done
done
start=$(date +%s)
adb shell "$burst"
sleep 5
end=$(date +%s)
echo "burst wall seconds: $((end - start))"
shot 05-after-fast-typing
text=$(field_text); echo "preview field: '$text'"
[ "${#text}" -ge 20 ] || fail "preview field text too short: '$text'"

echo "== V long-press popup, release clears =="
adb shell input motionevent DOWN $(key_xy v)
sleep 1
shot 06-v-popup-held
adb shell input motionevent UP $(key_xy v)
sleep 2
shot 07-v-popup-released
text=$(field_text); echo "preview field after V: '$text'"

echo "== frame + logcat evidence =="
adb shell dumpsys gfxinfo "$PKG" > "$OUT/08-gfxinfo.txt" 2>/dev/null || true
grep -E "Total frames|Janky frames|50th|90th|95th|99th" "$OUT/08-gfxinfo.txt" || true
adb logcat -d > "$OUT/09-logcat.txt" 2>/dev/null || true
if grep -qE "ANR in io.github.sudiptokumar|FATAL EXCEPTION" "$OUT/09-logcat.txt"; then
  fail "ANR or crash in logcat during settings preview typing"
fi
dump_ui
if grep -qi "isn't responding" /tmp/window_dump.xml; then
  fail "ANR dialog shown after settings preview typing"
fi
pid=$(adb shell pidof "$PKG" || true)
[ -n "$pid" ] || fail "app process died"
ls -lh "$OUT"
echo "v155 settings preview journey done"
