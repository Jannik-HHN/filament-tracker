# Offene Aufgaben

## Nächstes reguläres Serverupdate

- [ ] Fehler und Schutzpausen von `respool-poll` in CloudWatch nachvollziehbar machen. Dafür ist kein separates Deployment vorgesehen.

Am 1. Januar 2027 meldete der Prüfer um 12:00 Uhr laut Log einen Fehler und 16 übersprungene Familien. Um 12:10 Uhr übersprang er alle 17 Familien. Beide Läufe meldeten `reason="backoff"`. Um 12:20 Uhr waren wieder alle Prüfungen erfolgreich. Der Verlauf passt zu HTTP 429, aber die Logzeile enthält keinen Statuscode. Dadurch blieb der Auslöser der Alarme `respool-skipped` und `respool-heartbeat` unbestätigt.

### Umsetzung und Prüfung

- In `Polling.kt` das Ergebnis `Outcome` für die bestehende JSON-Logzeile in `PollHandler` erweitern. Bei einem Abbruch die Ursache, die betroffene Filamentfamilie (Slug) und, falls vorhanden, den HTTP-Status erfassen.
- Bei einer neuen Schutzpause die tatsächliche Dauer, den frühesten erlaubten Wiederholungszeitpunkt in UTC und gegebenenfalls die vom Shop über `Retry-After` angeforderte Wartezeit ausgeben. Bei einer laufenden Pause den bereits gespeicherten Endzeitpunkt nutzen und kenntlich machen, dass kein neuer Shop-Aufruf stattfand.
- Bestehende Felder und Metrikfilter beibehalten. Keine zusätzlichen AWS-Ressourcen, Datenbankzugriffe oder Shop-Anfragen für die Diagnose einführen. Keine vollständigen Shop-Antworten protokollieren.
- Mit simulierten Shop-Antworten prüfen, dass HTTP 429, HTTP 403, ungültige Daten, Zeitüberschreitungen und eine knappe Lambda-Restlaufzeit unterscheidbar sind. Für HTTP 429 auch den Folgelauf während der Pause und den ersten erfolgreichen Lauf danach testen.
