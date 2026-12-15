# GBanking

> ⚠ **Beta Status**
>
> **Dieses Projekt befindet sich aktuell im Beta-Stadium.**
>
> **Echte Bankzugänge und produktive Konten sollten mit Vorsicht verwendet werden. Über dieses Programm ausgelöste Aufträge müssen vor der finalen Bestätigung sorgfältig geprüft werden **.


> ** Real bank access credentials and production accounts should be used with caution. Orders triggered by this program must be carefully reviewed before final confirmation. **.

![Build](https://github.com/ZfT2/gbanking/actions/workflows/release.yml/badge.svg)
![Release](https://img.shields.io/github/v/release/ZfT2/gbanking)
![Java](https://img.shields.io/badge/Java-21-blue)
![License](https://img.shields.io/badge/License-GPLv3-blue)
![Platform](https://img.shields.io/badge/Platform-Windows%20%7C%20Linux%20%7C%20macOS-lightgrey)

🇩🇪 [Deutsch](#deutsch) | 🇬🇧 [English](#english)

---

# Deutsch

## Überblick

GBanking ist eine Desktop-Banking-Anwendung auf Basis von **JavaFX**, **HBCI/FinTS** und **PSD2 über Enablebanking**.

Mit dieser Anwendung können Bankkonten über HBCI/FinTS verwaltet und Kontoumsätze alternativ über Enablebanking abgerufen werden.

Der Fokus des Projekts liegt auf:

- einer einfache Desktop-Anwendung
- plattformübergreifender Nutzung
- Open-Source-Lizenzierung

## Funktionen

Der aktuelle Entwicklungsstand umfasst unter anderem:

- Verwaltung von Bankkonten
- Zugriff auf Kontoumsätze über HBCI/FinTS oder Enablebanking (PSD2)
- Import und Verarbeitung von Bankdaten
- Desktop-GUI auf Basis von JavaFX

## Voraussetzungen

Für den Betrieb wird benötigt:

- **Java 17 oder höher**
- `java` muss im `PATH` verfügbar sein

Die Anwendung liefert **keine eigene JRE** mit.

## Installation und Benutzerdaten

In entpackten ZIP-Distributionen liegen Benutzerdaten und Einstellungen
unabhängig vom Programmverzeichnis:

- Windows: `%LOCALAPPDATA%\GBanking`
- macOS: `~/Library/Application Support/GBanking`
- Linux: `$XDG_DATA_HOME/gbanking`, ersatzweise `~/.local/share/gbanking`

Beim Start aus der Entwicklungsumgebung bleiben sie standardmäßig im
Projektverzeichnis; eine einzelne JAR ohne ZIP-Struktur verwendet ihr
Programmverzeichnis. Dabei erfolgt keine Ersteinrichtung oder automatische
Migration in die oben genannten Benutzerverzeichnisse. Eine mit
`-Dgbanking.userDir=<absoluter Pfad>` ausdrücklich gesetzte Basis gilt
unabhängig von der Startart. Ein lokal erstelltes und entpacktes ZIP verhält
sich wie eine Release-Distribution. Wird eine JAR aus `lib` gestartet und
fehlt die ZIP-Verzeichnisstruktur, bricht das Programm mit einem Fehler ab.

Beim ersten Start einer ZIP-Distribution können vorhandene Daten aus einem
bisherigen Programm- oder Datenverzeichnis kopiert werden. Für ein externes
Datenverzeichnis muss das bisherige Programmverzeichnis ausgewählt werden,
damit auch dessen lokale Arbeitsdaten geprüft werden können. Die Originaldaten
bleiben erhalten. Ein bereits konfiguriertes externes Datenverzeichnis wird
weiterverwendet. Zum Kopieren muss die bisherige Anwendung geschlossen sein.
Beim Entfernen des Programmverzeichnisses bleiben die Benutzerdaten erhalten.
Meldet eine unterbrochene Einrichtung bereits vorhandene Zieldateien, müssen
diese vor einem erneuten Versuch manuell geprüft und gesichert werden; die
ursprünglichen Daten werden nicht entfernt.

## Anwendung starten

Nach dem Entpacken eines Release-Archivs:

### Windows

```
bin\gbanking.vbs
```

Dieser Starter öffnet kein Konsolenfenster. Für die Fehlersuche kann stattdessen
`bin\gbanking.bat` verwendet werden.

### Linux

Im entpackten Verzeichnis kann `GBanking.desktop` als grafischer Starter
verwendet werden. Je nach Desktopumgebung muss die Datei zuerst als
ausführbar oder vertrauenswürdig freigegeben werden; nicht alle Dateimanager
unterstützen den Start direkt aus einem beliebigen Verzeichnis. Das Icon wird
nicht systemweit installiert und möglicherweise nicht angezeigt. Es liegt für
eine manuelle Zuordnung unter `bin/GBankingIcon256.png`. Der Starter muss im
Programmverzeichnis neben `bin` bleiben; allein auf den Desktop kopiert
funktioniert er nicht.

Alternativ:

```
bin/gbanking-gui.sh
```

Für die Fehlersuche kann `bin/gbanking.sh` im Terminal gestartet werden. Der
grafische Starter benötigt für Fehlermeldungen `zenity`, `kdialog` oder
`xmessage`.

Ein vorhandener Starter bleibt bei ZIP-Updates erhalten. Eine ältere
Installation erhält die neue `.desktop`-Datei durch das Update nicht
automatisch; sie kann aus dem aktuellen ZIP in das Programmverzeichnis kopiert
werden. Das Icon kann bei Bedarf ebenfalls aus `bin` übernommen werden.

### macOS

```
bin/gbanking.command
```

## Releases

Vorgefertigte Binärpakete sind auf GitHub verfügbar:

https://github.com/ZfT2/gbanking/releases

Jedes Release enthält plattformspezifische Archive:

| Plattform | Format |
|-----------|--------|
| Windows | `.zip` |
| Linux | `.zip` |
| macOS | `.zip` |

## Projekt selbst bauen

Voraussetzung: Maven und Java 17 oder höher.
Die Distribution muss auf dem jeweiligen Zielbetriebssystem gebaut werden,
damit die passenden nativen JavaFX-Bibliotheken enthalten sind.

### Windows Distribution

```
mvn -Pwindows clean package
```

### Linux Distribution

```
mvn -Plinux clean package
```

### macOS Distribution

```
mvn -Pmac clean package
```

Die erzeugten Archive befinden sich anschließend im Verzeichnis:

```
target/
```

## Projektstruktur (vereinfacht)

```
gbanking
├─ src
│  ├─ main
│  │  ├─ java
│  │  └─ resources
│  └─ test
├─ src/assembly
│  ├─ windows.xml
│  ├─ linux.xml
│  ├─ mac.xml
│  └─ */bin
├─ .github/workflows
│  └─ release.yml
├─ pom.xml
├─ README.md
├─ CHANGELOG.md
└─ LICENSE
```

## Entwicklung

Beiträge sind willkommen.

Siehe:

```
CONTRIBUTING.md
```

## Screenshot

*(optional – kann später ergänzt werden)*

```
docs/screenshot.png
```

## Lizenz

Dieses Projekt steht unter der

**GNU General Public License v3.0**

Siehe Datei:

```
LICENSE
```

---

# English

## Overview

GBanking is a desktop banking application based on **JavaFX**, **HBCI/FinTS** and **PSD2 through Enablebanking**.

The project provides a free banking client for managing bank accounts through HBCI/FinTS and retrieving account transactions through Enablebanking.

The project focuses on:

- a simple desktop application
- cross-platform compatibility
- open source licensing

## Features

Current development includes:

- Bank account management
- Access to account transactions via HBCI/FinTS or Enablebanking (PSD2)
- Import and processing of banking data
- Desktop GUI built with JavaFX

## Requirements

To run the application you need:

- **Java 17 or newer**
- `java` available in the system `PATH`

The application **does not bundle its own JRE**.

## Installation and user data

In extracted ZIP distributions, user data and settings are stored separately
from the installation:

- Windows: `%LOCALAPPDATA%\GBanking`
- macOS: `~/Library/Application Support/GBanking`
- Linux: `$XDG_DATA_HOME/gbanking`, or `~/.local/share/gbanking`

When started from a development environment, the project directory remains
the default; a standalone JAR outside a ZIP layout uses its application
directory. These starts do not run first-time setup or migrate data to the
user directories above. An explicitly configured absolute
`-Dgbanking.userDir=<path>` applies regardless of how the application starts.
A locally built and extracted ZIP behaves like a release distribution.
Starting a JAR from `lib` with an incomplete ZIP layout fails with an error.

On the first launch of a ZIP distribution, data can be copied from an
existing application or data directory. For an external data directory, select
the previous application directory so that its local working files can also be
checked. The originals are retained. A previously configured external data
directory continues to be used. Close the old application before copying.
Removing the application directory does not remove user data.
If an interrupted setup reports existing destination files, inspect and back
them up before retrying; the original data is not removed.

## Starting the application

After extracting a release archive:

### Windows

```
bin\gbanking.vbs
```

This launcher does not open a console window. For troubleshooting, use
`bin\gbanking.bat` instead.

### Linux

The extracted archive includes `GBanking.desktop` as a graphical launcher.
Depending on the desktop environment, it may need to be marked executable or
trusted first; not all file managers launch it from arbitrary directories.
The icon is not installed system-wide and may not be displayed. It is
available for manual selection as `bin/GBankingIcon256.png`. Keep the launcher
in the application directory next to `bin`; copying it alone to the desktop
will not work.

Alternatively:

```
bin/gbanking-gui.sh
```

For troubleshooting, run `bin/gbanking.sh` in a terminal. The graphical
launcher requires `zenity`, `kdialog` or `xmessage` to display errors.

ZIP updates preserve an existing launcher. Older installations do not acquire
the new `.desktop` file automatically; copy it from the current ZIP into the
application directory. The icon can also be copied from `bin` if needed.

### macOS

```
bin/gbanking.command
```

## Releases

Pre-built binaries are available on GitHub:

https://github.com/ZfT2/gbanking/releases

Each release contains platform specific archives:

| Platform | Format |
|----------|--------|
| Windows | `.zip` |
| Linux | `.zip` |
| macOS | `.zip` |

## Building from source

Requirements: Maven and Java 17 or newer.
Build the distribution on its target operating system so that it contains the
appropriate native JavaFX libraries.

### Windows distribution

```
mvn -Pwindows clean package
```

### Linux distribution

```
mvn -Plinux clean package
```

### macOS distribution

```
mvn -Pmac clean package
```

Build artifacts will be generated in:

```
target/
```

## Contributing

Contributions are welcome.

Please see:

```
CONTRIBUTING.md
```

## Screenshot

*(optional – may be added later)*

```
docs/screenshot.png
```

## License

This project is licensed under the

**GNU General Public License v3.0**

See the file:

```
LICENSE
```
