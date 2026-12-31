#!/bin/bash
# Beta check on an Android emulator: installs the three apps, opens each screen and saves a
# screenshot of it, plus any crashes. Run by .github/workflows/beta-check.yml inside the emulator job.
set -u
OUT=${1:-shots}; mkdir -p "$OUT"
adb wait-for-device
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
# the one-time "Viewing full screen" hint would cover every screenshot
adb shell settings put secure immersive_mode_confirmations confirmed
# the emulator's own launcher sometimes stalls ("Pixel Launcher isn't responding") and its dialog
# covers the screenshots: hide system error dialogs, and close any that are up before each shot
adb shell settings put global hide_error_dialogs 1
for apk in 5IY.apk 5IY-Pocket.apk Little-Eye-Yeti.apk; do adb install -r -g "$apk" || echo "INSTALL FAILED: $apk" >> "$OUT/problems.txt"; done
adb logcat -c

# A foldable has two screens: screencap then needs to be told which one (the first, the one in use).
CAP="screencap -p"
IDS=$(adb shell dumpsys SurfaceFlinger --display-id 2>/dev/null | sed -n 's/^Display \([0-9]*\).*/\1/p')
if [ "$(echo "$IDS" | grep -c .)" -gt 1 ]; then CAP="screencap -p -d $(echo "$IDS" | head -1)"; fi
shot() { sleep "${2:-4}"; adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null 2>&1; sleep 0.5; adb exec-out $CAP > "$OUT/$1.png"; echo "shot $1"; }
dens=$(adb shell wm density | tail -1 | grep -o '[0-9]*$'); scale=$(echo "$dens / 160" | bc -l)
dp() { printf '%.0f' "$(echo "$1 * $scale" | bc -l)"; }
# the long side is the width in landscape
size=$(adb shell wm size | tail -1 | grep -o '[0-9]*x[0-9]*'); a=${size%x*}; b=${size#*x}
W=$(( a > b ? a : b )); H=$(( a > b ? b : a ))
echo "screen ${W}x${H} @ ${dens}dpi" | tee "$OUT/device.txt"
# the radio key: top right corner, the left one of the two keys (TopKeys: 100 x 46 dp, 4 dp in)
RX=$(( W - $(dp 4) - $(dp 100) + $(dp 24) )); RY=$(( $(dp 4) + $(dp 23) ))
NX=$(( W - $(dp 4) - $(dp 24) ))

A=com.FiveEyeYetiStudios.Leshy_groove_studio/app.foxbox.MainActivity
start() { adb shell am force-stop com.FiveEyeYetiStudios.Leshy_groove_studio; adb shell am start -W -n $A "$@" > /dev/null; }

# 5 Eye Yeti
start; shot 01-title 6
start --es screen studio --es page gusts; shot 02-studio-gusts 6
start --es screen studio --es page gusts --es hold 0; shot 02b-studio-gusts-strum 6
for pg in reflections leaves minds bumble pickup hollows flowers; do start --es screen studio --es page $pg; shot 03-studio-$pg 5; done
for pg in reflections gusts leaves; do start --es screen studio --es page $pg --es sound 1; shot 03s-sound-$pg 5
  start --es screen studio --es page $pg --es sound 2; shot 03t-sound-$pg-scrolled 5; done
start --es screen clibbins; shot 04-clibbins 6
# the same with clips: every recorded clip is in the Clip Launcher, one of them daisy-chained to a flower
start --es screen clibbins --es demo clips; shot 04c-clibbins-clips 6
start --es screen studio --es page gusts --es demo clips; shot 04d-studio-clips 6
start --es screen studio --es page gusts --es menu 1; shot 07a-menu 4
start --es screen fireescape; shot 04b-fireescape 7
# the newer Clip Launcher and Arrangement view: a flower's grow and bloom faders; the song laid out from scenes; the
# mixer with lanes on flower buses, the flower boxes and Automate Flower; then a self-test of those features
start --es screen clibbins --es demo clips --es select flower; shot 04e-clibbins-flower 6
start --es screen fireescape --es demo song; shot 04f-fireescape-song 7
start --es screen fireescape --es demo song --es mix 1; shot 04g-fireescape-mixer 7
start --es screen fireescape --es demo song --es perform 1; shot 04j-fireescape-perform 7
adb shell input swipe $(( W * 3 / 4 )) $(( H / 2 )) $(( W / 8 )) $(( H / 2 )) 400; shot 04h-fireescape-flowers 3
start --es screen fireescape --es demo clips --es mix 1 --es selftest 1; sleep 16; shot 04i-fireescape-selftest 1
adb logcat -d -s app.foxbox.selftest:E | grep -o '\(PASS\|FAIL\|START\|DONE\).*' | tee "$OUT/selftest.txt"
grep FAIL "$OUT/selftest.txt" >> "$OUT/problems.txt"
grep -q "DONE" "$OUT/selftest.txt" || echo "SELFTEST did not finish" >> "$OUT/problems.txt"
start --es screen notebook; shot 05-notebook 6
for t in 0 1 2 3 4 5 6 7 8 9 10 11 12 13; do start --es screen studio --es page gusts --es tutorial $t; shot 05t-tutorial-$t 5; done
# the user manual: its contents and the recording chapter
start --es screen studio --es page gusts --es manual -1; shot 05m-manual-contents 5
start --es screen studio --es page gusts --es manual 4; shot 05m-manual-recording 5
# Noodle Forge (each step) and the Noodler's settings
start --es screen forge --es forge intro; shot 08a-forge-intro 6
for st in ready count idea working result done fail; do
  if [ $st = ready ]; then start --es screen forge; else start --es screen forge --es forge $st; fi
  shot 08-forge-$st 6
done
start --es screen noodler; shot 09-noodler-settings 6
adb shell input swipe $(( W / 2 )) $(( H * 3 / 4 )) $(( W / 2 )) $(( H / 4 )) 300; shot 09b-noodler-settings-more 3
start --es screen studio --es page gusts; sleep 5; adb shell input tap $RX $RY; shot 06-radio 4
adb shell input keyevent KEYCODE_BACK; sleep 1
# the menu (top bar, just left of the radio/notebook keys)
adb shell input tap $(( W - $(dp 104) - $(dp 24) )) $(dp 24); shot 07-menu 3
adb shell input keyevent KEYCODE_BACK

# the after-a-crash screen (a pretend crash), then "Start the app" (the lower of its two buttons)
start --es fakecrash 1; shot 10-after-crash 5
adb shell input keyevent KEYCODE_BACK; sleep 1

# Store listing screenshots (L-*), on a song with a real-looking name and some clips; the workflow puts them in the log at full size
if [ "${LISTING:-0}" = 1 ]; then
  P=(--es project Forest_Groove)
  start --es screen studio --es page gusts "${P[@]}" --es demo clips --es hold 2; shot L01-chord-harp 7
  start --es screen fireescape "${P[@]}" --es demo song; shot L02-arrangement 7
  start --es screen fireescape "${P[@]}" --es demo song --es mix 1; shot L03-mixer 7
  start --es screen clibbins "${P[@]}" --es demo clips; shot L04-clip-launcher 6
  start --es screen studio --es page pickup "${P[@]}"; shot L05-sampler 6
  start --es screen studio --es page hollows "${P[@]}"; shot L06-drums 6
  start --es screen studio --es page gusts "${P[@]}" --es sound 1; shot L07-synth 6
  start --es screen studio --es page leaves "${P[@]}"; shot L08-granular 6
  start --es screen studio --es page flowers "${P[@]}"; shot L09-effects 6
  start --es screen studio --es page bumble "${P[@]}"; shot L10-wavetable 6
  start --es screen forge "${P[@]}" --es forge result; shot L11-noodle-forge 6
  start --es screen fireescape "${P[@]}" --es demo song --es perform 1; shot L12-perform 7
  start --es screen studio --es page surf "${P[@]}"; shot L13-surf 6
  start --es screen studio --es page surf "${P[@]}" --es hold 3; shot L14-surf-chord 6
fi

# (Wildwood Hall is still in development: not part of the beta check)

# 5IY Pocket
adb shell am start -W -n app.fiveiy.pocket/app.foxbox.pocket.PocketActivity > /dev/null; shot 20-pocket 6
size=$(adb shell wm size | tail -1 | grep -o '[0-9]*x[0-9]*')
PW=$(adb exec-out $CAP | python3 -c "import sys,struct; d=sys.stdin.buffer.read(); print(struct.unpack('>I', d[16:20])[0])")
adb shell input tap $(( PW - $(dp 4) - $(dp 100) + $(dp 24) )) $RY; shot 21-pocket-radio 4
# the drawing board: a posed rig (the built-in mannequin), a deeply bent one with its resize / rotate box, the poses & moves screen, and the measuring tools
for d in rig rigbox rigmoves rigwalk measure face faceset voice props hands; do
  adb shell am force-stop app.fiveiy.pocket
  # the first one carves the mannequin (drawn from 42 angles): give it longer
  adb shell am start -W -n app.fiveiy.pocket/app.foxbox.pocket.PocketActivity --es demo $d > /dev/null; shot 22-pocket-$d $([ $d = rig ] && echo 40 || echo 14)
done

# Little Eye Yeti: each page
for pg in 0 1 2; do
  adb shell am force-stop app.fiveiy.kids
  adb shell am start -W -n app.fiveiy.kids/.KidsActivity --ei page $pg > /dev/null; shot 3$pg-kids-page$pg 4
done

adb logcat -d -b crash > "$OUT/crashes.txt"
# every label that still didn't fit (after shrinking and abbreviating) and was cut with "…"
adb logcat -d -s app.foxbox.textcut:E | grep -o 'cut: .*' | sort -u > "$OUT/textcut.txt" || true
echo "cut labels: $(wc -l < "$OUT/textcut.txt")"
adb logcat -d '*:E' | grep -E "app.foxbox|com.FiveEyeYetiStudios.Leshy_groove_studio|fiveiy|AndroidRuntime|FATAL" | tail -200 > "$OUT/errors.txt" || true
echo "crash lines: $(wc -l < "$OUT/crashes.txt")"
