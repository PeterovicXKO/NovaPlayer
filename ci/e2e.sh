#!/usr/bin/env bash
# Automatischer Test im Android-TV-Emulator (läuft im GitHub-Workflow).
# Bedient die App wie mit der Fernbedienung, füllt sie über das Web-Panel mit sehr
# großen Test-Playlists und prüft: kein Absturz, Wiedergabe startet, Panel funktioniert.
set -u

OUT=ci-out
PKG=com.nova.player
APK="${1:-NovaPlayer.apk}"
mkdir -p "$OUT/shots"
: > "$OUT/report.txt"

FAIL=0
N=0
note() { echo "$*" | tee -a "$OUT/report.txt"; }
fail() { FAIL=$((FAIL + 1)); note "FEHLER: $*"; }
key() { for k in "$@"; do adb shell input keyevent "$k"; sleep 0.8; done; }
shot() {
  N=$((N + 1))
  local f
  f=$(printf "%s/shots/%02d_%s" "$OUT" "$N" "$1")
  adb exec-out screencap -p > "$f.png" 2>/dev/null
  ffmpeg -loglevel error -y -i "$f.png" -vf scale=960:-2 -q:v 5 "$f.jpg" 2>/dev/null && rm -f "$f.png"
}
logcount() { adb logcat -d -s "$1" 2>/dev/null | grep -c -- "$2" || true; }
wait_log() { # tag muster mindestanzahl timeout_s
  local t=0 c
  while [ "$t" -lt "$4" ]; do
    c=$(logcount "$1" "$2")
    [ "${c:-0}" -ge "$3" ] && return 0
    sleep 1
    t=$((t + 1))
  done
  return 1
}
api() { curl -s -m 60 -H "X-Pin: $PIN" "$@"; }

# ------------------------------------------------------------ Vorbereitung
python3 ci/mock_server.py ci-media 8899 > "$OUT/mock.log" 2>&1 &
MOCK=$!
sleep 2
curl -sf -o "$OUT/small.m3u" http://127.0.0.1:8899/small.m3u || fail "Test-Server läuft nicht"

adb logcat -G 16M || true
adb logcat -c || true
adb install -r "$APK" > "$OUT/install.log" 2>&1 || fail "Installation fehlgeschlagen: $(tail -1 "$OUT/install.log")"
note "Gerät: $(adb shell getprop ro.product.model | tr -d '\r') · Android $(adb shell getprop ro.build.version.release | tr -d '\r') · Heap-Limit $(adb shell getprop dalvik.vm.heapgrowthlimit | tr -d '\r')"

# ------------------------------------------------------------ 1. Erster Start
adb shell am start -W -n "$PKG/.ui.MainActivity" > "$OUT/start1.log" 2>&1
sleep 6
shot erster_start
wait_log NovaPanel "listening port=" 1 25 || fail "Web-Panel wurde nicht gestartet"
LINE=$(adb logcat -d -s NovaPanel | grep "listening port=" | tail -1)
PORT=$(echo "$LINE" | sed -E 's/.*port=([0-9]+).*/\1/')
PIN=$(echo "$LINE" | sed -E 's/.*pin=([0-9]+).*/\1/' | tr -d '\r')
adb forward tcp:18080 "tcp:${PORT:-8080}" > /dev/null
P=http://127.0.0.1:18080
note "Web-Panel auf Port ${PORT:-?}"

# ------------------------------------------------------------ 2. Web-Panel
code=$(curl -s -m 20 -o "$OUT/panel.html" -w '%{http_code}' "$P/")
{ [ "$code" = 200 ] && grep -q "Nova Player" "$OUT/panel.html"; } || fail "Panel-Seite nicht erreichbar (HTTP $code)"
code=$(curl -s -m 20 -o /dev/null -w '%{http_code}' -H "X-Pin: 000000" "$P/api/state")
[ "$code" = 401 ] || fail "Falscher Geräte-Code wurde nicht abgewiesen (HTTP $code)"
r=$(api --data-urlencode "type=xtream" --data-urlencode "name=Test Xtream" --data-urlencode "server=http://10.0.2.2:8899" \
  --data-urlencode "username=test" --data-urlencode "password=falsch" "$P/api/add")
echo "$r" | grep -q '"ok":false' || fail "Falsches Xtream-Passwort wurde akzeptiert: $r"
r=$(api --data-urlencode "type=xtream" --data-urlencode "name=Test Xtream" --data-urlencode "server=http://10.0.2.2:8899" \
  --data-urlencode "username=test" --data-urlencode "password=test" "$P/api/add")
echo "$r" | grep -q '"ok":true' || fail "Xtream-Playlist über das Panel hinzufügen: $r"
note "Panel: Seite, Code-Prüfung und Hinzufügen geprüft"

# Die App soll die Playlist-Seite von selbst verlassen und alles laden (4.000 Sender, 25.000 Filme, 3.000 Serien)
wait_log NovaUi "home ready LIVE=4000 MOVIE=25000 SERIES=3000" 1 120 || fail "Xtream-Katalog wurde nicht vollständig geladen"
adb logcat -d -s NovaRepo | grep "loaded" | sed 's/.*NovaRepo: /Laden: /' | tee -a "$OUT/report.txt"
sleep 2
shot start_xtream

# ------------------------------------------------------------ 3. Einstellungen: Untertitel Deutsch
key KEYCODE_DPAD_DOWN KEYCODE_DPAD_RIGHT KEYCODE_DPAD_RIGHT KEYCODE_DPAD_CENTER
sleep 2
key KEYCODE_DPAD_DOWN KEYCODE_DPAD_DOWN KEYCODE_DPAD_DOWN KEYCODE_DPAD_CENTER
sleep 1
shot einstellungen
key KEYCODE_BACK
sleep 2
key KEYCODE_DPAD_UP KEYCODE_DPAD_LEFT KEYCODE_DPAD_LEFT

# ------------------------------------------------------------ 4. Live TV
key KEYCODE_DPAD_CENTER
wait_log NovaUi "browse LIVE ready" 1 30 || fail "Senderliste wurde nicht angezeigt"
sleep 2
shot live_liste
key KEYCODE_DPAD_RIGHT KEYCODE_DPAD_DOWN KEYCODE_DPAD_CENTER
wait_log NovaPlayer "preview READY" 1 25 || fail "Vorschau spielt nicht"
sleep 4
shot live_vorschau
key KEYCODE_DPAD_CENTER
wait_log NovaPlayer "READY Sender" 1 25 || fail "Live-Vollbild spielt nicht"
sleep 4
shot live_vollbild
key KEYCODE_DPAD_DOWN
wait_log NovaPlayer "READY Sender" 2 25 || fail "Senderwechsel (Zappen) funktioniert nicht"
# direkt hintereinander weiterzappen muss ohne Wartezeit gehen
key KEYCODE_DPAD_DOWN
wait_log NovaPlayer "READY Sender" 3 25 || fail "Zweiter Senderwechsel direkt danach funktioniert nicht"
key KEYCODE_DPAD_UP
wait_log NovaPlayer "READY Sender" 4 25 || fail "Senderwechsel zurück funktioniert nicht"
shot live_zappen
key KEYCODE_MENU
sleep 2
shot player_optionen
key KEYCODE_BACK
sleep 1
key KEYCODE_BACK
sleep 2
key KEYCODE_BACK
sleep 2

# ------------------------------------------------------------ 5. Filme
key KEYCODE_DPAD_RIGHT KEYCODE_DPAD_CENTER
wait_log NovaUi "browse MOVIE ready" 1 30 || fail "Filmliste wurde nicht angezeigt"
sleep 3
key KEYCODE_DPAD_RIGHT KEYCODE_DPAD_RIGHT
sleep 2
shot filme_raster
key KEYCODE_DPAD_CENTER
sleep 4
shot film_detail
key KEYCODE_DPAD_CENTER
wait_log NovaPlayer "READY Film" 1 25 || fail "Film spielt nicht"
sleep 6
shot film_laeuft
key KEYCODE_DPAD_RIGHT KEYCODE_DPAD_RIGHT KEYCODE_DPAD_RIGHT
shot film_spulen
[ "$(logcount NovaPlayer 'seek to')" -ge 3 ] || fail "Mehrfaches Spulen funktioniert nicht ($(logcount NovaPlayer 'seek to') von 3)"
sleep 6
key KEYCODE_BACK
sleep 3
shot film_fortsetzen
adb logcat -d -s NovaUi | grep "detail resume pos=" | tail -1 | grep -q "pos=[1-9]" || fail "Fortsetzen wird nach dem Zurückgehen nicht angeboten"
key KEYCODE_BACK
sleep 2
key KEYCODE_BACK
sleep 2

# ------------------------------------------------------------ 6. Serien
key KEYCODE_DPAD_RIGHT KEYCODE_DPAD_CENTER
wait_log NovaUi "browse SERIES ready" 1 30 || fail "Serienliste wurde nicht angezeigt"
sleep 3
key KEYCODE_DPAD_RIGHT KEYCODE_DPAD_CENTER
sleep 5
key KEYCODE_DPAD_DOWN KEYCODE_DPAD_DOWN
sleep 1
shot serie_episoden
key KEYCODE_DPAD_CENTER
wait_log NovaPlayer "READY Serie" 1 25 || fail "Serien-Episode spielt nicht"
sleep 4
shot serie_laeuft
key KEYCODE_BACK
sleep 2
key KEYCODE_BACK
sleep 2
key KEYCODE_BACK
sleep 2

# ------------------------------------------------------------ 7. Große M3U (60.000 Einträge) über das Panel
r=$(api --data-urlencode "type=m3u" --data-urlencode "name=Grosse M3U" --data-urlencode "url=http://10.0.2.2:8899/big.m3u" "$P/api/add")
echo "$r" | grep -q '"ok":true' || fail "M3U über das Panel hinzufügen: $r"
wait_log NovaUi "home ready LIVE=30000 MOVIE=25000 SERIES=5000" 1 150 || fail "Große M3U wurde nicht vollständig geladen"
adb logcat -d -s NovaRepo | grep "loaded" | tail -1 | sed 's/.*NovaRepo: /Laden (M3U): /' | tee -a "$OUT/report.txt"
sleep 2
shot start_m3u
key KEYCODE_DPAD_LEFT KEYCODE_DPAD_LEFT KEYCODE_DPAD_CENTER
wait_log NovaUi "browse LIVE ready n=30000" 1 30 || fail "M3U-Senderliste wurde nicht angezeigt"
sleep 2
key KEYCODE_DPAD_DOWN KEYCODE_DPAD_DOWN KEYCODE_DPAD_DOWN
sleep 2
key KEYCODE_DPAD_RIGHT KEYCODE_DPAD_CENTER
sleep 8
shot m3u_live
key KEYCODE_DPAD_CENTER
sleep 8
shot m3u_vollbild
key KEYCODE_BACK
sleep 2
key KEYCODE_BACK
sleep 2
note "Speicher nach großen Listen: $(adb shell dumpsys meminfo $PKG | grep -E 'TOTAL PSS|TOTAL:' | head -1 | tr -s ' ' | tr -d '\r')"
note "Java-Heap: $(adb shell dumpsys meminfo $PKG | grep -E 'Java Heap:' | head -1 | tr -s ' ' | tr -d '\r')"

# ------------------------------------------------------------ 8. Datei-Upload, Löschen, Cache
r=$(api -H "Expect:" -H "Content-Type: application/octet-stream" --data-binary "@$OUT/small.m3u" "$P/api/upload?name=Upload-Test")
echo "$r" | grep -q '"ok":true' || fail "M3U-Datei über das Panel hochladen: $r"
wait_log NovaUi "home ready LIVE=8 MOVIE=3" 1 40 || fail "Hochgeladene Playlist wurde nicht geladen"
ID=$(api "$P/api/state" | python3 -c "import sys,json; print([p['id'] for p in json.load(sys.stdin)['playlists'] if p['name']=='Upload-Test'][0])" 2>/dev/null)
r=$(api --data-urlencode "id=${ID:-x}" "$P/api/delete")
echo "$r" | grep -q '"ok":true' || fail "Playlist über das Panel löschen: $r"
echo "$r" | grep -q 'Upload-Test' && fail "Gelöschte Playlist ist noch vorhanden"
wait_log NovaRepo "source=disk" 1 40 || fail "Katalog kam nicht aus dem Zwischenspeicher"
sleep 3
key KEYCODE_DPAD_DOWN KEYCODE_DPAD_LEFT KEYCODE_DPAD_LEFT KEYCODE_DPAD_CENTER
sleep 3
shot playlists
key KEYCODE_BACK
sleep 2

# ------------------------------------------------------------ 9. Neustart: Listen müssen sofort da sein
adb shell am force-stop "$PKG"
sleep 1
before=$(logcount NovaUi "home ready")
T0=$(date +%s%N)
adb shell am start -W -n "$PKG/.ui.MainActivity" > "$OUT/start2.log" 2>&1
wait_log NovaUi "home ready" $((before + 1)) 40 || fail "Neustart: Startseite wurde nicht fertig"
T1=$(date +%s%N)
note "Neustart bis alle Listen bereit: $(( (T1 - T0) / 1000000 )) ms (inkl. Messaufwand), App-Start laut System: $(grep TotalTime "$OUT/start2.log" | tr -d '\r')"
sleep 2
shot neustart

# ------------------------------------------------------------ 10. Zufallstest: wildes Drücken auf der Fernbedienung
for round in 1 2 3 4 5 6 7 8; do
  adb shell am start -n "$PKG/.ui.MainActivity" > /dev/null 2>&1
  sleep 2
  adb shell monkey -p "$PKG" --throttle 120 -s "$((round * 7))" \
    --pct-touch 0 --pct-motion 0 --pct-pinchzoom 0 --pct-trackball 0 --pct-rotation 0 \
    --pct-syskeys 0 --pct-appswitch 0 --pct-flip 0 --pct-anyevent 0 --pct-nav 65 --pct-majornav 35 \
    -v 180 >> "$OUT/monkey.log" 2>&1 || fail "Zufallstest Runde $round abgebrochen (Absturz oder Hänger)"
  key KEYCODE_BACK KEYCODE_BACK
done
sleep 2
shot nach_zufallstest

# ------------------------------------------------------------ Auswertung
adb logcat -d -v time > "$OUT/logcat_full.txt" 2>/dev/null
grep -E "Nova|AndroidRuntime|FATAL|ANR in|OutOfMemory|lowmemorykiller|ExoPlayerImpl" "$OUT/logcat_full.txt" | tail -4000 > "$OUT/logcat.txt"
CRASHES=$(grep -A2 "FATAL EXCEPTION" "$OUT/logcat_full.txt" | grep -c "Process: $PKG" || true)
if [ "${CRASHES:-0}" -gt 0 ]; then
  fail "$CRASHES Absturz/Abstürze im Log"
  grep -B2 -A40 "Process: $PKG" "$OUT/logcat_full.txt" | head -150 > "$OUT/crash.txt"
fi
grep -q "ANR in $PKG" "$OUT/logcat_full.txt" && fail "App hat nicht reagiert (ANR)"
note "Wiedergabe-Starts gesamt: $(logcount NovaPlayer 'READY')  ·  Wiedergabe-Fehler: $(logcount NovaPlayer 'ERROR')"
rm -f "$OUT/logcat_full.txt"
kill "$MOCK" 2>/dev/null || true

if [ "$FAIL" -gt 0 ]; then
  note "ERGEBNIS: $FAIL Problem(e) gefunden"
  exit 1
fi
note "ERGEBNIS: alle Prüfungen bestanden"
