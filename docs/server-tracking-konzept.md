# Umsetzungskonzept: Server-Tracking mit Push (AWS + FCM)

Stand: 29.12.2026 · Status: **Konzept, noch nicht umgesetzt**

Ziel: Die Verfügbarkeit von Bambu-Lab-Filamenten im EU-Shop wird nicht mehr vom Handy
(WorkManager), sondern von einem kleinen AWS-Server alle **10 Minuten** geprüft.
Bis zu ca. **5 Nutzer** abonnieren eigene Filamente und erhalten **nur dann** einen Push, wenn
ein Filament **verfügbar geworden** ist. Beim Öffnen zeigt die App aktuelle Historien-Diagramme.

Alle Preis- und Kontingentangaben stammen aus offizieller AWS-/Firebase-Dokumentation
(abgerufen am 29.12.2026, siehe [Quellen](#15-quellen)). Sie sind **vor der Umsetzung für das
konkrete Konto erneut zu prüfen**. Es gibt **keine 0-Euro-Garantie**: Überschreitungen, Missbrauch,
Preisänderungen oder Fehlkonfiguration können Kosten verursachen.

---

## Inhalt

1. [Ausgangslage im Repository](#1-ausgangslage-im-repository)
2. [Entscheidungen auf einen Blick](#2-entscheidungen-auf-einen-blick)
3. [Alle Filamente abfragen und Historie halten?](#3-alle-filamente-abfragen-und-historie-halten)
4. [Aufteilung Client / Server](#4-aufteilung-client--server)
5. [Zielarchitektur](#5-zielarchitektur)
6. [Datenmodell (DynamoDB)](#6-datenmodell-dynamodb)
7. [Poller: Ablauf, Zustände, Lücken](#7-poller-ablauf-zustände-lücken)
8. [Benachrichtigungen: Regeln, Outbox, FCM](#8-benachrichtigungen-regeln-outbox-fcm)
9. [API und Authentifizierung](#9-api-und-authentifizierung)
10. [Kapazität und Kosten mit Formeln](#10-kapazität-und-kosten-mit-formeln)
11. [Änderungen in der Android-App](#11-änderungen-in-der-android-app)
12. [Umsetzungsphasen mit Akzeptanzkriterien](#12-umsetzungsphasen-mit-akzeptanzkriterien)
13. [Risiken](#13-risiken)
14. [Offene Fragen](#14-offene-fragen)
15. [Quellen](#15-quellen)

---

## 1. Ausgangslage im Repository

Native Android-App (Kotlin, Jetpack Compose, minSdk 26, targetSdk 35), ein Gradle-Modul `:app`,
kein Server, kein Firebase, kein Konto ([README](../README.md#L4),
[app/build.gradle.kts](../app/build.gradle.kts#L9-L14)).

| Bereich | Heute | Fundstelle |
| --- | --- | --- |
| Datenquelle | Ein HTTPS-GET je Produktfamilie, React-Flight-Daten aus `self.__next_f.push` | [ShopClient.kt L44-100, L136-139](../app/src/main/java/de/filamenttracker/data/ShopClient.kt#L44-L100) |
| Verfügbarkeit/Menge | `available = !isSoldOut`; Menge `quantityLimitValue` → `maximum`, nur 1..99998, ausverkauft = 0 | [ShopClient.kt L85-88](../app/src/main/java/de/filamenttracker/data/ShopClient.kt#L85-L88) |
| Familien | 25 feste Familien (17 PLA, 4 PETG, 4 TPU) + eigene Links | [Models.kt L40-72](../app/src/main/java/de/filamenttracker/data/Models.kt#L40-L72) |
| Antwortgröße | 223–272 KB gzip, 1,2–2,1 MB entpackt je Familie | [README L63-66](../README.md#L63-L66) |
| Rate-Limit | Live-Test pausiert 3 s zwischen Seitenabrufen | [ShopParserTest.kt L106](../app/src/test/java/de/filamenttracker/data/ShopParserTest.kt#L106) |
| Scheduling | WorkManager periodisch 20/30/60/120 min (technisch min. 15 min), Doze-abhängig | [Tracking.kt L83-104, L247-257](../app/src/main/java/de/filamenttracker/Tracking.kt#L247-L257) |
| Prüfung | Gruppierung nach Familie, Fehler/fehlende Variante ≠ ausverkauft | [Tracking.kt L169-215](../app/src/main/java/de/filamenttracker/Tracking.kt#L169-L215) |
| Meldelogik | `shouldNotify(previous, available) = available && previous != true`; `previous`/`pending` je Watch | [Models.kt L35](../app/src/main/java/de/filamenttracker/data/Models.kt#L35), [TrackerStore.kt L165-201](../app/src/main/java/de/filamenttracker/data/TrackerStore.kt#L165-L201) |
| Benachrichtigung | Kanal `restock`, Tag = Varianten-ID, Antippen öffnet Shop-URL | [Tracking.kt L106-153](../app/src/main/java/de/filamenttracker/Tracking.kt#L106-L153) |
| Historie | SQLite `samples`, 30 Tage, jede Messung eine Zeile | [TrackerStore.kt L25-32, L155-163](../app/src/main/java/de/filamenttracker/data/TrackerStore.kt#L155-L163) |
| Diagramm | Stufenlinie, Lücke bei Abstand > 2 × Intervall, Fehler als rote Punkte; Bereiche 8 h/24 h/7 d/30 d | [Components.kt L133-282](../app/src/main/java/de/filamenttracker/Components.kt#L133-L282), [MainActivity.kt L478-494](../app/src/main/java/de/filamenttracker/MainActivity.kt#L478-L494) |
| Auswahl | Varianten werden live aus dem Shop geladen, Farbmuster clientseitig (`BitmapFactory`) | [TrackerViewModel.kt L50-82](../app/src/main/java/de/filamenttracker/TrackerViewModel.kt#L50-L82), [Swatch.kt L52-78](../app/src/main/java/de/filamenttracker/data/Swatch.kt#L52-L78) |

Wichtig für die Wiederverwendung: `ShopParser` ([ShopClient.kt L16-121](../app/src/main/java/de/filamenttracker/data/ShopClient.kt#L16-L121))
hängt nur von Gson und `okhttp3.HttpUrl` ab, **nicht von Android**. `Swatch.sample` ist reines Kotlin,
`SwatchLoader` dagegen Android-gebunden.

Die README nennt das Problem bereits selbst: „Für verlässlich vom Handy unabhängige Abfragen im
gewählten Intervall wäre ein Server notwendig“ ([README L110](../README.md#L110)).

---

## 2. Entscheidungen auf einen Blick

| Thema | Entscheidung (Baseline) |
| --- | --- |
| Rechenlogik | **Ein** globaler Poller (AWS Lambda, Java-21-Runtime, Kotlin), ausgelöst von EventBridge Scheduler `cron(0/10 * * * ? *)`, Flexible Window **OFF** |
| Umfang | **Alle 25 Schnellauswahl-Familien + von Nutzern ergänzte Familien**, ein Request je Familie und Lauf |
| Parser | `ShopParser` + Modelle in neues reines Kotlin/JVM-Modul `:shared`, von App **und** Server genutzt |
| Speicher | **Eine** DynamoDB-Tabelle, **PROVISIONED** 10 RCU / 10 WCU, kein GSI, kein Auto-Scaling, TTL |
| Historie | **Änderungsereignisse je Variante + Abdeckungs-Slots je Familie** (keine dichten Samples), Aufbewahrung 35 Tage (konfigurierbar) |
| API | **Zweite** Lambda mit **Function URL** (kein API Gateway), Auth-Typ `NONE` + **Cognito-Access-Token-Prüfung im Handler** |
| Nutzer | Cognito User Pool (Lite/Essentials), nur Admin legt Nutzer an, kein SMS |
| Push | FCM HTTP v1 `messages:send`, sichtbare Notification mit hoher Priorität, **TTL 15 min**, kein SNS |
| Zustellung | Outbox in DynamoDB, **mindestens einmal** (at-least-once), Duplikate werden am Gerät per Tag ersetzt |
| Secret | Firebase-Service-Account als SSM-Parameter-Store-**SecureString (Standard)** |
| Betrieb | CloudWatch Logs 14 Tage, eine Log-Zeile je Lauf, wenige Custom-Metriken, Budget-Alarm (keine harte Sperre) |
| Nicht verwenden | NAT/VPC, EC2, RDS, Timestream, API Gateway, SNS, Secrets Manager, eigene Domain |

---

## 3. Alle Filamente abfragen und Historie halten?

**Empfehlung: Ja – alle bekannten Familien abfragen, aber Historie komprimiert speichern.**

Begründung:

- Die Anzahl Shop-Requests hängt nur von der Zahl der **Familien** (F ≈ 25) ab, nicht von der Zahl
  der Varianten V. Eine Familie liefert alle Farben/Größen in einem Abruf.
- Neu abonnierte Filamente haben sofort Historie (heute entsteht sie erst ab Tracking-Beginn,
  [README L124](../README.md#L124)).
- Die Auswahl in der App kann aus dem Server-Katalog kommen; das spart Mobilfunkdaten
  (heute 0,2–0,3 MB gzip je Familie beim Öffnen der Auswahl).
- Ein globaler Lauf bedient alle Nutzer; Abos ändern die Shop-Last nicht.

Kosten dieses Ansatzes (siehe [Abschnitt 10](#10-kapazität-und-kosten-mit-formeln)):

- Eingehender Datenverkehr: F × 144 × ~0,25 MB ≈ **0,9 GB/Tag, ≈ 27 GB/30 Tage** (ohne NAT unkritisch).
- Lambda-Laufzeit wird von **Abrufzeit + bewusster Pause zwischen Requests** dominiert. Das ist
  der knappste Free-Tier-Posten und muss gemessen werden.

Fallback, falls Rate-Limit oder Lambda-Budget nicht reichen („Sparmodus“):
abonnierte Familien alle 10 min, übrige Familien nur stündlich (ihre übrigen Slots bleiben leer).
F_eff = F_abo + F_rest / 6.

**Dichte Samples (eine Zeile je Variante und Lauf) werden verworfen**, siehe Rechnung in
[10.3](#103-dynamodb-speicher-und-kapazität): Speicher wäre bei 30–90 Tagen noch im Rahmen, aber
Schreib- und Lesekapazität für Diagramme sprengt 25 RCU/WCU bzw. verlängert die Lambda-Laufzeit.

---

## 4. Aufteilung Client / Server

| Funktion | Heute (App) | Künftig |
| --- | --- | --- |
| Shop abrufen & parsen | `TrackingEngine.check` | **Server** (Poller) |
| 10-min-Takt | WorkManager | **Server** (EventBridge Scheduler) |
| Zustand/Restock-Erkennung | `TrackerStore.recordInternal` | **Server** (global je Variante) |
| Historie (Speicher, Aufbewahrung) | SQLite 30 Tage | **Server**; App hält nur Cache |
| Abos je Nutzer, Pausieren | Tabelle `watches` | **Server** (`SUBS`); App spiegelt |
| Push versenden | lokal `NotificationManager` | **Server** (Outbox → FCM) |
| Push anzeigen, Kanal, Berechtigung | App | **App** (FCM-SDK + bestehender Kanal `restock`) |
| Katalog für Auswahl | live aus Shop | **Server** (`GET /v1/catalog`) |
| Eigenen Produktlink hinzufügen | App parst sofort | App sendet Link, **Server** validiert und nimmt Familie auf |
| Farbmuster (Swatch) | App (`BitmapFactory`) | **App**, wie bisher aus `colorUrl` (Server liefert nur URL) |
| Diagramm, Statusanzeige, Design | App | **App** |
| Login, Token-Registrierung | – | **App** (Cognito, FCM-Token) |
| Intervall-Einstellung | App | **entfällt** (fest 10 min, Server liefert Wert) |
| Nur-WLAN | App | **entfällt** (App lädt nur JSON im KB-Bereich) |
| „Jetzt prüfen“ | startet Shop-Abruf | wird **„Aktualisieren“** = Server-Daten neu laden, **kein** Shop-Abruf |

---

## 5. Zielarchitektur

```
EventBridge Scheduler ── cron(0/10 * * * ? *) ──► Lambda "poller" (512 MiB, Timeout 300 s)
                                                    │  1 Request je Familie, Pause p
                                                    ├──► eu.store.bambulab.com
                                                    ├──► DynamoDB "filament-tracker"
                                                    └──► FCM HTTP v1 (Outbox abarbeiten)
Android-App ── HTTPS + Bearer (Cognito Access Token) ──► Lambda Function URL "api" (256–512 MiB)
                                                    └──► DynamoDB (Lesen, Abos, Geräte)
Android-App ◄── FCM-Push (sichtbare Notification) ── Google
Cognito User Pool (Managed Login, Invite-only)   SSM Parameter Store (FCM Service Account)
```

Isolation API ↔ Polling:

- Die API ruft **nie** den Shop ab und startet **nie** den Poller. Anonyme oder fehlerhafte
  Requests können also keine Shop-Last erzeugen.
- Der Poller hat **keine** Function URL; nur EventBridge Scheduler darf ihn aufrufen.
- Poller-Überlappung wird durch eine Lease-Sperre in DynamoDB verhindert (`LOCK/POLLER`,
  bedingtes Schreiben, Ablauf 9 min). Zusätzlich: Lambda-Async-Retries 0, Scheduler-Retry max. 1,
  max. Event-Alter 300 s. Reserved Concurrency 1 für den Poller nur, wenn das Kontolimit es erlaubt
  (kontospezifisch prüfen).
- Beide nutzen dieselbe Tabelle. Der Poller schreibt gepaced mit SDK-Retry; die API liest
  überwiegend. Bei Engpässen wäre eine zweite Tabelle möglich (Summe weiter ≤ 25 RCU/WCU).

Region: `eu-central-1` (Frankfurt), nah am Shop, Daten in der EU.

Lambda-Timeout: AWS erlaubt für Standard-Event-Funktionen laut aktueller Doku bis 1.800 s; das ist
hier **nicht** maßgeblich. Eigener Poller-Timeout **300 s** (deutlich < 600 s Taktabstand),
Kostenziel **mittlere Laufzeit < 120 s, p95 < 150 s** End-to-End je Lauf.

Deployment: AWS SAM (CloudFormation). SAM benötigt einen kleinen S3-Artefakt-Bucket (wenige MB,
Lifecycle-Regel löscht alte Versionen) – **Cent-Kosten möglich, in die Kostenbilanz aufnehmen**.
Alternative ohne S3: Terraform/OpenTofu mit direktem Zip-Upload und lokalem State.

---

## 6. Datenmodell (DynamoDB)

Eine Tabelle `filament-tracker`, Schlüssel `pk` (String), `sk` (String), TTL-Attribut `expiresAt`,
PROVISIONED 10 RCU / 10 WCU, kein GSI, kein Scan in Laufzeitpfaden, Löschschutz an.

| pk | sk | Inhalt | Schreiber |
| --- | --- | --- | --- |
| `FAMILIES` | `<slug>` | name, material, source (`quick`/`custom`), active, addedBy, addedAt | Seed, API |
| `FAM#<slug>` | `STATE` | `lastPollAt`, `lastOkAt`, `lastError`, `variants`: Map `id → {label, colorUrl, a, q, k, missing, changedAt}`, `version` | Poller (nur bei Änderung) |
| `FAM#<slug>` | `DAY#<yyyy-mm-dd>` | Attribute `s000`…`s143` (1 Zeichen: `O` ok, `E` Fehler), `expiresAt` | Poller (jeder Lauf) |
| `VAR#<id>` | `EV#<slotStartMillis>` | `a` (bool/null), `q`, `kind` (`change`/`missing`/`snapshot`), `err?`, `expiresAt` | Poller |
| `SUBS` | `U#<sub>#V#<variantId>` | slug, enabled, createdAt, `lastAlertAt` | API, Poller |
| `DEVS` | `U#<sub>#D#<installationId>` | `registration {kind: "fcm_token" \| "fid", value}`, appVersion, updatedAt, failCount | API, Poller |
| `OUTBOX` | `<slot>#<variantId>#<sub>#<installationId>` | title, body, observedAt, attempts, nextAttemptAt, `expiresAt` | Poller |
| `LOCK` | `POLLER` | owner, leaseUntil | Poller |

Erläuterungen:

- `a` = zuletzt gemeldete Verfügbarkeit, `k` = **letzter bestätigter** Zustand (nur von
  erfolgreichen Messungen gesetzt, nie von Fehlern/fehlenden Varianten) – entspricht dem heutigen
  `previous` ([TrackerStore.kt L183-188](../app/src/main/java/de/filamenttracker/data/TrackerStore.kt#L183-L188)).
- `SUBS`/`DEVS` als **eine Partition** ist bewusst für ≤ ~10 Nutzer ausgelegt: ein Query liefert alle
  Abos/Geräte. Bei mehr Nutzern umstellen auf `VAR#<id>/SUB#<user>`.
- `registration.kind` deckt den laufenden Übergang FCM-Token → Firebase Installation ID (FID) ab;
  versendet wird zunächst mit dem stabilen Registrierungs-Token.
- TTL löscht erst nach Tagen (eventual). **Jede Abfrage filtert zusätzlich nach Zeit.**
- **Snapshot-Ereignisse:** Je Familie wird einmal täglich (Familie i im Slot i, also über den Tag
  verteilt) für jede Variante ein `snapshot`-Event geschrieben. Damit ist der Anfangszustand eines
  Diagrammbereichs immer aus höchstens einen Tag älteren Daten rekonstruierbar, auch wenn TTL
  ältere Änderungen gelöscht hat.
- Slot-Index = `floor((scheduledTime − Tagesbeginn UTC) / 600 s)`, `scheduledTime` aus dem
  Scheduler-Input (`<aws.scheduler.scheduled-time>`), nicht `now()`. Fehlende Slot-Attribute
  bedeuten „kein Lauf“.
- Größen beachten: Item-Kosten richten sich nach der tatsächlichen Größe (Attributnamen + Werte),
  auf 1 KiB (Schreiben) bzw. 4 KiB (Lesen) aufgerundet. Kurze Attributnamen verwenden; `STATE`-Items
  großer Familien (z.B. PLA Basic) können mehrere KiB groß sein und kosten entsprechend mehrere WCU.

---

## 7. Poller: Ablauf, Zustände, Lücken

Ein Lauf:

1. Lease `LOCK/POLLER` bedingt setzen (`attribute_not_exists OR leaseUntil < now`); sonst Abbruch mit Log.
2. `FAMILIES` (aktiv) laden; Reihenfolge stabil.
3. Je Familie **sequenziell**:
   1. `GET https://eu.store.bambulab.com/de/products/<slug>?skr=yes` mit den bestehenden
      Headern/Limits ([ShopClient.kt L144-172](../app/src/main/java/de/filamenttracker/data/ShopClient.kt#L144-L172)),
      Timeout 20 s, kein Retry innerhalb des Laufs.
   2. Parsen mit `ShopParser` aus `:shared`.
   3. Fehler (HTTP, Parse, Timeout): Slot `E`, `lastError` setzen, **keine** Variantenänderung,
      **kein** „ausverkauft“.
   4. Erfolg: mit `STATE` vergleichen (strongly consistent gelesen):
      - neue Variante → in `STATE` aufnehmen, `k = null`, Event `change` (kein Alarm);
      - Variante fehlt im Shop → `missing = true`, Event `missing`, `k` unverändert;
      - `a`/`q` geändert → Event `change`;
      - **Restock:** `available == true && k == false` → Restock-Ereignis (siehe 8);
      - danach `k` = aktueller bestätigter Wert.
   5. Schreiben: Events (BatchWriteItem, `UnprocessedItems` mit Backoff wiederholen), `STATE` nur
      bei Änderung (bedingtes Update auf `version`), Slot `O`, ggf. Snapshot.
   6. Pause p (Startwert 1,5 s; aus Phase 0 ableiten).
4. Für Restocks: `SUBS` und `DEVS` laden, Outbox-Einträge schreiben (siehe 8).
5. Outbox abarbeiten (auch offene Einträge früherer Läufe).
6. Lease freigeben; **eine** strukturierte Log-Zeile (Dauer, Familien ok/Fehler, Änderungen,
   Restocks, Push ok/Fehler); Custom-Metriken via Embedded Metric Format (≤ 5 Stück).

Kein Shop-Payload, keine Tokens, keine E-Mail-Adressen in Logs.

### Lücken und unbekannte Zustände

Rekonstruktion einer Varianten-Zeitreihe (Funktion in `:shared`, auf Server und in der App testbar):

| Slot der Familie | Variante | Ergebnis im Diagramm |
| --- | --- | --- |
| fehlt (kein Lauf, Server-Ausfall, Sparmodus) | – | Lücke, kein Punkt |
| `E` | – | Fehlerpunkt (rot), Lücke in der Linie |
| `O` | `missing` | Fehlerpunkt „Variante fehlt im Shop“ |
| `O` | Zustand aus letztem Event ≤ Slot | Messwert (0 = ausverkauft, n = Menge, ohne Menge = verfügbar) |
| `O` | kein Event vor dem Slot (noch nie gesehen) | Lücke |

Die API liefert das Ergebnis lauflängenkodiert (RLE); die App expandiert es in die bestehende
`Sample`-Liste. Damit bleibt `HistoryChart` fast unverändert; `maxGap` = 2 × 10 min = 20 min.
Die Statistik „X von Y Prüfungen verfügbar“ ([MainActivity.kt L489-494](../app/src/main/java/de/filamenttracker/MainActivity.kt#L489-L494))
funktioniert weiter, weil jeder `O`/`E`-Slot einer Messung entspricht.

---

## 8. Benachrichtigungen: Regeln, Outbox, FCM

### Regeln

1. Push **nur** beim Übergang **bestätigt ausverkauft → verfügbar** (`k == false`, jetzt `true`).
2. Kein Push beim Abonnieren eines bereits verfügbaren Filaments (Abweichung vom heutigen
   Verhalten, [Models.kt L35](../app/src/main/java/de/filamenttracker/data/Models.kt#L35); die App zeigt den Status sofort).
3. Kein Push für neu im Shop erschienene Varianten (`k == null`).
4. Fehler/fehlende Variante zwischen zwei Messungen setzen nichts zurück: verfügbar → Fehler →
   verfügbar ergibt **keinen** Push.
5. Pausierte Abos (`enabled = false`) erhalten keine Pushes; Fortsetzen erzeugt keinen Push.
6. Entprellung je Abo: kein zweiter Push für dieselbe Variante innerhalb von **30 min**
   (`lastAlertAt`), um Flattern zu dämpfen (Wert offen, siehe 14).
7. Jeder Nutzer wird getrennt benachrichtigt; ein Nutzer sieht nur eigene Abos und Geräte.

### Outbox (mindestens einmal, nicht genau einmal)

- Schlüssel deterministisch aus Slot, Variante, Nutzer, Gerät → `PutItem` mit
  `attribute_not_exists(sk)`. Ein wiederholter Lauf für denselben Slot erzeugt **keine** zweite Meldung.
- Abarbeitung: Query `OUTBOX`, `nextAttemptAt ≤ now`, `expiresAt > now`.
  - Erfolg (von FCM angenommen): Eintrag löschen, `SUBS.lastAlertAt` setzen.
  - `UNREGISTERED` / 404 / ungültiges Token: Gerät löschen, Eintrag löschen.
  - 429 / 5xx / Netzwerk: `attempts + 1`, Backoff (1, 2, 5 min), nächster Lauf.
  - Älter als **30 min** ab Erkennung: verwerfen und zählen (veraltete Meldung).
- Ein Absturz zwischen FCM-Annahme und Löschen kann zu einem Duplikat führen. Am Gerät ersetzt
  der Android-Notification-`tag = variantId` die vorherige Meldung, daher kein doppelter Eintrag.
- **FCM-Annahme ist keine Zustellung.** Force-Stop, Offline, fehlende Berechtigung oder ein Gerät
  ohne Google Play Services verhindern die Zustellung; das wird dokumentiert, nicht garantiert.

### FCM-Nachricht (versionsneutral, stabile API)

- HTTP v1 `POST https://fcm.googleapis.com/v1/projects/<projekt>/messages:send`,
  OAuth2-Token aus dem Service Account (bis Ablauf gecacht).
- `android.priority = HIGH`, **sichtbare** `notification` + `data` (`variantId`, `url`, `observedAt`).
  Hohe Priorität nur für sichtbare Alerts, keine stillen Sync-Pushes.
- `android.ttl = "900s"` (15 min). Die Standard-TTL von FCM beträgt 4 Wochen – für Restocks falsch.
- `android.notification`: `channel_id = "restock"`, `tag = <variantId>`, Icon `ic_notification`.
- Text ohne falsche Garantie, z.B. Titel „PLA Basic verfügbar“, Text
  „Jade-Weiß · Spule · 1 kg – um 14:20 als verfügbar erkannt. Antippen öffnet den Shop.“
  Auch eine kurze TTL garantiert nicht, dass beim Lesen noch Bestand da ist; die App prüft den
  Status beim Öffnen erneut.
- Die FCM-API v2 bzw. `AndroidConfigV2` ist aktuell Preview/EAP und wird **nicht** vorausgesetzt.
- Keine Ausverkauft-Pushes zum Entfernen alter Meldungen. Stattdessen entfernt die App beim
  Öffnen Meldungen (`cancel(tag, 0)`) für Varianten, die laut Server nicht mehr verfügbar sind.

---

## 9. API und Authentifizierung

### Endpunkte (eine Lambda, Routing im Handler)

| Methode & Pfad | Zweck | Antwort/Grenzen |
| --- | --- | --- |
| `GET /v1/catalog` | Familien, Varianten (Label, colorUrl), aktueller Zustand, `pollIntervalMinutes`, `lastPollAt` | ETag/`version`, 304 bei unverändert |
| `GET /v1/me/subscriptions` | eigene Abos | – |
| `PUT /v1/me/subscriptions/{variantId}` | abonnieren / pausieren (`enabled`) | max. 100 Abos je Nutzer |
| `DELETE /v1/me/subscriptions/{variantId}` | Abo entfernen (Historie bleibt global) | – |
| `PUT /v1/me/devices/{installationId}` | `{kind, value, appVersion}` registrieren/aktualisieren | max. 5 Geräte je Nutzer |
| `DELETE /v1/me/devices/{installationId}` | Abmelden | – |
| `GET /v1/history?variants=…&hours=720` | RLE-Reihen je Variante | max. 30 Varianten, max. 720 h |
| `POST /v1/families` | eigenen EU-Produktlink vorschlagen | Validierung mit `ShopParser.slug`, max. 40 Familien gesamt, Aufnahme beim nächsten Poll |

Eingaben strikt prüfen (Varianten-ID numerisch, Slug-Regex aus
[ShopClient.kt L17-42](../app/src/main/java/de/filamenttracker/data/ShopClient.kt#L17-L42)),
Antworten gzip, kein CORS.

### Authentifizierung – Baseline

**Function URL `AuthType NONE` + Prüfung des Cognito-Access-Tokens im Handler**
(Signatur über gecachte JWKS, `iss`, `client_id`, `token_use = access`, `exp`) mit einer
etablierten JWT-Bibliothek (z.B. Nimbus JOSE+JWT). Nutzer-ID = `sub`.

- Ressourcenrichtlinie: Die öffentliche Freigabe braucht seit Oktober 2025 **beide** Rechte:
  `lambda:InvokeFunctionUrl` und `lambda:InvokeFunction` (letzteres mit Bedingung
  `lambda:InvokedViaFunctionUrl = true`).
- Bewusster Kompromiss: Auch anonyme, abgelehnte Requests zählen als Lambda-Aufruf;
  Reserved Concurrency begrenzt nur parallele, nicht monatliche Aufrufe. Gegenmaßnahmen:
  Ablehnung in wenigen Millisekunden vor jedem DB-Zugriff, kleine Speichergröße, Metrik
  „401-Rate“ mit Alarm, URL nicht veröffentlichen.
- Härtungsoption für später: `AWS_IAM` + Cognito Identity Pool (temporäre Credentials, SigV4).
  Verhindert anonyme Ausführung, kostet aber Client-Komplexität (SigV4-Signierung,
  Credential-Refresh) und erfordert sauberes Mapping User-Pool-`sub` ↔ Identity-ID.
- Keine langfristigen IAM-Schlüssel in der APK.

### Cognito

- User Pool Lite oder Essentials (10.000 MAU frei; Plus nicht). Identity Pool nur bei der Härtungsoption.
- `AllowAdminCreateUserOnly = true`; der Admin legt ≤ 5 Nutzer an. Kein SMS, kein SMS-MFA.
- E-Mail: Cognito-Standardversand reicht für Einladungen/Passwort-Reset (niedriges Tageslimit);
  SES nur bei Bedarf.
- App-Login über Managed Login (Cognito-Prefix-Domain, keine eigene Domain) mit
  Authorization Code + PKCE (z.B. AppAuth-Android). Refresh-Token im privaten App-Speicher
  (Backup ist bereits deaktiviert, [AndroidManifest.xml L9-10](../app/src/main/AndroidManifest.xml#L9-L10)).

---

## 10. Kapazität und Kosten mit Formeln

Bezeichnungen: F = Familien je Lauf, V = Varianten gesamt, R = Läufe je Monat
(30 Tage: **R = 4.320**, 31 Tage: 4.464), M = Lambda-Speicher in GB,
T = gemessene mittlere End-to-End-Laufzeit eines Poller-Laufs in s.

### 10.1 Requests und Aufrufe

| Posten | Formel | Wert (F = 25, 30 Tage) | Kontingent |
| --- | --- | ---: | --- |
| Scheduler-Aufrufe | 144 × Tage | 4.320 | 14 Mio./Monat frei |
| Poller-Lambda-Aufrufe | R | 4.320 | 1 Mio. Requests frei (gemeinsam mit API) |
| Shop-Requests | F × R | 108.000 | Rate-Limit des Shops (unbekannt) |
| Eingehende Daten | F × R × ~0,25 MB | ≈ 27 GB | kein NAT, damit kein Datenverarbeitungsposten |
| API-Aufrufe (5 Nutzer) | Nutzer × Öffnungen/Tag × Requests × 30 | 5 × 20 × 5 × 30 = 15.000 | ≪ 1 Mio. |

Wenige Aufrufe bedeuten **nicht** automatisch kostenlos: Maßgeblich ist die Laufzeit (10.2).

### 10.2 Lambda GB-Sekunden (knappster Posten)

`GB-s/Monat = M × T × R`. Mit M = 0,5 (512 MiB) und R = 4.320: **GB-s = 2.160 × T**.

| T (mittlere Laufzeit) | GB-s / Monat | Anteil an 400.000 |
| ---: | ---: | ---: |
| 10 s | 21.600 | 5 % |
| 30 s | 64.800 | 16 % |
| 60 s | 129.600 | 32 % |
| 120 s | 259.200 | 65 % |
| ≈ 185 s | ≈ 400.000 | **100 % – nur Poller, API/Push noch nicht abgezogen** |
| 300 s | 648.000 | 162 % |

Modell für T: `T ≈ T0 + F × (t_fetch + t_parse + p) + T_db + T_push`
(T0 = Kaltstart JVM + Initialisierung, p = Pause, T_db inklusive bewusstem DynamoDB-Pacing
und Retries – die Wartezeit wird mitbezahlt).

| Szenario (Annahme T0 + T_db + T_push = 6 s, t_fetch + t_parse = 1,5 s) | T | GB-s / Monat |
| --- | ---: | ---: |
| F = 10 (Sparmodus), p = 3 s | 51 s | 110.160 |
| F = 25, p = 1 s | 68,5 s | 147.960 |
| F = 25, p = 1,5 s | 81 s | 174.960 |
| F = 25, p = 3 s | 118,5 s | 255.960 |
| F = 40 (mit eigenen Links), p = 1,5 s | 126 s | 272.160 |

API-Lambda zusätzlich: 15.000 × 0,5 GB × ~1,5 s (inklusive Kaltstart) ≈ 11.250 GB-s.

**Budgetregel:** gemessene mittlere Poller-Laufzeit **< 120 s** und p95 < 150 s bei 512 MiB;
Summe Poller + API ≤ 70 % von 400.000 GB-s. Sonst in dieser Reihenfolge: p verkleinern (wenn der
Shop es zulässt), M auf 384/256 MiB testen, Sparmodus aktivieren. V beeinflusst T kaum (nur Parse-
und DB-Zeit).

### 10.3 DynamoDB Speicher und Kapazität

Kontingent: 25 RCU + 25 WCU + 25 GB (PROVISIONED, Summe über **alle** Tabellen und GSIs;
laut Seite je Region/Payer – kontospezifisch prüfen). On-Demand-Requests sind **nicht** frei.
Geplant: 10 RCU / 10 WCU, Rest als Reserve. Kein Auto-Scaling.
1 WCU = ein Schreibvorgang/s bis 1 KiB (größer: je KiB aufgerundet); 1 RCU = ein strongly
consistent Lesevorgang/s bis 4 KiB (eventually consistent: halb). Transaktionen kosten doppelt
und werden hier nicht verwendet.

**Verworfene Variante A – dichte Samples** (`Items = 144 × V × Tage`, Speicher = Items × Itembytes,
hier 1 KiB/Item inklusive Overhead, dezimale GB):

| V | Items / 30 Tage | GB bei 90 Tagen | GB bei 365 Tagen | Writes je Lauf | Items für ein 30-Tage-Diagramm je Variante |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 100 | 432.000 | 1,327 | 5,382 | 100 | 4.320 |
| 500 | 2.160.000 | 6,636 | 26,911 | 500 | 4.320 |
| 1000 | 4.320.000 | 13,271 | 53,821 | 1.000 | 4.320 |

Bei 10 WCU dauern 1.000 Writes ≥ 100 s je Lauf (bezahlte Lambda-Zeit), ein 30-Tage-Diagramm für
10 Varianten liest ~43.000 Items, und ab V = 500 und 365 Tagen wird die 25-GB-Grenze überschritten.

**Baseline B – Änderungen + Slots.** Annahmen: c = 2 Änderungen je Variante und Tag,
Event ~150 B, Snapshot ~120 B, Slot-Item ~1,2 KB, `STATE` ~120 B je Variante, D = 35 Tage:

| Posten | Formel | V = 100 | V = 500 | V = 1000 |
| --- | --- | ---: | ---: | ---: |
| Änderungs-Events (Speicher) | V × c × D × 150 B | 1,05 MB | 5,25 MB | 10,5 MB |
| Snapshots (Speicher) | V × D × 120 B | 0,42 MB | 2,1 MB | 4,2 MB |
| Slot-Items (Speicher) | F × D × 1,2 KB | ≈ 1 MB | ≈ 1 MB | ≈ 1 MB |
| `STATE` gesamt | V × 120 B | 12 KB | 60 KB | 120 KB |
| WCU je Lauf (Spitze) | F + V/F (Snapshot) + V×c/144 + ~3 × ⌈STATE-Item / 1 KiB⌉ | ≈ 34 | ≈ 61 | ≈ 94 |
| RCU je Lauf (`STATE`, strongly) | Σ ⌈Item / 4 KiB⌉ | ≈ 25 | ≈ 35 | ≈ 45 |

Bei 10 WCU/RCU entspricht das einigen Sekunden gedrosselten Zugriffs je Lauf (Burst-Kapazität hilft,
trotzdem in T_db einrechnen). Speicher bleibt auch bei 365 Tagen im Bereich weniger 10 MB.
Annahme c muss in Phase 0/2 gemessen werden; selbst c = 144 (jede Messung ändert sich) entspräche
nur Variante A ohne Slots.

Lesen beim App-Öffnen (Nutzer mit 10 Varianten in 4 Familien, 30 Tage, eventually consistent):
Slots 4 × ~36 KB ≈ 18 RCU, Events 10 × ~14 KB ≈ 20 RCU, also **≈ 40 RCU einmalig** – wenige
Sekunden bei 10 RCU, mit Burst praktisch sofort. Immer per Query über einen Schlüsselbereich, nie
BatchGet vieler Einzel-Items (Rundung je Item) und nie per Scan.

### 10.4 Weitere Posten

| Dienst | Nutzung | Hinweis |
| --- | --- | --- |
| Cognito | ≤ 5 MAU | Lite/Essentials frei bis 10.000 MAU; kein SMS |
| SSM Parameter Store | 1 SecureString ≤ 4 KB (Standard-Tier, AWS-managed KMS-Key) | gratis bei Standard-Throughput; KMS-Aufrufe separat prüfen, nur beim Kaltstart laden und cachen |
| CloudWatch | Standardmetriken, ≤ 5 Custom-Metriken, 1–2 Alarme | Logs 14 Tage, eine Zeile je Lauf; Kontingente prüfen |
| FCM | wenige Pushes/Monat | kostenlos (auch Spark-Plan), Google-Infrastruktur erforderlich |
| S3 (SAM-Artefakte) | wenige MB | Cent-Bereich möglich, Lifecycle-Regel |
| Datenausgang | API-Antworten im KB-Bereich | kontospezifisch prüfen |
| Budget-Alarm | AWS Budgets | Warnung, **keine harte Ausgabensperre** |

Konto: Nicht auf Free-Plan-Guthaben stützen (FAQ nennt teils 6, teils 12 Monate). Ziel ist, dauerhaft
innerhalb der **Always-Free**-Kontingente zu bleiben. Nach Ablauf des Free Account Plans ist ein
Upgrade auf den Paid Plan nötig (sonst Sperrung); das bedeutet nicht automatisch Kosten.

---

## 11. Änderungen in der Android-App

| Stelle | Änderung |
| --- | --- |
| [settings.gradle.kts](../settings.gradle.kts) | Module `:shared` (Kotlin/JVM) und `:server` aufnehmen |
| [ShopClient.kt L16-121](../app/src/main/java/de/filamenttracker/data/ShopClient.kt#L16-L121), [Models.kt](../app/src/main/java/de/filamenttracker/data/Models.kt) | `ShopParser`, `ShopVariant`, `Sample`, `FilamentFamily`, Restock-Regel, Slot-/RLE-Logik nach `:shared`; `ShopClient` bleibt nur für Swatch-Downloads in der App |
| [app/build.gradle.kts](../app/build.gradle.kts) | Firebase BoM + `firebase-messaging` (stabile Version bei Umsetzung prüfen), Google-Services-Plugin, AppAuth. **Kein** Capacitor – die App ist nativ, daher direkt das Firebase-Android-SDK |
| [AndroidManifest.xml](../app/src/main/AndroidManifest.xml) | `FirebaseMessagingService`, Meta-Daten für Standardkanal `restock` und Standard-Icon; Redirect-Activity für OAuth |
| neu `ApiClient` (OkHttp ist vorhanden) | Bearer-Token, Refresh, gzip, Endpunkte aus Abschnitt 9 |
| neu `PushService` | `onNewToken` → `PUT /v1/me/devices/{installationId}`; `onMessageReceived` (Vordergrund) → `StockNotifications.post` |
| [Tracking.kt L106-153](../app/src/main/java/de/filamenttracker/Tracking.kt#L106-L153) | Kanal bleibt; Antippen eines Server-Pushs öffnet die App mit Extras `variantId`/`url`, die App öffnet den Shop wie heute |
| [Tracking.kt L156-288](../app/src/main/java/de/filamenttracker/Tracking.kt#L156-L288), [L83-104](../app/src/main/java/de/filamenttracker/Tracking.kt#L83-L104) | `TrackingEngine`, `TrackingScheduler`, `StockWorker`, `ScheduleSettings` entfernen (nach der Migrationsphase) |
| [TrackerStore.kt](../app/src/main/java/de/filamenttracker/data/TrackerStore.kt) | wird Cache: `watches` = Spiegel der Abos, `samples` = Cache der Server-Historie (beim Sync je Variante ersetzt); `previous`/`pending` entfallen; Schema 3 mit Migration |
| [TrackerViewModel.kt](../app/src/main/java/de/filamenttracker/TrackerViewModel.kt) | Sync beim Start/Wiedereintritt; `load` → Katalog vom Server; `select/toggle/remove` → API; `refresh` = Server neu laden |
| [MainActivity.kt L290-358](../app/src/main/java/de/filamenttracker/MainActivity.kt#L290-L358) | Intervall- und WLAN-Einstellung entfernen; Anzeige „Server zuletzt geprüft um …“; Login/Logout |
| [MainActivity.kt L238-252](../app/src/main/java/de/filamenttracker/MainActivity.kt#L238-L252) | Entfernen-Dialog: Historie bleibt auf dem Server |
| [MainActivity.kt L529-567](../app/src/main/java/de/filamenttracker/MainActivity.kt#L529-L567) | Picker aus dem Katalog; eigener Link → `POST /v1/families` |
| [Components.kt L133-134](../app/src/main/java/de/filamenttracker/Components.kt#L133-L134) | `intervalMinutes` = Serverwert (10) |
| [NetworkSettings.kt](../app/src/main/java/de/filamenttracker/NetworkSettings.kt) | entfällt nach der Migration |
| [README.md](../README.md) | L4, L19-25, L28, L39-110, L189-215, L217-221 (Datenschutz: Server speichert E-Mail, Abos, FCM-Token; der Shop sieht die AWS-IP statt der Nutzer-IP) |

Zugangsdaten: `google-services.json` enthält keine Server-Secrets, gehört aber nicht in ein
öffentliches Repo. Die Service-Account-JSON gehört **niemals** in Repo, APK oder Logs
(später optional keyless per Workload Identity Federation).

---

## 12. Umsetzungsphasen mit Akzeptanzkriterien

### Phase 0 – Messen und Konto (Spike, kein Produktivcode)

- [ ] Shop-Abruf aus Lambda in `eu-central-1`: alle 25 Familien, mehrere Läufe, HTTP-Status,
      Antwortzeit, Blockierungen/Captcha.
- [ ] Rate-Limit: kleinste sichere Pause p ermitteln.
- [ ] V gesamt zählen; Größe der `STATE`-Items je Familie; Änderungsrate c schätzen.
- [ ] Mittlere und p95-Laufzeit bei 512 und 256 MiB, Speicher-Peak.
- [ ] Konto: Plan-Typ und Always-Free-Kontingente prüfen, Budget-Alarm anlegen, Concurrency-Limit ansehen.
- **Akzeptanz:** dokumentierte Messwerte; Hochrechnung GB-s < 60 % von 400.000; kein Blocking
  über 24 h. Bei Blocking: Konzept stoppen und neu bewerten.

### Phase 1 – Modul `:shared`

- [ ] Parser und Modelle verschieben, App nutzt `:shared`.
- **Akzeptanz:** `./gradlew :app:testDebugUnitTest :shared:test` grün, App-Verhalten unverändert.

### Phase 2 – Poller + Historie (ohne Nutzer)

- [ ] SAM-Stack: Tabelle, Poller, Scheduler, Log-Gruppe, IAM (Least Privilege).
- [ ] Zustandsvergleich, Events, Snapshots, Slots, Lease.
- **Akzeptanz (Unit):** tabellengetriebene Tests für alle Übergänge aus Abschnitt 7 und 8 inklusive
  Fehler, fehlender Variante, neuer Variante, Wiederauftauchen; Slot-Index aus `scheduledTime`;
  Rekonstruktion/RLE liefert in Server und App identische Ergebnisse.
- **Akzeptanz (Integration, DynamoDB Local):** doppelter Lauf für denselben Slot erzeugt keine
  doppelten Events; von zwei parallelen Läufen bricht einer ab; `UnprocessedItems` werden wiederholt.
- **Akzeptanz (Betrieb):** 48 h Laufzeit, ≥ 99 % der Slots `O`, gemessene mittlere T < 120 s.

### Phase 3 – API + Cognito

- [ ] Function URL, Ressourcenrichtlinie (beide Rechte), JWT-Prüfung, Endpunkte, Limits.
- **Akzeptanz:** Tests lehnen ab: kein Token, abgelaufen, falsche Signatur, falscher `iss`,
  falsche `client_id`, `token_use = id`. Nutzer A sieht/ändert keine Abos/Geräte von Nutzer B.
  `history` für 10 Varianten/30 Tage < 100 KB gzip und < 2 s bei warmer Lambda.

### Phase 4 – Outbox + FCM

- [ ] Service Account in SSM, Token-Cache, Senden, Fehlerbehandlung.
- **Akzeptanz:** Restock → genau ein Outbox-Eintrag je Abo × Gerät; pausiertes Abo → keiner;
  verfügbar → Fehler → verfügbar → keiner; 429/5xx → erneuter Versuch im nächsten Lauf;
  `UNREGISTERED` → Gerät gelöscht; Eintrag > 30 min → verworfen; Nachricht enthält
  `ttl = 900s`, `priority = HIGH`, `tag = variantId` und die Erkennungszeit im Text.

### Phase 5 – App-Integration

- [ ] Login, Geräte-Registrierung, Katalog, Abos, Historie vom Server, Push-Anzeige, Tap-Verhalten.
- **Akzeptanz (Robolectric/Compose):** bestehende Diagrammtests mit Server-Daten; Tap auf Push
  öffnet die Variante; Meldung einer ausverkauften Variante wird beim Öffnen entfernt.
- **Akzeptanz (Gerät):** Doze erzwingen (`adb shell dumpsys deviceidle force-idle`), Restock
  simulieren (Test-Endpunkt nur in einer Dev-Stage oder manueller Outbox-Eintrag) → sichtbare
  Meldung kurz nach Versand; Berechtigung verweigert → keine Meldung, App zeigt Hinweis;
  App force-stopped → keine Zustellung (dokumentiert, kein Fehler).

### Phase 6 – Migration und Aufräumen

1. App-Version mit Server-Modus ausliefern, lokaler Modus noch vorhanden (Schalter).
2. Beim ersten Login: lokale `watches` als Abos hochladen (`enabled` übernehmen). Lokale Historie
   wird **nicht** hochgeladen; sie bleibt bis zur Ablösung sichtbar, danach ersetzt der Server-Cache sie.
3. Sobald das Gerät registriert ist: lokale Meldungen abschalten, damit kein doppelter Alarm entsteht.
4. Nach stabilem Server-Betrieb (≥ 1 Woche ohne Ausfall): lokalen Worker abbestellen
   (`cancelUniqueWork("stock-periodic")`), Code und Einstellungen entfernen, Schema 3.
5. README und Tests aktualisieren (`TrackingSchedulerTest`, `WifiNetworkPolicyTest` entfallen bzw.
   werden ersetzt; `TrackerStoreTest`, `StockNotificationsTest`, `MainActivityTest` anpassen).
- **Akzeptanz:** Upgrade von Schema 2 ohne Absturz, Abos vollständig übertragen, kein doppelter
  Alarm (lokal + Server) während der Übergangsphase.

### Phase 7 – Betrieb

- Alarme: Poller-Fehler in 3 aufeinanderfolgenden Läufen, Anteil `E`-Slots > 20 % in 1 h,
  Laufzeit > 150 s, hohe 401-Rate. Monatlich Cost Explorer und GB-s prüfen.
- Runbook: Parser-Bruch (alle Slots `E`) → `:shared` anpassen und deployen;
  FCM-Service-Account rotieren; Nutzer anlegen/entfernen.

---

## 13. Risiken

| Risiko | Auswirkung | Gegenmaßnahme |
| --- | --- | --- |
| Shop blockiert/drosselt AWS-IPs | kein Tracking | Phase 0; Pause; Sparmodus; ehrlicher User-Agent |
| Shop-Format ändert sich | alle Slots `E`, aber keine falschen Alarme | Fehler ≠ ausverkauft; Alarm; Parser-Tests in `:shared` |
| Lambda-Laufzeit wächst (mehr Familien, langsamer Shop) | Free Tier überschritten | Budgetregel 10.2, Limit 40 Familien, Alarm auf Laufzeit |
| JVM-Kaltstart der API | 2–5 s beim App-Öffnen | App zeigt sofort den Cache und aktualisiert danach; schlanke Abhängigkeiten |
| Push nicht zugestellt | Restock verpasst | dokumentieren; App zeigt den Status beim Öffnen; kurze TTL |
| Bestandsrennen | Push, aber Ware schon wieder weg | Erkennungszeit im Text, keine Garantie |
| Öffentliche Function URL | Kosten durch anonyme Aufrufe | schnelle Ablehnung, Alarm, Härtungsoption IAM |
| Preisänderung / Ende des Free Plans | Kosten | Budget-Alarm; Konzept stützt sich nur auf Always-Free |
| Gerät ohne Google Play Services | kein Push | offene Frage; Alternative ntfy/UnifiedPush |

---

## 14. Offene Fragen

1. **Erstmeldung beim Abonnieren** eines bereits verfügbaren Filaments: Das Konzept sagt nein. Gewünscht?
2. **Aufbewahrung:** 35 Tage (Diagramm bis 30 Tage) oder länger? Bei Baseline B kostet auch ein Jahr nur MB.
3. **Entprellung:** 30 min je Abo passend, oder ganz ohne?
4. **Haben alle Geräte Google Play Services?** Sonst ist eine Alternative zu FCM nötig.
5. **Lokaler Modus als Fallback** dauerhaft behalten oder nach der Migration entfernen (Konzept: entfernen)?
6. **Eigene Produktlinks:** dürfen alle Nutzer Familien hinzufügen oder nur der Admin?
7. **„Jetzt prüfen“:** Reicht „Server-Daten neu laden“, oder wird ein gedrosselter Sofort-Abruf
   gewünscht (z.B. max. 1 je 5 min global)? Das würde die strikte API/Poller-Trennung aufweichen.
8. **IaC-Werkzeug:** SAM (S3-Artefakt-Bucket) oder Terraform/OpenTofu (lokaler State, kein S3)?
9. **Verteilung der App:** weiter Debug-APK per Sideload? (FCM funktioniert damit; Firebase-Projekt
   und `google-services.json` werden benötigt.)
10. Messwerte aus Phase 0 (V, c, t_fetch, p, T) – danach alle Kostentabellen aktualisieren.

---

## 15. Quellen

Abgerufen am 29.12.2026; vor der Umsetzung erneut prüfen.

- AWS Free Tier FAQ: <https://aws.amazon.com/free/free-tier-faqs/>
- AWS Lambda Preise: <https://aws.amazon.com/lambda/pricing/>
- Lambda Timeout: <https://docs.aws.amazon.com/lambda/latest/dg/configuration-timeout.html>
- Lambda Function URL vs. API Gateway: <https://docs.aws.amazon.com/lambda/latest/dg/furls-http-invoke-decision.html>
- Lambda Function URL Auth: <https://docs.aws.amazon.com/lambda/latest/dg/urls-auth.html>
- EventBridge Preise: <https://aws.amazon.com/eventbridge/pricing/>
- DynamoDB Preise: <https://aws.amazon.com/dynamodb/pricing/>
- DynamoDB TTL: <https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/TTL.html>
- API Gateway Preise: <https://aws.amazon.com/api-gateway/pricing/>
- Cognito Preise: <https://aws.amazon.com/cognito/pricing/>
- Cognito E-Mail: <https://docs.aws.amazon.com/cognito/latest/developerguide/user-pool-email.html>
- Systems Manager (Parameter Store) Preise: <https://aws.amazon.com/systems-manager/pricing/>
- CloudWatch Preise: <https://aws.amazon.com/cloudwatch/pricing/>
- Firebase Preise (Cloud Messaging): <https://firebase.google.com/pricing>
- FCM v2 API (Preview): <https://firebase.google.com/docs/cloud-messaging/send/v2-api>
- FCM Nachrichtenpriorität Android: <https://firebase.google.com/docs/cloud-messaging/android-message-priority>
- FCM Token-Verwaltung: <https://firebase.google.com/docs/cloud-messaging/manage-tokens>
- FCM Lebensdauer (TTL): <https://firebase.google.com/docs/cloud-messaging/customize-messages/setting-message-lifespan>
- Android Doze/Standby: <https://developer.android.com/training/monitoring-device-state/doze-standby>
