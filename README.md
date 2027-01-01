# ReSpool

Native Android-App (Kotlin / Jetpack Compose) für den EU-Shop von Bambu Lab.
Android 8.0 oder neuer. Das Projekt unterstützt lokalen Betrieb und Server-Tracking mit AWS und Firebase Cloud Messaging.

**Wechsel zu ReSpool** · Die neue Android-App-ID `de.respool` führt zu einer separaten Installation. Auswahl und lokale Historie bleiben in der vorherigen App. Wähle die Varianten in ReSpool neu aus. Für Push kannst du das bisherige Firebase-Projekt verwenden und darin [ReSpool als neue Android-App registrieren](docs/server/manuell.md#81-android-und-versandkonto).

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

Die Gruppen funktionieren lokal und im Serverbetrieb. Für bestehende Installationen zuerst die Lambda-Funktionen für API, Polling und Versand gemeinsam aktualisieren, anschließend die App. Die App übernimmt lokale Gruppen beim ersten Wechsel zum Server. Öffne ReSpool nach Änderungen auf jedem weiteren Gerät einmal für den Abgleich. Nur Geräte mit der aktuellen Gruppenversion zeigen den Alarm an.

## Server-Tracking

[Schritt für Schritt in der AWS-Konsole einrichten](docs/server/manuell.md) · [Offline-Handbuch (HTML, Stand 30.12.2026)](docs/server/respool-handbuch.html) · [Einrichtung per Skript](docs/server/betrieb.md) · [Architektur](docs/project/diagrams/architektur.svg) · [Ablauf einer Meldung](docs/project/diagrams/ablauf.svg) · [Kapazitätsplanung](docs/server/betrieb.md#kapazität-und-laufzeit)

![Systemarchitektur](docs/project/diagrams/architektur.svg)

- AWS prüft alle zehn Minuten die freigegebenen Familien. Zu Beginn sind 17 von 25 aktiv. Ein Abruf liefert alle Varianten der Familie, unabhängig von der Anzahl angemeldeter Nutzer. Der Admin kann Familien in DynamoDB freigeben oder abschalten.
- Jedes eingeladene Konto hat eine eigene Auswahl. [Benachrichtigungen im Serverbetrieb](#benachrichtigungen-im-serverbetrieb) gibt es für aktiv verfolgte Varianten, sobald sie wieder verfügbar sind.
- Beim Öffnen und bei der Rückkehr in den Vordergrund lädt die App fehlende Messungen für die ausgewählten Varianten. „Aktualisieren“ verwendet den Serverstand. Die letzten 30 Tage stehen als Verlauf zur Verfügung, soweit bereits Messungen vorliegen. Kurze Verfügbarkeiten zwischen zwei Abrufen können unentdeckt bleiben.
- „Nur WLAN“ beschränkt die appgesteuerten Datenabrufe einschließlich Farbmuster. Browser-Anmeldung, Push-Dienst und externe Links können unabhängig davon Mobilfunk verwenden.
- Nach dem ersten erfolgreichen Wechsel beendet die App ihre lokalen Prüfaufträge. Bisherige Abos ausgeschalteter Familien warten auf die Freigabe durch den Admin. Ein Logout entfernt die Gerätebindung und den lokalen Cache. Abos des Kontos und die gemeinsame Messreihe bleiben bestehen.
- Ohne `app/src/main/assets/cloud.json` baut Gradle die lokale Version und ignoriert eine vorhandene `app/google-services.json`. Für die spätere Bereitstellung beide Dateien gemäß Anleitung einrichten und das APK neu bauen. Das Repository enthält keine betriebsbereiten Cloud-Zugänge.

### Benachrichtigungen im Serverbetrieb

**Wann kommt eine Meldung?** Der Server muss für dieselbe Variante erst „Ausverkauft“ und danach „Verfügbar“ feststellen. Schon ein einziges Stück reicht. Die erste Messung, das Aktivieren des Trackings und reine Mengenänderungen lösen keine Meldung aus.

Es gibt **keine zusätzliche Wartezeit** zwischen Meldungen. Erkennt der Server um 09:20 Uhr Bestand, um 09:30 Uhr einen Ausverkauf und um 09:40 Uhr wieder Bestand, kann er um 09:20 und 09:40 Uhr jeweils eine Meldung senden. Bleibt der kurze Ausverkauf zwischen zwei Prüfungen unbemerkt, gibt es keine zweite Meldung.

**Wie lange bleibt die Meldung sichtbar?** Die App nimmt einen Push nur innerhalb von zehn Minuten nach der Messung an. Bei geöffneter App erscheint ein kurzer Hinweis direkt in der App. Im Hintergrund zeigt Android eine Benachrichtigung mit dem Messzeitpunkt. Für diese Anzeige gibt es kein Zeitlimit. Eine neue Meldung zur selben Variante ersetzt die vorherige.

Du kannst die Benachrichtigung antippen, um die Variante im Shop zu öffnen, oder sie wegwischen. Bei Ausverkauf sendet der Server keinen Löschbefehl. Die App entfernt die Meldung, wenn beim nächsten Abgleich die letzte Messung „Ausverkauft“ zeigt, etwa beim Öffnen oder Aktualisieren der App. Auch beim Pausieren oder Entfernen der Variante sowie beim Abmelden verschwinden die zugehörigen Meldungen.

## Lokaler Betrieb ohne Konto

Die folgenden Angaben zu Prüfintervallen, direktem Shop-Abruf und lokaler Speicherung beschreiben die App vor der Umstellung auf Server-Tracking.

- Filamentfamilie laden, dann konkrete Farbe, Spule/Nachfüllung und Größe auswählen.
  Jede Variante zeigt ein Farbsymbol aus dem Farbmuster des Shops (einfarbig,
  zweifarbig oder als Verlauf).
  Schnellauswahl, nach Material gruppiert, für alle einzeln erhältlichen Filamente des EU-Shops:
  - **PLA:** Basic, Matte, Palette, Pure, Basic Gradient, Silk+, Silk Multi-Color, Translucent,
    Tough+, Sparkle, Metal, Marble, Galaxy, Glow, Wood, Aero, PLA-CF
  - **PETG:** Basic, Matte, Translucent, PETG-CF
  - **TPU:** TPU for AMS, TPU 95A HF, TPU 85A / 90A, TPU 75A (2,85 mm)

  Mehrfach-Packs, Bundles, Testsets und Mystery-Boxen sind bewusst nicht enthalten.
  Weitere Filamente über ihren EU-Produktlink hinzufügen.
- WorkManager plant Hintergrundprüfungen standardmäßig alle **20 Minuten**, nur mit
  Internetverbindung. In den Einstellungen auf der Startseite wählbar: 20 Min, 30 Min, 1 Std oder 2 Std.
  Die Wahl bleibt gespeichert und aktualisiert den bestehenden Auftrag, ohne einen zweiten anzulegen.
  Mehrere ausgewählte Varianten derselben Produktfamilie teilen sich einen Seitenabruf.
- Lokale Android-Benachrichtigung nur beim Wechsel von ausverkauft zu verfügbar.
  Die erste Messung und die erste Prüfung nach einer Pause legen den Ausgangswert fest.
  Antippen öffnet die konkrete Variante im EU-Shop.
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
  Entfernen löscht auch die Historie (nach Rückfrage).
- Manuelle Prüfung, sichtbare Abruffehler und Hinweis auf fehlende Benachrichtigungsrechte.
- Gespeicherter Schalter **Nur WLAN** in den Einstellungen: gilt für Hintergrundprüfungen,
  manuelle Prüfungen, das Laden der Filamentauswahl und der Farbmuster.
- Helles und dunkles Design mit eigenen, kontrastreichen Farben. In den Einstellungen unter
  **Design** wählbar: System (Standard, folgt der Android-Einstellung), Hell oder Dunkel.

## Datenverbrauch und WLAN im lokalen Betrieb

Die App lädt pro Produktfamilie eine HTML-Antwort inklusive Variantendaten,
aber keine Skriptdateien oder Stylesheets. Alle ausgewählten Farben und
Spulenvarianten derselben Familie werden mit diesem einen Abruf geprüft.
OkHttp verwendet automatisch gzip-Komprimierung.

**Farbmuster:** Die Farbsymbole stammen aus den Farbmuster-Bildern des Shops
(nur von `*.bblcdn.eu`, meist unter 1 KB, Verläufe bis ca. 150 KB). Gespeichert wird
nicht das Bild, sondern nur bis zu vier daraus gelesene Farbwerte pro Filament in der
lokalen Datenbank. Regelmäßige Prüfungen verbrauchen dadurch nicht mehr Daten:

- **Filamentauswahl:** Beim Öffnen der Variantenliste werden die Farbmuster für die Anzeige
  geladen und beim Speichern der Auswahl übernommen. Dieser Zwischenspeicher gilt nur bis
  zum Beenden der App; nach einem Neustart lädt die Variantenliste sie erneut.
- **Bereits getrackte Filamente ohne Farbe** (z.B. vor dieser Funktion ausgewählt):
  Die nächste erfolgreiche Prüfung holt das Farbmuster einmalig nach.
- **Fehler:** Lässt sich ein Farbmuster nicht laden oder auslesen, versucht die Prüfung es
  höchstens einmal pro App-Start erneut, nicht bei jedem Intervall. Bis dahin erscheint
  ein neutraler Platzhalter.

Beispielmessung am 28.12.2026 mit den App-Headern und `Accept-Encoding: gzip`
(dezimal: 1 KB = 1.000 Bytes, 1 MB = 1.000.000 Bytes):

| Produktfamilie | Übertragene Antwort (gzip) | Entpackte HTML-Daten | Bei 72 Abrufen/Tag (20 Min) |
| --- | ---: | ---: | ---: |
| PLA Palette | 223.458 Bytes / ca. 223 KB | ca. 1,18 MB | ca. 16,1 MB |
| PLA Basic | 271.958 Bytes / ca. 272 KB | ca. 2,11 MB | ca. 19,6 MB |

Hinzu kommen ca. 4 KB Antwort-Header pro Abruf sowie Anfrage-, DNS-, TLS- und
Transport-Overhead. Größen schwanken mit Shop-Inhalten; das sind keine festen
Obergrenzen. Ohne Android-Verzögerungen entsprächen die Beispiele pro 30 Tage
**je Produktfamilie** etwa:

| Prüfintervall | Abrufe/Tag | Pro 30 Tage |
| --- | ---: | ---: |
| 20 Min | 72 | ca. 0,48-0,59 GB |
| 30 Min | 48 | ca. 0,32-0,39 GB |
| 1 Std | 24 | ca. 0,16-0,20 GB |
| 2 Std | 12 | ca. 0,08-0,10 GB |

Manuelles Laden/Prüfen kommt hinzu. Akku- und Datenverbrauch sinken etwa proportional
zum Intervall; dafür werden Restocks entsprechend später gemeldet.

**Nur WLAN** ist zunächst ausgeschaltet, damit bestehendes Verhalten erhalten bleibt.
Eingeschaltet wartet die App ohne WLAN; beim Laden von Varianten erscheint ein Hinweis.
Die Wahl bleibt nach App- und Geräteneustart erhalten und aktualisiert bereits
geplante Prüfungen. Laufende Abrufe werden beim Umschalten abgebrochen; bereits
übertragene Bytes lassen sich nicht rückgängig machen.

Es wird die tatsächliche WLAN-Verbindung geprüft, nicht nur „ungetaktetes Netz“:
Auch unbegrenzter Mobilfunk wird gesperrt, getaktetes WLAN bleibt erlaubt.
DNS und HTTP-Sockets sind an das WLAN gebunden, damit bei WLAN-Verlust kein
Rückfall auf Mobilfunk erfolgt. VPN-Verbindungen werden in diesem Modus vorsichtshalber
nicht verwendet und nicht umgangen. Bei Android 8 prüft der Worker selbst vor dem
Abruf und versucht es später erneut; ab Android 9 plant WorkManager zusätzlich
mit einer WLAN-Netzwerkanforderung. Ausgelassene Prüfungen erzeugen keine
Ausverkauft-Messung.

Die Einstellung gilt nicht für den externen Browser beim Antippen von
„Im Shop ansehen“ oder einer Benachrichtigung. Ein WLAN-Hotspot kann seinerseits
Mobilfunk nutzen; dessen Datenverbrauch kann die App nicht erkennen.

## Wichtige Grenzen

**Keine exakte Hintergrund-Uhr:** Android kann WorkManager bei Doze, Energiesparen oder
fehlendem Internet verzögern. Nach einem Neustart bleibt die Planung erhalten.
Nach einem erzwungenen App-Stopp muss die App wieder geöffnet werden.
Ist kein Filament aktiv (alle pausiert oder entfernt), wird keine Hintergrundprüfung geplant
und das Gerät nicht geweckt; Aktivieren oder neues Auswählen plant sie wieder ein.
Die App benötigt keine Akku-Ausnahme und keinen permanenten Vordergrunddienst.
Im [Serverbetrieb](docs/server/betrieb.md) übernimmt AWS die Prüfungen unabhängig vom Handy.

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
setzt den letzten bestätigten Verfügbarkeitszustand nicht zurück. Bei Serverdaten
unterbricht schon ein fehlendes Intervall die Linie. Im lokalen Betrieb verbinden
Linien Messungen mit maximal doppeltem Prüfintervall Abstand (bei 20 Min also 40 Minuten).
Die lokale Historie beginnt mit der Auswahl. Die Serverhistorie beginnt mit der ersten Messung der Familie.
Bei verweigerten Benachrichtigungen bleibt im lokalen Betrieb eine Meldung ausstehend, bis eine neue
erfolgreiche Prüfung Verfügbarkeit bestätigt und die Berechtigung vorhanden ist.

## Datenquelle

Direkter HTTPS-GET der öffentlichen deutschen EU-Produktseite, z.B.
<https://eu.store.bambulab.com/de/products/pla-palette?skr=yes>.
Der Parser liest die bereits vom Shop ausgelieferten React-Flight-Daten
(`self.__next_f.push`), löst Datensatzreferenzen auf und extrahiert Filamentvarianten.
Es werden keine Warenkörbe angelegt, Mengen manipuliert, Zugangsdaten verwendet oder
Schutzmaßnahmen umgangen. Bei HTTP-Fehlern wird erst beim nächsten Intervall bzw.
manuellen Abruf erneut angefragt. Shop-Änderungen können eine Parser-Anpassung erfordern.

Das verlinkte [bbl-tracker-public-db](https://github.com/nelsonjchen/bbl-tracker-public-db)
veröffentlicht historische Parquet-Daten, nicht den Shop-Fetcher. Laut Dokumentation
erfolgt die Veröffentlichung stündlich; das reicht nicht für aktuelle 20-Minuten-Prüfungen.
Die App verwendet weder dessen Daten noch dessen Quellcode.

## Bauen und installieren

[Gradle-Befehle für App, Server und Tests](docs/project/gradle.md)

Für alle Module genügt ein JDK 21. [JDK 21 unter Windows in Android Studio einrichten](docs/server/manuell.md#21-projekt-öffnen-und-jdk-21-einrichten).
Der Server erzeugt Java-21-Bytecode für AWS Lambda. `app` und `shared` behalten das JVM-Ziel 17 für Android.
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

Datenbankschema: Bei Änderungen `ReSpoolStore.SCHEMA_VERSION` erhöhen und eine
Migration in `MIGRATIONS` eintragen. Fehlt sie (oder bei einem Downgrade), setzt die App
Auswahl und Verlauf zurück, statt bei jedem Start abzustürzen.

APK: `app/build/outputs/apk/debug/app-debug.apk`.
Auf das Smartphone kopieren und die Installation aus dieser Quelle erlauben,
oder per USB-Debugging:

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Das ist ein lokal signierter Debug-Build, keine Play-Store-Veröffentlichung.
In der App Benachrichtigungen erlauben, Filament laden, Varianten markieren und
**Auswahl speichern**. Eine erste Prüfung wird sofort eingeplant.

## Tests

`./gradlew :shared:test :server:test :app:testDebugUnitTest` prüft Parser, Referenzauflösung, Kauflimits,
Fehlerfälle, Auswahl, persistente Historie, Benachrichtigungsübergänge,
Android-13-Berechtigungen, den tatsächlich geplanten 20-Minuten-Auftrag, das
gespeicherte, einstellbare Prüfintervall, das Abbestellen der Hintergrundprüfung ohne
aktive Filamente, gebündeltes Speichern sowie Datenbank-Up-/Downgrades ohne Absturz.
Farbmuster-Tests prüfen ein-, mehrfarbige und Verlaufsmuster, Transparenz, die
Speicherung sowie die Migration von Schema 1 und 2 auf Schema 3. Alte ausstehende
Meldungen werden beim Update verworfen, da sie auch Erstmeldungen enthalten können.
Compose-UI-Tests prüfen App-Start, Auswahl auf normalen und kleinen Displays
sowie das Pausieren von Tracking, den gespeicherten WLAN-Schalter, die Designwahl,
das Verschieben des 8-Stunden-Zeitraums über Messlücken hinweg und das Ablesen von Diagrammwerten.
Netzwerktests prüfen Mobilfunk-/VPN-Sperre, getaktetes WLAN, Android 8,
abgebrochene Abrufe und die Aktualisierung geplanter Jobs.
Android-Tests laufen mit Robolectric ohne Emulator.
Optionaler Live-Smoke-Test gegen alle Produktseiten der Schnellauswahl (mit Pausen wegen Rate-Limit des Shops):

```sh
FILAMENT_LIVE_TESTS=1 ./gradlew :shared:test --rerun-tasks
```

Der Live-Test ist absichtlich standardmäßig deaktiviert und kann bei Änderungen
des Shop-Sortiments oder der Verfügbarkeit fehlschlagen.
Für die Geräteabnahme das Benachrichtigungsrecht erlauben und verweigern. Bei einem
bereits verfügbaren Filament muss die erste Prüfung still bleiben. Bei einem
Wechsel von ausverkauft zu verfügbar genau eine Meldung erwarten. Auch Pausen,
Neustart und Standby-Verhalten testen. Ein JVM-Test ersetzt diese
herstellerspezifischen Android-Prüfungen nicht.

## Datenschutz

Im lokalen Modus bleiben Auswahl und Historie im privaten App-Speicher. Im Serverbetrieb speichert Cognito die Anmeldedaten einschließlich der E-Mail-Adresse. DynamoDB speichert Abos, Gruppennamen, Gruppenzuordnungen, Gerätebindungen, Push-Ziele und gemeinsame Shop-Messungen. Die AWS-Region ist Frankfurt. Google verarbeitet die Firebase-Installation und für die Meldung notwendige Produktdaten. Messblöcke sind 35 Tage ab Tagesende zur Löschung vorgesehen, der Löschzeitpunkt über TTL kann später liegen. Beim Anzeigen von Farbbildern und Öffnen des Shops sieht der Anbieter weiterhin die Verbindung des Geräts. Android-Backup ist deaktiviert.
Keine Analyse- oder Werbedienste. Bei Abfragen sieht der EU-Shop die normale
Netzwerkverbindung inklusive IP-Adresse. Kein offizielles Produkt von Bambu Lab.
