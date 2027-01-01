# ReSpool-Dokumentation

## Server einrichten und aktualisieren

| Aufgabe | Anleitung |
|---|---|
| AWS und Firebase Schritt für Schritt einrichten | [Manuelle Einrichtung](server/manuell.md) mit [IAM-Vorlagen](server/templates/iam/) und [Beispiel für cloud.json](server/templates/cloud.example.json) |
| Eine CloudFormation-Installation verwalten | [Einrichtung und Betrieb per Skript](server/betrieb.md) |
| Eine bestehende Installation aktualisieren | [Server und Android-App aktualisieren](server/update.md) |
| Laufzeit und Monatsverbrauch abschätzen | [Kapazitätsplanung](server/betrieb.md#kapazität-und-laufzeit) |
| Filamentfamilien in DynamoDB verwalten | [Familien freigeben und pausieren](server/templates/familien.md) |

Für Updates bleibst du beim bisherigen Einrichtungsweg. Die [Offline-Ausgabe des Handbuchs](server/respool-handbuch.html) enthält eingebettete Vorlagen vom 30.12.2026. Für aktuelle Schritte und Vorlagen nutze die Links in der Tabelle.

## Projekt verstehen

- [Gradle-Befehle für App, Server und Tests](project/gradle.md)
- [Projektstruktur und Git](project/projektstruktur.md) · [HTML-Version](project/projektstruktur.html)
- [Architektur und Datenflüsse](project/architektur.md) · [Diagramme und PlantUML-Quellen](project/diagrams/)
- [Offene Aufgaben](TODO.md) · [App bedienen und bauen](../README.md)
