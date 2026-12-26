# Filmregal

> **Ein KI-Projekt:** Code, Oberfläche und Dokumentation dieser App wurden vollständig von **Claude** (KI-Assistent von Anthropic) geschrieben. Idee, Wünsche und Tests auf dem echten Gerät kamen vom Repo-Inhaber – ohne eigene Android-Programmierkenntnisse.

Eigener Film- und Serien-Player für Android-Tablets mit Ordner-Bibliotheken wie bei Plex – ohne Server.

- **Startseite:** Slider mit wechselnden Titelbildern, „Weiterschauen“ mit Restzeit und verschieden große Reihen quer über alle Ordner (Schätze aus deinem Regal, Meine Liste, Neu hinzugefügt, Genres, Jahrzehnte, „Weil du … gesehen hast“), jeden Tag neu gemischt.
- **Bibliotheken (fertig, vorerst ausgeblendet – `Shelf.ON_HOME`):** Kacheln für Disney, Pixar, Marvel, Star Wars, Hulu und Prime mit eigenen Seiten. Die Titel kommen aus dem gleichnamigen Ordner; fehlt er noch, steht dort „Kommt später“.
- **Sammlungen:** Filmreihen (z. B. alle Teile von „Terminator“) entstehen von selbst, eigene lassen sich anlegen, sortieren und bebildern. Auf der Startseite erscheinen täglich andere als Banner. Änderungen wandern mit ins Backup.
- **Titelseite:** Folgen nach Staffeln, ähnliche Titel aus der eigenen Sammlung, Besetzung; Infos, Poster und Hintergrund lassen sich ändern.
- **Alte Ansicht mit Ordner-Bibliotheken** in Anthrazit, je Ordner eine Seite mit Slider und Reihen (unter „Mein Filmregal“): Jeder Ordner im Startordner auf dem NAS (z. B. Kino, Klassiker, Kinder, Dokus, Anime …) erscheint automatisch in der Seitenleiste – darin werden Filme und Serien automatisch getrennt.
- **Poster & Infos** von TMDB (eigener kostenloser API-Schlüssel nötig).
- **AV1** über den Hardware-Decoder (libVLC), dazu MKV, DTS, AC3 und alle gängigen Untertitel.
- **Weiterschauen**, Fortschrittsbalken und „gesehen“-Haken.
- **Wiedergabelisten:** In einer Bibliothek lange auf einen Film tippen, auf einen Ordner sogar für eine ganze Staffel.
- **Backup und Abgleich:** Infos, Fortschritt, Listen, Poster und Hintergründe liegen auf dem Gerät und zusätzlich im Ordner `!info` auf der Festplatte. Mehrere Geräte bleiben so auf demselben Stand. Einschalten unter *Einstellungen → Schreibtest*; der Benutzer braucht dafür Schreibrechte. Passwort und TMDB-Schlüssel werden nicht mitgesichert.
- **Direkt vom NAS** per SMB2/3 (FritzBox: FRITZ.NAS).

## Installieren

1. Auf dem Tablet unter **Releases → latest** die Datei `Filmregal.apk` laden.
2. Öffnen und die Installation aus unbekannten Quellen für den Browser erlauben.
3. Neue Builds lassen sich einfach drüber installieren, Einstellungen bleiben erhalten.

## Einrichten

| Feld | FritzBox-Beispiel |
| --- | --- |
| Adresse | `fritz.box` oder `192.168.178.1` |
| Freigabe | `FRITZ.NAS` |
| Startordner | Der Ordner, in dem deine Bibliotheken liegen, z. B. `Medien` |
| Benutzer / Passwort | FritzBox-Benutzer mit NAS-Rechten |

In der FritzBox muss unter *Heimnetz → USB/Speicher → Heimnetzfreigabe* der Zugriff über SMB aktiv sein.

## Bauen

Jeder Push auf `main` baut über GitHub Actions automatisch ein neues APK.
