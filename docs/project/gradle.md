# Gradle-Befehle für ReSpool

Alle Beispiele starten im Projektstamm. Unter Windows in PowerShell ersetzt du `./gradlew` durch `.\gradlew.bat`. Der Wrapper lädt die im Projekt festgelegte Gradle-Version. Für den ersten Build brauchst du Internet, JDK 21 und für die App das Android SDK 35. Die [Einrichtung](../../README.md#bauen-und-installieren) erklärt die Pfade.

Bei `./gradlew :server:lambdaZip` wählt `:server` das Modul und `lambdaZip` die Aufgabe. Gradle führt benötigte Abhängigkeiten automatisch aus. Du kannst mehrere Aufgaben in einem Aufruf kombinieren.

## Häufige Aufgaben

| Ziel | Befehl | Ergebnis |
|---|---|---|
| Android-App bauen | `./gradlew :app:assembleDebug` | Erstellt die Debug-APK unter `app/build/outputs/apk/debug/app-debug.apk`. |
| App auf einem Gerät installieren | `./gradlew :app:installDebug` | Baut und installiert die Debug-APK auf verbundenen Geräten oder Emulatoren. Für ein Update muss die Signatur passen. |
| Serverpaket bauen | `./gradlew :server:lambdaZip` | Erzeugt `respool.zip` und `respool-dispatch.zip` in `server/build/distributions/`. Nur das Versandpaket enthält die erforderliche `infra/local/google-wif.json` neben `lib/`. |
| JVM-Bibliotheken bauen | `./gradlew :shared:jar :server:jar` | Erzeugt die einzelnen JARs in `shared/build/libs/` und `server/build/libs/`. Für Lambda verwende die ZIPs. |
| Shop-Parser testen | `./gradlew :shared:test` | Prüft unter anderem Produktlinks, Varianten, Mengen und fehlerhafte Shop-Antworten. |
| Server testen | `./gradlew :server:test` | Prüft unter anderem API, Prüfablauf und Versand. Der DynamoDB-Integrationstest ist separat zuschaltbar. |
| App testen | `./gradlew :app:testDebugUnitTest` | Führt lokale JVM- und Robolectric-Tests für die Debug-Variante aus. Ein Emulator ist dafür entbehrlich. |
| Android-Code analysieren | `./gradlew :app:lintDebug` | Sucht statisch nach Android-Problemen. Bericht unter `app/build/reports/lint-results-debug.html`. |

**App-Konfiguration** – Ohne `app/src/main/assets/cloud.json` baut das Projekt die lokale App. Ist die Datei vorhanden, erwartet Gradle auch `app/google-services.json` für `de.respool`. Das prüft das [App-Buildskript](../../app/build.gradle.kts) bereits beim Konfigurieren des Projekts.

**Server-Update** – Für die Ersteinrichtung und jedes Update verwendest du nach der WIF-Einrichtung denselben Befehl `./gradlew :server:lambdaZip`. Die [Update-Anleitung](../server/update.md) erklärt die Paketwahl und den Upload.

## Build und Tests zusammen ausführen

```sh
./gradlew :shared:test :server:test :server:lambdaZip :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

Dieser Aufruf kombiniert die drei Testsuiten mit beiden Server-ZIPs, Debug-APK und Lint. Er installiert keine App und ändert keine AWS-Ressourcen. Mit `--dry-run` siehst du vorab, welche Aufgaben Gradle einplant. `UP-TO-DATE` bedeutet, dass Gradle vorhandene Ergebnisse wiederverwenden konnte.

Die HTML-Testberichte liegen jeweils unter `<Modul>/build/reports/tests/<Aufgabe>/index.html`, etwa für die App unter `app/build/reports/tests/testDebugUnitTest/index.html`. Für eine einzelne Testklasse verwende beispielsweise `./gradlew :shared:test --tests 'de.respool.data.ShopParserTest'`.

## Optionale Integrationstests

Die folgenden Beispiele setzen Umgebungsvariablen für einen Aufruf in Bash. In PowerShell setzt du sie vor dem Aufruf etwa mit `$env:FILAMENT_LIVE_TESTS = '1'` und entfernst sie danach mit `Remove-Item Env:FILAMENT_LIVE_TESTS`. Für DynamoDB verwende entsprechend `DYNAMODB_LOCAL`.

- `FILAMENT_LIVE_TESTS=1 ./gradlew :shared:test --rerun-tasks` ruft echte Produktseiten im EU-Shop ab. `--rerun-tasks` erzwingt die erneute Ausführung auch bei unverändertem Code.
- `DYNAMODB_LOCAL=1 ./gradlew :server:test` aktiviert zusätzlich den Test gegen DynamoDB Local auf `127.0.0.1:18088`. Starte vorher die [temporäre Testdatenbank](../server/betrieb.md#1-was-ohne-zugang-funktioniert).

## Aufgaben finden und Fehler eingrenzen

| Befehl | Wirkung |
|---|---|
| `./gradlew tasks --all` | Listet alle verfügbaren Aufgaben des konfigurierten Projekts auf, einschließlich automatisch erzeugter Plugin-Aufgaben. |
| `./gradlew :app:tasks --all` | Beschränkt die Liste auf das App-Modul. |
| `./gradlew help --task :server:lambdaZip` | Zeigt Pfad, Typ, verfügbare Optionen und, sofern vorhanden, die Beschreibung der Aufgabe. |
| `./gradlew :server:javaToolchains` | Zeigt die von Gradle gefundenen Java-Installationen. Prüfe bei Toolchain-Fehlern, ob JDK 21 dabei ist. |
| `./gradlew --stop` | Beendet die Gradle-Daemons der verwendeten Version. Hilfreich nach einem JDK-Wechsel. |
| `./gradlew :app:clean` | Löscht die Build-Ausgaben des App-Moduls. |
| `./gradlew clean` | Löscht die Build-Verzeichnisse aller drei Module einschließlich APKs, ZIPs und Testberichten. Sichere dort abgelegte eigene Dateien vorher. |
