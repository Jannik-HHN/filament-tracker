# ReSpool – Aufbau und Datenflüsse

ReSpool beobachtet Filamentvarianten im europäischen Bambu-Lab-Shop. **Lokal** prüft Android die eigene Auswahl. **Im Serverbetrieb** misst AWS jede freigegebene Produktfamilie einmal pro Zeitfenster für alle Konten. Dadurch kann das Smartphone ausgeschaltet sein, während der Server den Verlauf aufzeichnet. Firebase übernimmt die Zustellung zeitlich begrenzter Meldungen. Den Verlauf lädt die App unabhängig davon über die API.

Diese Übersicht beschreibt den Stand im Repository. Sie umfasst die [manuelle Einrichtung](../server/manuell.md) und die [Bereitstellung per Skript](../server/betrieb.md). Die tatsächliche Konfiguration eines AWS- oder Google-Kontos wurde nicht abgefragt.

| Fragestellung | Vorschau | Bearbeiten |
|---|---|---|
| Welche Komponenten arbeiten zusammen? | [Module](diagrams/module.svg) | [PlantUML](diagrams/module.puml) |
| Welche Identität greift auf welche Ressource zu? | [AWS, Google und IAM](diagrams/cloud-iam.svg) | [PlantUML](diagrams/cloud-iam.puml) |
| Wie wird ein API-Aufruf einem Konto zugeordnet? | [Anmeldung](diagrams/anmeldung.svg) | [PlantUML](diagrams/anmeldung.puml) |
| Wie entsteht eine Gruppenmeldung? | [Prüfung und Versand](diagrams/meldung.svg) | [PlantUML](diagrams/meldung.puml) |

## Anwendung und Module

![Abhängigkeiten zwischen Android, Server und gemeinsamer Bibliothek](diagrams/module.svg)

| Verzeichnis | Verantwortung und Einstiegspunkte |
|---|---|
| [app](../../app/src/main/java/de/respool/) | `MainActivity` und `ReSpoolViewModel` verbinden die Compose-Oberfläche mit Auswahl, Gruppen, Diagrammen und Einstellungen. `ReSpoolApplication` stellt Speicher, Netzwerkregeln und Tracking bereit. |
| [shared](../../shared/src/main/kotlin/de/respool/data/) | `ShopClient` lädt öffentliche Produktseiten. `ShopParser` liest die eingebetteten React-Flight-Daten. `ShopModels.kt` und `Protocol.kt` definieren Modelle und den Datenaustausch zwischen App und Server. |
| [server](../../server/src/main/kotlin/de/respool/server/) | Drei Java-21-Lambdas nutzen dasselbe ZIP mit verschiedenen Einstiegspunkten aus `Handlers.kt`. `Api.kt` bedient die App, `Polling.kt` misst und `Dispatch.kt` versendet. `Database.kt` kapselt DynamoDB. |
| [infra](../../infra/) | Python erzeugt das CloudFormation-Template, installiert Funktionen, konfiguriert Zeitpläne und übernimmt die Familienliste aus `families.json`. |

### Lokaler Betrieb

Ohne `app/src/main/assets/cloud.json` baut Gradle die lokale Variante. Nach dem Speichern plant `TrackingScheduler` eine sofortige Prüfung und bei aktiver Auswahl periodische Arbeit über WorkManager. Das Standardintervall beträgt 20 Minuten. Android kann die Ausführung verschieben.

`StockWorker` startet die `TrackingEngine`. Sie berücksichtigt aktive Einzelabos und Gruppenmitglieder und bündelt Abrufe je Produktfamilie. `ReSpoolStore` hält Auswahl, Messungen und Gruppen in den SQLite-Tabellen `watches`, `samples` und `tracking_groups`. `StockNotifications` zeigt Meldungen an. Die WLAN-Einstellung gilt für appgesteuerte Abrufe. Browser, externe Links und Push können unabhängig davon Mobilfunk verwenden.

**Interpretation der Messwerte.** Eine positive Menge beschreibt das sichtbare Kauflimit. Bei unbekannter Menge kann eine Variante trotzdem verfügbar sein. Im Serverprotokoll bedeutet `0` ausverkauft, `-1` verfügbar ohne bekannte Menge und `-2` fehlender Messwert. Fehler erzeugen Lücken im Verlauf und erhalten den letzten bestätigten Zustand.

### Wechsel zum Server

1. Für den Cloud-Build kommen die AWS-Verbindungsdaten aus `cloud.json` und die Firebase-App-Konfiguration aus `app/google-services.json`. Die Android-App hat die ID `de.respool`.
2. [CloudTracking.login](../../app/src/main/java/de/respool/CloudTracking.kt) lädt nach der Anmeldung den Katalog und die Kontoauswahl. Beim ersten Wechsel ergänzt die App fehlende lokale Abos und Gruppen. Die Messhistorie kommt vom Server.
3. Sobald die App den Servermodus gespeichert hat, beendet sie lokale Prüfaufträge. Die Firebase-Registrierung liefert eine Installations-ID (FID). Die API verknüpft sie mit der lokalen Installationskennung, einer Sitzungsbindung und dem Aktivierungsstatus.
4. Im Vordergrund lädt die App Auswahl und Messungen familienweise nach. Aktuelle Daten haben Vorrang vor älteren Seiten. Bis zu 30 Tage stehen zur Verfügung. „Aktualisieren“ liest den Serverstand.
5. Beim Abmelden löscht die App zuerst die Gerätebindung über die API. Scheitert dies, bleibt die Sitzung erhalten. Nach Erfolg leert sie den lokalen Kontospeicher und bleibt im Servermodus. Abos und gemeinsame Messungen bleiben auf AWS.

## AWS, Google und IAM

![Gesamtbild mit AWS-Diensten, Rollen, Google-Dienstkonto und Firebase](diagrams/cloud-iam.svg)

Die AWS-Anwendung läuft in Frankfurt (`eu-central-1`). Violett markiert die fünf IAM-Rollen mit ihren **logischen CloudFormation-Namen**. Eine Vertrauensrichtlinie legt fest, wer eine Rolle übernehmen darf. Die Berechtigungsrichtlinie bestimmt anschließend die erlaubten Aktionen.

| Rolle im Stack | Manueller Rollenname | Wer übernimmt sie? | Erlaubter Zugriff |
|---|---|---|---|
| `Phone` | `respool-phone` | `cognito-identity.amazonaws.com` über `sts:AssumeRoleWithWebIdentity` | Nur die Function URL von `respool-api`. Die App hat keinen direkten Tabellenzugriff. |
| `Scheduler` | `respool-scheduler` | `scheduler.amazonaws.com` über `sts:AssumeRole` | `lambda:InvokeFunction` für Poll und Dispatch |
| `ApiRole` | `respool-api` | `lambda.amazonaws.com` über `sts:AssumeRole` | Katalog, Messungen, Auswahl, Geräte, Familienanfragen und eigene Logs |
| `PollRole` | `respool-poll` | Wie ApiRole | Shop-Prüfung, Gruppenbewertung, Messdaten, Versandaufträge und eigene Logs |
| `DispatchRole` | `respool-dispatch` | Wie ApiRole | Versandaufträge, Empfängerprüfung, Gerätebereinigung, eigene Logs und je nach Einrichtung SSM |

Der Identity Pool ordnet angemeldeten Identitäten über `IdentityPoolRoleAttachment` die Rolle `Phone` zu. Die [Trust Policy](../server/templates/iam/phone-trust.json) prüft den Pool über `aud` und verlangt `authenticated` in `amr`. Die [Aufrufrechte](../server/templates/iam/phone.json) kombinieren `lambda:InvokeFunctionUrl` bei `AWS_IAM` mit `lambda:InvokeFunction` unter der Bedingung `InvokedViaFunctionUrl=true`. Der Scheduler prüft das Quellkonto. Die [manuelle Trust Policy](../server/templates/iam/scheduler-trust.json) beschränkt zusätzlich die Quell-ARN auf die Zeitplangruppe `default`.

### Anmeldung und Kontotrennung

![Code-Austausch, AWS-Sitzung, Signatur und Tokenprüfung](diagrams/anmeldung.svg)

Der Cognito **User Pool** verwaltet eingeladene Konten, Login-Domain und Android-Client ohne Client-Secret. [CloudClient](../../app/src/main/java/de/respool/CloudClient.kt) verwendet den Authorization Code Flow mit PKCE und der Rücksprungadresse `de.respool://callback`.

- Das **ID-Token** dient dem Cognito **Identity Pool** als Anmeldenachweis. Mit dessen temporären AWS-Zugangsdaten signiert die App die HTTP-Anfrage per SigV4. Die Lambda Function URL prüft den IAM-Zugriff.
- Das **Access-Token** reist separat im Header `x-respool-access`. [ApiHandler](../../server/src/main/kotlin/de/respool/server/Handlers.kt) prüft Signatur, Aussteller, Client-ID, Tokenart, Ablauf und Kontokennung. Die öffentlichen Cognito-Schlüssel werden fünf Minuten zwischengespeichert.
- Das geprüfte **`sub`** bestimmt das Konto für alle persönlichen Daten. Die App prüft es mit `GET /v1/me`, bevor sie die Sitzung verschlüsselt speichert. Die Lambda-Rolle hat kontenübergreifende Tabellenrechte. Die Trennung einzelner Konten erfolgt im API-Code.

| Route unter `/v1` | Aufgabe |
|---|---|
| `GET /catalog`, `GET /catalog/{slug}` | Familienstatus und Varianten einer freigegebenen Familie |
| `POST /family-requests` | Familienvorschlag hinterlegen. Die Freigabe erfolgt separat. |
| `GET /me` | Geprüfte Kontokennung zurückgeben |
| `GET`, `PUT /me/subscriptions` | Abos und Gruppen lesen bzw. mit Revision ändern |
| `POST /me/sync` | Messwerte einer Familie seitenweise abrufen |
| `PUT`, `DELETE /me/devices/{installation}` | Gerät registrieren, aktualisieren oder abmelden |

### DynamoDB und Berechtigungen

Die Tabelle `respool` nutzt `pk` als Partitionsschlüssel und `sk` als Sortierschlüssel. Die [Datenbankschicht](../../server/src/main/kotlin/de/respool/server/Database.kt) verarbeitet versionierte, gzip-komprimierte JSON-Datensätze und bedingte Transaktionsschreibvorgänge. Familienkonfigurationen sind direkt lesbare Attribute. IAM begrenzt die Operationen über `dynamodb:LeadingKeys`.

**L** umfasst `GetItem` und `Query`, **S** umfasst `PutItem` und `DeleteItem`. Die Tabelle zeigt gewährte Rechte einschließlich Aktionen, die der Code nur in Sonderfällen benötigt.

| Partition | Inhalt bzw. Sortierschlüssel | [API](../server/templates/iam/api.json) | [Poll](../server/templates/iam/poll.json) | [Dispatch](../server/templates/iam/dispatch.json) |
|---|---|:---:|:---:|:---:|
| `FAMILY_CONFIG` | Familie und Freigabe | L | L | L |
| `HEAD_INDEX` | Letztes Zeitfenster und Bereitschaft je Familie | L | LS | – |
| `CATALOG` | Variantenstammdaten je Familie | L | LS | – |
| `F#*` | Je Familie aktueller Stand `HEAD` und Messblöcke `H#…` | L | LS | L |
| `RUN` | Reservierung, Abrufpause und Gruppenstatus je Konto | – | LS | – |
| `USERS` | Auswahl und Revision je `sub` | LS | L | L |
| `DEV#*` | Installationen eines Kontos | LS | – | LS |
| `BINDING` | FID → Konto und Installation | LS | – | LS |
| `REQUEST` | Freigabeanfragen je Familie | LS | – | – |
| `OUT` | Offene Versandaufträge und verarbeitete Ziele | – | S | LS |

**Warum Messblöcke?** Bei 500 Varianten und 144 Prüfrunden pro Tag entstehen in 30 Tagen 2,16 Millionen Einzelwerte. Der [Prüfer](../../server/src/main/kotlin/de/respool/server/Polling.kt) bündelt die Werte einer Familie je Prüfrunde und speichert die Varianten-IDs einmal pro Block. So braucht er weniger Schreibvorgänge und die API kann zusammenhängende Zeiträume mit wenigen Datensätzen laden.

Der Prüfer erweitert den letzten Block nur am selben UTC-Tag, bei gleicher Liste der Varianten-IDs und wenn die komprimierten Daten nach dem Anhängen höchstens 3.584 Byte belegen. Andernfalls beginnt er einen neuen Block. Das begrenzt die Datenmenge, die er bei jeder weiteren Messung neu schreiben muss.

Über `expiresAt` sind Messblöcke 35 Tage nach dem jeweiligen UTC-Tagesende zur Löschung vorgesehen. Die physische Löschung kann später erfolgen. Dispatch prüft die Gültigkeit seiner Aufträge selbst.

### Google Cloud und Firebase

[Dispatch](../../server/src/main/kotlin/de/respool/server/Dispatch.kt) authentifiziert sich auf einem von zwei Wegen. Beide führen zum Google-Dienstkonto `respool-fcm` mit der Projektrolle `roles/firebasecloudmessaging.admin`. Der Versand nutzt den OAuth-Scope `firebase.messaging` und die FCM HTTP v1 API des Projekts aus `FIREBASE_PROJECT`.

**A · Workload Identity Federation (WIF).** Die Google-Bibliothek lädt über `GOOGLE_APPLICATION_CREDENTIALS` die externe Kontokonfiguration `google-wif.json`. Der AWS-Provider im Google Workload Identity Pool prüft AWS-Konto und angenommene Dispatch-Rolle. Google STS tauscht den Identitätsnachweis gegen kurzlebige Anmeldedaten. Auf dem Dienstkonto erhält nur die über `attribute.aws_role` gefilterte Identitätsgruppe `roles/iam.workloadIdentityUser`. Damit kann sie im Namen des Dienstkontos senden. Bei CloudFormation muss der Filter den **tatsächlich erzeugten Rollennamen** aus der ausgegebenen Dispatch-ARN verwenden. Die manuelle Anleitung verwendet `respool-dispatch`.

**B · Parameter Store.** Ohne WIF liest Dispatch über `FCM_PARAMETER` den verschlüsselten Dienstkontoschlüssel aus `/respool/fcm` mit `ssm:GetParameter` und Entschlüsselung. Bei manueller Einrichtung ergänzt [dispatch-ssm-extra.json](../server/templates/iam/dispatch-ssm-extra.json) dieses Leserecht. Das CloudFormation-Template gewährt es der Dispatch-Rolle auch bei WIF. Der Schlüssel wird separat hinterlegt.

## Prüfung und Versand

Die drei Lambda-Funktionen arbeiten unabhängig voneinander. Die API liest den gespeicherten Stand, sodass auch mehrere gleichzeitig geöffnete Apps keine zusätzlichen Shop-Abrufe auslösen. Poll misst einmal für alle Konten und legt Versandaufträge in `OUT` ab. So kann Dispatch bei vorübergehenden Fehlern den Versand wiederholen, ohne erneut beim Shop anzufragen. Für die [Kapazitätsplanung](../server/betrieb.md#kapazität-und-laufzeit) lassen sich die Laufzeiten der drei Funktionen getrennt auswerten.

![Vom Zeitplan über die gemeinsame Messung zur persönlichen Gruppenmeldung](diagrams/meldung.svg)

- **Poll** reserviert das geplante Zehn-Minuten-Fenster in `RUN`. Doppelte und mehr als zwei Minuten verspätete Starts werden übersprungen. Ein Wechsel von bestätigt ausverkauft zu verfügbar erzeugt einen Einzelauftrag zusammen mit der Messung. Die erste Beobachtung bleibt still.
- **Gruppen** erhalten einen eigenen Ausgangszustand je Konto und Gruppenversion. Erst wenn nach einem Ausverkauf alle Mitglieder im selben Lauf verfügbar sind, entsteht ein Gruppenauftrag. Fehlende Werte lösen keine Meldung aus.
- **Dispatch** liest jede Minute `OUT`. So bleiben Prüfung und Versand unabhängig. Vor dem Senden prüft Dispatch erneut Auswahl, Gerätebindung und bei Gruppen Version und Verfügbarkeit. Bei HTTP 429 oder 5xx sind Wiederholungen nach 1, 2 und 5 Minuten unter Beachtung von `Retry-After` möglich. Nach zehn Minuten verfällt der Auftrag.
- **Android** empfängt die Datennachricht über `RestockService`. Die App prüft unter anderem Bindung, Alter, Ereignis-ID und Gruppenversion. Ein erfolgreicher FCM-Aufruf bestätigt die Annahme durch Google. Ob eine Meldung sichtbar wird, hängt auch von Gerät, Berechtigungen und App-Zustand ab.

## Einrichtung und Betrieb

[stack.py](../../infra/stack.py) definiert Tabelle, Cognito, Rollen, Loggruppen, Metrikfilter, Alarme, SNS und Budget. [deploy.py](../../infra/deploy.py) legt die Familien an, lädt das ZIP direkt zu Lambda hoch, konfiguriert die Function URL und schreibt `cloud.json`. Die Zeitpläne sind nach dem Deployment deaktiviert. `start` aktiviert beide und richtet den Heartbeat-Alarm ein. `stop` deaktiviert sie und entfernt diesen Alarm. Firebase-Projekt, Google-Rollen und gegebenenfalls WIF werden separat eingerichtet.

Für die **manuelle Einrichtung** erhält der IAM-Benutzer `respool-operator` eigene Richtlinien mit MFA-Bedingung. Diese gelten unabhängig von den fünf Laufzeitrollen.

| Richtlinie | Aufgabe |
|---|---|
| [ReSpoolOperations](../server/templates/iam/operations.json) | Dauerhaft Familien verwalten und Anfragen lesen |
| [ReSpoolSetupIAM](../server/templates/iam/setup-iam.json) | Befristet Rollen einrichten und per `iam:PassRole` an den passenden Dienst übergeben. Die drei Funktionsrollen gehen an Lambda, Scheduler an EventBridge Scheduler und Phone an Cognito Identity. |
| [ReSpoolSetupServices](../server/templates/iam/setup-services.json) | Befristet Ressourcen konfigurieren, Konten einladen und Einrichtung prüfen |
| [ReSpoolSetupSSM](../server/templates/iam/setup-ssm.json) | Optional und befristet den Versandparameter für Weg B hinterlegen |

**Überwachung im Skriptbetrieb.** Jede Lambda-Rolle darf in der eigenen Loggruppe unter `/aws/lambda/respool-*` Streams erstellen und Ereignisse schreiben. Logs bleiben 14 Tage. CloudWatch überwacht Lambda-Fehler, wiederholte oder übersprungene Prüfungen, Versandfehler, offene Aufträge und gedrosselte DynamoDB-Schreibvorgänge. Der Heartbeat reagiert auf zwei aufeinanderfolgende Zehn-Minuten-Perioden ohne erfolgreiche Familienmessung. Alarme gehen über SNS an die Betriebsadresse. AWS Budgets sendet seine Kostenwarnung direkt per E-Mail. Die Bestandsmeldungen für Nutzer laufen über Firebase.

## Diagramme bearbeiten

Die vier oben verlinkten `.puml`-Dateien sind die Quellen für die gleichnamigen SVGs. Die bisherigen Übersichten `architektur.svg` und `ablauf.svg` bleiben eigenständig. Zum Aktualisieren im Repository-Stamm mit Java und PlantUML ausführen (getestet mit 1.2025.4).

```sh
java -jar /pfad/zu/plantuml.jar -charset UTF-8 -tsvg docs/project/diagrams/*.puml
```

Die Strukturdiagramme verwenden das integrierte Layout Smetana. Die Sequenzdiagramme benötigen ebenfalls keine externe Graphviz-Installation. Änderungen an Quelle und SVG gemeinsam einchecken.
