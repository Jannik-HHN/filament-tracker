# ReSpool einrichten und betreiben

**Manuelle Einrichtung gewünscht?** Die [Schritt-für-Schritt-Anleitung für die Konsole](manuell.md) enthält alle IAM-Richtlinien, DynamoDB-Einträge und Prüfungen. Die folgenden Skriptbefehle setzen eine separate, von CloudFormation verwaltete Installation voraus. Beide Wege für dieselben Ressourcen getrennt halten.

**Stand im Repository** · Server und Android-Client sind für die Einrichtung vorbereitet. Ein normaler Build ohne Cloud-Dateien läuft lokal. Es wurden weder ein Cloud-Konto eingerichtet noch Zeitpläne aktiviert. Die Anleitung gilt für eine einzelne Installation pro AWS-Konto in Frankfurt und für Android-Geräte mit Google Play-Diensten.

[Architektur](../project/diagrams/architektur.svg) · [Beispielablauf](../project/diagrams/ablauf.svg) · [Architekturentscheidungen](../project/architektur.md#prüfung-und-versand) · [17 aktive Familien](../../infra/families.json)

![Systemarchitektur mit Prüfung, API, Versand und Android](../project/diagrams/architektur.svg)

## 1. Was ohne Zugang funktioniert

Aus dem Projektverzeichnis mit [JDK 21](manuell.md#21-projekt-öffnen-und-jdk-21-einrichten), Android SDK 35 und Python 3.11 oder neuer ausführen. Für die Abhängigkeiten ist beim ersten Mal Internet erforderlich. Die folgenden Befehle legen keine Cloud-Ressourcen an.

```bash
./gradlew :shared:test :server:test :server:lambdaZip :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
python3 -m venv infra/.venv
source infra/.venv/bin/activate
python -m pip install -r infra/requirements.txt
python infra/deploy.py check
python infra/test_infra.py
python infra/stack.py > /tmp/respool.json
cfn-lint -r eu-central-1 -t /tmp/respool.json
```

Der Server liegt in `server/build/distributions/respool.zip`, das Debug-APK in `app/build/outputs/apk/debug/app-debug.apk`. Die Tests für den echten EU-Shop und für DynamoDB Local sind separat zuschaltbar. Der lokale DynamoDB-Test arbeitet nur auf `127.0.0.1:18088` mit Dummy-Zugangsdaten. Für diesen Test [DynamoDB Local](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/DynamoDBLocal.DownloadingAndRunning.html) in einem eigenen Verzeichnis entpacken und dort in einem separaten Terminal starten.

```bash
java -Djava.library.path=./DynamoDBLocal_lib -jar DynamoDBLocal.jar -inMemory -sharedDb -disableTelemetry -port 18088
```

Dann im Projekt `DYNAMODB_LOCAL=1 ./gradlew :server:test` ausführen und den temporären Dienst beenden. Der Integrationstest richtet fünf parallele Testkonten mit unterschiedlichen Farben ein und prüft, dass jedes Konto nur die eigenen Messungen und Meldungen erhält. Die Tests simulieren den Push-Anbieter. Ein echtes Telefon und die eingerichteten Cloud-Dienste sind für die endgültige Abnahme erforderlich.

Falls der Offline-Check eine vorhandene Datei mit einem anderen Android-Paket meldet, registriere `de.respool` wie in [Abschnitt 8.1](manuell.md#81-android-und-versandkonto) und lade die Konfiguration neu herunter. Der lokale Android-Build funktioniert auch vor diesem Schritt.

Mit `python infra/deploy.py check --firebase-project my-firebase-project` lässt sich zusätzlich prüfen, ob eine vorhandene `app/google-services.json` zum Android-Paket und zum gewünschten Projekt passt. Auch dieser Befehl arbeitet offline. Die Android-Konfiguration allein aktiviert das Server-Tracking noch nicht.

## 2. Vor dem ersten Deployment

**Erst die folgenden Schritte verwenden echte Konten.** Der Stack umfasst eine provisionierte DynamoDB-Standardtabelle mit 20 RCU und 20 WCU, Cognito Essentials, einen Identity Pool, IAM-Rollen, CloudWatch-Logs und Alarme, ein SNS-Thema ausschließlich für Betriebs-E-Mails und ein kontoweites Kostenbudget. Dazu kommen drei Lambda-Funktionen mit jeweils 512 MiB und zwei standardmäßig ausgeschaltete Scheduler-Regeln. Die ZIP-Datei wird direkt hochgeladen. Die Funktionen liegen außerhalb eines eigenen VPC. Keine feste Server-IP und kein NAT Gateway erforderlich.

1. AWS-Konto, verfügbare Freikontingente, Region und Shop-Nutzungsbedingungen prüfen. Keine regelmäßigen Abrufe bei fehlender Freigabe. Die [Kostenschätzung](#kapazität-und-laufzeit) ist ein Modell. Zusätzliche Abfragen beim Erstabgleich oder umfangreiche Abos erhöhen die API-Nutzung. Die Budgetwarnung ist keine Ausgabensperre. Die lokale Testdatenbank bildet die AWS-Kapazitätsgrenzen nicht nach.
2. [AWS CLI mit SSO](https://docs.aws.amazon.com/cli/latest/userguide/cli-configure-sso.html) einrichten. Ein Betreiberprofil mit Rechten für CloudFormation, die genannten Ressourcen, IAM PassRole, Lambda, Scheduler und Budgets verwenden. Keine AWS-Schlüssel in die App oder das Repository schreiben. Die AWS-Konto-ID für die folgenden Befehle bewusst aus dem gewünschten Konto übernehmen. Bei Abweichung vom aktuellen Profil bricht das Skript ab.
3. In der [Firebase-Konsole](https://console.firebase.google.com/) eine Android-App für `de.respool` registrieren. Die Datei `google-services.json` unter `app/google-services.json` ablegen. Die FCM HTTP v1 API aktivieren und einen gesonderten Dienstaccount mit der Rolle [Firebase Cloud Messaging API Admin](https://firebase.google.com/docs/cloud-messaging/send/v1-api) für dieses Projekt anlegen. Google Analytics wird nicht benötigt. FCM verwendet die [registrierte Firebase Installation ID](https://firebase.google.com/docs/cloud-messaging/migrate/tokens-to-fids).
4. Android installiert `de.respool` als eigene App. Die lokale Auswahl und Historie der Vorgänger-App bleiben dort. Wähle die Filamente in ReSpool erneut aus. Für spätere Updates von ReSpool denselben Android-Signaturschlüssel verwenden. Eine Deinstallation löscht die lokale Historie. Kein Downgrade auf eine App mit älterem Datenbankschema.
5. Die folgende Beispielsitzung verwendet Platzhalter. Sie läuft aus dem Projektstamm in der aktivierten Python-Umgebung.

```bash
export AWS_PROFILE=respool
export AWS_DEFAULT_REGION=eu-central-1
aws sso login --profile "$AWS_PROFILE"
aws sts get-caller-identity
ACCOUNT=123456789012
ADMIN=operator@example.org
PROJECT=my-firebase-project
python infra/deploy.py deploy --account "$ACCOUNT" --email "$ADMIN" --firebase-project "$PROJECT"
```

Der erste Aufruf erstellt die Infrastruktur, lädt das lokale ZIP hoch und schreibt die öffentliche Android-Konfiguration nach `app/src/main/assets/cloud.json`. Er gibt die IAM-Rolle für den Versand aus. Bei der Ersteinrichtung werden nur fehlende Zeilen aus `infra/families.json` angelegt. Eine bereits geänderte Auswahl bleibt erhalten. Die AWS-Betriebs-E-Mail von SNS bestätigen. Der erste Aufruf kann mehrere Minuten dauern. Bei einem Fehler den Stack und die zugehörigen Ereignisse in CloudFormation prüfen.

**Abrufzeiten** · Der Prüfer ruft die freigegebenen Familien nacheinander mit einer Sekunde Pause ab. Mit `--pause-ms 2000` lässt sich die Pause beim Deployment beispielsweise auf zwei Sekunden erhöhen. Der Parameter gilt je Deployment. Für Verbindungsaufbau, Lesen und den gesamten HTTP-Aufruf gelten 3, 5 und 8 Sekunden als Obergrenzen. Nach drei aufeinanderfolgenden Zeitüberschreitungen endet der Lauf vorzeitig. Die Prüf-Lambda hat insgesamt 90 Sekunden und beginnt bei weniger als 16 Sekunden Restzeit keine weitere Familie. Weitere Abrufe warten bis zum nächsten Lauf.

## 3. Google-Zugriff für die Versandfunktion

**Bevorzugt mit kurzlebigen Zugangsdaten arbeiten.** Nach dem ersten Deployment mit ausgeschalteten Zeitplänen in Google Cloud eine [Workload Identity Federation für AWS](https://docs.cloud.google.com/iam/docs/workload-identity-federation-with-other-clouds) einrichten. Den AWS-Anbieter auf das richtige Konto und per Attributbedingung auf die ausgegebene Versandrolle eingrenzen. Nur dieser Rolle die Übernahme des FCM-Dienstkontos über `roles/iam.workloadIdentityUser` erlauben. Die IAM Service Account Credentials API und Security Token Service API aktivieren. Eine von Google generierte AWS-Konfiguration mit Service-Account-Impersonation verwenden. Nur vertrauenswürdige Konfigurationsdateien akzeptieren. Der Schlüssel des Google-Dienstkontos wird dabei nicht exportiert.

```bash
WIF="infra/local/google-wif.json"
python infra/deploy.py deploy --account "$ACCOUNT" --email "$ADMIN" --firebase-project "$PROJECT" --wif "$WIF"
```

Bei allen späteren Updates `--wif` wieder angeben. Ohne diese Option verwendet die Versandfunktion den folgenden alternativen Weg.

**Alternative über SSM** · Nur wenn kein Identitätsverbund eingerichtet wird, die JSON-Schlüsseldatei des Dienstkontos in der AWS-Konsole in der Region Frankfurt als Standard-Parameter vom Typ `SecureString` unter `/respool/fcm` mit AWS-verwaltetem Schlüssel hinterlegen. Maximal 4 KB. Diese private Datei unterscheidet sich von der Android-Datei `google-services.json`. Sie gehört weder ins Projekt noch in Befehlsargumente, APK oder Logs. Die Versandfunktion liest den Parameter erst bei einer Nachricht und hält die Anmeldedaten im laufenden Prozess. Bei Rotation die Funktion neu bereitstellen, einen Test durchführen und erst dann den alten Schlüssel entziehen.

## 4. Erste Messung und App

1. Die beiden Zeitpläne bleiben zunächst aus. In DynamoDB in `respool` per Query die Partition `FAMILY_CONFIG` öffnen. Jede Zeile enthält einen Slug als Sortierschlüssel, den Namen und das boolesche Feld `enabled`. Für einen kleinen Pilotbetrieb nicht benötigte Familien ausschalten. Die API hat kein Recht, diese Freigaben zu ändern.
2. Nach Freigabe des Shop-Zugriffs kann ein einzelner Test in der Lambda-Konsole unter `respool-poll` erfolgen. Das Ereignis enthält `{"scheduledTime":"2026-12-29T12:00:00Z"}`. **Den Beispielzeitpunkt ersetzen** durch den Beginn des aktuellen Zehn-Minuten-Intervalls in UTC. Nur in den ersten zwei Minuten dieses Intervalls ausführen. Die Reservierung verhindert eine zweite Messung desselben Intervalls. Im Protokoll stehen `done`, `failed`, `skipped` und `reason`. Der erste erfolgreiche Wert ist die Ausgangslage für spätere Wechsel.
3. Den eigenen Zugang und weitere Benutzer einzeln einladen. Der folgende Aufruf versendet eine echte Einladung an die angegebene Adresse. Nur für gewünschte Empfänger ausführen.

```bash
python infra/deploy.py invite --account "$ACCOUNT" --email "$ADMIN"
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

4. Die App mit beiden Konfigurationsdateien starten, Benachrichtigungen erlauben und „Anmelden“ auswählen. Die Anmeldung öffnet den Systembrowser. Ein temporäres Passwort beim ersten Login ersetzen. Die Rücksprungadresse ist `de.respool://callback`. AppAuth verwendet Authorization Code mit PKCE. Der Client bezieht temporäre AWS-Zugangsdaten über den Identity Pool. Die API verlangt SigV4 und prüft das zusätzliche Cognito-Access-Token auf Signatur, Aussteller, App, Typ und Ablauf.
5. Vorhandene lokale Abos und Pausen in ReSpool werden beim ersten Wechsel mit dem Server zusammengeführt. Bei Konflikten bleibt die vorhandene persönliche Serverauswahl maßgeblich. Bei ausgeschalteten oder unbekannten Familien bleiben bisherige Abos samt persönlicher Pause erhalten. Der Server vermerkt eine Freigabeanfrage und ruft sie erst nach Freigabe ab. Mit erfolgreicher Umstellung werden `stock-periodic` und `stock-manual` beendet. Ein gespeicherter Schalter verhindert ein erneutes Planen. Alte Messungen vor Beginn der Serverhistorie bleiben lokal bis zum Ablauf der 30 Tage.
6. Erst wenn die Gerätebindung „Push aktiv“ meldet, mit dem Versandtest fortfahren. Ohne funktionierende Registrierung bleiben Status und Diagramme nutzbar. Die App meldet nur tatsächliche Wechsel von ausverkauft zu verfügbar. Pause und Fortsetzen, Mengenänderungen und der allererste Messwert lösen keine Meldung aus.

## 5. Regelbetrieb, Kontrolle und Stopp

Die [Update-Anleitung für Server und Android](update.md) erklärt den Paketbau, die Auswahl des Versandpakets und die Kontrolle nach dem Update.

```bash
python infra/deploy.py start --account "$ACCOUNT"
python infra/deploy.py stop --account "$ACCOUNT"
```

Die Befehle sind getrennte Aktionen. `start` aktiviert Prüfung und Versand sowie die Alarmierung bei zwei Zehn-Minuten-Intervallen ohne eine einzige erfolgreiche Familienmessung. Wenn alle Familien pausieren sollen, auch die Zeitpläne stoppen. `stop` deaktiviert beide Zeitpläne und entfernt den zugehörigen Alarm. Bereits laufende Aufrufe können noch enden. API, Datenbank und Benutzer bleiben bestehen. Vor Updates zuerst stoppen, das ZIP neu bauen, erneut bereitstellen und danach bewusst starten. Die Deployment-Routine setzt die Zeitpläne am Ende auf „aus“.

![Aufzeichnung eines Wechsels und Zustellung an Anna](../project/diagrams/ablauf.svg)

**Abnahme im Pilotbetrieb**

- Mit zwei Konten eine gemeinsame und eine unterschiedliche Variante auswählen. Ein Nutzer pausiert die gemeinsame Variante. Synchronisierung und Diagramme nach erzwungenem Prozessende, WLAN-Ausfall und erneutem Öffnen prüfen. Zusätzlich mit fünf parallelen Sitzungen testen.
- Auf einem Testgerät bei gesperrtem Bildschirm und optional mit `adb shell dumpsys deviceidle force-idle` einen tatsächlichen Wechsel oder in einer getrennten Testumgebung eine kontrollierte Testmeldung prüfen. Danach `adb shell dumpsys deviceidle unforce`. Das Antippen muss die korrekte Variante öffnen. Kein öffentlich erreichbarer Testversand.
- Bei Ausverkauf, fehlender Berechtigung und abgelaufenen Nachrichten darf kein neuer Push erscheinen. Die Zehn-Minuten-Frist ab der Messung gilt nur für die Zustellung. [Bereits angezeigte Benachrichtigungen](../../README.md#benachrichtigungen-im-serverbetrieb) bleiben ohne Zeitlimit sichtbar und werden bei erkanntem Ausverkauf beim nächsten App-Abgleich entfernt. FCM-Annahme beweist keine Zustellung. Nach einem erzwungenen App-Stopp oder bei einem offline gebliebenen Gerät kann die Meldung ausfallen.
- Mindestens 48 Stunden beobachten. In den Loggruppen `/aws/lambda/respool-*` die Fehler, abgebrochenen Läufe und Zeiten prüfen. Ziel sind mindestens 99 % erfolgreiche Messungen je aktiver Familie. Bei 429 gilt die Shop-Wartezeit, bei 403 pausiert der Poller mindestens einen Tag. Vor einer Ausweitung erst Ursache und Freigabe klären.
- CloudWatch-Alarme überwachen Funktionsfehler, wiederholte Abruffehler, ausgelassene Familien, Versandfehler, Rückstau und Schreibdrosselung. Das kontoweite Budget warnt ab mehr als 0,10 USD tatsächlichen Kosten. Freikontingent und Verbrauch aller Dienste separat überwachen. Zur Monatsprognose die Summe der Lambda-Dauern in Sekunden je Funktion mit 0,5 GB multiplizieren und auf die Monatslänge hochrechnen. Bei 75 % der verfügbaren GB-s Familien reduzieren. Bei 90 % Zeitpläne prüfen und gegebenenfalls stoppen. Diese zwei Schwellen erfordern eine Entscheidung des Betreibers.
- Bei einem Kundenwunsch liegt unter `REQUEST` eine Zeile mit dem Slug. Zur Freigabe in `FAMILY_CONFIG` das Feld `enabled` auf true ändern. Neue Familien nur nach Prüfung des EU-Produktlinks mit gültigem Slug und Namen anlegen. Nach Deaktivierung bleibt die Historie bis zum Ablauf verfügbar. Die nächste Freigabe setzt einen neuen Ausgangswert.
- Abmelden entfernt die Gerätebindung und löscht den lokalen Cache. Ein Konto vor der Löschung in Cognito anhand seiner eindeutigen `sub` verifizieren. `python infra/deploy.py purge-user --account "$ACCOUNT" --sub UUID` deaktiviert und löscht das angegebene Konto mit Abos und Gerätebindungen unwiderruflich. Die gemeinsame Historie bleibt. Beim Entfernen der ganzen Installation zuerst stoppen, anschließend die direkt angelegten Scheduler-Regeln und Lambda-Funktionen einschließlich URL entfernen. Dann den CloudFormation-Stack prüfen. Tabelle und Benutzerpool sind durch Löschschutz und Retain geschützt und müssen bei einer ausdrücklich gewünschten Löschung getrennt behandelt werden. Auch SSM-Parameter und Google-Berechtigungen separat entfernen.

### Kapazität und Laufzeit

Bei zehn Minuten Abstand sind pro Tag 144 Prüfläufe geplant. Die Zahl der aktiven Familien bestimmt, wie lange ein Lauf dauert. Der Prüfer ruft die Familien nacheinander ab und wartet zwischen zwei Abrufen standardmäßig eine Sekunde (`PAUSE_MS=1000`).

**Lokale Messung vom 29.12.2026** · Ein Test mit 25 Familien und 290 Varianten dauerte 36,098 Sekunden einschließlich 24 Pausen von je einer Sekunde. Alle Abrufe lieferten HTTP 200. Für Abruf und Auswertung blieben im Mittel rund 0,48 Sekunden je Familie. Lambda-Start, Datenbankzugriffe und Gruppenauswertung kommen im Betrieb hinzu.

Für eine erste Schätzung multipliziere die Zahl der Familien mit der mittleren Abrufdauer und addiere die Pausen zwischen den Abrufen.

| Aktive Familien | Pause | Geschätzte Zeit für Abrufe und Pausen |
|---:|---:|---:|
| 17 | 1 s | 24,2 s |
| 25 | 1 s | 36,0 s |
| 25 | 3 s | 84,0 s |

Die Projektvorlage gibt `respool-poll` 90 Sekunden. Bei weniger als 16 Sekunden Restzeit startet der Prüfer keinen weiteren Abruf und meldet `reason="deadline"`. Im letzten Beispiel würde er daher schon vor der letzten Familie abbrechen. Prüfe vor einer Erweiterung die tatsächliche Dauer, `skipped` und `reason` in CloudWatch. Bei wiederholten Zeitabbrüchen reduziere die Zahl aktiver Familien. Halte die mit dem Shop vereinbarten Pausen ein.

**Monatsbeispiel** · In 31 Tagen sind 4.464 Prüfungen und 44.640 minütliche Versandläufe geplant. Bei 512 MB und durchschnittlich 30 Sekunden pro Prüfung ergeben sich allein für Poll rund 66.960 GB-Sekunden (4.464 × 30 × 0,5). Rechne Versand, API und Wiederholungen mit ihren eigenen Aufrufzahlen und Laufzeiten hinzu. Prüfe beim gleichzeitigen Erstabgleich mehrerer Geräte auch die DynamoDB-Leselast. Die API liest die Historie konsistent.

## 6. Dateien und Verantwortlichkeiten

| Pfad | Inhalt |
|---|---|
| [shared](../../shared/src/main/kotlin/de/respool/data) | Parser, Variantenmodell, API-Vertrag, Interpretation der Messwerte |
| [server](../../server/src/main/kotlin/de/respool/server) | Java-21-Lambda-Einstiegspunkte, Abruf mit Brotli und gzip, Transaktionen, Sync und Push |
| [CloudClient.kt](../../app/src/main/java/de/respool/CloudClient.kt) | AppAuth, Android Keystore, Identitätspool und signierte HTTP-Anfragen |
| [CloudTracking.kt](../../app/src/main/java/de/respool/CloudTracking.kt) | Gerätebindung, Umstellung, FCM, Cache und abgekoppelte Anzeige |
| [stack.py](../../infra/stack.py) und [deploy.py](../../infra/deploy.py) | Infrastrukturvorlage, Direkt-Upload, Zeitpläne, Nutzerverwaltung |
| [families.json](../../infra/families.json) | Startwerte für 25 Familien, davon 17 aktiv |
