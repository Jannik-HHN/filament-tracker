# ReSpool aktualisieren · Server und Android

Für bestehende Installationen in Frankfurt mit der App-ID `de.respool`. Aktualisiere zuerst die drei Lambda-Funktionen gemeinsam und anschließend die App. Die Hinweise zu Gruppenalarmen beziehen sich auf Version 0.4.0.

## Update vorbereiten

Halte die bisher eingesetzten Pakete während des Updates für eine mögliche Wiederherstellung bereit. Falls die Lambda-ZIPs lokal fehlen, lade vor dem Austausch den aktuellen Code jeder Funktion über die Lambda-Konsole herunter. Bewahre die Pakete privat außerhalb der Build-Ordner auf.

Baue im Projektstamm mit JDK 21 das neue Serverpaket.

```bash
./gradlew :server:test :server:lambdaZip
```

Das Ergebnis liegt unter `server/build/distributions/respool.zip`. Prüfe vor dem Upload die Umgebungsvariablen von `respool-dispatch` anhand der Tabelle unten.

- **Manuelle Einrichtung mit WIF** – Kopiere das neue ZIP als `respool-dispatch.zip`. Füge die geprüfte `infra/local/google-wif.json` im ZIP direkt neben `lib/` ein. Die [manuelle Anleitung](server-manuell.md) beschreibt in Abschnitt 8.2 auch den erneuten Download bei Google. Belasse das Basisarchiv unverändert.
- **Manuelle Einrichtung mit FCM_PARAMETER** – Verwende das Basisarchiv für alle drei Funktionen.
- **CloudFormation** – Folge dem [Skriptweg](server-betrieb.md) mit `stop`, `deploy` und nach erfolgreichem Test `start`. Behalte die bisherige Abrufpause bei. Bei WIF übergib beim Deployment `--wif infra/local/google-wif.json`. Das Skript verpackt die Datei selbst. Überspringe den manuellen Upload in Abschnitt 1.

## 1. Server über die AWS-Konsole aktualisieren

1. Prüfe, dass du in **eu-central-1** bist. Falls eingerichtet, deaktiviere in CloudWatch vorübergehend die Aktionen des Alarms `respool-heartbeat`.
2. Öffne **EventBridge → Scheduler → Schedules**. Deaktiviere zuerst `respool-poll`, dann `respool-dispatch`. Warte, bis laufende Aufrufe beendet sind.
3. Öffne in **Lambda → Functions** jede Funktion und wähle **Code → Upload from → .zip or .jar file**. Lade für jede Funktion die Datei aus der Tabelle hoch. Warte jeweils auf die Erfolgsmeldung. Behalte Handler, Rollen, Umgebungsvariablen, Laufzeit und URL bei.

| Funktion | Neu erstellte Datei |
|---|---|
| `respool-api` | `respool.zip` |
| `respool-poll` | `respool.zip` |
| `respool-dispatch` mit `GOOGLE_APPLICATION_CREDENTIALS=/var/task/google-wif.json` | `respool-dispatch.zip` |
| `respool-dispatch` mit `FCM_PARAMETER` und ohne `GOOGLE_APPLICATION_CREDENTIALS` | `respool.zip` |

4. Teste in der Lambda-Konsole die API mit `{"headers":{}}`. Erwartet wird `statusCode` 401. Aktiviere im Scheduler zuerst den Versand, danach die Prüfung. Aktiviere die vorher abgeschalteten Alarmaktionen wieder. Kontrolliere beim nächsten Zehn-Minuten-Takt die Poll-Ausgabe in CloudWatch. Bei störungsfreiem Betrieb stehen dort `failed=0`, `skipped=0` und `reason="ok"`.

Beim Update auf Gruppenalarme in 0.4.0 bleiben DynamoDB, Cognito, Firebase, IAM-Rollen und Endpunkte bestehen. Für dieses Update ist keine manuelle Datenmigration nötig.

## 2. Android aktualisieren

Für den Serverbetrieb prüfe vor dem Build `app/google-services.json` und `app/src/main/assets/cloud.json` wie in [Abschnitt 13 der manuellen Anleitung](server-manuell.md). Baue die Debug-APK mit `./gradlew :app:assembleDebug`.

1. Installiere `app/build/outputs/apk/debug/app-debug.apk` über die bestehende ReSpool-App. Mit ADB geht das per `adb install -r app/build/outputs/apk/debug/app-debug.apk`. Bei einem Signaturkonflikt die App installiert lassen und mit dem ursprünglichen Schlüssel neu bauen. Eine Deinstallation oder ein Downgrade auf die ältere Datenbankversion kann den lokalen Verlauf löschen.
2. Öffne die App und prüfe **Server-Tracking**, den letzten Abgleich und **Push aktiv**. Erlaube Benachrichtigungen. Öffne die App nach Gruppenänderungen auf weiteren Geräten einmal für den Abgleich.
3. Speichere über **Filament** zunächst die Varianten aus PLA Matte und danach die aus PLA Palette. Öffne **Gruppen → Gruppe erstellen**. Gib einen Namen ein, wähle mindestens zwei Varianten, lass **Einzelalarme für diese Auswahl ausschalten** aktiviert und speichere. Unter **Einzeltracking** steht nun **Nur Gruppe**. Die Einzelalarme bleiben auch nach dem Löschen der Gruppe aus.

Die erste Prüfung nach dem Speichern oder Fortsetzen bleibt still. Ist mindestens eine Variante ausverkauft, meldet sich die Gruppe, sobald alle in derselben Prüfrunde verfügbar sind. Fehlende Messwerte lösen keinen Alarm aus. Bei unveränderter Verfügbarkeit kommt keine weitere Meldung. Die Shop-Abfragen erfolgen nacheinander. Der Bestand kann sich bis zum Kauf ändern.

## 3. AWS-Verbrauch prüfen

Bei 30 Tagen bleiben 4.320 geplante Prüfungen und 43.200 Versandläufe. Das sind 47.520 geplante Aufrufe zuzüglich API-Aufrufen und eventueller Wiederholungen. Jede freigegebene Familie wird pro Lauf höchstens einmal abgefragt. Für jedes Benutzerkonto mit aktiven Gruppen kommt pro durchgeführter Gruppenauswertung ein gemeinsamer Lesezugriff hinzu. Geänderte Zustände, Bearbeitungen und Meldungen verursachen weitere Datenbankzugriffe.

Die Vorlage reserviert unverändert 20 RCU und 20 WCU. AWS nennt für DynamoDB Standard 25 provisionierte RCU, 25 WCU und 25 GB sowie für Lambda eine Million Anfragen und 400.000 GB-Sekunden pro Monat. Für EventBridge Scheduler sind 14 Millionen Aufrufe pro Monat frei. Siehe [AWS Serverless Free Tier](https://aws.amazon.com/free/serverless/) und [EventBridge-Preise](https://aws.amazon.com/eventbridge/pricing/).

Beispiel für die Größenordnung bei 512 MB je Funktion. Eine zusätzliche Sekunde pro Prüflauf entspräche 2.160 GB-Sekunden im Monat. Das ist eine Beispielrechnung. Die reale Dauer hängt vom Betrieb ab.

Prüfe **Billing → Free Tier** und **Bills** vor dem Update und nach 48 Stunden erneut. Berücksichtige alle Projekte im Konto, die Gültigkeit deines [AWS-Plans](https://aws.amazon.com/free/) sowie CloudWatch und die API. Kontrolliere in CloudWatch die Lambda-Laufzeiten und die DynamoDB-Metriken `ReadThrottleEvents` und `WriteThrottleEvents`. Eine Budgetwarnung setzt keine Ausgabengrenze.
