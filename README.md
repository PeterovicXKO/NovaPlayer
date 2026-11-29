# Nova Player – IPTV-Player für Fire TV (im Stil von IBO Player)

Native Android-TV-App (Kotlin + Media3/ExoPlayer), optimiert für die Fire-TV-Fernbedienung.

**Aktuelle APK (immer die neueste Version):**
`https://github.com/PeterovicXKO/NovaPlayer/releases/latest/download/NovaPlayer.apk`

## Funktionen
- **Playlists:** M3U/M3U8-Link, Xtream Codes oder hochgeladene M3U-Datei; mehrere Playlists, umschaltbar
- **Web-Panel (wie bei IBO Player, aber ohne Cloud):** Die App zeigt eine Adresse, einen QR-Code und einen
  sechsstelligen Geräte-Code. Am Handy oder PC im selben WLAN öffnen, Code eingeben, Playlist eintippen – fertig.
- `get.php?username=…&password=…`-Links werden automatisch als Xtream erkannt → Kategorien, EPG, Serien
- **Startseite:** Kacheln Live TV / Filme / Serien, Uhrzeit, Ablaufdatum des Abos
- **Live TV:** Kategorien, Senderliste mit Logos, Vorschaufenster mit Programm (Jetzt/Danach)
- **Filme & Serien:** Poster-Raster, Detailseite, Staffeln/Episoden, nächste Episode automatisch
- **Suche**, **Favoriten** (OK lange drücken), **Weiterschauen**
- **Player:** HLS, MPEG-TS, MP4, MKV · Untertitel · Audiospur-Wahl · Bildformat · automatisches Neuverbinden

## Bedienung im Player
| Taste | Funktion |
|---|---|
| ▲ / ▼ oder CH+ / CH− | Sender wechseln (Live) |
| ◀ / ▶ | 10 s zurück/vor (Filme, Serien), mehrfach drücken möglich |
| OK | Senderinfo (Live) bzw. Steuerleiste (Filme) |
| MENÜ (☰) | Audiospur, Untertitel, Bildformat, Untertitelgröße |
| Zurück | Player schließen |

## Was für Tempo und Stabilität getan wurde
- Xtream-Listen werden **gestreamt** gelesen statt komplett in den Speicher geladen (vorher Absturzgefahr bei großen Anbietern)
- Kataloge werden auf dem Gerät **zwischengespeichert** – ab dem zweiten Start sind die Listen sofort da („Neu laden“ holt frische Daten)
- Videopuffer hat eine **Speicher-Obergrenze**, passend zum Gerät
- Bilder werden klein dekodiert und auf Platte gepuffert; tote Logo-Server bremsen nicht mehr
- Livestreams verbinden sich bei Abbrüchen **automatisch neu**
- Absturzberichte landen unter *Einstellungen* und im Web-Panel

## Automatische Tests
Jeder Build läuft durch GitHub Actions:
1. Unit-Tests (M3U-Parser, Katalog-Cache, Web-Panel-Server)
2. Start im **Android-TV-Emulator** mit einem nachgebauten Anbieter (4.000 Sender, 25.000 Filme, 3.000 Serien,
   dazu eine M3U mit 60.000 Einträgen): Web-Panel, Live-Vorschau, Vollbild, Zappen, Film mit Spulen/Fortsetzen,
   Serien, Datei-Upload, Neustart aus dem Cache und ein Zufallstest mit über 1.400 Tastendrücken
3. Nur wenn alles besteht, wird die APK als Release veröffentlicht.

Bildschirmfotos und Bericht des letzten Laufs liegen im Branch `ci-results`.

## Auf den Fire TV installieren
1. *Einstellungen › Mein Fire TV › Info* → 7× OK auf den Gerätenamen → Entwickleroptionen erscheinen
2. App **Downloader** installieren und unter *Entwickleroptionen › Apps unbekannter Herkunft* erlauben
3. In Downloader den APK-Link von oben eingeben → installieren

Die APK ist mit einem festen Schlüssel (`app/nova.keystore`) signiert, damit Updates ohne Deinstallation
drüberinstalliert werden können.

## Technik
- minSdk 22 (auch ältere Fire TV Sticks), targetSdk 34
- Media3 1.5.1, OkHttp, Coil, ZXing (QR-Code)
- Daten bleiben lokal auf dem Gerät, keine Cloud, kein Tracking

Hinweis: Die App ist ein reiner Player – Inhalte kommen ausschließlich aus den Playlists, die du selbst einträgst.
