# FireNES TV — NES-Emulator für Amazon Fire TV & Android TV

Ein nativer NES-Emulator in **Kotlin & Jetpack Compose for TV** (inklusive interaktiver Web-TV-Vorschau), speziell optimiert für Amazon Fire TV, Android TV, 1080p/4K-Fernseher, die Fire-TV-Fernbedienung sowie Bluetooth- und USB-Gamepads.

---

## Direkter APK-Download (GitHub Releases)

Bei jedem Push auf `main`/`master` (oder bei einem `v*`-Release-Tag) baut **GitHub Actions** automatisch beide APKs und veröffentlicht sie direkt als neuestes GitHub Release.

- **Neueste Release-APK (für Amazon Fire TV & Android TV):**
  `https://github.com/<DEIN-GITHUB-USER>/<DEIN-REPO>/releases/latest/download/FireNES-TV-release.apk`
- **Neueste Debug-APK (für Tests):**
  `https://github.com/<DEIN-GITHUB-USER>/<DEIN-REPO>/releases/latest/download/FireNES-TV-debug.apk`
- **Alle Releases im Überblick:**
  `https://github.com/<DEIN-GITHUB-USER>/<DEIN-REPO>/releases`

> **Hinweis bei 404-Fehler:**
> 1. Ersetze `<DEIN-GITHUB-USER>/<DEIN-REPO>` durch deinen echten GitHub-Repository-Pfad (z. B. `maxmustermann/firenes-tv`).
> 2. Prüfe im GitHub-Tab **Actions**, ob der Workflow **Android TV APK Build & Release** grün durchgelaufen ist und unter **Releases** mindestens eine Version veröffentlicht wurde.
> 3. Falls dein Repository **privat** ist, funktionieren direkte Downloads auf dem Fire TV ohne Login nicht – stelle das Repository auf **Public** oder lade die APK manuell aus dem Tab **Releases** herunter.

---

## Funktionsumfang

- **Vollständige NES-Emulation:** Native Kotlin-App mit Open-Source-Kern **LibretroDroid / FCEUmm** (GPLv2) sowie Web-TV-Vorschau mit **jsnes** (MIT). Unterstützt gängige Mapper (`NROM`, `MMC1`, `UxROM`, `CNROM`, `MMC3`, `AxROM`).
- **Fire-TV-Optimierung:** Immersiver Vollbildmodus ohne Android-Systemleisten, 1080p- und 4K-Skalierung, `4:3`, `Pixel Perfect`, `Integer Scaling`, `16:9` sowie optionale Bildfilter (`Scharf`, `CRT-Scanlines`, `Sanft`, `Phosphor`).
- **Steuerung:** Vollständig mit der Fire-TV-Fernbedienung navigierbare Menüs (D-Pad, OK, Zurück) sowie Unterstützung für Bluetooth- und USB-Gamepads inklusive individueller Tastenbelegung.
- **ROM- & ZIP-Manager:** Lädt `.nes`-Dateien und `.zip`-Archive über das Android Storage Access Framework (SAF), erkennt mehrere ROMs in einer ZIP-Datei, verhindert Duplikate per SHA-256-Prüfsumme, bietet Suche, Sortierung, letzte Spiele und Favoriten.
- **Save States:** 4 manuelle Speicherplätze sowie automatisches Speichern beim Beenden (Auto-Save).

---

## Installation auf Amazon Fire TV (ohne Android Studio)

### Option A: Direkt auf dem Fire TV mit der Downloader-App
1. Öffne auf dem Fire TV **Einstellungen → Mein Fire TV → Entwickleroptionen**.
2. Aktiviere **Apps unbekannter Herkunft** für die **Downloader**-App.
3. Öffne **Downloader** und gib den direkten Download-Link zur `FireNES-TV-release.apk` aus deinem GitHub Release ein.
4. Bestätige nach dem Download mit **Installieren**.
5. Starte **FireNES TV** direkt aus deiner Fire-TV-App-Übersicht.

### Option B: Installation per ADB vom PC
1. Aktiviere auf dem Fire TV unter **Entwickleroptionen** das **ADB-Debugging**.
2. Ermittle die IP-Adresse unter **Mein Fire TV → Info → Netzwerk**.
3. Installiere die heruntergeladene APK:
   ```bash
   adb connect <FIRE_TV_IP>:5555
   adb install -r FireNES-TV-release.apk
   ```

---

## Automatischer APK-Build mit GitHub Actions

Der Workflow in `.github/workflows/android-release.yml` führt bei jedem neuen Tag (`v*`) oder manuellem Start folgende Schritte aus:

1. Lädt den Open-Source-NES-Core (`fceumm_libretro_android.so` für `arm64-v8a` & `armeabi-v7a`).
2. Kompiliert den gesamten Kotlin-Quellcode unter `android/` und prüft auf Build-Fehler.
3. Erzeugt `FireNES-TV-release.apk` und `FireNES-TV-debug.apk`.
4. Lädt beide APKs als Build-Artefakte hoch und veröffentlicht sie automatisch als Assets im GitHub Release.

Neues Release auslösen:
```bash
git tag v1.0.0
git push origin v1.0.0
```

---

## Projektstruktur

```text
.
├── .github/workflows/android-release.yml   # GitHub Actions CI/CD für Debug- & Release-APK
├── android/                                # Natives Android-TV / Fire-TV Kotlin-Projekt
│   ├── build.gradle.kts
│   ├── settings.gradle.kts
│   ├── gradle.properties
│   └── app/
│       ├── build.gradle.kts
│       └── src/main/
│           ├── AndroidManifest.xml
│           └── java/com/firenestv/emulator/
│               ├── MainActivity.kt
│               ├── data/RomModels.kt
│               ├── rom/RomImporter.kt
│               ├── input/GamepadMapper.kt
│               ├── emulator/NesEmulatorScreen.kt
│               └── ui/MainTvApp.kt
└── src/                                    # Interaktive Web-TV-Vorschau (React + TypeScript + jsnes)
```

---

## Rechtlicher Hinweis

FireNES TV enthält keine urheberrechtlich geschützten kommerziellen ROMs und lädt keine externen Spiele herunter. Nutzer importieren ausschließlich ihre eigenen legal erworbenen Sicherheitskopien oder selbst erstellten Homebrew-ROMs.
