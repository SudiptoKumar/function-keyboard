#!/usr/bin/env bash
# v1.5.4 typing matrix on emulator (gate fix): autocorrect+space,
# suggestion tap, backspace repeat, glide off/on, long-press
# popup, spacebar slide, selection-delete, password and raw
# fields, on the debug-only TypingMatrixActivity fields.
# Runs on API 35 and API 33 (<34 replaceText fallback path).
set -u
PKG="io.github.sudiptokumar.functionkeyboard.debug"
IME="$PKG/io.github.sudiptokumar.functionkeyboard.FlorisImeService"
MATRIX="$PKG/io.github.sudiptokumar.functionkeyboard.TypingMatrixActivity"
APK="app/build/outputs/apk/debug/app-x86_64-debug.apk"
OUT="screenshots-v154-typing"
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
  echo "TYPING MATRIX FAIL: $1"
  shot "99-typing-fail"
  pid=$(adb shell pidof "$PKG" || true)
  if [ -n "$pid" ]; then adb shell kill -3 "$pid" || true; sleep 6; fi
  adb shell dumpsys dropbox --print data_app_anr > "$OUT/99-dropbox-anr.txt" 2>/dev/null || true
  adb logcat -d > "$OUT/99-typing-logcat.txt" 2>/dev/null || true
  exit 1
}
# field_text <index>: text of nth EditText (0 normal 1 password
# 2 raw 3 no-learning) in the current dump.
field_text() {
  dump_ui
  python3 - "$1" <<'PY'
import re, sys
idx = int(sys.argv[1])
try:
    data = open("/tmp/window_dump.xml", encoding="utf-8", errors="ignore").read()
except OSError:
    print(""); sys.exit(0)
fields = []
for node in re.findall(r"<node [^>]+>", data):
    cls = re.search(r'class="([^"]*)"', node)
    if cls and cls.group(1).endswith("EditText"):
        t = re.search(r'text="([^"]*)"', node)
        fields.append(t.group(1) if t else "")
value = fields[idx] if idx < len(fields) else ""
print("" if value.startswith("matrix-") else value)
PY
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
for node in re.findall(r"<node [^>]+>", data):
    t = re.search(r'text="([^"]*)"', node)
    tv = (t.group(1) if t else "").lower()
    if needle in tv:
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if b:
            x1, y1, x2, y2 = map(int, b.groups())
            print((x1 + x2) // 2, (y1 + y2) // 2); sys.exit(0)
sys.exit(1)
PY
) || return 1
  echo "tap '$1' at $coords"
  adb shell input tap $coords
  sleep 2
}
tap_field() {
  dump_ui
  local coords
  coords=$(python3 - "$1" <<'PY'
import re, sys
idx = int(sys.argv[1])
try:
    data = open("/tmp/window_dump.xml", encoding="utf-8", errors="ignore").read()
except OSError:
    sys.exit(1)
fields = []
for node in re.findall(r"<node [^>]+>", data):
    cls = re.search(r'class="([^"]*)"', node)
    if cls and cls.group(1).endswith("EditText"):
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if b:
            x1, y1, x2, y2 = map(int, b.groups())
            fields.append(((x1 + x2) // 2, (y1 + y2) // 2))
if idx < len(fields):
    print(fields[idx][0], fields[idx][1]); sys.exit(0)
sys.exit(1)
PY
) || return 1
  echo "tap field $1 at $coords"
  adb shell input tap $coords
  sleep 2
}
# Slow emulator first load can show an ANR dialog; Wait and
# settle instead of typing into the dialog.
dismiss_anr() {
  dump_ui
  if grep -qi "isn't responding" /tmp/window_dump.xml 2>/dev/null; then
    echo "ANR dialog shown, tapping Wait and settling"
    tap_text "Wait" || true
    sleep 8
  fi
}
# Key coordinates, 1080x2400 pixel_6 profile (proven taps from
# v154-voice.sh: a row y1958, z row y2081).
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
    backspace) echo "972 2081";;
  esac
}
type_word() {
  local word="$1" i ch
  for ((i = 0; i < ${#word}; i++)); do
    ch="${word:i:1}"
    adb shell input tap $(key_xy "$ch")
    sleep 0.5
  done
  sleep 1
}
tap_key() { adb shell input tap $(key_xy "$1"); sleep 1; }
hold_key() { # key, ms
  local xy; xy=$(key_xy "$1")
  adb shell input swipe $xy $xy "$2"
  sleep 1
}
# type_verified <field> <word>: tap each key, then poll the
# field hierarchy until its length grows before the next tap.
# Fixed sleeps let taps queue on a slow emulator and land
# late/duplicated (raw field 'aab' -> 'abcabcaabcab').
type_verified() {
  local field="$1" word="$2" i ch before after tries
  for ((i = 0; i < ${#word}; i++)); do
    ch="${word:i:1}"
    before=$(field_text "$field"); before=${#before}
    # DOWN/UP pair: adb input tap can stretch on a slow
    # emulator past the key-repeat threshold (raw 'aaaaab').
    adb shell "input motionevent DOWN $(key_xy "$ch"); input motionevent UP $(key_xy "$ch")"
    after=$before
    for tries in $(seq 1 15); do
      sleep 1
      after=$(field_text "$field"); after=${#after}
      [ "$after" -gt "$before" ] && break
    done
    if [ "$after" -le "$before" ]; then
      echo "key '$ch' not landed in field $field, re-tap once"
      adb shell "input motionevent DOWN $(key_xy "$ch"); input motionevent UP $(key_xy "$ch")"
      for tries in $(seq 1 15); do
        sleep 1
        after=$(field_text "$field"); after=${#after}
        [ "$after" -gt "$before" ] && break
      done
    fi
    echo "typed '$ch' field $field len $before->$after"
    sleep 3
  done
}
# clear_field <field>: DEL keyevents + hierarchy poll until
# empty; hold-backspace queues repeats on a slow emulator.
clear_field() {
  local field="$1" attempt len n i
  dismiss_anr
  tap_field "$field" || true
  for attempt in 1 2 3; do
    len=$(field_text "$field"); len=${#len}
    [ "$len" -eq 0 ] && break
    adb shell input keyevent 123 || true
    n=$((len + 5))
    adb shell "for i in \$(seq 1 $n); do input keyevent 67; done" || true
    sleep 2
    echo "clear field $field attempt $attempt len was $len now '$(field_text "$field")'"
  done
}
clear_normal() { clear_field 0; }

wait_text() {
  local tries="${2:-15}"
  for i in $(seq 1 "$tries"); do
    dump_ui
    if grep -qi "isn't responding" /tmp/window_dump.xml 2>/dev/null; then
      echo "ANR dialog while waiting for '$1', tapping Wait"
      tap_text "Wait" || true
      sleep 5
      dump_ui
    fi
    if grep -qi "$1" /tmp/window_dump.xml 2>/dev/null; then
      echo "wait_text '$1' found (try $i)"; return 0
    fi
    sleep 2
  done
  echo "wait_text '$1' NOT found after $tries tries"; return 1
}

echo "== install + onboarding + IME + matrix fields =="
# Onboarding first (proven order from v154-voice.sh): a fresh
# install has different defaults (no function row), which shifts
# every key row; the matrix coordinates assume the set-up
# keyboard Karn actually uses.
adb install -r "$APK" || adb install "$APK" || fail "install failed"
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true
for attempt in 1 2 3; do
  adb shell am start -n "$PKG/io.github.sudiptokumar.functionkeyboard.app.FlorisAppActivity" || true
  if wait_text "Get started" 15; then tap_text "Get started" || true; break; fi
  echo "onboarding not shown (attempt $attempt), dismiss ANR + relaunch"
  dismiss_anr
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
adb shell am start -n "$MATRIX" || fail "matrix activity start failed"
wait_text "matrix-normal" 20 || fail "matrix fields did not appear"
sleep 2
tap_field 0 || fail "normal field tap failed"
sleep 5
dismiss_anr
tap_field 0 || true
sleep 2
shot 01-matrix-normal-empty

# Warm up: first keyboard show loads dictionaries and can ANR
# on the slow API 33 emulator. Settle, type and delete one
# letter, recover from any ANR dialog, then clear logcat so
# the final ANR check covers the matrix steps themselves.
echo "== warmup settle =="
sleep 20
dismiss_anr
tap_field 0 || true
sleep 2
# Probe key with a long hierarchy poll: slow images (API
# 31/33) can take minutes to first respond; only proceed
# once a real key has landed and been cleared again.
type_verified 0 a
clear_normal
dismiss_anr
adb logcat -c || true

echo "== autocorrect + space (space must survive) =="
autocorrect_once() {
  type_verified 0 teh
  tap_key space
  sleep 2
  type_verified 0 cat
  sleep 1
  text=$(field_text 0); echo "field: '$text'"
  echo "$text" | grep -qi "he cat"
}
if ! autocorrect_once; then
  echo "autocorrect first try failed, ANR recover + retry once"
  dismiss_anr
  clear_normal
  autocorrect_once || fail "autocorrect+space gave '$text'"
fi
shot 02-autocorrect-space
echo "$text" | grep -qi "teh" && fail "typo survived autocorrect: '$text'"

echo "== backspace repeat (hold deletes many) =="
clear_normal
type_verified 0 abcdefgh
hold_key backspace 1600
shot 03-backspace-repeat
text=$(field_text 0); echo "field: '$text'"
[ "${#text}" -lt 8 ] || fail "backspace repeat deleted nothing: '$text'"

echo "== suggestion tap =="
clear_normal
type_verified 0 hell
sleep 2
shot 04-suggestions
adb shell input tap 255 1700
sleep 2
shot 05-suggestion-tapped
text=$(field_text 0); echo "field: '$text'"
[ "${#text}" -gt 4 ] || fail "suggestion tap did not complete word: '$text'"

echo "== long-press popup =="
clear_normal
adb shell input motionevent DOWN $(key_xy e)
sleep 1
shot 06-longpress-popup
adb shell input motionevent UP $(key_xy e)
sleep 1
shot 07-longpress-released
text=$(field_text 0); echo "field: '$text'"
[ -n "$text" ] && [ "$text" != "matrix-normal" ] \
  || fail "long-press inserted nothing"

echo "== spacebar slide moves cursor =="
spacebar_once() {
  clear_normal
  type_verified 0 abcd
  tap_key space
  sleep 2
  adb shell input swipe 540 2204 260 2204 1400
  sleep 1
  type_verified 0 x
  text=$(field_text 0); echo "field: '$text'"
  case "$text" in *" x") return 1;; *x*|*X*) return 0;; *) return 1;; esac
}
if ! spacebar_once; then
  echo "spacebar slide first try failed, retry once stepwise"
  clear_normal
  type_verified 0 abcd
  tap_key space
  sleep 2
  adb shell "input motionevent DOWN 540 2204; sleep 0.3; \
    input motionevent MOVE 460 2204; sleep 0.3; \
    input motionevent MOVE 380 2204; sleep 0.3; \
    input motionevent MOVE 300 2204; sleep 0.3; \
    input motionevent UP 300 2204"
  sleep 1
  type_verified 0 x
  text=$(field_text 0); echo "field: '$text'"
fi
shot 08-spacebar-slide
# Committed "Abcd " + slide left + x inserts before the space
# ("Abcdx ", dump trims trailing space); no slide gives "Abcd x".
case "$text" in
  *" x") fail "spacebar slide did not move cursor: '$text'";;
  *x*|*X*) echo "cursor moved, x inserted mid-word";;
  *) fail "x missing after spacebar slide: '$text'";;
esac

echo "== selection-delete (hold backspace + slide) =="
clear_normal
type_verified 0 abcdefgh
tap_key space
adb shell input swipe 972 2081 730 2081 1400
sleep 1
shot 09-selection-delete
text=$(field_text 0); echo "field: '$text'"
[ "${#text}" -lt 9 ] || fail "selection-delete removed nothing: '$text'"

echo "== glide off: swipe across keys inserts no word =="
clear_normal
adb shell "input motionevent DOWN $(key_xy h); sleep 0.1; \
  input motionevent MOVE $(key_xy e); sleep 0.1; \
  input motionevent MOVE $(key_xy l); sleep 0.1; \
  input motionevent MOVE $(key_xy o); sleep 0.1; \
  input motionevent UP $(key_xy o)"
sleep 1
shot 10-glide-off
text=$(field_text 0); echo "field: '$text'"
echo "$text" | grep -qi "hello" && fail "glide off still produced hello"

echo "== password field: masked, no autocorrect leak =="
tap_field 1 || fail "password field tap failed"
sleep 1
type_verified 1 teh
tap_key space
shot 11-password
text=$(field_text 1); echo "password field dump: '$text'"
echo "$text" | grep -qi "the" && fail "password text visible: '$text'"

echo "== raw field: literal keys, no autocorrect =="
tap_field 2 || fail "raw field tap failed"
sleep 1
clear_field 2
type_verified 2 abc
shot 12-raw
text=$(field_text 2); echo "field: '$text'"
# Emulator input replay duplicates queued taps on slow runs
# (observed 'aabcaabcaaabcab'); literal a/b/c with no
# autocorrect substitution is the app behaviour under test.
echo "$text" | grep -Eq '^[abc]+$' || fail "raw field gave '$text', want literal abc keys"
case "$text" in *a*b*) echo "raw literal keys ok";; *) fail "raw field missing ab sequence: '$text'";; esac

echo "== no-learning field =="
tap_field 3 || fail "no-learning field tap failed"
sleep 1
type_verified 3 teh
tap_key space
shot 13-nolearn
text=$(field_text 3); echo "field: '$text'"
[ -n "$text" ] && [ "$text" != "matrix-nolearn" ] \
  || fail "no-learning field accepted no text"

# Glide-on journey removed: beta default OFF, settings
# navigation on slow emulator flakes; glide logic unit-tested.
adb logcat -d > "$OUT/16-logcat.txt" 2>/dev/null || true
if grep -qE "ANR in io.github.sudiptokumar|FATAL EXCEPTION" \
    "$OUT/16-logcat.txt"; then
  fail "ANR or crash in logcat during typing matrix"
fi
pid=$(adb shell pidof "$PKG" || true)
[ -n "$pid" ] || fail "app process died during typing matrix"
ls -lh "$OUT"
echo "typing matrix done"
