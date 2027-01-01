# ReSpool – Projektstruktur und Git

Drei Gradle-Module bilden die Anwendung. `app/` läuft auf Android, `server/` auf AWS Lambda. Beide verwenden `shared/`. Die Python-Skripte in `infra/` richten die Infrastruktur ein.

**Vor dem Aufräumen** prüfe besonders `server/build/distributions/`. Dort liegen auch manuell zusammengestellte Dateien. Git ignoriert den ganzen Ordner. Ein Gradle-Clean kann daher Dateien löschen, die der nächste Build nicht wiederherstellt.

## 1. Ordner auf einen Blick

```text
ReSpool/
├── app/
│   ├── src/main/
│   │   ├── java/de/respool/       Android-Code in Kotlin
│   │   │   └── data/              Lokale Daten und Farbmuster
│   │   ├── res/                   Symbole, Texte, Styles, XML-Regeln
│   │   ├── assets/cloud.json      Lokale AWS-Konfiguration
│   │   └── AndroidManifest.xml    App, Komponenten, Berechtigungen
│   ├── src/test/java/de/respool/  Android- und Robolectric-Tests
│   └── google-services.json       Lokale Firebase-Konfiguration
├── shared/src/
│   ├── main/kotlin/de/respool/data/    Shop und Datenprotokoll
│   └── test/kotlin/de/respool/data/    Parser-Tests
├── server/src/
│   ├── main/kotlin/de/respool/server/  Lambda-Backend
│   └── test/kotlin/de/respool/server/  API, Tokens, DynamoDB, Versand
├── infra/                         AWS-Bereitstellung und Tests
├── gradle/wrapper/                Gradle-Startprogramm und Version
├── docs/
│   ├── diagrams/                  PlantUML-Quellen und SVGs
│   └── manuell/iam/               IAM- und Vertrauensrichtlinien
└── design/                        Derzeit leer
```

Der Baum zeigt die Arbeitsstruktur. Bei einem frischen Klon fehlen die beiden lokalen JSON-Dateien, leere Verzeichnisse und die unten aufgeführten Build-Ausgaben.

## 2. Wo ändere ich was?

| Bereich | Dateien und Zuständigkeit |
|---|---|
| Android-Oberfläche | `MainActivity.kt` und `ReSpoolViewModel.kt` steuern Ansichten und Aktionen. `Components.kt`, `Groups.kt` und `Theme.kt` enthalten UI-Bausteine, Gruppenansicht und Gestaltung. |
| Lokales Tracking | `Tracking.kt` plant Prüfungen und löst Meldungen aus. `NetworkSettings.kt` regelt die WLAN-Nutzung. Unter `data/` liegen `Models.kt`, `ReSpoolStore.kt` für SQLite samt Migrationen und `Swatch.kt` für Farbmuster. |
| Cloud auf Android | `CloudClient.kt` übernimmt Anmeldung, Sitzung und signierte API-Aufrufe. `CloudTracking.kt` synchronisiert Auswahl und Verlauf, registriert Geräte und verarbeitet Push-Nachrichten. |
| Gemeinsamer Code | In `shared/` lädt und analysiert `ShopClient.kt` die Shopseiten. `ShopModels.kt` beschreibt die Shopdaten. `Protocol.kt` definiert API-Modelle, Zeitintervalle und Messwerte für beide Seiten. |
| Backend | In `server/` verbindet `Handlers.kt` Lambda mit Anwendungscode und prüft Tokens. `Api.kt` verwaltet Kontodaten und Synchronisation, `Polling.kt` misst Bestände, `Dispatch.kt` versendet per FCM. `Database.kt` kapselt DynamoDB. |
| Bereitstellung | `infra/stack.py` erzeugt das CloudFormation-Template. `deploy.py` installiert Funktionen und Zeitpläne. `families.json` enthält die Startkonfiguration der Produktfamilien. `requirements.txt` und `test_infra.py` gehören zur Python-Umgebung und deren Tests. |
| Build | `settings.gradle.kts` bindet Module ein. Das zentrale `build.gradle.kts` legt Plugins fest, die drei modulspezifischen Dateien konfigurieren Abhängigkeiten und Aufgaben. `gradle.properties` enthält gemeinsame Einstellungen. |
| Dokumentation | `README.md` ist der Einstieg. Unter `docs/` liegen Architektur, Serverbetrieb, manuelle Einrichtung, Gruppenupdate, Planung und Konzepte. `manuell/cloud.example.json` und `manuell/iam/` liefern Vorlagen mit Platzhaltern. |

## 3. Was entsteht automatisch?

Diese Ausgaben sind lokal und über die angegebenen Werkzeuge wiederherstellbar. Ein neuer Build verwendet den aktuellen Quellstand und die aktuelle Konfiguration. Er rekonstruiert keine frühere Veröffentlichung.

| Pfad | Inhalt und Wiederherstellung |
|---|---|
| `.gradle/`, `.kotlin/` | Projektcache und Compiler-Sitzungen. Gradle und Kotlin legen sie beim nächsten Lauf wieder an. |
| `**/build/` | Jeder Modul-Build erzeugt je nach Aufgabe Klassen, generierten Code, Zwischenstände und temporäre Dateien. Auch `reports/` und `test-results/` entstehen beim jeweiligen Prüf- oder Testlauf. |
| `app/build/outputs/apk/debug/app-debug.apk` | Android-Debugpaket aus `./gradlew :app:assembleDebug`. |
| `shared/build/libs/`, `server/build/libs/` | JVM-Bibliotheken aus `./gradlew :shared:jar :server:jar`. |
| `server/build/distributions/respool.zip` | Basisarchiv für Lambda aus `./gradlew :server:lambdaZip`. Eine angepasste WIF-Konfiguration ist darin noch nicht enthalten. |
| `infra/.venv/`, `__pycache__/` | Python-Umgebung aus `python3 -m venv infra/.venv` und Installation von `infra/requirements.txt`. Python erstellt den Bytecode-Cache beim Import. |
| `dynamodb-local-metadata.json` | Laufzeitmetadaten von DynamoDB Local. Sie entstehen bei lokaler Nutzung und gehören nicht zum produktiven Datenbestand. |

**Sonderfall Auslieferung** – Im aktuellen Arbeitsverzeichnis liegen außerdem `app/build/distributions/ReSpool-debug.apk` sowie unter `server/build/distributions/` unter anderem `respool-dispatch.zip`, `google-wif.json`, `respool-source.zip`, `respool-handbuch.html`, `respool-jdk21.patch` und `gruppen-0.4.0/`. Die obigen Gradle-Aufgaben erzeugen diese konkreten Dateien nicht automatisch. Benötigte Originale und Release-Stände vor dem Bereinigen außerhalb der Build-Ordner sichern.

## 4. Was bleibt lokal und warum?

Die folgenden Regeln ergänzen die automatisch erzeugten Dateien aus Abschnitt 3. Maßgeblich ist die `.gitignore` im Projektstamm. Ignorierte Konfiguration kann für den Betrieb unverzichtbar sein.

| Pfad oder Git-Muster | Grund und Herkunft |
|---|---|
| `local.properties`, `.idea/`, `*.iml` | Lokale SDK-Pfade und IDE-Einstellungen unterscheiden sich je Rechner. Beim Projektimport neu erzeugen oder den SDK-Pfad selbst setzen. |
| `app/src/main/assets/cloud.json` | Enthält die Endpunkte und Cognito-IDs der eigenen Umgebung. Entsteht beim Skript-Deployment oder aus der manuellen Vorlage. Ohne diese Datei baut Gradle die lokale Variante. |
| `app/google-services.json` | Firebase-App-Konfiguration für das eigene Projekt. Aus Firebase herunterladen. Für den Cloud-Build erforderlich. Die Datei enthält keine privaten Schlüssel des Versandkontos. |
| `infra/*.local.json` | Umgebungsspezifische Eingaben. Bei Bedarf separat aufbewahren. Gradle erzeugt sie nicht. |
| `infra/*service-account*.json` | Kann private Google-Dienstkontoschlüssel enthalten. Solche Schlüssel geschützt außerhalb des Repositorys verwahren. |
| `*.tfstate*` | Vorsorglicher Ausschluss für Terraform-Zustand und Sicherungen, die sensible Werte enthalten können. Dieses Projekt verwendet CloudFormation. |

**Grenzen der Regeln** – Eine frei abgelegte `google-wif.json`, ein beliebig benannter privater Schlüssel oder `.aws/credentials` werden von diesen Mustern nicht generell erfasst. Eine WIF-Konfiguration enthält normalerweise keinen privaten Schlüssel, verweist aber auf die konkrete Cloud-Umgebung. Die aktuell leeren Ordner `.agents/`, `.aws/`, `.codex/` und `design/` sind hier keine Gradle-Module. Git erfasst leere Ordner nicht. `.git/` enthält die lokale Repository-Verwaltung einschließlich Historie.

## 5. Was gehört ins Repository?

- **Quellen und Tests** einschließlich Android-Ressourcen, Manifest, Gradle-Konfiguration, Infrastrukturcode, Familienliste und bereinigten Vorlagen.
- **Gradle Wrapper** einschließlich `gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.jar` und `gradle-wrapper.properties`. Auch das JAR gehört dazu, damit der Build ohne vorinstalliertes Gradle starten kann.
- **Dokumentation und Vorschauen** einschließlich `.puml` und der zugehörigen `.svg`-Dateien. Die SVGs sind regenerierbar und erlauben die Vorschau ohne PlantUML. Die Projektübersicht in Markdown und HTML gemeinsam aktualisieren.

Vor einem Commit zeigt `git status --short --ignored` neue Dateien mit `??` und ignorierte mit `!!`. Mit `git check-ignore -v -- <Pfad>` lässt sich die passende Regel ermitteln. Bereits versionierte Dateien bleiben trotz einer später ergänzten Ignore-Regel in Git.
