# ReSpool

Native Android-App (Kotlin / Jetpack Compose) für den EU-Shop von Bambu Lab.
ReSpool benötigt Android ab 8.0, ein eingeladenes Konto und einen eingerichteten Server. AWS prüft den Bestand alle zehn Minuten. Firebase Cloud Messaging stellt die Benachrichtigungen zu.

**Beim Update** wird der SQLite-Cache neu angelegt. Ausschließlich auf dem Gerät gespeicherte Abos, Gruppen und Messungen gehen verloren. Die App lädt die Daten des angemeldeten Kontos beim nächsten Abgleich vom Server.

[Dokumentation](docs/README.md) · [Aufbau und Datenflüsse](docs/project/architektur.md) · [AWS, Firebase und IAM](docs/project/diagrams/cloud-iam.svg) · [PlantUML-Quellen](docs/project/architektur.md#diagramme-bearbeiten)

[Projektstruktur und Git](docs/project/projektstruktur.md) · [HTML-Version](docs/project/projektstruktur.html)

Die [TODO-Liste](docs/TODO.md) dient der Planung und Nachverfolgung offener Aufgaben.

## Tracking-Gruppen

[Anleitung zum Update von Server und Android-App mit AWS-Kostencheck](docs/server/update.md)

1. Füge über „Filament“ die gewünschten Varianten hinzu, zum Beispiel zwei Farben aus PLA Matte und eine aus PLA Palette. Speichere die Auswahl für jede Produktreihe separat.
2. Öffne „Gruppen“ und tippe auf „Gruppe erstellen“. Gib der Gruppe einen Namen und markiere mindestens zwei Varianten.
3. Lass „Einzelalarme für diese Auswahl ausschalten“ aktiviert, wenn du nur eine Gruppenmeldung möchtest. Die Varianten bleiben für alle aktiven Gruppen in der Prüfung. Unter „Einzeltracking“ erkennst du sie an „Nur Gruppe“. Dort kannst du Einzelalarme wieder einschalten. Beim Bearbeiten einer Gruppe ohne aktive Einzelalarme ist die Option auch für neu hinzugefügte Varianten vorausgewählt.

Nach einem festgestellten Ausverkauf erhältst du eine Meldung, sobald alle Mitglieder im selben Prüfdurchlauf verfügbar sind. Die erste Prüfung nach dem Anlegen, Bearbeiten oder Fortsetzen legt den Ausgangszustand fest. Fehlende Messwerte lösen keine Meldung aus. Erst ein erneuter Ausverkauf aktiviert die nächste Meldung.

Tippe auf die Gruppenmeldung, um die Gruppenansicht zu öffnen. Dort führt jede Variante direkt zum Shop. Du kannst Gruppen bearbeiten, pausieren oder löschen. Das Löschen einer Gruppe ändert die Einzelalarme nicht. Entferne eine Variante vor dem Löschen aus allen Gruppen.

Öffne ReSpool nach Änderungen auf jedem weiteren Gerät einmal für den Abgleich. Nur Geräte mit der aktuellen Gruppenversion zeigen den Alarm an.

## Server-Tracking

[Schritt für Schritt in der AWS-Konsole einrichten](docs/server/manuell.md) · [Offline-Handbuch (HTML, Stand 30.12.2026)](docs/server/respool-handbuch.html) · [Einrichtung per Skript](docs/server/betrieb.md) · [Architektur](docs/project/diagrams/architektur.svg) · [Ablauf einer Meldung](docs/project/diagrams/ablauf.svg) · [Kapazitätsplanung](docs/server/betrieb.md#kapazität-und-laufzeit)

![Systemarchitektur](docs/project/diagrams/architektur.svg)

- AWS prüft alle zehn Minuten die freigegebenen Familien. Zu Beginn sind 17 von 25 aktiv. Ein Abruf liefert alle Varianten der Familie, unabhängig von der Anzahl angemeldeter Nutzer. Der Admin kann Familien in DynamoDB freigeben oder abschalten.
- Jedes eingeladene Konto hat eine eigene Auswahl. [Benachrichtigungen im Serverbetrieb](#benachrichtigungen-im-serverbetrieb) gibt es für aktiv verfolgte Varianten, sobald sie wieder verfügbar sind.
- Beim Öffnen und bei der Rückkehr in den Vordergrund lädt die App fehlende Messungen für die ausgewählten Varianten. „Aktualisieren“ verwendet den Serverstand. Die letzten 30 Tage stehen als Verlauf zur Verfügung, soweit bereits Messungen vorliegen. Kurze Verfügbarkeiten zwischen zwei Abrufen können unentdeckt bleiben.
- „Nur WLAN“ beschränkt die appgesteuerten Datenabrufe einschließlich Farbmuster. Browser-Anmeldung, Push-Dienst und externe Links können unabhängig davon Mobilfunk verwenden.
- Bisherige Abos ausgeschalteter Familien warten auf die Freigabe durch den Admin. Ein Logout entfernt die Gerätebindung und den lokalen Cache. Abos des Kontos und die gemeinsame Messreihe bleiben bestehen.

### Benachrichtigungen im Serverbetrieb

**Wann kommt eine Meldung?** Der Server muss für dieselbe Variante erst „Ausverkauft“ und danach „Verfügbar“ feststellen. Schon ein einziges Stück reicht. Die erste Messung, das Aktivieren des Trackings und reine Mengenänderungen lösen keine Meldung aus.

Es gibt **keine zusätzliche Wartezeit** zwischen Meldungen. Erkennt der Server um 09:20 Uhr Bestand, um 09:30 Uhr einen Ausverkauf und um 09:40 Uhr wieder Bestand, kann er um 09:20 und 09:40 Uhr jeweils eine Meldung senden. Bleibt der kurze Ausverkauf zwischen zwei Prüfungen unbemerkt, gibt es keine zweite Meldung.

**Wie lange bleibt die Meldung sichtbar?** Die App nimmt einen Push nur innerhalb von zehn Minuten nach der Messung an. Bei geöffneter App erscheint ein kurzer Hinweis direkt in der App. Im Hintergrund zeigt Android eine Benachrichtigung mit dem Messzeitpunkt. Für diese Anzeige gibt es kein Zeitlimit. Eine neue Meldung zur selben Variante ersetzt die vorherige.

Du kannst die Benachrichtigung antippen, um die Variante im Shop zu öffnen, oder sie wegwischen. Bei Ausverkauf sendet der Server keinen Löschbefehl. Die App entfernt die Meldung, wenn beim nächsten Abgleich die letzte Messung „Ausverkauft“ zeigt, etwa beim Öffnen oder Aktualisieren der App. Auch beim Pausieren oder Entfernen der Variante sowie beim Abmelden verschwinden die zugehörigen Meldungen.

## Filamente auswählen und Verlauf ablesen

- Melde dich über „Anmelden“ an und erlaube Benachrichtigungen. Öffne „Filament“ und wähle eine Familie aus dem Serverkatalog oder füge einen EU-Produktlink ein.
- Wähle Farbe, Spule oder Nachfüllung und Größe aus und tippe auf „Auswahl speichern“. Für unbekannte oder deaktivierte Familien kannst du eine Freigabe anfragen.
- Die App lädt Farbmuster vom Bilderdienst des Shops. Die Bestandsdaten kommen ausschließlich vom Server.
- Kompakte Übersicht nach Produkt gruppiert: Farbsymbol, Farbname, Status (Verfügbar,
  Ausverkauft, Fehler, Pausiert) und gemeldete Shop-Menge. Antippen klappt Verlauf und Aktionen auf.
  Unter „Ausverkauft“ steht die erste Messung der aktuellen Ausverkaufsphase im gespeicherten Verlauf.
  Nach einer Messlücke oder einem Fehler beginnt die Angabe mit der nächsten bestätigten Messung.
  Die letzte erfolgreiche Aktualisierung steht in der Detailansicht.
  Öffnest du ein anderes Filament, schließt sich die vorherige Detailansicht automatisch.
- Lokaler SQLite-Verlauf für 30 Tage, Diagramme für 8 oder 24 Stunden, 7 oder 30 Tage.
  Wische im Diagramm nach rechts zu älteren Messungen und nach links zu neueren.
  „Jetzt“ bringt dich zum aktuellen Zeitraum zurück.
  Bei ausverkauften Varianten zeigt die App unter dem Diagramm die letzte bestätigte Verfügbarkeit
  aus dem gesamten geladenen Verlauf an, unabhängig vom gewählten Zeitraum.
  Tippe auf eine Messung oder halte den Finger gedrückt und ziehe ihn zum Ablesen über die Kurve.
  Ziehe zwei Finger auseinander, um die Mengenachse zu vergrößern. Pfeile am oberen Rand
  markieren höhere Werte. Antippen zeigt die tatsächliche Stückzahl. Ziehe die Finger zusammen
  oder tippe auf „Zoom zurücksetzen“, um wieder den gesamten Mengenbereich zu sehen.
  Passt der gesamte Verlauf ins Diagramm, reicht zum Ablesen auch direktes Wischen.
- Tracking pausieren und wieder aktivieren, ohne den Verlauf zu verlieren.
  „Entfernen“ löscht das Abo und dessen lokalen Cache. Die gemeinsame Messreihe bleibt bestehen.
- Helles und dunkles Design mit eigenen, kontrastreichen Farben. In den Einstellungen unter
  **Design** wählbar: System (Standard, folgt der Android-Einstellung), Hell oder Dunkel.

## Wichtige Grenzen

AWS prüft den Shop unabhängig vom Smartphone. Ohne Verbindung zeigt die angemeldete App den zuletzt synchronisierten Stand. Beim Pausieren schaltet sie den Einzelalarm sofort auf dem Gerät stumm und überträgt eine ausstehende Pause beim nächsten Abgleich.

**Shop-Menge ist nicht Lagerbestand:** Die Produktseite liefert `isSoldOut`,
`quantityLimitValue` und `maximum`. Das Diagramm zeigt die gemeldete Shop-Menge bzw.
das Kauflimit: `quantityLimitValue`, ersatzweise `maximum`. Auch wenn der Shop z.B.
20 meldet, können mehr als 20 Rollen auf Lager liegen. Die Bedeutung aller
`quantityLimitType`-Werte ist nicht vertraglich dokumentiert; die App behauptet daher
keinen exakten Lagerbestand. Ausverkauft wird als 0 aufgezeichnet; fehlende, widersprüchliche
oder anomale Mengen wie 99999 oder negative Werte (z.B. `-4` bei überverkauften Varianten)
werden nicht als Bestand gezeichnet und lassen die übrigen Varianten der Familie unberührt.

Netzwerkfehler, fehlende Varianten und unbekannte Seitenformate werden **nicht** als
ausverkauft gespeichert. Sie erscheinen als Fehler und Diagrammlücken; ein Fehler
setzt den letzten bestätigten Verfügbarkeitszustand nicht zurück. Schon ein fehlendes Intervall
unterbricht die Linie. Die Historie beginnt mit der ersten Messung der Familie durch den Server.

## Datenquelle

Der Server lädt die öffentliche deutsche EU-Produktseite per HTTPS, etwa
<https://eu.store.bambulab.com/de/products/pla-palette?skr=yes>.
Der Parser liest die bereits vom Shop ausgelieferten React-Flight-Daten
(`self.__next_f.push`), löst Datensatzreferenzen auf und extrahiert Filamentvarianten.
Es werden keine Warenkörbe angelegt, Mengen manipuliert, Zugangsdaten verwendet oder
Schutzmaßnahmen umgangen. Bei HTTP-Fehlern gelten die Schutzpausen des Servers.
Shop-Änderungen können eine Parser-Anpassung erfordern.

## Bauen und installieren

[Gradle-Befehle für App, Server und Tests](docs/project/gradle.md)

Für alle Module genügt ein JDK 21. [JDK 21 unter Windows in Android Studio einrichten](docs/server/manuell.md#21-projekt-öffnen-und-jdk-21-einrichten).
Der Server erzeugt Java-21-Bytecode für AWS Lambda. `app` und `shared` behalten das JVM-Ziel 17 für Android.
Für das APK brauchst du [cloud.json und google-services.json](docs/server/manuell.md#13-android).
Für beide Lambda-ZIPs benötigt Gradle die [AWS-WIF-Konfiguration](docs/server/manuell.md#82-workload-identity-federation) unter `infra/local/google-wif.json`.
Für den Build im Terminal unter Linux oder macOS die Pfade an die eigene Installation anpassen.

```sh
export JAVA_HOME=/path/to/jdk-21
export ANDROID_HOME=/path/to/android-sdk
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
./gradlew :shared:test :server:test :server:lambdaZip :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

SDK: Android 35 / Build Tools 35.0.0. Gradle 8.11.1 wird vom Wrapper geladen.
Alternativ `sdk.dir=/path/to/android-sdk` in einer lokalen, ignorierten
`local.properties` eintragen. Keine Systeminstallation von Gradle notwendig.

Das Android Gradle Plugin bleibt bewusst auf 8.9.2, damit das Projekt in Android Studio
Narwhal öffnet. Neuere AndroidX-Versionen (Compose UI ab 1.12, Material 3 ab 1.5,
Activity ab 1.11, Lifecycle ab 2.11) verlangen compileSdk 36/37 bzw. AGP 9.1 und
werden deshalb nicht verwendet; die entsprechenden Lint-Hinweise sind erwartet.

APK: `app/build/outputs/apk/debug/app-debug.apk`.
Auf das Smartphone kopieren und die Installation aus dieser Quelle erlauben,
oder per USB-Debugging:

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Das ist ein lokal signierter Debug-Build, keine Play-Store-Veröffentlichung.
Melde dich in der App an, erlaube Benachrichtigungen und speichere deine Auswahl.
„Aktualisieren“ liest die vorhandenen Messungen vom Server.

## Tests

`./gradlew :shared:test :server:test :app:testDebugUnitTest` prüft unter anderem Produktlinks, Parser, Katalogfreigaben, Konten, Gruppenalarme, Synchronisation, SQLite-Cache, Push-Filter, WLAN-Regeln und die Diagramme. Die Android-Tests nutzen Robolectric und eine simulierte API. Für diese Tests brauchst du weder einen Emulator noch die Konfigurationsdateien der App.

Optionaler Live-Smoke-Test gegen die Produktseiten aus `infra/families.json` (mit Pausen wegen Rate-Limit des Shops):

```sh
FILAMENT_LIVE_TESTS=1 ./gradlew :server:test --tests de.respool.server.ShopParserTest --rerun-tasks
```

Der Live-Test ist absichtlich standardmäßig deaktiviert und kann bei Änderungen
des Shop-Sortiments oder der Verfügbarkeit fehlschlagen.
Für die Geräteabnahme das Benachrichtigungsrecht erlauben und verweigern. Bei einem
bereits verfügbaren Filament muss die erste Prüfung still bleiben. Bei einem
Wechsel von ausverkauft zu verfügbar genau eine Meldung erwarten. Auch Pausen,
Neustart und Standby-Verhalten testen. Ein JVM-Test ersetzt diese
herstellerspezifischen Android-Prüfungen nicht.

## Datenschutz

Cognito speichert die Anmeldedaten einschließlich der E-Mail-Adresse. DynamoDB speichert Abos, Gruppennamen, Gruppenzuordnungen, Gerätebindungen, Push-Ziele und gemeinsame Shop-Messungen. Die AWS-Region ist Frankfurt. Google verarbeitet die Firebase-Installation und für die Meldung notwendige Produktdaten. Messblöcke sind 35 Tage ab Tagesende zur Löschung vorgesehen, der Löschzeitpunkt über TTL kann später liegen. Beim Anzeigen von Farbbildern und Öffnen des Shops sieht der Anbieter weiterhin die Verbindung des Geräts. Android-Backup ist deaktiviert.
Keine Analyse- oder Werbedienste. Kein offizielles Produkt von Bambu Lab.
