<p align="center">
  <img src="docs/icon.svg" width="96" alt="Hi-Res Audio Symbol">
</p>

<h1 align="center">Hi-Res Audio</h1>

<p align="center">
  Hält deine Bluetooth-Kopfhörer auf der besten Klangqualität.<br>
  Eine Kachel in den Schnelleinstellungen. Mehr musst du nicht tun.
</p>

<p align="center"><a href="README.md">English</a></p>


## Was die App macht

- **Wählt den besten Codec**, den deine Kopfhörer können, etwa LDAC, aptX HD, AAC oder Samsung Seamless, in der höchsten Qualität.
- **Hält ihn auch.** Viele Handys fallen nach dem Neuverbinden auf schlechtere Qualität zurück. Hi-Res Audio stellt sie wieder ein.
- **Merkt sich jeden Kopfhörer** mit eigenen Einstellungen.
- **Stört nicht:** kein App-Symbol, keine Werbung, kein Internetzugriff. Nur eine Kachel in den Schnelleinstellungen.

Kachel an: Deine gewählte Qualität bleibt. Kachel aus: Android entscheidet wie gewohnt.

## Was du brauchst

- Android 13 oder neuer
- [Shizuku](https://shizuku.rikka.app/), eine kostenlose Hilfs-App. Normale Apps dürfen Bluetooth-Codecs nicht ändern; mit Shizuku geht es ohne Root.

## Einrichten

1. Installiere [Shizuku](https://shizuku.rikka.app/) und starte es (die App erklärt, wie).
2. Lade **HiResAudio.apk** unter [Releases](../../releases/latest) herunter und installiere sie.
3. Öffne die Schnelleinstellungen, tippe auf den Stift zum Bearbeiten und füge die Kachel **Hi-Res Audio** hinzu.
4. Tippe auf die Kachel und erlaube den Zugriff, wenn Shizuku fragt.

Fertig. Ab jetzt spielen deine Kopfhörer in der besten Qualität, die sie können.

## Selbst einstellen

Drücke lange auf die Kachel, um die Einstellungen zu öffnen. Tippe auf ein Gerät und wähle Codec, Abtastrate, Bittiefe und bei LDAC die Bitrate. Jedes Gerät behält seine eigene Auswahl.

## Gut zu wissen

- **Musik stockt mit LDAC?** 990 kbps braucht eine sehr saubere Verbindung. Nimm dann 660 kbps oder *Adaptiv*.
- **Nach einem Neustart des Handys** Shizuku wieder starten und einmal die Schnelleinstellungen herunterziehen. Die Kachel macht dann weiter wie vorher.
- **Samsung Dual Audio** (zwei Kopfhörer gleichzeitig) nutzt immer den einfachen Codec SBC. Das ist eine Grenze von Samsung. Bleibt SBC danach hängen, schalte Bluetooth kurz aus und wieder an.
- **LE Audio** (LC3) kann die App nicht ändern.
- **Samsung Seamless** (SSC) gibt es nur mit Galaxy Buds an Galaxy-Handys.

Getestet auf einem Samsung-Galaxy-Handy mit Kopfhörern von Sony und Samsung. Andere Handys sollten auch gehen, sind aber nicht getestet.

## Selbst bauen

Die Releases baut und signiert [GitHub Actions](.github/workflows/build.yml) automatisch.

Auf dem eigenen Computer baust du sie mit [`build.ps1`](build.ps1) in PowerShell. Oben im Skript steht, welche Werkzeuge es braucht: ein JDK, die Android build-tools, die Android-Plattform und die Bibliotheken der [Shizuku API](https://github.com/RikkaApps/Shizuku-API).

## Lizenz

[MIT](LICENSE). Nutzt die [Shizuku API](https://github.com/RikkaApps/Shizuku-API) (Apache-Lizenz 2.0).
