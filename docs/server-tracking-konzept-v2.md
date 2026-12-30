# Filament Tracker – serverseitige Prüfung und Android-Push

**Entscheidungsvorlage und Umsetzungsplan vom 29.12.2026**

Der Plan beschreibt den Ausgangszustand und die Entwurfsentscheidungen. Die Umsetzung liegt im Repository und ist noch nicht live. Für Einrichtung, Abnahme und Betrieb gilt die [Betriebsanleitung](server-betrieb.md).

Diese Fassung baut auf dem [ersten Entwurf](server-tracking-konzept.md) auf. Das Original bleibt zum Vergleich erhalten.

[Bewertung des ersten Plans](#2-ausgangslage-und-bewertung-des-ersten-plans) · [Aufgabenteilung](#3-zielarchitektur-und-aufgaben) · [Messdaten](#4-prüfung-und-speicherung) · [Push](#5-wann-und-wie-eine-meldung-ankommt) · [App-Sync](#6-konten-api-und-synchronisation) · [Kosten](#7-kapazität-und-kosten) · [Umbau](#8-umbau-in-umsetzbaren-schritten)

## 1. Empfehlung

**Ein gemeinsamer AWS-Dienst prüft den deutschen EU-Shop alle zehn Minuten.** Er speichert die Messungen unabhängig vom Handy. Android zeigt bei jedem Öffnen sofort den letzten lokalen Stand, gleicht alle ausgewählten Varianten ab und lädt fehlende Diagrammdaten nach. Das funktioniert auch dann, wenn das Handy über Nacht ausgeschaltet war. Während es ausgeschaltet ist, kann es keine Meldungen anzeigen.

**Zum Start sind 17 von 25 Familien vorgesehen** (11 PLA, 3 PETG und 3 TPU). Sie umfassten im Test 234 von 290 Varianten. Bei zehn Minuten Prüfabstand sind das 2.448 statt 3.600 Shop-Abrufe täglich. Der Admin kann jede Familie [direkt in AWS umschalten](#familien-in-aws-ein--und-ausschalten). Alle Varianten einer eingeschalteten Familie bekommen eine Historie, auch vor dem ersten Abo. Jeder Nutzer entscheidet getrennt, für welche Varianten er Meldungen möchte.

**0 € pro Monat sind unter den getroffenen Annahmen realistisch.** Im Rechenbeispiel mit fünf Nutzern und einer mittleren Prüfdauer von 30 Sekunden wären rund 21 % des Lambda-Freikontingents verbraucht, bei 90 Sekunden rund 55 %. Eine garantierte Kostensperre bietet diese Architektur nicht. Ein lokaler Testlauf über alle 25 Familien dauerte einschließlich Pausen 36,1 Sekunden. Die Laufzeit auf AWS ist noch offen. Es wurden weder ein AWS-Konto geprüft noch Ressourcen angelegt. Abschnitt 7 trennt Messwerte, Annahmen und Grenzen.

**Vom Nutzer bestätigt**

- Alle vorgesehenen Android-Geräte haben Google Play-Dienste. Für Push genügt Firebase Cloud Messaging (FCM).
- Eine Meldung gibt es ausschließlich beim bestätigten Wechsel **ausverkauft → verfügbar**. Auswahl, erster Abruf und Fortsetzen allein lösen keine Meldung aus.

Anna verfolgt beispielsweise PLA Basic Weiß und Schwarz, Ben nur Schwarz. Der Server lädt PLA Basic einmal. Wird Weiß wieder verfügbar, bekommt nur Anna eine Nachricht. Bei Schwarz bekommen beide eine. Pausiert Ben sein Abo, erhält nur Anna die Meldung. Änderungen des Kauflimits landen ausschließlich im Diagramm.

## 2. Ausgangslage und Bewertung des ersten Plans

[Tracking.kt](../app/src/main/java/de/filamenttracker/Tracking.kt) plant heute periodische Prüfungen mit 20, 30, 60 oder 120 Minuten. Die App gruppiert aktive Varianten bereits nach Produktfamilie. Pro Prüfung lädt sie nur die Familien mit mindestens einer aktiven Variante auf diesem Gerät. Das Öffnen einer Variantenliste löst heute einen separaten Abruf aus. Die 25 Einträge in der Schnellauswahl sind kein laufender Prüfauftrag. Bei Doze setzt Android die von WorkManager verwendeten Jobs aus. Das kleinste periodische Intervall beträgt ohnehin 15 Minuten. Ein kleineres Intervall im Einstellungsdialog würde das Problem also nicht lösen. Auch ein Server garantiert keine Push-Zustellung auf die Sekunde. Siehe [Android zu Doze](https://developer.android.com/training/monitoring-device-state/doze-standby) und [WorkManager-Intervalle](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work).

Der erste Entwurf trifft die wesentlichen Architekturentscheidungen gut. Gemeinsames Abrufen, Kotlin-Parser, Lambda, provisioniertes DynamoDB, Cognito und FCM passen zur App. Folgende Punkte ändern sich.

| Im ersten Plan | Empfehlung und Grund |
|---|---|
| Änderungen, tägliche Momentaufnahmen und Familienstatus getrennt rekonstruieren | Vollständige Messreihen pro Familie in kleinen komprimierten Tagesblöcken. Ein Block ist für sich lesbar. Keine künstliche Fortschreibung über Fehler oder fehlende Startwerte. |
| Zustand speichern, danach Versandaufträge erzeugen | Messung, aktueller Zustand und ggf. Versandauftrag gemeinsam festschreiben. Ein Absturz dazwischen könnte sonst die einzige Meldung verlieren. |
| Versand im Zehn-Minuten-Lauf mit Wiederholungen nach 1, 2 und 5 Minuten | Ein separater, minütlicher Versandprozess kann diese Fristen einhalten. Er lädt keine Shop-Seiten. |
| 30 Minuten Sperre nach einer Meldung | Gleiche Ereignisse deduplizieren. Einen echten zweiten Wechsel innerhalb von 30 Minuten melden. |
| Öffentliche Function URL mit Tokenprüfung erst im Handler | IAM-geschützte URL und zusätzliche Prüfung der Nutzeridentität. Mehr Client-Aufwand, dafür keine anonym auslösbare API-Lambda. |
| Bisheriges FCM-Registrierungstoken | Für die neue Integration gleich die [von Firebase empfohlene Installation-ID](https://firebase.google.com/docs/cloud-messaging/migrate/tokens-to-fids) verwenden. |
| Lokalen Worker noch eine Woche laufen lassen, WLAN-Schalter entfernen | Beide lokalen Prüfaufträge beim Umschalten stoppen. „Nur WLAN“ für die von der App steuerbaren Datenabrufe beibehalten. |

## 3. Zielarchitektur und Aufgaben

```text
EventBridge · alle 10 min → Lambda Prüfung ↔ EU-Shop
                                  ↓
Android ↔ Lambda API       ↔   DynamoDB
  ↕                               ↕
Cognito     EventBridge · 1 min → Lambda Versand → FCM → Android
```

Eine AWS-Region, vorzugsweise Frankfurt. Die drei Funktionen teilen sich ein kleines Serverprojekt mit getrennten Einstiegspunkten und IAM-Rollen. Ausschließlich die Prüfung ruft Produktseiten ab. Nur der Versand erhält die Google-Berechtigung. Die API hat weder diesen Zugriff noch das Recht, Prüfungen zu starten. Keine dauernd laufende VM, kein eigenes VPC mit NAT Gateway und kein zusätzlicher Push-Vermittler.

| Bereich | Auf dem Server | In der Android-App |
|---|---|---|
| Katalog und Shop | Familienliste, Abruf, Parser, Varianten-ID, Produktdetails, erlaubte Farbmuster-URL | Materialgruppen, Suche, Auswahl, Bilder vom erlaubten CDN, Farbwerte und Darstellung |
| Messung | Takt, Fehlerbehandlung, bestätigte Verfügbarkeit, Kauflimit, Zeitstempel | Letzten erfolgreichen Abruf, Fehler und veraltete Daten anzeigen |
| Nutzer | Getrennte Abos, Pausen, Geräte, Zugriffsprüfung | Login, Auswahl bearbeiten, Gerätemeldungen erlauben, ausloggen |
| Historie | Gemeinsame Messungen für 35 Tage, davon 30 abrufbar | SQLite-Cache, Bereiche 8 h / 24 h / 7 d / 30 d, Statistik, Tippen und Wischen |
| Meldungen | Wechsel feststellen, Empfänger ermitteln, FCM-Versand wiederholen | Kanal `restock`, Berechtigung, lokale Anzeige und Öffnen der konkreten Shop-Variante |
| Einstellungen | Zehn Minuten fest vorgegeben | Design bleibt lokal. „Jetzt prüfen“ wird „Aktualisieren“ und synchronisiert mit AWS. |

**Jedes Diagramm reicht bis zur letzten tatsächlich gespeicherten Prüfung seiner Familie.** Es wird beim Öffnen kein zusätzlicher Shop-Abruf ausgelöst. Ein Kaufangebot zwischen zwei Prüfungen kann unbemerkt verschwinden. Im Normalfall kommen zur Wartezeit bis zur nächsten Stichprobe noch Scheduler-, Verarbeitungs- und Zustellzeiten hinzu. Die App zeigt z. B. „Zuletzt erfolgreich geprüft um 14:21“ und nach zwei ausgebliebenen Intervallen „Daten veraltet“. Schon ein einzelner fehlgeschlagener Abruf ist sichtbar.

## 4. Prüfung und Speicherung

### 4.1 Umfang und Zeitplan

#### Familien in AWS ein- und ausschalten

Die Zahlen stammen aus dem einmaligen Abruf aller 25 Familien am 29.12.2026. **Ein** und **Aus** kennzeichnen die gewünschte Startauswahl für den künftigen Server. Die Variantenanzahl umfasst auch ausverkaufte Varianten. Eine Familie umfasst alle zugehörigen Farben, Spulen, Nachfüllungen und Größen.

| Familie | Kennung in AWS | Varianten im Test | Startwert |
|---|---|---:|---|
| PLA Basic | `pla-basic-filament` | 43 | **Ein** |
| PLA Matte | `pla-matte` | 31 | **Ein** |
| PLA Palette | `pla-palette` | 5 | **Ein** |
| PLA Pure | `pla-pure` | 10 | **Ein** |
| PLA Basic Gradient | `pla-basic-gradient` | 8 | **Ein** |
| PLA Silk+ | `pla-silk-upgrade` | 17 | **Ein** |
| PLA Silk Multi-Color | `pla-silk-multi-color` | 10 | Aus |
| PLA Translucent | `pla-translucent` | 10 | **Ein** |
| PLA Tough+ | `pla-tough-upgrade` | 10 | Aus |
| PLA Sparkle | `pla-sparkle` | 6 | **Ein** |
| PLA Metal | `pla-metal` | 5 | Aus |
| PLA Marble | `pla-marble` | 2 | **Ein** |
| PLA Galaxy | `pla-galaxy` | 4 | Aus |
| PLA Glow | `pla-glow` | 5 | **Ein** |
| PLA Wood | `pla-wood` | 6 | **Ein** |
| PLA Aero | `pla-aero` | 2 | Aus |
| PLA-CF | `pla-cf` | 9 | Aus |
| PETG Basic | `petg-basic` | 34 | **Ein** |
| PETG Matte | `petg-matte` | 16 | **Ein** |
| PETG Translucent | `petg-translucent` | 12 | **Ein** |
| PETG-CF | `petg-cf` | 8 | Aus |
| TPU for AMS | `tpu-for-ams` | 8 | Aus |
| TPU 95A HF | `tpu-95a-hf` | 6 | **Ein** |
| TPU 85A / 90A | `tpu-85a-tpu-90a` | 13 | **Ein** |
| TPU 75A (2,85 mm) | `tpu-75a-2-85mm` | 10 | **Ein** |

**Bedienung für den Admin nach der Einrichtung**

1. In der [DynamoDB-Konsole](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/getting-started-step-4.html) in Frankfurt die Tracker-Tabelle öffnen und „Explore table items“ wählen. Per Query den Partitionsschlüssel `FAMILY_CONFIG` abfragen.
2. Die gewünschte Zeile am Namen oder Sortierschlüssel erkennen, etwa `pla-glow`. Über „Edit item“ das boolesche Feld `enabled` auf `true` oder `false` setzen und speichern. Die Änderung gilt für alle Nutzer. Dafür sind weder eine neue APK noch ein Server-Deployment oder eine eigene Admin-App nötig.
3. Der nächste planmäßige Prüflauf liest die Konfiguration konsistent ein. Ein bereits begonnener Abruf kann noch zu Ende laufen. Die App zeigt den neuen Zustand beim nächsten Sync. Nur der Betreiber darf die Konfiguration ändern. Die Schreibrechte der Serverrollen auf diese Partition über [DynamoDB-Zugriffsbedingungen](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/specifying-conditions.html) ausschließen.

| Zustand | Shop und Historie | App und Benachrichtigung |
|---|---|---|
| Eingeschaltet | Alle zehn Minuten ein Seitenabruf, auch ohne Abos. | Nach erster gültiger Messung auswählbar. Meldungen nur für persönlich aktivierte Varianten. |
| Ausgeschaltet | Keine regulären oder stündlichen Abrufe. Bestehende Messwerte altern gemäß Aufbewahrungsfrist aus. | In der Auswahl unter „Weitere Familien“ mit „Freigabe anfragen“. Bestehende Abos bleiben mit Hinweis „Vom Admin deaktiviert“ erhalten. Keine neuen Meldungen. |
| Wieder eingeschaltet | Messungen ab dem nächsten Lauf fortsetzen. Die Lücke bleibt sichtbar. | Erste gültige Messung je Variante setzt den Ausgangswert ohne Push. Danach gelten die bisherigen Abos einschließlich persönlicher Pausen. |

Der Prüfprozess merkt sich je Familie den zuletzt übernommenen Schalterzustand in `HEAD`. Bei einem Wechsel auf Aus die bisherige Wechsel-ID entwerten und die bestätigten Ausgangswerte für die nächste Aktivierung zurücksetzen. Nur bei Zustandswechsel schreiben. Beim Versand zusätzlich die aktuelle Freigabe prüfen und offene Aufträge ausgeschalteter Familien verwerfen. Bereits an FCM übergebene Meldungen lassen sich nicht zuverlässig zurückrufen. Ein Aus- und Einschalten zwischen zwei Prüfläufen ohne Übernahme der Pause bewirkt keine Unterbrechung der Messreihe.

Unbekannte oder nicht konfigurierte Familien bleiben aus. Bei einem Lesefehler keine Shop-Abrufe starten, die letzte bekannte Konfiguration unverändert lassen und einen Betriebsfehler melden. Die Startwerte nur bei der Ersteinrichtung anlegen. Ein Update darf manuelle Einstellungen nicht überschreiben.

#### Ablauf eines Prüflaufs

- Startliste aus [QUICK_FILAMENTS](../shared/src/main/kotlin/de/filamenttracker/data/ShopModels.kt) mit 17 PLA-, 4 PETG- und 4 TPU-Familien. „Alle“ bezieht sich auf diese Liste samt geprüften Ergänzungen. Es gibt keine automatische Erkennung neuer Shop-Produkte, Bundles oder regionaler Angebote.
- [EventBridge Scheduler](https://docs.aws.amazon.com/scheduler/latest/UserGuide/schedule-types.html) mit `cron(0/10 * * * ? *)` in UTC, flexible Zeitfenster aus. AWS plant minutengenau. Der [geplante Zeitpunkt](https://docs.aws.amazon.com/scheduler/latest/UserGuide/managing-schedule-context-attributes.html) identifiziert das Intervall, die wirkliche Abrufzeit steht im Diagramm und in der Nachricht. Sommerzeit betrifft nur die Anzeige.
- Pro Intervall genau ein gemeinsamer Lauf. [Asynchrone Auslösung](https://docs.aws.amazon.com/lambda/latest/dg/with-eventbridge-scheduler.html), verspätete Aufrufe über zwei Minuten verwerfen, begrenzte Zustellversuche, automatische Lambda-Funktionswiederholungen für den Poller abschalten. Ein bedingter DynamoDB-Eintrag reserviert den geplanten Lauf einmalig. Bei Abbruch bleiben nicht geprüfte Familien als Lücke sichtbar. Der nächste Lauf holt keine alten Stichproben nach.
- Nur eingeschaltete Familien berücksichtigen. Unter diesen aktiv abonnierte Familien zuerst prüfen, innerhalb der Prioritätsgruppen bei Zeitknappheit rotieren. Je Familie ein sequenzieller GET. Für den ersten AWS-Test eine Sekunde Pause nach jeder vollständig verarbeiteten Seite ansetzen und den Abstand konfigurierbar halten. Die drei Sekunden im [optionalen Live-Test](../shared/src/test/kotlin/de/filamenttracker/data/ShopParserTest.kt#L106) sind eine Vorsichtsmaßnahme. Die allgemeine Gruppe der robots.txt nennt keinen Mindestabstand.
- Nur fest konstruierte HTTPS-URLs unter `eu.store.bambulab.com/de/products/<slug>?skr=yes`, keine Weiterleitungen, maximal 8 MiB entpackt, aussagekräftiger User-Agent. Eigene Links wie heute normalisieren und serverseitig erneut prüfen. Nur eingeschaltete Familien mit gültigen Katalogdaten sofort anbieten. Bei ausgeschalteten Familien kann der Nutzer eine Freigabe anfragen. Neue Familie als Vorschlag aufnehmen, bei Freigabe durch den Betreiber im nächsten regulären Lauf prüfen und anschließend zur Auswahl anbieten. Keine frei wählbare Zieladresse und kein Sofortabruf je Nutzer.
- Vor regelmäßigem Betrieb Nutzungsbedingungen und zulässige Frequenz beim Shop klären. Die [robots.txt des EU-Shops](https://eu.store.bambulab.com/robots.txt) ist keine Freigabe für diese Last. Bei 429 die angegebene Wartezeit für den ganzen Shop respektieren, bei wiederholten Sperren oder Captcha pausieren und den Betreiber informieren. Keine Umgehung. Falls nötig eine freigegebene Datenquelle anfragen.

Bei knapper Kapazität kann der Betreiber die Zahl eingeschalteter Familien verringern. Weder ein Abo noch ein Produktlink oder eine Freigabeanfrage darf den globalen Schalter ändern. Sind alle Familien aus, endet der Prüflauf nach dem Abgleich ohne Shop-Zugriff.

#### Zeitlimits und Abbruch der Shop-Prüfung

| Geltungsbereich | Zeitlimit |
|---|---:|
| Verbindungsaufbau | 3 s |
| Warten auf erste oder weitere Antwortdaten je Lesevorgang | 5 s |
| Gesamter HTTP-Aufruf pro Familie einschließlich Verbindungsaufbau und Download | 8 s |
| Gesamter Prüflauf einschließlich Pausen, Verarbeitung und Speicherung | 90 s |

Die Grenzen gelten gleichzeitig. Die 3 und 5 Sekunden sind Teil der 8 Sekunden. Vor jedem weiteren Abruf prüfen, ob innerhalb der verbleibenden Laufzeit noch ein vollständiger Abruf sowie die Verarbeitung und Speicherung möglich sind. Rechtzeitig aufhören, damit bereits erfasste Messungen gesichert werden.

- Bei einem Timeout die betroffene Familie als fehlgeschlagene Messung speichern. Das Diagramm zeigt eine Lücke mit Fehlerpunkt. Der letzte bestätigte Zustand bleibt erhalten. Der Timeout löst keine Benachrichtigung aus.
- Nach dem ersten und zweiten Timeout mit der nächsten Familie fortfahren. **Nach drei aufeinanderfolgenden Timeouts im selben Lauf** keine weitere Familie mehr abrufen. Jeder Abruf ohne Timeout unterbricht die Serie. Die gesonderten Regeln für Shop-Sperren und HTTP 429 gelten weiterhin.
- Bei Abbruch erhalten noch nicht geprüfte Familien keine Messung. Den Abbruchgrund und die Zahl ausgelassener Familien protokollieren. Keine sofortige Wiederholung. Im nächsten regulären Zehn-Minuten-Intervall wieder mit Zähler null starten und ausgelassene Familien innerhalb ihrer Prioritätsgruppe vorziehen.

### 4.2 Was der Server messen darf

[ShopClient.kt](../shared/src/main/kotlin/de/filamenttracker/data/ShopClient.kt) liest die React-Flight-Daten der öffentlichen Produktseite. Den vorhandenen Kotlin-Parser samt Tests übernehmen. `isSoldOut` bestimmt die Verfügbarkeit. `quantityLimitValue`, ersatzweise `maximum`, liefert eine **Shop-Menge bzw. ein Kauflimit**, keinen gesicherten Lagerbestand. Ausverkauft ergibt 0. Bei Verfügbarkeit ohne plausible Menge bleibt die Menge leer. Eine verfügbare Rolle mit unbekannter Menge kann einen Alarm auslösen.

Ein Verbindungsfehler, eine unlesbare Seite oder eine fehlende Variante ist niemals eine Bestätigung für „ausverkauft“. Den letzten bestätigten Zustand getrennt vom Ergebnis des letzten Versuchs halten. Ein fehlendes Produkt nicht aus Abos löschen. Zum Beispiel bleibt nach „verfügbar → Fehler → verfügbar“ der Alarm aus. Nach „ausverkauft → Fehler → verfügbar“ wird er ausgelöst.

### 4.3 Datenmodell in DynamoDB

Eine Standard-Tabelle, zunächst **20 bereitgestellte Lese- und 20 Schreibkapazitätseinheiten pro Sekunde** bei vollständig verfügbarem Freikontingent. Keine sekundären Indizes, keine automatische Skalierung. Schlüssel sind nach Zugriffsmuster geordnet. Alle Abfragen verwenden Schlüssel und Zeitbereiche mit Seitennavigation.

| Partition und Sortierschlüssel | Inhalt und Zugriff |
|---|---|
| `FAMILY_CONFIG / <slug>` | Name und boolesches `enabled` je Familie. Getrennt von den automatisch aktualisierten Katalogdaten. |
| `CATALOG / <slug>` | Freigegebene Familien und Varianten mit Namen, ID als Zeichenkette, Farbmuster-URL und Katalogversion. Nur bei Änderungen aktualisieren. |
| `F#<slug> / HEAD` | Letztes Intervall, tatsächlicher Versuch, letzter Erfolg, Ergebnis, bestätigter Zustand je Variante, letzte Wechsel-ID, Version und Verweis auf offenen Block. Keine Bilder oder langen Labels. |
| `F#<slug> / H#<UTC-Tag>#<Startslot>` | Zeitlich sortierte, eigenständig lesbare Messblöcke mit Formatversion und Ablaufdatum. |
| `USERS / <sub>` | Ein kompaktes Dokument je Nutzer mit aktiven und pausierten Varianten, Aktivierungszeit je Abo sowie Revisionsnummer. Bei fünf Nutzern kann der Versand alle fünf Dokumente mit einer Query laden. Die API liest ausschließlich das eigene. |
| `DEV#<sub> / <installationId>` | App-Installation mit FCM-Ziel, Bindungsversion, Push-Freigabe und Aktualisierungszeit. Nur für den Versand und die eigene Geräteverwaltung. |
| `OUT / <Zeit>#<slug>` | Ein offener Auftrag je Familienmessung mit den wieder verfügbaren Varianten. Pro Empfänger und Gerät Versandstatus, Versuche und nächster Termin. Erledigte Aufträge aus der offenen Liste entfernen. |
| `RUN / <geplante Zeit>` | Einmalige Laufreservierung mit kurzer Aufbewahrung. Separat einen ggf. geltenden globalen Abrufstopp speichern. |

Für das **Speicherformat** gibt es pro UTC-Tag 144 mögliche Zeitpunkte. Jeder Block enthält die geordnete Liste der Varianten-IDs und je Messung den Intervallindex, den tatsächlichen Zeitversatz und eine vollständige Werteliste. Zulässige Werte sind 0, eine positive Menge, „verfügbar ohne Menge“ und „Variante fehlt“. Ein Familienfehler erhält einen eigenen Fehlercode. Ein nicht ausgeführter Abruf hat keine Zeile. So können Diagramm und Statistik zwischen fehlenden, fehlerhaften und erfolgreichen Messungen unterscheiden.

Das Servermodul komprimiert die kompakte JSON-Struktur mit gzip und speichert sie als Binärwert. Bei Tageswechsel, geänderter Variantenliste oder Überschreiten von zunächst 3,5 KiB komprimierter Nutzlast mit der aktuellen Zeile einen neuen Block beginnen. Abgeschlossene Blöcke bleiben unverändert. Header und Schlüssel bei der Größenmessung berücksichtigen. Keine HTML-Seiten speichern. Eine Variante wird über Familie und ID zugeordnet, nie über ihre Array-Position über Blockgrenzen hinweg.

Für **konsistente Schreibvorgänge** zuerst den aktuellen Stand und den offenen Block konsistent lesen. Je Familie mit [TransactWriteItems](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/transaction-apis.html) den neuen Blockstand, `HEAD` und bei einem Wechsel den Versandauftrag gemeinsam speichern. Die Bedingung auf `HEAD` verlangt die erwartete Version und ein neueres Intervall. Beim ersten Datensatz gilt „noch nicht vorhanden“. Bei unklarem Ausgang mit demselben Idempotenzschlüssel wiederholen und den Stand prüfen. Ein früherer Lauf darf keinen neueren überschreiben. Katalogmetadaten getrennt aktualisieren und bei Bedarf beim nächsten Lauf abgleichen.

Für die **Aufbewahrung** gilt mit [DynamoDB TTL](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/TTL.html) eine Frist von 35 Tagen ab Tagesende. Die API beschränkt auf die letzten 30 Tage, auch wenn TTL alte Daten erst später löscht. Personendaten gehören ausschließlich in die Nutzer-, Geräte- und kurzlebigen Versanddaten. Beim Entfernen eines Abos bleibt die gemeinsame Messreihe erhalten.

## 5. Wann und wie eine Meldung ankommt

### 5.1 Entscheidung je Variante und Empfänger

| Letzter bestätigter Zustand | Neue Beobachtung | Verhalten |
|---|---|---|
| Unbekannt | Verfügbar oder ausverkauft | Ausgangswert setzen, keine Meldung |
| Ausverkauft | Verfügbar, auch ohne Mengenangabe | Genau ein logisches Ereignis für diesen Wechsel |
| Verfügbar | Weiter verfügbar, ggf. andere Menge | Nur Historie aktualisieren |
| Beliebig | Ausverkauft | Keinen Push senden, offene alte Verfügbarkeitsmeldungen verwerfen |
| Beliebig | Fehler oder Variante fehlt | Fehler aufzeichnen, bestätigten Zustand erhalten, keine Meldung |

Die Ereignis-ID besteht aus Familie, Varianten-ID und geplantem Intervall. Der erste bestätigte Wert wird sofort gespeichert. Auswahl und Fortsetzen setzen den globalen Zustand nie zurück. Bei einer Bestätigung nach einer Lücke ist nur der Zeitpunkt der Beobachtung bekannt.

### 5.2 Versand ohne doppelte oder veraltete Aufträge

1. Eine zweite Scheduler-Regel startet die Versand-Lambda jede Minute. Sie liest ausschließlich offene Aufträge. Bei leerer Liste beendet sie sich vor dem Laden von Google-Zugangsdaten. Die zusätzlichen 44.640 kurzen Aufrufe im längsten Monat sind einkalkuliert. Ein bedingter, befristeter Besitzvermerk pro Auftrag schützt vor zwei gleichzeitigen Versendern.
2. Nur Nutzer berücksichtigen, deren Abo bereits bei Beobachtung aktiv war und noch ununterbrochen aktiv ist. Dafür die serverseitige Aktivierungszeit bei jedem Fortsetzen erneuern. Auch die aktuelle Gerätebindung muss bereits bei Beobachtung bestanden haben. Ein neu angelegtes Abo bekommt keinen alten Auftrag. Bei jedem Versuch den aktuellen Zustand, die Wechsel-ID, die Gerätebindung und das Abo erneut prüfen. Bei inzwischen unbekanntem Status zurückstellen, bei Ausverkauf, neuerem Wechsel, Pause, Abmeldung oder Löschung verwerfen.
3. Pro berechtigtem Gerät eine direkt adressierte Nachricht senden. Ein eindeutiger Zustellschlüssel aus Ereignis, Nutzer und Installation verhindert erneuten Versand an bereits erfolgreiche Empfänger. Erfolge getrennt quittieren. Bei vielen gleichzeitigen Wechseln den Auftrag in begrenzten Schritten abarbeiten und Versandstatus bei Bedarf je Gerät auslagern. Weder öffentliche FCM-Themen noch eine gemeinsame Liste aller Abos an Clients versenden.
4. Eine Meldung läuft **zehn Minuten nach Beobachtung** ab. An FCM nur die verbleibende [Lebensdauer](https://firebase.google.com/docs/cloud-messaging/customize-messages/setting-message-lifespan) senden. Bei Netzfehler, 429 oder 5xx mit Wartezeiten von 1, 2 und 5 Minuten und unter Beachtung von `Retry-After` erneut versuchen, solange der Auftrag frisch ist. Bei explizit ungültiger Registrierung nur die betroffene Bindung löschen, falls noch dieselbe Version vorliegt. Authentifizierungsfehler als Betriebsfehler behandeln. Siehe [FCM-Fehlercodes](https://firebase.google.com/docs/cloud-messaging/error-codes).
5. FCM-Annahme bestätigt keinen Empfang. Ein Absturz nach Annahme und vor der Quittung kann eine zweite Sendung verursachen. Deshalb zusätzlich auf Android eine kleine persistente Liste kürzlich angezeigter Ereignis-IDs führen und pro Variante denselben Notification-Tag verwenden. Es gibt keine Garantie für exakt eine Zustellung.

### 5.3 Android und Firebase

- Für ein neues Projekt [FCM-Registrierung per Firebase Installation ID](https://firebase.google.com/docs/cloud-messaging/migrate/tokens-to-fids) verwenden. In einer kompatiblen stabilen SDK-Version `firebase_messaging_installation_id_enabled` aktivieren, `onRegistered` implementieren und die registrierte FID beim Server hinterlegen. HTTP v1 verwendet dafür `message.fid`. Die lokale Installations-ID bleibt unabhängig davon. Registrierung beim Login, bei Rotation und beim Wiederöffnen abgleichen. Nur die aktive Kontobindung darf dasselbe Ziel nutzen.
- Die Versand-Lambda nutzt [FCM HTTP v1 mit kurzlebigem OAuth-Zugriff](https://firebase.google.com/docs/cloud-messaging/send/v1-api). Bevorzugt die AWS-Versandrolle über [Google Workload Identity Federation](https://docs.cloud.google.com/iam/docs/workload-identity-federation-with-other-clouds) eng an das Firebase-Projekt binden und den Austausch in Lambda erproben. Alternative bei inkompatibler Laufzeit ist ein rotierbarer Dienstkontoschlüssel in SSM, siehe Abschnitt 7. Keine privaten Schlüssel in APK, Git, Logs oder Deployment-State.
- Empfehlung für den klassischen Android-Nachrichtentyp im HTTP-v1-Protokoll ist eine **hoch priorisierte Datennachricht mit sofort sichtbarer lokaler Benachrichtigung**. Die App prüft im kurzen Empfangs-Callback ausschließlich lokale Bindung, Ablaufzeit, bekannte Pausen und Ereignis-ID. Danach sofort über `StockNotifications` anzeigen. Keine Netzabfrage, kein Diagramm-Sync und kein Bilddownload im Callback. Eine automatisch angezeigte Nachricht mit `notification`-Teil würde im Hintergrund die lokale Prüfung umgehen. Siehe [Empfangsverhalten](https://firebase.google.com/docs/cloud-messaging/android/receive-messages) und [FCM-Prioritäten](https://firebase.google.com/docs/cloud-messaging/android-message-priority).
- Beispieltext **„PLA Basic · Weiß · Nachfüllung – um 14:21 als verfügbar erkannt“**. Beim Antippen wie bisher die aus geprüftem Slug und numerischer Varianten-ID zusammengesetzte Shop-URL öffnen. Keine beliebige URL aus einer Nachricht starten. Nur die nötigen Felder an Google übertragen, keine E-Mail oder komplette Watchlist. Bei geöffneter App den Status direkt aktualisieren und die Meldung in der App anzeigen, keine zweite Systemmeldung.
- Ab Android 13 Benachrichtigungsrecht anfordern. Kanal und Systemeinstellung prüfen. Bei Ablehnung Push für das Gerät deaktivieren und einen Hinweis in der App zeigen. Beim Erteilen keine alten Meldungen nachholen. Bereits angezeigte Hinweise beim Pausieren, Entfernen, Logout und beim nächsten Sync mit Ausverkauf entfernen. Optional zusätzlich die lokale Anzeige nach der Restlaufzeit ausblenden.
- Kein stiller Hintergrund-Sync für Diagramme. Bei ausgeschaltetem Gerät, erzwungenem App-Stopp, Funkloch oder Herstellerbeschränkungen kann eine Meldung verspätet eintreffen oder ausfallen. Auch innerhalb der kurzen Frist kann der Shop die Ware bereits wieder verkauft haben. Die Historie bleibt unabhängig vom Versand vollständig, soweit die Messungen gelungen sind.

## 6. Konten, API und Synchronisation

### 6.1 Anmeldung und Trennung

Für fünf Personen reicht ein Cognito User Pool in Essentials mit vom Betreiber eingeladenen Konten, ohne öffentliche Registrierung und SMS. Managed Login über eine Cognito-Domain, öffentlicher App-Client ohne Client-Secret, [Authorization Code mit PKCE](https://docs.aws.amazon.com/cognito/latest/developerguide/using-pkce-in-authorization-code.html). Refresh-Token mit Android Keystore schützen.

Ein Cognito Identity Pool ohne Gastzugriff liefert nach dem Login temporäre AWS-Zugangsdaten. Die App signiert die Function-URL-Anfragen mit SigV4 über eine Bibliothek. Die authentifizierte Rolle erhält ausschließlich die [beiden nötigen Invoke-Rechte](https://docs.aws.amazon.com/lambda/latest/dg/urls-auth.html) für die API, den Funktionsaufruf auf die URL beschränken. Keine Rechte auf DynamoDB, Prüfung oder Versand. Die API hat den Authentifizierungstyp `AWS_IAM`.

Die **Nutzertrennung** erfordert einen zusätzlichen Schritt. Bei Function URLs bleibt [`requestContext.authorizer.iam.cognitoIdentity` leer](https://docs.aws.amazon.com/lambda/latest/dg/urls-invocation.html). Die gemeinsam verwendete IAM-Rolle identifiziert keine Person. Deshalb das Cognito-Access-Token in einem eigenen mitsignierten Header übergeben, da SigV4 den Authorization-Header belegt. Mit etablierter Bibliothek [Signatur und Claims prüfen](https://docs.aws.amazon.com/cognito/latest/developerguide/amazon-cognito-user-pools-using-tokens-verifying-a-jwt.html), insbesondere Aussteller, App-Client, `token_use=access` und Ablauf. Nur das verifizierte `sub` bestimmt die Person. Keine Nutzer-ID aus URL, Body oder FID übernehmen. Header nie protokollieren.

### 6.2 Vorgeschlagener API-Vertrag

| Aufruf | Verhalten |
|---|---|
| `GET /v1/catalog` und `GET /v1/catalog/{slug}` | Familienübersicht, bei Auswahl Varianten einer Familie mit Status und Farbmuster-URL. Freigabe und Messbereitschaft mitliefern. Bei Schalteränderung auch den Katalog-Cache aktualisieren. |
| `POST /v1/family-requests` | Validierten Vorschlag vormerken. Identische Slugs zusammenführen. |
| `GET /v1/me/subscriptions` | Nur eigene Varianten einschließlich Pausen und Revision. |
| `PUT /v1/me/subscriptions` | Gewünschte Änderungen gebündelt mit erwarteter Revision und eindeutiger Vorgangs-ID. Hinzufügen, Aktivieren, Pausieren und Löschen explizit unterscheiden. Konflikt mit 409 beantworten und neu abgleichen. |
| `PUT` oder `DELETE /v1/me/devices/{installationId}` | Eigene Bindung anlegen, aktualisieren oder abmelden. Beim Kontowechsel alte Bindung aufheben und Bindungsversion wechseln. |
| `POST /v1/me/sync` | Je Familie zuletzt gespeichertes Intervall mitsenden. Antwort mit Serverzeit, Intervall, Abo-Revision, aktuellem Status, Messzeiten, Fehlern und fehlenden Messungen nur für die eigene Auswahl. Bei größerer Historie Folgeseiten liefern. |

Größen und Anzahl von IDs pro Anfrage begrenzen, z. B. zehn Familien pro Seite, Antworten komprimieren. Eingaben serverseitig gegen Katalog und Freigabe prüfen. Bei deaktivierter Familie neue Abos und das Aktivieren ablehnen, das Pausieren und Löschen weiter zulassen. Die API darf keine Konten, Geräteziele oder Abos anderer Personen offenlegen. Beim Löschen eines Kontos Zugriff sperren, Abos und Geräte entfernen und offene Zustellungen verwerfen. Ein Logout entfernt nur die jeweilige Gerätebindung und lokale Kontodaten. Die Datenschutzerklärung muss AWS, Cognito, Google, die gespeicherten Daten und die weiterhin direkten CDN-Zugriffe nennen.

### 6.3 Was beim Öffnen passiert

1. Beim ersten Start nach Login und bei jeder Rückkehr in den Vordergrund den lokalen Cache des aktuellen Kontos sofort darstellen. Gleichzeitig einen Sync starten. Mehrere gleichzeitig eintreffende Auslöser zusammenfassen. Solange die App sichtbar bleibt, nach dem nächsten Prüfintervall erneut synchronisieren.
2. Zuerst eigene Abos und aktuelle Zustände laden. Für jede ausgewählte Variante beim ersten Laden bis zu 30 Tage nachholen. Zuerst das sichtbare Zeitfenster, standardmäßig sieben Tage, dann ältere Seiten. Für bereits bekannte Reihen nur neue Messungen laden. Bei Auswahl einer weiteren Farbe derselben Familie deren Vergangenheit separat nachladen, auch wenn die Familie selbst schon aktuell ist.
3. Pro Familie einen festen oberen Stand für die laufende Antwort verwenden. Aktuellen Stand konsistent lesen, geschlossene historische Blöcke nach Zeitbereich und den neuesten Block konsistent abrufen. Den letzten bekannten Block überlappend aktualisieren. Nur bis zum festgelegten Stand ausliefern. Neue Zeilen anhand von Konto, Familie, Variante und Intervall eindeutig einfügen oder ersetzen. Fortschritt erst nach lokaler Transaktion speichern. Eine abgebrochene Seite bleibt wiederholbar.
4. Ohne Netz oder bei eingeschaltetem „Nur WLAN“ ohne WLAN den Datenstand und Grund anzeigen. Kein Überschreiben des Caches durch leere Fehlerantworten. Abo-Änderungen erst als serverseitig wirksam zeigen, wenn bestätigt. Bei offline gewünschter Pause sofort lokal stummschalten und den offenen Abgleich anzeigen. Die WLAN-Regel gilt für appgesteuerten Datensync und Farbmuster. Anmeldung, Google-Push und Browser separat erklären.
5. Die Statistik zählt erfolgreiche Messungen, keine ausgelassenen Zeitpunkte. Bei Fehlern rote Punkte, bei fehlenden Intervallen echte Unterbrechungen. Die heutige Abstandsprüfung in [Components.kt](../app/src/main/java/de/filamenttracker/Components.kt) verbindet bei genau zwei Intervallen noch die Punkte. Daher für Serverdaten zusätzlich die Folge der Intervallnummern prüfen. Bei 14:00 und 14:20 ohne 14:10 bleibt die Linie unterbrochen.

## 7. Kapazität und Kosten

**Planungsziel 0 € im Regelbetrieb.** Die folgenden Herstellerangaben wurden am 29.12.2026 geprüft. Die Kontingente können mit anderen Anwendungen geteilt sein. Vor dem Aufbau die tatsächlich freie Kapazität des Kontos und die Region prüfen. Die Rechnung verwendet keine Startguthaben. Der aktuelle [AWS Free Plan](https://aws.amazon.com/free/free-tier-faqs/) endet spätestens nach sechs Monaten oder bei Verbrauch des Guthabens. Für durchgängigen Betrieb rechtzeitig auf einen Paid Plan wechseln. Dort können Überschreitungen Kosten verursachen.

### 7.1 Monat mit 31 Tagen

| Dienst | Veröffentlichtes Freikontingent | Beispiel und Konfiguration |
|---|---|---|
| [EventBridge Scheduler](https://aws.amazon.com/eventbridge/pricing/) | 14 Mio. Aufrufe/Monat | 4.464 Prüfungen + 44.640 Versandläufe = 49.104 |
| [Lambda Event Functions](https://aws.amazon.com/lambda/pricing/) | 1 Mio. Anfragen und 400.000 GB-s/Monat | 64.604 Aufrufe einschließlich API, Verbrauch unten |
| [DynamoDB Standard](https://aws.amazon.com/dynamodb/pricing/) | 25 GB, 25 RCU und 25 WCU im provisionierten Betrieb | 20 RCU und 20 WCU für die gesamte Tabelle. Keine On-Demand-Anfragen einkalkuliert. |
| [Cognito](https://aws.amazon.com/cognito/pricing/) | 10.000 direkt angemeldete monatlich aktive Nutzer in Essentials/Lite, Identity Pool für Authentifizierung kostenfrei | 1–5 eingeladene Personen, kein Plus, kein SMS-Versand |
| [CloudWatch](https://aws.amazon.com/cloudwatch/pricing/) | 5 GB Logs, 10 eigene/detaillierte Metriken und 10 geeignete Standard-Alarmmetriken | Kurze strukturierte Summen, 14 Tage Aufbewahrung, max. fünf eigene Metriken ohne Dimensionen je Variante. Bei 2 KB Logs je Aufruf etwa 129 MB. |
| [Datenausgang ins Internet](https://aws.amazon.com/ec2/pricing/on-demand/) | 100 GB/Monat über AWS-Dienste und Regionen hinweg, mit regionalen Ausnahmen | 15.500 Antworten à 100 KB ≈ 1,55 GB. Ausgehende Shop-Anfragen und FCM zusätzlich berücksichtigen. |
| [FCM](https://firebase.google.com/pricing) | Cloud Messaging kostenfrei | Direkter Versand an registrierte Geräte. Keine Firebase-Datenbank oder Google-Serverfunktion erforderlich. |

Die Zahl der eingeschalteten Familien bestimmt den Shop-Verkehr. Die Zahl der geplanten Lambda-Aufrufe bleibt gleich, die Prüfdauer sinkt bei weniger Familien.

| Eingeschaltete Familien | Abrufe pro Tag | Abrufe in 30 Tagen | Abrufe in 31 Tagen |
|---:|---:|---:|---:|
| 5 | 720 | 21.600 | 22.320 |
| 10 | 1.440 | 43.200 | 44.640 |
| **17 (Startauswahl)** | **2.448** | **73.440** | **75.888** |
| 25 (alle) | 3.600 | 108.000 | 111.600 |

Die [zwei Beispielmessungen der App](../README.md#datenverbrauch-und-wlan) liegen bei rund 223–272 KB gzip je Antwort. In 31 Tagen wären das hochgerechnet rund **17–21 GB bei 17 Familien** bzw. **25–30 GB bei allen 25 Familien**. Das ist eine Schätzung anhand zweier Familien. Dieser Download ist getrennt vom AWS-Datenausgang zu betrachten. Fünf Personen mit denselben Familien vervielfachen allein den App-Verkehr. Zusätzliche Familien erhöhen die Shop-Last.

### 7.2 Der Engpass ist die Dauer der Prüfung

Beispiel mit 512 MiB pro Funktion. Die mittlere abgerechnete Dauer enthält Wartezeiten, Initialisierung, Parsing, Datenbankzugriffe und Wiederholungen. Die Zeitwerte sind Annahmen für die Planung.

- Prüfung mit Mittelwert T Sekunden ergibt 4.464 × 0,5 × T = **2.232 × T GB-s**.
- API mit fünf Personen, je 20 Öffnungen am Tag und im Mittel fünf Anfragen je Öffnung ergibt 15.500 × 0,5 × 1,5 s = **11.625 GB-s**. Lange Vordergrundnutzung und häufiges Nachladen zusätzlich messen.
- Versand inklusive leerer Durchgänge ergibt 44.640 × 0,5 × 0,3 s = **6.696 GB-s**. Gerade hier den Anteil der JVM-Kaltstarts überprüfen.

| Mittlere Prüfdauer | Prüfung allein | Gesamt mit API und Versand | Anteil am Kontingent |
|---:|---:|---:|---:|
| 30 s | 66.960 GB-s | 85.281 GB-s | 21 % |
| 60 s | 133.920 GB-s | 152.241 GB-s | 38 % |
| 90 s | 200.880 GB-s | 219.201 GB-s | 55 % |

**Lokale Stichprobe vom 29.12.2026.** Nach einem Vorversuch mit fünf Seiten wurden alle 25 Familien der Schnellauswahl einmal nacheinander mit OkHttp abgerufen und mit dem vorhandenen `ShopParser` ausgewertet. Alle 25 Antworten hatten HTTP 200, insgesamt wurden 290 Varianten erkannt. Es gab weder HTTP 429 noch einen `Retry-After`-Header. Der vollständige Lauf dauerte 36,098 s einschließlich 24 Pausen à 1 s. Damit entfielen im Mittel rund 0,48 s je Familie auf Abruf und Auswertung. Bei gleicher Abrufdauer hätten drei Sekunden Pause den Lauf um 48 s auf rund 84,1 s verlängert.

Für die 17 ausgewählten Familien ergeben sich bei durchschnittlich 0,48 s je Familie und 16 Pausen à 1 s rechnerisch rund **24 Sekunden je Lauf**. Die Stichprobe enthält keine Lambda-Initialisierung oder DynamoDB-Zugriffe. Sie belegt weder einen zulässigen Höchstdurchsatz noch die Stabilität bei 144 Läufen täglich aus AWS. Ein Betrieb ganz ohne Pause wurde nicht getestet.

Für das **30-Sekunden-Beispiel** kommen zu den rund 24 Sekunden geschätzte 6 Sekunden für Initialisierung und Datenbank hinzu. Die 90-Sekunden-Zeile zeigt den Verbrauch bei durchgehend ausgeschöpftem Laufzeitlimit. Dabei können Messungen ausfallen. Bei langsamerem Shop sinkt die Reserve schnell. Deshalb erst bei einer Hochrechnung unter 75 % der verfügbaren GB-s und stabiler Abdeckung weitere Familien freischalten. Den Zeitbedarf mit 512 und 384 MiB vergleichen. Weniger Speicher kann den Parser verlangsamen.

### 7.3 Historie und gleichzeitiger Zugriff

500 Varianten ergeben bei 144 Messungen täglich in 30 Tagen **2,16 Mio. Einzelwerte**. Diese Anzahl ist als Verlauf unproblematisch. Ein Datenbankeintrag je Variante und Messung würde aber mindestens 500 einzelne Schreibvorgänge je Lauf erfordern. Die gruppierten Blöcke reduzieren dies im Normalfall auf einen aktualisierten Messblock je Familie und Lauf, zusätzlich zum aktuellen Zustand.

**Lokaler Größenversuch mit künstlichen Daten**, kein Benchmark des Shops oder von DynamoDB. Pro Szenario 25 gleich große Familien, zufällige 18-stellige IDs, 144 Zeilen pro Tag, Zeitversatz 30–150 s, Werte 0–20, kompaktes JSON, gzip Stufe 6 und Aufteilung bei 3.584 Bytes. Die Tagesgröße wurde auf 35 Tage hochgerechnet. Beim ruhigen Profil wurde jeder Wert mit Wahrscheinlichkeit 2/144 je Messung neu gezogen. Der Stresstest zieht alle Werte jedes Mal neu.

| Varianten insgesamt | Profil | Ø komprimierte Bytes je Familie und Tag | 35 Tage reine Messdaten |
|---:|---|---:|---:|
| 500 | ruhig | 1.036 | 0,91 MB |
| 1.000 | ruhig | 1.423 | 1,25 MB |
| 1.000 | Stresstest | 6.334 | 5,54 MB |
| 2.000 | Stresstest | 13.522 | 11,83 MB |

Schlüssel, Datenbank-Overhead, Katalog, aktuelle Zustände, Nutzer und TTL-Verzögerung kommen hinzu. Selbst 25 Familien × 35 Tage × vier Blöcke à 4 KiB ergeben nur rund 14,3 MB Messblöcke. Aus dem Versuch folgt keine Obergrenze für reale Produkte.

Für die **Schreiblast** zählt jedes Element einzeln. [DynamoDB rundet Schreibvorgänge je KiB und Lesevorgänge je 4 KiB](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/read-write-operations.html). Transaktionen kosten doppelt. Ein Block bis 4 KiB plus ein kompakter Zustand bis 2 KiB kosten zusammen 12 WCU, mit einem Auftrag bis 1 KiB 14 WCU. Bei 25 Familien und 12 WCU je Familie ergeben sich 300 WCU verteilt über einen Lauf, im Mittel über zehn Minuten nur 0,5 WCU/s. Für Drosselung zählt die Sekundenspitze. Deshalb sequenziell schreiben, echte Itemgrößen und verbrauchte Kapazität messen, große Familien gegebenenfalls in kleinere Variantengruppen aufteilen. Bei zu großen Transaktionen hilft bloßes Warten nicht zuverlässig.

Die **Leselast** lässt sich an vier Familien mit je 31 angeschnittenen Tagesblöcken à 2 KiB abschätzen. Je Familie ergibt eine Query über 62 KiB rund 8 RCU bei eventual consistency. Vier Familien brauchen rund 32 RCU für die Historie, fünf gleichzeitige vollständige Erstabgleiche rund 160 RCU, zuzüglich aktueller konsistenter Daten. Bei 20 RCU/s sind allein dafür rechnerisch rund acht Sekunden ohne Burst-Reserve nötig. Deshalb zuerst Status und sichtbaren Zeitraum liefern, Aufrufe begrenzen und ältere Daten seitenweise nachladen. Beim täglichen Öffnen genügen in der Regel die seit dem letzten Stand betroffenen Blöcke. Für Messungen der aktuellen Blöcke konsistente Lesezugriffe einrechnen.

### 7.4 Kostenkontrolle und Betrieb

- Kein provisioniertes Lambda-Warmhalten, kein NAT Gateway, keine kostenpflichtigen Backups, kein API Gateway, keine eigene Domain. Ohne separate Backups ist eine gelöschte Historie nicht rekonstruierbar. Löschschutz aktivieren. Für die Bereitstellung kleine ZIP-Pakete direkt über die Lambda-API hochladen, sofern sie innerhalb der [Paketgrenzen](https://docs.aws.amazon.com/lambda/latest/dg/gettingstarted-limits.html) liegen. Falls später S3 für Artefakte nötig wird, dessen Kosten separat prüfen.
- Falls ein Google-Schlüssel nötig ist, nur bei tatsächlichem Versand aus einem [Standard-SecureString](https://aws.amazon.com/systems-manager/pricing/) mit Standarddurchsatz und AWS-verwaltetem Schlüssel lesen und kurzzeitig zwischenspeichern. Das [4-KB-Limit](https://docs.aws.amazon.com/systems-manager/latest/userguide/parameter-store-advanced-parameters.html) prüfen. [KMS](https://aws.amazon.com/kms/pricing/) hat für geeignete Operationen 20.000 freie Anfragen pro Monat. Entschlüsselung bei jedem minütlichen Leerlauf würde das Kontingent überschreiten.
- [AWS Budgets](https://aws.amazon.com/aws-cost-management/aws-budgets/pricing/) mit E-Mail-Warnung ab der ersten kleinen Kostenabweichung und Freikontingent-Hinweise einschalten. [Warnungen können verspätet eintreffen](https://docs.aws.amazon.com/cost-management/latest/userguide/budgets-managing-costs.html). Laufzeit, Anzahl der Abrufe, Drosselungen und kumulierte GB-s unabhängig davon überwachen.
- Beispielgrenzen für den Betrieb sind 75 % hochgerechnete Monatslast für den Wechsel auf reduzierte Prüfung und 90 % für eine Betriebswarnung mit Abschaltung nicht benötigter Arbeit. Bei ausgeschöpftem Budget Prüfungen anhalten, den Ausfall sichtbar machen und Betreiber informieren. Die API hat eigene Zeit-, Seiten- und Zugriffslimits. Das verbleibende Kostenrisiko durch Fehlkonfiguration, andere Projekte oder missbräuchliche Nutzung bleibt bestehen.
- Alarm bei mehr als 20 Minuten ohne erfolgreichen Lauf, drei aufeinanderfolgenden Abruffehlern einer aktiven Familie, wachsender Versandwarteschlange oder wiederholter Datenbankdrosselung. Fehlerquote je Familie intern auswerten, nur zusammengefasste Werte als Metriken senden. Keine Seiteninhalte, Anmeldedaten, FIDs oder Nutzerlisten in Logs. Betriebswarnungen gehen ausschließlich an den Betreiber, niemals als Filament-Push an Nutzer.

## 8. Umbau in umsetzbaren Schritten

| Schritt | Arbeitspaket | Abnahme vor dem nächsten Schritt |
|---|---|---|
| 1. Machbarkeit | Shop-Regeln und Kontingente prüfen. Nach Freigabe mit wenigen Familien aus der Zielregion beginnen, dann stufenweise erweitern. HTTP-Status, Anzahl und Größe der Varianten, Laufzeit, Speicher, Abrufpausen und Kosten erfassen. | Bei Sperren stoppen. Die gewählte Startauswahl mindestens 48 h beobachten. Ziel ≥ 99 % erfolgreiche geplante Messungen je aktiver Familie, 95 % der Läufe mit genügend Restzeit für einen weiteren Abruf samt Speicherung innerhalb der 90 s, Kostenprognose unter 75 % des verfügbaren Kontingents. Ein- und Ausschalten einschließlich aller Familien aus, erneuter Freigabe und ausstehender Meldungen testen. |
| 2. Gemeinsame Datenmodelle | In [settings.gradle.kts](../settings.gradle.kts) später Kotlin/JVM-Module für gemeinsamen Code und Server ergänzen. Parser, URL-Prüfung, Varianten und Messmodelle von Android-Abhängigkeiten trennen. Farbmuster-Decoder bleibt in der App. | Bestehende [Parser-Tests](../shared/src/test/kotlin/de/filamenttracker/data/ShopParserTest.kt) bestehen offline. Produktseite mit falschem Format ergibt keine falsche Verfügbarkeit. |
| 3. Prüfung ohne Push | Tabelle, Scheduler, Prüfung, Aufbewahrung und Transaktionen aufbauen. Testdaten für Tageswechsel, Lücken, Mengen ohne Bestand, Variantenwechsel und wiederholte Aufrufe. | Doppelte und verspätete Läufe verändern keine abgeschlossenen Messungen. Mit simulierten Antworten die Grenzen von 3, 5 und 8 s prüfen. Zwei Timeouts, Erfolg und ein weiterer Timeout dürfen keinen Abbruch auslösen. Nach drei Timeouts in Folge darf kein vierter Abruf starten. Das 90-s-Limit, den Neustart im Folgeintervall und Abstürze vor und nach dem Schreiben testen. Aus den Messblöcken lassen sich alle tatsächlichen Werte wiederherstellen. |
| 4. API und Konten | Anmeldung, Geräteverwaltung, Katalog, Abos und Sync implementieren. In [app/build.gradle.kts](../app/build.gradle.kts) spätere SDK-Kompatibilität mit compileSdk 35, minSdk 26 und vorhandenem Gradle-Plugin testen. | Ungültige Signatur und fremde Identität abweisen. Fünf gleichzeitige Nutzer mit überlappender Auswahl testen. Zeit bis zum aktuellen Status, zur ersten Diagrammansicht und bis zur vollständigen Historie separat messen. |
| 5. Android und Push | In [AndroidManifest.xml](../app/src/main/AndroidManifest.xml) Messaging-Service und Login-Rückkehr ergänzen. [Tracking.kt](../app/src/main/java/de/filamenttracker/Tracking.kt) auf sichtbare Alarme umstellen. [TrackerViewModel.kt](../app/src/main/java/de/filamenttracker/TrackerViewModel.kt) für Vordergrund-Sync und API-Aktionen anpassen. [MainActivity.kt](../app/src/main/java/de/filamenttracker/MainActivity.kt) um Login, Zeitstempel und Sync-Status ergänzen. | Auf echten Geräten bei gesperrtem Bildschirm und in Doze einen Wechsel simulieren. Auch zwei Geräte, FID-Wechsel, kein Melderecht, Pause während Versand, abgelaufenen Auftrag, Logout und Kontowechsel prüfen. |
| 6. Migration und Freigabe | Erst auf einem Gerät umstellen, dann auf die übrigen. Nach stabiler Erprobung lokale Prüfplanung und Intervalle entfernen. Tests und README einschließlich Datenschutz und geänderter Löschfunktion anpassen. | Nach Neustart und Update keine lokalen Shop-Abrufe. App über Nacht geschlossen lassen. Beim Öffnen stimmen Verlauf und Messzeiten mit dem Server überein, auch wenn keine Push-Nachricht zugestellt wurde. |

### Umstellung vorhandener Installationen

1. [TrackerStore.kt](../app/src/main/java/de/filamenttracker/data/TrackerStore.kt) von Schema 2 auf 3 mit expliziter Migration erweitern. Ohne registrierte Migration setzt der heutige Code die Datenbank zurück. Alte Messungen, Farbmuster und Pausen erhalten. Die neuesten Zustände unabhängig von der vollständigen Historie lesen, damit die App beim Start keine 30 Tage aller Varianten in den Arbeitsspeicher laden muss.
2. Beim ersten Login vorhandene Auswahl einmalig dem bestätigten Konto zuordnen und mit dessen Serverabos zusammenführen. Fehlende Einträge ergänzen, vorhandene Serverpausen respektieren, unbekannte Slugs zur Prüfung markieren. Bestehende Abos ausgeschalteter Familien beim Import als inaktiv durch den Admin kennzeichnen und vor der Umstellung zur Freigabe vorlegen. Persönliche Pausen getrennt speichern. Nur Auswahl und Pausen hochladen. Lokale Daten bis zum Beginn der Serverreihe anzeigen und nach 30 Tagen auslaufen lassen. Keine Verknüpfung über die Übergangslücke zeichnen.
3. Zuerst API-Sync und Gerätebindung mit deaktiviertem Versand prüfen. Vor Aktivierung des Server-Pushs den lokalen Prüfmodus dauerhaft sperren. Beide WorkManager-Aufträge `stock-periodic` und `stock-manual` abbrechen, laufende Arbeit beenden und ausstehende lokale Meldungen bereinigen. Danach Versand für das Gerät aktivieren. Umschaltzustand speichern, damit ein Neustart die Umstellung fortsetzt. Bei Rückkehr zum lokalen Modus zuerst den Serverversand deaktivieren.
4. Bei pausierten Varianten bleibt die gemeinsame Historie sichtbar. „Entfernen“ löscht das persönliche Abo und den lokalen Verlauf. Der Bestätigungsdialog erklärt, dass die gemeinsame Shop-Historie fortbesteht. Beim erneuten Hinzufügen kann sie wieder geladen werden.

**Vor dem App-Umbau zuerst die Zulässigkeit und Laufzeit des Shop-Zugriffs aus AWS prüfen.** Mit den tatsächlich gewünschten Familien beginnen und weitere bei Bedarf über die AWS-Konsole zuschalten.
