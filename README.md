# Filament Tracker

Native Android-App (Kotlin / Jetpack Compose) fuer den EU-Shop von Bambu Lab.
Android 8.0 oder neuer; kein Konto, kein Server und keine Firebase-Konfiguration erforderlich.

## Funktionen

- Filamentfamilie laden, dann konkrete Farbe, Spule/Nachfuellung und Groesse auswaehlen.
  Schnellauswahl fuer PLA Palette, PLA Basic, PLA Matte und PETG Matte; weitere Filamente
  ueber ihren EU-Produktlink hinzufuegen.
- WorkManager plant Hintergrundpruefungen alle **20 Minuten**, nur mit Internetverbindung.
  Mehrere ausgewaehlte Varianten derselben Produktfamilie teilen sich einen Seitenabruf.
- Lokale Android-Benachrichtigung bei erstmalig festgestellter Verfuegbarkeit und bei
  jedem spaeteren Wechsel von ausverkauft zu verfuegbar. Kein Alarm bei jeder Messung.
  Antippen oeffnet die konkrete Variante im EU-Shop.
- Lokaler SQLite-Verlauf fuer 30 Tage, Diagramme fuer 24 Stunden, 7 oder 30 Tage.
- Tracking pausieren und wieder aktivieren, ohne den Verlauf zu verlieren.
  Entfernen loescht auch die Historie (nach Rueckfrage).
- Manuelle Pruefung, sichtbare Abruffehler und Hinweis auf fehlende Benachrichtigungsrechte.

## Wichtige Grenzen

**Keine exakte Hintergrund-Uhr:** Android kann WorkManager bei Doze, Energiesparen oder
fehlendem Internet verzoegern. Nach einem Neustart bleibt die Planung erhalten.
Nach einem erzwungenen App-Stopp muss die App wieder geoeffnet werden.
Die App benoetigt keine Akku-Ausnahme und keinen permanenten Vordergrunddienst.
Fuer verlaesslich vom Handy unabhaengige 20-Minuten-Abfragen waere ein Server notwendig.

**Shop-Menge ist nicht Lagerbestand:** Die Produktseite liefert `isSoldOut`,
`quantityLimitValue` und `maximum`. Das Diagramm zeigt die gemeldete Shop-Menge bzw.
das Kauflimit: `quantityLimitValue`, ersatzweise `maximum`. Auch wenn der Shop z.B.
20 meldet, koennen mehr als 20 Rollen auf Lager liegen. Die Bedeutung aller
`quantityLimitType`-Werte ist nicht vertraglich dokumentiert; die App behauptet daher
keinen exakten Lagerbestand. Ausverkauft wird als 0 aufgezeichnet; fehlende, widerspruechliche
oder anomale Mengen wie 99999 werden nicht als Bestand gezeichnet.

Netzwerkfehler, fehlende Varianten und unbekannte Seitenformate werden **nicht** als
ausverkauft gespeichert. Sie erscheinen als Fehler und Diagrammluecken; ein Fehler
setzt den letzten bestaetigten Verfuegbarkeitszustand nicht zurueck. Linien verbinden
nur Messungen mit maximal 40 Minuten Abstand. Historie entsteht erst ab dem Tracking,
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
Android-13-Berechtigungen und den tatsaechlich geplanten 20-Minuten-Auftrag.
Compose-UI-Tests pruefen App-Start, Auswahl auf normalen und kleinen Displays
sowie das Pausieren von Tracking. Android-Tests laufen mit Robolectric ohne Emulator.
Optionaler Live-Smoke-Test gegen PLA Palette und PLA Basic:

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
