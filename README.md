# Nova Player – IPTV-Player für Fire TV (im Stil von IBO Player)

Native Android-TV-App (Kotlin + Media3/ExoPlayer), optimiert für die Fire-TV-Fernbedienung.

## Funktionen
- **Playlists:** M3U/M3U8-URL **und** Xtream Codes (Server, Benutzer, Passwort), mehrere Playlists, umschaltbar
- `get.php?username=…&password=…`-Links werden automatisch als Xtream erkannt → Kategorien, EPG, Serien
- **Startseite:** große Kacheln Live TV / Filme / Serien, Uhrzeit, Ablaufdatum des Abos
- **Live TV:** Kategorien links, Kanalliste mit Logos, **Vorschaufenster mit EPG** (Jetzt/Danach)
- **Filme & Serien:** Poster-Raster, Detailseite mit Handlung, Bewertung, Besetzung, Hintergrundbild
- **Serien:** Staffel-Auswahl, Episodenliste, nächste Episode startet automatisch
- **Suche**, **Favoriten** (OK lange drücken), **Weiterschauen** (Position wird gespeichert)
- **Player:** HLS, MPEG-TS, MP4, MKV · **Untertitel** (eingebettet, WebVTT, SRT/ASS in MKV) · **Audiospur-Wahl** · Bildformat (Einpassen/Strecken/Zoom) · Untertitelgröße
- Automatischer Fallback TS → HLS, wenn ein Stream nicht startet

## Bedienung im Player
| Taste | Funktion |
|---|---|
| ▲ / ▼ oder CH+ / CH− | Sender wechseln (Live) |
| ◀ / ▶ | 10 s zurück/vor (Filme, Serien) |
| OK | Steuerleiste / Senderinfo |
| MENÜ (☰) | Audiospur, Untertitel, Bildformat, Untertitelgröße |
| Zurück | Leiste ausblenden / Player schließen |

## APK bauen

### Variante A – ohne eigene Software (GitHub Actions)
1. Neues (privates) Repository auf GitHub anlegen.
2. Den kompletten Inhalt dieses Ordners hochladen (inkl. `.github`-Ordner).
3. Im Repo auf **Actions** → „Build APK“ → warten (ca. 5 Min.).
4. Unten bei **Artifacts** `NovaPlayer-APK` herunterladen → enthält `NovaPlayer.apk`.

### Variante B – Android Studio
Ordner öffnen → warten, bis Gradle synchronisiert ist → **Build › Build App Bundle(s)/APK(s) › Build APK(s)**.
Ergebnis: `app/build/outputs/apk/…`

## Auf den Fire TV installieren
1. Fire TV: *Einstellungen › Mein Fire TV › Entwickleroptionen* → **Apps unbekannter Herkunft** für „Downloader“ erlauben
   (Entwickleroptionen erscheinen nach 7× Klick auf *Info › Name des Geräts*).
2. App **Downloader** installieren, APK-Link eingeben (z. B. von Google Drive/Dropbox) → installieren.
   Alternativ per ADB: `adb connect <IP-des-FireTV>` und `adb install NovaPlayer.apk`.

## Technik
- minSdk 22 (läuft auch auf älteren Fire TV Sticks), targetSdk 34
- Media3 1.5.1 (ExoPlayer + HLS + UI), OkHttp, Coil
- Daten lokal (SharedPreferences), keine Cloud, kein Tracking

Hinweis: Die App ist ein reiner Player – Inhalte kommen ausschließlich aus den Playlists, die du selbst einträgst.
