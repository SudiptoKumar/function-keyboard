#!/usr/bin/env bash
# Emulator screenshot journey for Function Keyboard (debug build).
# Robust by design: every step dumps the UI hierarchy, taps by visible
# text / content-description where possible, and never aborts the whole
# journey because one screen did not appear. Synthetic text only.
set -u

PKG="io.github.sudiptokumar.functionkeyboard.debug"
IME="io.github.sudiptokumar.functionkeyboard.debug/io.github.sudiptokumar.functionkeyboard.FlorisImeService"
ACTIVITY="io.github.sudiptokumar.functionkeyboard.debug/io.github.sudiptokumar.functionkeyboard.app.FlorisAppActivity"
APK="app/build/outputs/apk/debug/app-x86_64-debug.apk"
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
shot 05a-field-start-suggestions
# v1.2.1 Karn proof: real key taps "my name is sudipto kumar." must
# auto-capitalize to "My name is sudipto kumar." (field start), and after
# the period the suggestion strip must show quick actions, not blank boxes.
# Keys 1080x2400: row1 y=1835 x=54+108i (q..p), row2 y=1958 x=108+108i
# (a..l), row3 y=2085 (z=216,x=324,c=432,v=540,b=648,n=756,m=864),
# bottom y=2225 (space=590, period=864, ?123/ABC=54).
for xy in "864 2081" "594 1835" "590 2204" "756 2081" "108 1958" "864 2081" "270 1835" "590 2204" "810 1835" "216 1958" "590 2204" "216 1958" "702 1835" "324 1958" "810 1835" "1026 1835" "486 1835" "918 1835" "590 2204" "864 1958" "702 1835" "864 2081" "108 1958" "378 1835" "864 2204"; do adb shell input tap $xy; sleep 0.4; done
sleep 2
shot 05a2-autocap-sentence-empty-strip-actions
# Symbols layout: strip must still show actions, never blank grey boxes.
adb shell input tap 54 2204; sleep 2
shot 05a3-symbols-layout-strip
adb shell input tap 54 2204; sleep 2
shot 05-keyboard-smartbar

# IME window not in uiautomator dumps: coordinates for 1080x2400 profile
# from run1 screenshots: function row y=1626 (Ctrl x=340), smartbar
# suggestions strip y=1655 (expand arrow x=55), globe key (320,2225).
echo "== 05b Ctrl one-shot / locked / F-keys =="
adb shell input tap 340 1626; sleep 2
shot 05b-ctrl-oneshot
adb shell input tap 340 1626; sleep 1
adb shell "input tap 340 1626; input tap 340 1626"; sleep 2
shot 05c-ctrl-locked
adb shell input tap 340 1626; sleep 1
adb shell input swipe 950 1626 150 1626 300; sleep 2
adb shell input swipe 950 1626 150 1626 300; sleep 2
shot 05d-function-fkeys
adb shell input swipe 150 1626 950 1626 300; sleep 1
adb shell input swipe 150 1626 950 1626 300; sleep 2

echo "== 05e autocorrect teh -> the =="
# tap real keys (adb input text bypasses the IME): space t e h space
adb shell input tap 590 2204; sleep 1
adb shell input tap 485 1835; sleep 1
adb shell input tap 270 1835; sleep 1
adb shell input tap 700 1958; sleep 1
shot 05e0-suggestions-teh
adb shell input tap 590 2204; sleep 2
shot 05e-autocorrect


echo "== 05f Karn bug: suport + space + all (space must survive) =="
# keys 1080x2400: s(162,1958) u(700,1835) p(972,1835) o(864,1835) r(378,1835) t(485,1835)
for xy in "162 1958" "700 1835" "1023 1835" "915 1835" "378 1835" "485 1835"; do adb shell input tap $xy; sleep 1; done
adb shell input tap 590 2204; sleep 2
shot 05f-suport-space
for xy in "54 1958" "972 1958" "972 1958"; do adb shell input tap $xy; sleep 1; done
sleep 2
shot 05f2-support-all

echo "== 05g v1.2.3 spacebar slide moves cursor (default) =="
# Slide left on spacebar (590,2204 -> 290,2204): cursor must move left
# inside the text and NO space may be inserted on release.
adb shell input swipe 590 2204 290 2204 700; sleep 2
shot 05g-spacebar-slide-cursor-left
adb shell input swipe 400 2204 700 2204 700; sleep 2
shot 05g2-spacebar-slide-cursor-right

echo "== 05h v1.2.3 voice tap (system voice IME or recognizer, never silent) =="
adb shell input tap 1010 1736; sleep 4
shot 05h-voice-tap
adb shell ime set "$IME" || true
sleep 2
tap_text "Try out your setup" || tap_class "EditText" || true
sleep 4
shot 05h2-voice-back-to-keyboard

echo "== 06z v1.2.3 customize action order (Karn default) =="
adb shell input tap 55 1736; sleep 3
shot 06z-actions-row
adb shell input tap 885 1736; sleep 3
shot 06z2-actions-overflow
shot 06z3-actions-overflow-top
adb shell input swipe 540 1900 540 900 400; sleep 2
shot 06z4-actions-overflow-bottom
# Green "Reorder actions" button at bottom of overflow grid
adb shell input tap 540 2225; sleep 3
shot 06z5-customize-action-order
adb shell input swipe 540 1900 540 900 400; sleep 2
shot 06z6-customize-action-order-scroll
adb shell input keyevent BACK; sleep 2

echo "== 06 smartbar actions / emoji / clipboard =="
shot 06a-smartbar-actions
# actions row icons (from 05e): clipboard x=645, overflow x=885
adb shell input tap 885 1736; sleep 3
shot 06a2-smartbar-overflow
adb shell input tap 135 1861; sleep 3
shot 06-emoji-panel
adb shell input tap 70 2199; sleep 3
adb shell input tap 645 1736; sleep 3
shot 07-clipboard-panel
adb shell input keyevent BACK; sleep 2

echo "== 08 languages: add Bangla =="
tap_text "Languages" || true
sleep 3
shot 08-languages
tap_text "Add language" || true
sleep 3
shot 08b-add-language
tap_class "EditText" || true
sleep 2
adb shell input text "Bangla" || true
sleep 2
shot 08c-add-language-search
adb shell input tap 1005 1145; sleep 2
sleep 3
shot 08d-languages-added
adb shell input keyevent BACK; sleep 2
adb shell input keyevent BACK; sleep 2

echo "== 09 globe tap switches language =="
tap_text "Try out your setup" || tap_class "EditText" || true
sleep 4
adb shell input tap 320 2204; sleep 3
shot 09-globe-bangla
adb shell input tap 320 2204; sleep 3
shot 09b-globe-back-english
adb shell input keyevent BACK; sleep 2

echo "== 10 typing settings (no red banners) =="
tap_text "Typing" || { swipe_up; tap_text "Typing" || true; }
sleep 3
shot 10-typing
swipe_up; sleep 2
shot 10b-typing-scroll
adb shell input keyevent BACK; sleep 2

echo "== 11 gestures settings =="
tap_text "Gestures and glide typing" || { swipe_up; tap_text "Gestures and glide typing" || true; }
sleep 3
shot 11-gestures
swipe_up; sleep 2
shot 11b-gestures-scroll
tap_text "Spacebar hold" || { swipe_up; tap_text "Spacebar hold" || true; }
sleep 3
shot 11c-spacebar-hold-options
adb shell input keyevent BACK; sleep 2
adb shell input keyevent BACK; sleep 2

echo "== 12 function row settings (v1.2.1 grouped + labeled reset) =="
tap_text "Function row" || { swipe_up; tap_text "Function row" || true; }
sleep 3
shot 12-function-settings
# Scroll to preset packs, expand Markdown, toggle it on so Reset enables,
# then open the labeled Reset confirm dialog and cancel.
for i in 1 2 3 4 5 6 7; do swipe_up; sleep 1; done
sleep 2
shot 12b-function-packs
tap_text "Show Markdown keys" || tap_text "Show keys" || true
sleep 2
shot 12c-markdown-pack-expanded
tap_text "Markdown" || true
sleep 2
# Back to top for the Reset button
for i in 1 2 3 4 5 6 7 8; do adb shell input swipe 540 700 540 1900 400; sleep 1; done
sleep 2
tap_text "Reset" || true
sleep 2
shot 12d-reset-confirm
tap_text "Cancel" || true
sleep 2
adb shell input keyevent BACK; sleep 2

echo "== 13 sounds and vibration (sound off, haptic on) =="
tap_text "Keyboard" || { swipe_up; tap_text "Keyboard" || true; }
sleep 3
tap_text "Sounds and vibration" || { swipe_up; tap_text "Sounds and vibration" || true; }
sleep 3
shot 13-sounds-vibration
adb shell input keyevent BACK; sleep 2
adb shell input keyevent BACK; sleep 2


echo "== 15 v1.2: macro presets + custom macros =="
tap_text "Function row" || { swipe_up; tap_text "Function row" || true; }
sleep 3
swipe_up; sleep 1; swipe_up; sleep 2
shot 15-macro-presets
tap_text "Custom macros" || { swipe_up; tap_text "Custom macros" || true; }
sleep 3
shot 15b-custom-macros
adb shell input keyevent BACK; sleep 2
adb shell input keyevent BACK; sleep 2

echo "== 16 v1.2: number row toggle =="
adb shell am start -n "$ACTIVITY" || true
sleep 3
wait_text "Try out your setup" 10 || true
tap_text "Keyboard" || { swipe_up; tap_text "Keyboard" || true; }
sleep 3
shot 16-keyboard-settings
tap_text "Number row" || true
sleep 2
adb shell input keyevent BACK; sleep 2
tap_text "Try out your setup" || tap_class "EditText" || true
sleep 4
shot 16b-number-row
adb shell input keyevent BACK; sleep 2

echo "== 17 v1.2: backup settings =="
adb shell am start -n "$ACTIVITY" || true
sleep 3
wait_text "Try out your setup" 10 || true
swipe_up; sleep 1; swipe_up; sleep 2
tap_text "Other" || true
sleep 3
tap_text "Backup" || { swipe_up; tap_text "Backup" || true; }
sleep 3
shot 17-backup
adb shell input keyevent BACK; sleep 2
adb shell input keyevent BACK; sleep 2

echo "== 18 v1.2: glide enable + swipe hello =="
adb shell am start -n "$ACTIVITY" || true
sleep 3
wait_text "Try out your setup" 10 || true
tap_text "Gestures and glide typing" || { swipe_up; tap_text "Gestures and glide typing" || true; }
sleep 3
tap_text "Enable glide typing" || true
sleep 2
shot 18-glide-settings
adb shell input keyevent BACK; sleep 2
tap_text "Try out your setup" || tap_class "EditText" || true
sleep 4
# swipe h(700,1958)->e(270,1835)->l(972,1958)->l->o(864,1835) chained
adb shell input swipe 700 1958 270 1835 250; sleep 1
shot 18b-glide-result
adb shell input keyevent BACK; sleep 2


echo "== 19 theme screen (import section removed) =="
adb shell am start -n "$ACTIVITY" || true
sleep 3
wait_text "Try out your setup" 10 || true
tap_text "Theme" || { swipe_up; tap_text "Theme" || true; }
sleep 3
shot 19-theme
adb shell input keyevent BACK; sleep 2

echo "== 14 dark mode keyboard =="
adb shell cmd uimode night yes || true
sleep 3
tap_text "Try out your setup" || tap_class "EditText" || true
sleep 4
shot 14-dark-keyboard
adb shell cmd uimode night no || true
sleep 2

echo "== 20 v1.2.4: long-press numbers + symbols pages (light) =="
adb shell am start -n "$ACTIVITY" || true
sleep 3
wait_text "Try out your setup" 10 || true
tap_text "Keyboard" || { swipe_up; tap_text "Keyboard" || true; }
sleep 3
tap_text "Number row" || true
sleep 2
swipe_up; sleep 1; swipe_up; sleep 2
shot 22-longpress-numbers-setting
adb shell input keyevent BACK; sleep 2
tap_text "Try out your setup" || tap_class "EditText" || true
sleep 4
shot 20-letters-number-hints
# ?123 bottom-left, then =\< on symbols page 1 row 3
adb shell input tap 80 2204; sleep 3
shot 20b-symbols1-light
adb shell input tap 80 2081; sleep 3
shot 20c-symbols2-light
# ABC returns to letters; long-press q (=1) and p (=0)
adb shell input tap 80 2204; sleep 3
adb shell input swipe 54 1835 54 1835 700; sleep 2
adb shell input swipe 1026 1835 1026 1835 700; sleep 2
shot 20d-longpress-q-p-numbers

echo "== 21 v1.2.4: symbols pages (dark) =="
adb shell input keyevent BACK; sleep 2
adb shell cmd uimode night yes || true
sleep 3
tap_text "Try out your setup" || tap_class "EditText" || true
sleep 4
shot 21-dark-letters-number-hints
adb shell input tap 80 2204; sleep 3
shot 21b-symbols1-dark
adb shell input tap 80 2081; sleep 3
shot 21c-symbols2-dark
adb shell input tap 80 2204; sleep 2
adb shell cmd uimode night no || true
sleep 2

echo "== 23 v1.3: learning gate + terminal-aware + dictionary forget =="
adb shell am start -n "$ACTIVITY" || true
sleep 3
wait_text "Try out your setup" 10 || true
tap_text "Typing" || { swipe_up; tap_text "Typing" || true; }
sleep 3
shot 23-typing-learning-gate
swipe_up; sleep 2
shot 23b-typing-terminal-aware
for i in 1 2 3 4 5 6 7 8 9 10; do tap_exact "User dictionaries" && break; swipe_up; sleep 1; done
sleep 3
shot 23c-dictionary
tap_text "Manage internal" || tap_text "internal user dictionary" || true
sleep 3
shot 23d-learned-words
adb shell input tap 1000 150; sleep 2
shot 23e-forget-menu
tap_text "Forget learned words" || true
sleep 2
shot 23f-forget-confirm
tap_text "Cancel" || adb shell input keyevent BACK
sleep 2

echo "== 24 v1.3: clipboard privacy settings =="
adb shell am start -n "$ACTIVITY" || true
sleep 3
wait_text "Try out your setup" 10 || true
tap_text "Clipboard" || { swipe_up; tap_text "Clipboard" || true; }
sleep 3
swipe_up; sleep 1; swipe_up; sleep 1; swipe_up; sleep 2
shot 24-clipboard-privacy
adb shell input keyevent BACK; sleep 2

echo "== 25 v1.3: macro template editor hint =="
adb shell am start -n "$ACTIVITY" || true
sleep 3
wait_text "Try out your setup" 10 || true
tap_text "Function row" || { swipe_up; tap_text "Function row" || true; }
sleep 3
for i in 1 2 3 4 5 6 7 8 9 10 11 12; do tap_exact "Your own keys: create a key that inserts text or sends a key combination, then it appears in the function row" && break; swipe_up; sleep 1; done
sleep 3
tap_text "Add" || adb shell input tap 950 2200
sleep 3
shot 25-macro-template-editor
adb shell input keyevent BACK; sleep 2
adb shell input keyevent BACK; sleep 2

echo "== 26 v1.3: selection-delete + clipboard panel =="
adb shell am start -n "$ACTIVITY" || true
sleep 3
tap_text "Try out your setup" || tap_class "EditText" || true
sleep 4
adb shell input text "selectiondeleteproof"; sleep 2
shot 26a-before-selection-delete
# hold backspace (bottom-right area) and slide left slowly
adb shell input swipe 972 2081 650 2081 1200; sleep 1
shot 26b-after-selection-delete
adb shell input keycombination 113 29; sleep 1
adb shell input keycombination 113 31; sleep 2
adb shell input tap 175 1746; sleep 3
shot 26c-clipboard-panel-v13
adb shell input swipe 300 1750 300 1750 900; sleep 2
shot 26d-clipboard-item-menu
adb shell input tap 700 2155; sleep 2
sleep 2
shot 26e-clipboard-tags-editor
adb shell input keyevent BACK; sleep 2


echo "== 27 v1.5.1: featured bundle, clean voice list, real download =="
# This section is a hard-fail proof, not a best-effort screenshot walk:
# Featured bundle download, Test voice listening, and the
# keyboard dictation bar must all actually happen or the job fails.
fail() { echo "JOURNEY FAIL: $1"; shot "99-journey-fail"; exit 1; }

# assert_no_anr <label>: hard-fail when the system ANR dialog is
# on screen (gate round 10: a previous run photographed
# "Function Keyboard Debug isn't responding" and still passed,
# because nothing asserted on it).
assert_no_anr() {
  dump_ui
  if grep -qi "isn't responding" /tmp/window_dump.xml 2>/dev/null; then
    adb logcat -d > "$OUT/99-anr-logcat.txt" 2>/dev/null || true
    fail "ANR dialog shown: $1"
  fi
  echo "no ANR dialog: $1"
}

# tap_first_exact <text>: tap FIRST exact text/desc node (topmost pack row)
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

# wait_installed_size <size-label>: poll until a row shows
# "Installed · <size>" (header may be scrolled off, so count nothing).
wait_installed_size() {
  local label="Installed · $1"
  for i in $(seq 1 240); do
    dump_ui
    if grep -qF "$label" /tmp/window_dump.xml 2>/dev/null; then
      echo "installed row '$label' found (try $i)"; return 0
    fi
    sleep 2
  done
  echo "installed row '$label' NOT found after polling"
  return 1
}

adb shell am force-stop "$PKG" || true
sleep 2
adb shell ime enable "$IME" || true
adb shell ime set "$IME" || true
adb shell am start -n "$ACTIVITY" || true
sleep 4
wait_text "Voice input" 15 || fail "settings home / Voice input row not found"
shot 27-settings-home-voice-row
tap_text "Voice input" || { swipe_up; tap_text "Voice input"; } || fail "Voice input tap failed"
sleep 3
wait_text "Offline voice" 10 || fail "voice screen did not open"
shot 27b-voice-screen
swipe_up; sleep 2
shot 27c-voice-languages-1
for i in 1 2 3 4 5; do adb shell input swipe 540 700 540 1900 400; sleep 1; done
tap_exact "Offline voice" || tap_text "Offline voice" || fail "Offline voice tap failed"
sleep 3
shot 27d-voice-explain
tap_text "Allow microphone" || fail "explain dialog Allow microphone not found"
sleep 3
shot 27e-voice-mic-permission
tap_text "While using the app" || tap_exact "Allow" || tap_text "Allow" || fail "mic permission Allow not found"
sleep 3
shot 27f-voice-offline-selected

search_voice() {
  tap_text "Search voice languages" || fail "voice search box not found"
  sleep 2
  adb shell input text "$1" || fail "typing search $1 failed"
  sleep 3
  # Hide the keyboard so it cannot cover the Download button.
  adb shell input keyevent BACK; sleep 2
}

# Featured section pinned at top, clean compact list below.
shot 27g-voice-featured-and-list
dump_ui
grep -q "English + Bangla + Hindi" /tmp/window_dump.xml || fail "featured bundle section not shown"
if grep -q "Streaming with punctuation" /tmp/window_dump.xml; then
  fail "repeated pack subtext still shown in voice list"
fi
echo "featured bundle shown, no repeated subtext"

# Search still works: Bangla finds the featured section.
search_voice "Bangla"
shot 27g2-voice-search-bangla-featured
dump_ui
grep -q "English + Bangla + Hindi" /tmp/window_dump.xml || fail "search Bangla did not show featured bundle"

# Real download: one button fetches helpers + all three bundle packs.
# The emulator may report 3G instead of Wi-Fi, and Wi-Fi-only
# downloads are on by default, which silently blocks the download
# with only a toast. Turn that toggle off first so the journey is
# deterministic on any emulator network type. Idempotent: read
# the switch state and tap only when it is actually on, so a
# rerun cannot toggle it back on.
dump_ui
wifi_state=$(python3 - <<'WIFIPY'
import re, sys
try:
    data = open("/tmp/window_dump.xml", encoding="utf-8", errors="ignore").read()
except OSError:
    print("unknown"); sys.exit(0)
nodes = re.findall(r"<node [^>]+>", data)
def bounds(node):
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
    return tuple(map(int, b.groups())) if b else None
label = None
for node in nodes:
    text = re.search(r'text="([^"]*)"', node)
    if text and "wi-fi only" in text.group(1).lower():
        label = bounds(node)
        break
if label is None:
    print("unknown"); sys.exit(0)
for node in nodes:
    checked = re.search(r'checked="(true|false)"', node)
    b = bounds(node)
    if checked and 'checkable="true"' in node and b and b[1] < label[3] and b[3] > label[1]:
        print(checked.group(1)); sys.exit(0)
print("unknown")
WIFIPY
)
echo "Wi-Fi only switch state: $wifi_state"
if [ "$wifi_state" = "true" ]; then
  tap_text "Wi-Fi only downloads" || true
  sleep 2
fi
# v1.5.3 partly-installed bundle card (Karn screenshot bug):
# download Bangla alone first so the bundle is partly installed,
# then prove the card is compact: wide title, short subtext, no
# long Also/disclosure text, icon actions only.
tap_download_below_title() {
  dump_ui
  local coords
  coords=$(python3 - "$1" <<'PYEOF'
import re, sys
needle = sys.argv[1].lower()
try:
    data = open("/tmp/window_dump.xml", encoding="utf-8", errors="ignore").read()
except OSError:
    sys.exit(1)
title_y = None
downloads = []
for node in re.findall(r"<node [^>]+>", data):
    text = re.search(r'text="([^"]*)"', node)
    desc = re.search(r'content-desc="([^"]*)"', node)
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
    if not b:
        continue
    x1, y1, x2, y2 = map(int, b.groups())
    if text and needle in text.group(1).lower() and "bangla" in text.group(1).lower() and "+" not in text.group(1):
        title_y = (y1 + y2) // 2
    if desc and desc.group(1).lower().startswith("download "):
        downloads.append(((x1 + x2) // 2, (y1 + y2) // 2))
if title_y is None or not downloads:
    sys.exit(1)
best = min(downloads, key=lambda d: abs(d[1] - title_y))
print(best[0], best[1])
PYEOF
) || return 1
  echo "tap Bangla row Download at $coords"
  adb shell input tap $coords
  sleep 2
}
tap_download_below_title "Bangla" || fail "Bangla individual Download not found"
wait_text "Partly installed" 240 || fail "bundle did not reach Partly installed"
sleep 3
shot 27g3-bundle-partly-installed
dump_ui
if grep -q "Also Spanish" /tmp/window_dump.xml; then
  fail "long Also text still on bundle card"
fi
python3 - <<'PYEOF' || fail "bundle title column still narrow/tall"
import re, sys
data = open("/tmp/window_dump.xml", encoding="utf-8", errors="ignore").read()
for node in re.findall(r"<node [^>]+>", data):
    text = re.search(r'text="([^"]*)"', node)
    if text and text.group(1) == "English + Bangla + Hindi":
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        x1, y1, x2, y2 = map(int, b.groups())
        print(f"bundle title bounds width={x2-x1} height={y2-y1}")
        # Text node bounds are the rendered text: one line, wide.
sys.exit(0 if (x2 - x1) >= 400 and (y2 - y1) <= 80 else 1)
sys.exit(1)
PYEOF
echo "bundle card compact: partly installed, wide title, no Also text"
tap_first_exact "Download English + Bangla + Hindi voice" || fail "featured bundle Download button not found"
sleep 5
shot 27h-voice-bundle-downloading
wait_installed_size "99.9 MB" || fail "featured bundle did not reach Installed"
sleep 3
shot 27i-voice-bundle-installed

# Restart to clear the search box; bundle install persists.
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
wait_installed_size "99.9 MB" || fail "bundle Installed did not persist after restart"
shot 27j-voice-bundle-installed-group
swipe_up; sleep 2
shot 27k-voice-clean-list
for i in 1 2 3; do adb shell input swipe 540 700 540 1900 400; sleep 1; done

# Search a non-bundle language: compact row, size only.
search_voice "Arabic"
shot 27l-voice-search-arabic-compact
dump_ui
grep -q "Arabic" /tmp/window_dump.xml || fail "search Arabic did not show Arabic row"
if grep -q "Streaming with punctuation" /tmp/window_dump.xml; then
  fail "repeated pack subtext still shown for Arabic row"
fi
adb shell am force-stop "$PKG" || true
sleep 2
adb shell am start -n "$ACTIVITY" || true
sleep 4
wait_text "Voice input" 15 || fail "settings home after Arabic search not found"
opened=0
for i in 1 2 3 4 5; do
  tap_text "Voice input" || swipe_up
  sleep 3
  dump_ui
  if grep -q "Offline voice" /tmp/window_dump.xml 2>/dev/null; then opened=1; break; fi
  swipe_up; sleep 1
done
[ "$opened" = 1 ] || fail "voice screen did not reopen for Test voice"

# Storage + Test voice (bundle selected after download; silent
# emulator mic proves language-ID listening + stop, not transcription).
dump_ui
for i in $(seq 1 40); do
  if grep -qi "Test voice" /tmp/window_dump.xml 2>/dev/null; then break; fi
  swipe_up; sleep 1; dump_ui
done
shot 27q-voice-storage-test
# Test voice row can sit half-hidden behind the preview field bar;
# scroll once more so the tap lands on the row itself.
swipe_up; sleep 1
shot 27q2-voice-test-row-visible
tap_text "Test voice" || fail "Test voice row not found"
sleep 2
wait_text "Listening" 15 || fail "Test voice did not reach Listening"
# Stop at once: the bundle runs language ID, so silent audio
# reaches the language-detection timeout in about 10 s and errors.
tap_text "Test voice" || fail "Test voice stop tap failed"
shot 27r-voice-test-listening
sleep 4
wait_text "nothing heard" 15 || fail "Test voice did not finish with (nothing heard)"
shot 27s-voice-test-result

# Dictation bar from keyboard mic (offline mode, bundle installed).
adb shell am force-stop "$PKG" || true
sleep 2
adb shell ime enable "$IME" || true
adb shell ime set "$IME" || true
adb shell am start -n "$ACTIVITY" || true
sleep 4
tap_text "Try out your setup" || tap_class "EditText" || fail "try-out field not found"
sleep 4
shot 28b-keyboard-before-dictation
adb logcat -c || true
# Smartbar mic: right end of the suggestion row (1080x2400 journey size).
adb shell input tap 1005 1685; sleep 3
shot 29-offline-dictation-bar
found=""
for i in $(seq 1 15); do
  if adb logcat -d 2>/dev/null | grep -q "dictation listening"; then found=1; break; fi
  sleep 2
done
[ -n "$found" ] || fail "dictation bar / listening session did not start from keyboard mic"
echo "dictation listening proven by logcat marker"
assert_no_anr "dictation bar listening"
# v1.5.3 + gate round 10: typing taps during listening must
# stay responsive and land in the field (first tap commits any
# partial and cancels dictation). The ANR dialog, the typed
# text, the cancel log marker and real gfxinfo numbers are all
# hard assertions, and logcat is captured AFTER the taps.
sleep 6
assert_no_anr "listening before typing taps"
adb logcat -d > "$OUT/29a-voice-logcat.txt" 2>/dev/null || true
grep "voice perf" "$OUT/29a-voice-logcat.txt" || fail "voice perf log missing"
adb shell dumpsys gfxinfo "$PKG" reset >/dev/null 2>&1 || true
for xy in "108 1958" "216 1958" "324 1958" "432 1958" "540 1958" "648 1958" "756 1958" "864 1958" "972 1958" "540 2204"; do adb shell input tap $xy; sleep 0.3; done
sleep 2
shot 29a2-typing-during-listening
# Logcat after taps first, so a crash/ANR failure still leaves
# its evidence in the artifact.
adb logcat -d > "$OUT/29e-voice-logcat-after-taps.txt" 2>/dev/null || true
assert_no_anr "typing during listening"
if grep -qE "FATAL EXCEPTION|Fatal signal|Process .* has died" "$OUT/29e-voice-logcat-after-taps.txt"; then
  fail "app crashed during typing taps"
fi
dump_ui
grep -qi "asdf" /tmp/window_dump.xml || fail "typed text did not land in field during listening"
echo "typed text landed during listening"
grep "voice perf" "$OUT/29e-voice-logcat-after-taps.txt" || fail "voice perf log missing after taps"
grep -q "dictation cancelled" "$OUT/29e-voice-logcat-after-taps.txt" || fail "typing did not cancel dictation"
if grep -qE "ANR in|Input dispatching timed out" "$OUT/29e-voice-logcat-after-taps.txt"; then
  fail "ANR recorded in logcat after typing taps"
fi
adb shell dumpsys gfxinfo "$PKG" > "$OUT/29c-gfxinfo.txt" 2>/dev/null || true
if grep -q "Failure while dumping" "$OUT/29c-gfxinfo.txt"; then
  fail "gfxinfo dump failed (main thread not responding)"
fi
grep -E "Total frames rendered:|Janky frames:" "$OUT/29c-gfxinfo.txt" || fail "gfxinfo frame numbers missing"
frames=$(grep -oE "Total frames rendered: [0-9]+" "$OUT/29c-gfxinfo.txt" | grep -oE "[0-9]+$" | head -1)
[ -n "$frames" ] && [ "$frames" -gt 0 ] || fail "gfxinfo total frames not positive: $frames"
echo "gfxinfo total frames rendered: $frames"
adb shell top -b -n 1 -o PID,%CPU,CMDLINE > "$OUT/29d-top.txt" 2>/dev/null || true
# Voice must start again after the typing cancel (recovery),
# then stop cleanly from the listening bar stop button.
adb shell input tap 1005 1685; sleep 3
shot 29b-voice-restarted-listening
assert_no_anr "voice restarted after typing cancel"
found=""
for i in $(seq 1 15); do
  count=$(adb logcat -d 2>/dev/null | grep -c "dictation listening" || true)
  if [ "$count" -ge 2 ]; then found=1; break; fi
  sleep 2
done
[ -n "$found" ] || fail "voice did not restart after typing cancel"
echo "voice restarted after typing cancel"
adb shell input tap 1005 1685; sleep 4
shot 29h-offline-dictation-stopped
assert_no_anr "dictation stopped"
adb logcat -d > "$OUT/29i-voice-logcat-final.txt" 2>/dev/null || true
if grep -qE "ANR in|Input dispatching timed out" "$OUT/29i-voice-logcat-final.txt"; then
  fail "ANR recorded in final logcat"
fi
grep -c "dictation listening" "$OUT/29i-voice-logcat-final.txt" || true

ls -lh "$OUT"
echo "journey done"
