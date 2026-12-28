# Filament Tracker

Native Android-App (Kotlin / Jetpack Compose) fuer den EU-Shop von Bambu Lab.
Android 8.0 oder neuer; kein Konto, kein Server und keine Firebase-Konfiguration erforderlich.

## Funktionen

- Filamentfamilie laden, dann konkrete Farbe, Spule/Nachfuellung und Groesse auswaehlen.
  Schnellauswahl fuer PLA Palette, PLA Basic, PLA Matte und PETG Matte; weitere Filamente
  ueber ihren EU-Produktlink hinzufuegen.
- WorkManager plant Hintergrundpruefungen standardmaessig alle **20 Minuten**, nur mit
  Internetverbindung. Auf der Startseite einstellbar: 20 Min, 30 Min, 1 Std oder 2 Std.
  Die Wahl bleibt gespeichert und aktualisiert den bestehenden Auftrag, ohne einen zweiten anzulegen.
  Mehrere ausgewaehlte Varianten derselben Produktfamilie teilen sich einen Seitenabruf.
- Lokale Android-Benachrichtigung bei erstmalig festgestellter Verfuegbarkeit und bei
  jedem spaeteren Wechsel von ausverkauft zu verfuegbar. Kein Alarm bei jeder Messung.
  Antippen oeffnet die konkrete Variante im EU-Shop.
- Lokaler SQLite-Verlauf fuer 30 Tage, Diagramme fuer 24 Stunden, 7 oder 30 Tage.
- Tracking pausieren und wieder aktivieren, ohne den Verlauf zu verlieren.
  Entfernen loescht auch die Historie (nach Rueckfrage).
- Manuelle Pruefung, sichtbare Abruffehler und Hinweis auf fehlende Benachrichtigungsrechte.
- Gespeicherter Schalter **Nur WLAN** auf der Startseite: gilt fuer Hintergrundpruefungen,
  manuelle Pruefungen und das Laden der Filamentauswahl.

## Datenverbrauch und WLAN

Die App laedt pro Produktfamilie eine HTML-Antwort inklusive Variantendaten,
aber keine Bilder, Skriptdateien oder Stylesheets. Alle ausgewaehlten Farben und
Spulenvarianten derselben Familie werden mit diesem einen Abruf geprueft.
OkHttp verwendet automatisch gzip-Komprimierung.

Beispielmessung am 28.12.2026 mit den App-Headern und `Accept-Encoding: gzip`
(dezimal: 1 KB = 1.000 Bytes, 1 MB = 1.000.000 Bytes):

| Produktfamilie | Uebertragene Antwort (gzip) | Entpackte HTML-Daten | Bei 72 Abrufen/Tag (20 Min) |
| --- | ---: | ---: | ---: |
| PLA Palette | 223.458 Bytes / ca. 223 KB | ca. 1,18 MB | ca. 16,1 MB |
| PLA Basic | 271.958 Bytes / ca. 272 KB | ca. 2,11 MB | ca. 19,6 MB |

Hinzu kommen ca. 4 KB Antwort-Header pro Abruf sowie Anfrage-, DNS-, TLS- und
Transport-Overhead. Groessen schwanken mit Shop-Inhalten; das sind keine festen
Obergrenzen. Ohne Android-Verzoegerungen entspraechen die Beispiele pro 30 Tage
**je Produktfamilie** etwa:

| Pruefintervall | Abrufe/Tag | Pro 30 Tage |
| --- | ---: | ---: |
| 20 Min | 72 | ca. 0,48-0,59 GB |
| 30 Min | 48 | ca. 0,32-0,39 GB |
| 1 Std | 24 | ca. 0,16-0,20 GB |
| 2 Std | 12 | ca. 0,08-0,10 GB |

Manuelles Laden/Pruefen kommt hinzu. Akku- und Datenverbrauch sinken etwa proportional
zum Intervall; dafuer werden Restocks entsprechend spaeter gemeldet.

**Nur WLAN** ist zunaechst ausgeschaltet, damit bestehendes Verhalten erhalten bleibt.
Eingeschaltet wartet die App ohne WLAN; beim Laden von Varianten erscheint ein Hinweis.
Die Wahl bleibt nach App- und Geraeteneustart erhalten und aktualisiert bereits
geplante Pruefungen. Laufende Abrufe werden beim Umschalten abgebrochen; bereits
uebertragene Bytes lassen sich nicht rueckgaengig machen.

Es wird die tatsaechliche WLAN-Verbindung geprueft, nicht nur „ungetaktetes Netz“:
Auch unbegrenzter Mobilfunk wird gesperrt, getaktetes WLAN bleibt erlaubt.
DNS und HTTP-Sockets sind an das WLAN gebunden, damit bei WLAN-Verlust kein
Rueckfall auf Mobilfunk erfolgt. VPN-Verbindungen werden in diesem Modus vorsichtshalber
nicht verwendet und nicht umgangen. Bei Android 8 prueft der Worker selbst vor dem
Abruf und versucht es spaeter erneut; ab Android 9 plant WorkManager zusaetzlich
mit einer WLAN-Netzwerkanforderung. Ausgelassene Pruefungen erzeugen keine
Ausverkauft-Messung.

Die Einstellung gilt nicht fuer den externen Browser beim Antippen von
„Im Shop ansehen“ oder einer Benachrichtigung. Ein WLAN-Hotspot kann seinerseits
Mobilfunk nutzen; dessen Datenverbrauch kann die App nicht erkennen.

## Wichtige Grenzen

**Keine exakte Hintergrund-Uhr:** Android kann WorkManager bei Doze, Energiesparen oder
fehlendem Internet verzoegern. Nach einem Neustart bleibt die Planung erhalten.
Nach einem erzwungenen App-Stopp muss die App wieder geoeffnet werden.
Ist kein Filament aktiv (alle pausiert oder entfernt), wird keine Hintergrundpruefung geplant
und das Geraet nicht geweckt; Aktivieren oder neues Auswaehlen plant sie wieder ein.
Die App benoetigt keine Akku-Ausnahme und keinen permanenten Vordergrunddienst.
Fuer verlaesslich vom Handy unabhaengige Abfragen im gewaehlten Intervall waere ein Server notwendig.

**Shop-Menge ist nicht Lagerbestand:** Die Produktseite liefert `isSoldOut`,
`quantityLimitValue` und `maximum`. Das Diagramm zeigt die gemeldete Shop-Menge bzw.
das Kauflimit: `quantityLimitValue`, ersatzweise `maximum`. Auch wenn der Shop z.B.
20 meldet, koennen mehr als 20 Rollen auf Lager liegen. Die Bedeutung aller
`quantityLimitType`-Werte ist nicht vertraglich dokumentiert; die App behauptet daher
keinen exakten Lagerbestand. Ausverkauft wird als 0 aufgezeichnet; fehlende, widerspruechliche
oder anomale Mengen wie 99999 oder negative Werte (z.B. `-4` bei ueberverkauften Varianten)
werden nicht als Bestand gezeichnet und lassen die uebrigen Varianten der Familie unberuehrt.

Netzwerkfehler, fehlende Varianten und unbekannte Seitenformate werden **nicht** als
ausverkauft gespeichert. Sie erscheinen als Fehler und Diagrammluecken; ein Fehler
setzt den letzten bestaetigten Verfuegbarkeitszustand nicht zurueck. Linien verbinden
nur Messungen mit maximal doppeltem Pruefintervall Abstand (bei 20 Min also 40 Minuten). Historie entsteht erst ab dem Tracking,
nicht rueckwirkend. Beim Wiederaktivieren wird aktuell verfuegbare Ware erneut gemeldet.
Bei verweigerten Benachrichtigungen bleibt eine Meldung ausstehend, bis eine neue
erfolgreiche Pruefung Verfuegbarkeit bestaetigt und die Berechtigung vorhanden ist.

## Datenquelle

Direkter HTTPS-GET der oeffentlichen deutschen EU-Produktseite, z.B.
<https://eu.store.bambulab.com/de/products/pla-palette?skr=yes>.
Der Parser liest die bereits vom Shop ausgelieferten React-Flight-Daten
(`self.__next_f.push`), loest Datensatzreferenzen auf und extrahiert Filamentvarianten.
Es werden keine Warenkoerbe angelegt, Mengen manipuliert, Zugangsdaten verwendet oder
Schutzmassnahmen umgangen. Bei HTTP-Fehlern wird erst beim naechsten Intervall bzw.
manuellen Abruf erneut angefragt. Shop-Aenderungen koennen eine Parser-Anpassung erfordern.

Das verlinkte [bbl-tracker-public-db](https://github.com/nelsonjchen/bbl-tracker-public-db)
veroeffentlicht historische Parquet-Daten, nicht den Shop-Fetcher. Laut Dokumentation
erfolgt die Veroeffentlichung stuendlich; das reicht nicht fuer aktuelle 20-Minuten-Pruefungen.
Die App verwendet weder dessen Daten noch dessen Quellcode.

## Bauen und installieren

Projekt in Android Studio oeffnen oder JDK 17 und Android SDK installieren:

```sh
export JAVA_HOME=/pfad/zum/jdk-17
export ANDROID_HOME=/pfad/zum/android-sdk
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

SDK: Android 35 / Build Tools 35.0.0. Gradle 8.11.1 wird vom Wrapper geladen.
Alternativ `sdk.dir=/pfad/zum/android-sdk` in einer lokalen, ignorierten
`local.properties` eintragen. Keine Systeminstallation von Gradle notwendig.

Das Android Gradle Plugin bleibt bewusst auf 8.9.2, damit das Projekt in Android Studio
Narwhal oeffnet. Neuere AndroidX-Versionen (Compose UI ab 1.12, Material 3 ab 1.5,
Activity ab 1.11, Lifecycle ab 2.11) verlangen compileSdk 36/37 bzw. AGP 9.1 und
werden deshalb nicht verwendet; die entsprechenden Lint-Hinweise sind erwartet.

Datenbankschema: Bei Aenderungen `TrackerStore.SCHEMA_VERSION` erhoehen und eine
Migration in `MIGRATIONS` eintragen. Fehlt sie (oder bei einem Downgrade), setzt die App
Auswahl und Verlauf zurueck, statt bei jedem Start abzustuerzen.

In der hier eingerichteten Linux-Umgebung sind JDK und SDK bereits lokal installiert:

```sh
export JAVA_HOME="$HOME/.local/share/filament-tracker-tools/jdk-17.0.21.1+2"
export ANDROID_HOME="$HOME/.local/share/filament-tracker-tools/android-sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
./gradlew :app:assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`.
Auf das Smartphone kopieren und die Installation aus dieser Quelle erlauben,
oder per USB-Debugging:

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Das ist ein lokal signierter Debug-Build, keine Play-Store-Veroeffentlichung.
In der App Benachrichtigungen erlauben, Filament laden, Varianten markieren und
**Auswahl speichern**. Eine erste Pruefung wird sofort eingeplant.

## Tests

`./gradlew :app:testDebugUnitTest` prueft Parser, Referenzaufloesung, Kauflimits,
Fehlerfaelle, Auswahl, persistente Historie, Benachrichtigungsuebergaenge,
Android-13-Berechtigungen, den tatsaechlich geplanten 20-Minuten-Auftrag, das
gespeicherte, einstellbare Pruefintervall, das Abbestellen der Hintergrundpruefung ohne
aktive Filamente, gebuendeltes Speichern sowie Datenbank-Up-/Downgrades ohne Absturz.
Compose-UI-Tests pruefen App-Start, Auswahl auf normalen und kleinen Displays
sowie das Pausieren von Tracking und den gespeicherten WLAN-Schalter.
Netzwerktests pruefen Mobilfunk-/VPN-Sperre, getaktetes WLAN, Android 8,
abgebrochene Abrufe und die Aktualisierung geplanter Jobs.
Android-Tests laufen mit Robolectric ohne Emulator.
Optionaler Live-Smoke-Test gegen PLA Palette, PLA Basic, PLA Matte und PETG Matte:

```sh
FILAMENT_LIVE_TESTS=1 ./gradlew :app:testDebugUnitTest --rerun-tasks
```

Der Live-Test ist absichtlich standardmaessig deaktiviert und kann bei Aenderungen
des Shop-Sortiments oder der Verfuegbarkeit fehlschlagen.
Fuer die Geraeteabnahme: Benachrichtigungsrecht erlauben/verweigern, verfuegbares
Filament auswaehlen, Erstmeldung pruefen, erneut pruefen (keine doppelte Meldung),
pausieren, Neustart sowie Standby-Verhalten testen. Ein JVM-Test ersetzt diese
herstellerspezifischen Android-Pruefungen nicht.

## Datenschutz

Auswahl und Historie bleiben im privaten App-Speicher, Android-Backup ist deaktiviert.
Keine Analyse- oder Werbedienste. Bei Abfragen sieht der EU-Shop die normale
Netzwerkverbindung inklusive IP-Adresse. Kein offizielles Produkt von Bambu Lab.
