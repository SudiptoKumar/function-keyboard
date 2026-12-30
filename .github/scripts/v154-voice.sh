#!/usr/bin/env bash
# v1.5.4 emulator proof: voice top-10 collapsed, Show all 73
# expanded, collapse, search all, and 200 fast real key taps in
# voice search with frame + logcat evidence. Hard-fails on ANR
# dialog, ANR logcat, crash, or missing Show all/top-10 states.
set -u

PKG="io.github.sudiptokumar.functionkeyboard.debug"
IME="io.github.sudiptokumar.functionkeyboard.debug/io.github.sudiptokumar.functionkeyboard.FlorisImeService"
ACTIVITY="io.github.sudiptokumar.functionkeyboard.debug/io.github.sudiptokumar.functionkeyboard.app.FlorisAppActivity"
APK="app/build/outputs/apk/debug/app-x86_64-debug.apk"
OUT="screenshots-v154"
mkdir -p "$OUT"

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
  echo "V154 JOURNEY FAIL: $1"
  shot "99-v154-fail"
  adb logcat -d > "$OUT/99-v154-logcat.txt" 2>/dev/null || true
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
        text = re.search(r'text="([^"]*)"', node)
        desc = re.search(r'content-desc="([^"]*)"', node)
        tv = (text.group(1) if text else "").lower()
        dv = (desc.group(1) if desc else "").lower()
        if (needle in (tv, dv)) if exact else (needle in tv + " " + dv):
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

swipe_up() { adb shell input swipe 540 1800 540 700 400; sleep 1; }
swipe_down() { adb shell input swipe 540 700 540 1800 400; sleep 1; }

assert_no_anr() {
  dump_ui
  if grep -qi "isn't responding" /tmp/window_dump.xml 2>/dev/null; then
    fail "ANR dialog shown: $1"
  fi
  echo "no ANR dialog: $1"
}

# find_text_scrolling <text>: swipe up until the text is on screen.
find_text_scrolling() {
  for i in $(seq 1 24); do
    dump_ui
    if grep -qF "$1" /tmp/window_dump.xml 2>/dev/null; then
      echo "found '$1' after $i scroll checks"; return 0
    fi
    swipe_up
  done
  return 1
}

echo "== install =="
adb install -r "$APK" || adb install "$APK" || fail "install failed"
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true
adb shell am start -n "$ACTIVITY" || true
wait_text "Get started" 10 && tap_text "Get started" || true
sleep 3
# Enable + select after Get started: setup auto-advances only
# when the IME becomes enabled while it is watching (proven
# order from screenshots.sh).
adb shell ime enable "$IME" || true
adb shell ime set "$IME" || true
adb shell ime list -s || true
sleep 3
for i in 1 2 3 4 5 6; do
  if tap_text "Skip for now"; then sleep 2
  elif tap_text "Start customizing"; then sleep 2; break
  elif wait_text "Voice input" 2; then break
  else sleep 2; fi
done

echo "== voice screen =="
if ! wait_text "Voice input" 10; then
  swipe_up
  wait_text "Voice input" 5 || true
fi
dump_ui
if grep -qi "Voice input" /tmp/window_dump.xml 2>/dev/null; then
  tap_text "Voice input" || { swipe_up; tap_text "Voice input"; } \
    || fail "Voice input tap failed"
else
  # Setup still holding: deep link straight to Voice settings
  # (this route keeps its deep link; sensitive ones do not).
  echo "Voice input row not on screen, using settings/voice deep link"
  adb shell am start -a android.intent.action.VIEW \
    -d "ui://functionkeyboard/settings/voice" || true
  sleep 3
fi
sleep 3
if ! wait_text "Offline voice" 10; then
  echo "voice screen slow, back + tap Voice input row"
  adb shell input keyevent 4 || true
  sleep 2
  adb shell input keyevent 4 || true
  sleep 2
  swipe_up
  tap_text "Voice input" || true
  sleep 5
  wait_text "Offline voice" 15 || fail "voice screen did not open"
fi
tap_text "Offline voice" || fail "Offline voice tap failed"
sleep 2
if wait_text "Allow microphone" 3; then
  tap_text "Allow microphone" || fail "Allow microphone not found"
  sleep 3
  tap_text "While using the app" || tap_text "Allow" \
    || fail "mic permission Allow not found"
  sleep 3
fi
assert_no_anr "voice screen open"

echo "== collapsed: top 10 only, Show all 73 =="
shot 01-voice-collapsed-top
find_text_scrolling "Show all 73 languages" \
  || fail "Show all 73 languages row not found when collapsed"
shot 02-voice-collapsed-show-all
assert_no_anr "collapsed list"

echo "== expanded: all 73, Show top 10 only =="
tap_text "Show all 73 languages" || fail "Show all tap failed"
sleep 3
shot 03-voice-expanded
find_text_scrolling "Show top 10 only" \
  || fail "Show top 10 only row not found when expanded"
shot 04-voice-expanded-collapse-row
assert_no_anr "expanded list"

echo "== collapse again =="
sleep 3
for attempt in 1 2 3; do
  tap_text "Show top 10 only" || fail "collapse tap failed"
  sleep 3
  dump_ui
  grep -qi "Show top 10 only" /tmp/window_dump.xml 2>/dev/null || break
  echo "collapse did not take (attempt $attempt), tapping again"
  sleep 2
done
for i in 1 2 3 4 5 6; do swipe_down; done
shot 05-voice-collapsed-again
find_text_scrolling "Show all 73 languages" \
  || fail "Show all row missing after collapse"
for i in 1 2 3 4 5 6; do swipe_down; done

echo "== search searches all 73 =="
tap_text "Search voice languages" || fail "search box not found"
sleep 2
# Real key taps for Bangla: b(648,2081) a(108,1958) n(756,2081)
# g(540,1958) l(972,1958) a(108,1958), 1080x2400 profile.
for xy in "648 2081" "108 1958" "756 2081" "540 1958" "972 1958" "108 1958"; do
  adb shell input tap $xy; sleep 0.4
done
sleep 2
shot 06-voice-search-bangla
dump_ui
grep -qi "Bangla" /tmp/window_dump.xml \
  || fail "search Bangla found no Bangla row"
assert_no_anr "search Bangla"

echo "== 200 fast taps in voice search =="
adb shell dumpsys gfxinfo "$PKG" reset >/dev/null 2>&1 || true
adb logcat -c || true
start_s=$(date +%s)
# 50 rounds x 4 keys (a s d f) = 200 real taps, one adb shell
# so taps land as fast as the IME can take them.
adb shell 'for i in $(seq 1 50); do input tap 108 1958; input tap 216 1958; input tap 324 1958; input tap 432 1958; done'
end_s=$(date +%s)
echo "200 fast taps took $((end_s - start_s))s"
sleep 3
shot 07-after-200-fast-taps
adb logcat -d > "$OUT/08-logcat-after-200-taps.txt" 2>/dev/null || true
assert_no_anr "after 200 fast taps"
if grep -qE "ANR in|Input dispatching timed out|FATAL EXCEPTION" \
    "$OUT/08-logcat-after-200-taps.txt"; then
  fail "ANR or crash in logcat after 200 fast taps"
fi
adb shell dumpsys gfxinfo "$PKG" > "$OUT/09-gfxinfo.txt" 2>/dev/null || true
grep -E "Total frames rendered:|Janky frames:|50th percentile|90th percentile|95th percentile|99th percentile" \
  "$OUT/09-gfxinfo.txt" || fail "gfxinfo frame numbers missing"
frames=$(grep -oE "Total frames rendered: [0-9]+" "$OUT/09-gfxinfo.txt" \
  | grep -oE "[0-9]+$" | head -1)
[ -n "$frames" ] && [ "$frames" -gt 0 ] \
  || fail "gfxinfo total frames not positive: $frames"
echo "gfxinfo total frames rendered: $frames"
pid=$(adb shell pidof "$PKG" || true)
[ -n "$pid" ] || fail "app process died during 200 fast taps"
echo "app alive after 200 fast taps, pid $pid"
ls -lh "$OUT"
echo "v154 journey done"
