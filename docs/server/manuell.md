# ReSpool manuell einrichten

**Dein Einstieg mit Root-E-Mail und Passwort** · Behalte dein bisheriges AWS-Konto. Beginne mit [Abschnitt 1.1](#11-welches-konto-brauche-ich). Dort richtest du für dich einen persönlichen Zugang im selben Konto ein. Du legst die Ressourcen einzeln an, siehst nach jedem Abschnitt, was funktionieren muss, und entscheidest zum Schluss, wann die automatische Prüfung startet. Plane für den ersten Durchgang mehrere Etappen ein.

**Schon mit der bisherigen Anleitung begonnen?** Dein AWS-Konto, dein persönlicher IAM-Zugang und dein Firebase-Projekt können bleiben. Wenn du bereits einen IAM-Benutzer hast, verwende dessen tatsächlichen Namen überall dort, wo im Folgenden `respool-operator` steht. Vergleiche die Berechtigungen in Abschnitt 1.6 mit den neuen Vorlagen. Sie verweisen jetzt auf Ressourcen mit dem Namen `respool` oder dem Präfix `respool-`. Die Umbenennung im Projekt verändert keine bestehenden Cloud-Ressourcen. Falls du schon Funktionen oder Zeitpläne angelegt hast, prüfe zuerst die zugehörigen Rollen, Ressourcennamen und den Google-Rollenfilter in 8.2. Lass keine zwei Zeitpläne für dieselbe Aufgabe laufen.

**Drei Haltepunkte**

- **Nur lesen und lokal bauen** → Kapitel 1 lesen und das Paket in 2 bauen. Wenn du Kapitel 1 ausführst, änderst du deinen echten Kontozugang. Solange du nur lokal arbeitest, kannst du die IAM-Einrichtung bis zum Deployment verschieben.
- **Infrastruktur eingerichtet, Zeitpläne aus** → bis einschließlich Abschnitt 11. Die Ressourcen existieren dann wirklich und können Kosten verursachen. Die zugriffsgeschützte API ist erreichbar. Es laufen noch keine automatischen Abrufe.
- **Pilotbetrieb** → in Abschnitt 12 bewusst eine Messung auslösen, in Abschnitt 13 ein Gerät verbinden und erst in Abschnitt 14 die Zeitpläne starten. Schon die erste manuelle Messung fragt den echten Shop ab.

[Vorbereitung](#1-vorbereitung) · [Kosten](#3-kosten-und-betriebsmeldungen) · [Tabelle](#4-dynamodb) · [Rollen](#6-iam-rollen) · [Cognito](#7-cognito) · [Google](#8-firebase-und-google-cloud) · [Lambda](#9-lambda) · [Zeitpläne](#10-eventbridge-scheduler) · [Alarme](#11-cloudwatch) · [Test](#12-einzeltest) · [App](#13-android) · [Start](#14-start-und-abnahme) · [Betrieb](#15-betrieb) · [Fehlersuche](#16-fehlersuche)

![Systemarchitektur von ReSpool](../project/diagrams/architektur.svg)

## 1. Vorbereitung

[Konten verstehen](#11-welches-konto-brauche-ich) · [Root-Login](#12-mit-dem-bisherigen-root-zugang-anmelden-und-kontonummer-finden) · [MFA einrichten](#13-root-mit-einem-zweiten-faktor-absichern) · [Abrechnung](#14-zugriff-auf-die-kostenübersicht-vorbereiten) · [Benutzer anlegen](#15-deinen-persönlichen-iam-benutzer-anlegen) · [Rechte vergeben](#16-welche-rechte-soll-dieser-benutzer-bekommen) · [Login testen](#17-erste-anmeldung-als-respool-operator) · [Ablauf der Rechte](#18-was-passiert-nach-ablauf-der-berechtigungen) · [Meine Werte](#19-diese-werte-sammelst-du-während-der-einrichtung)

### 1.1 Welches Konto brauche ich?

**Für dich gilt der Weg „Ich habe bereits ein privates AWS-Konto mit Root-E-Mail und Passwort“. Behalte dieses Konto.** Du brauchst keine zweite Registrierung, keine neue Abrechnung und keine weitere E-Mail-Adresse bei AWS. In deinem vorhandenen Konto legst du einmalig den persönlichen Benutzer `respool-operator` an. Mit diesem Benutzernamen meldest du dich künftig in der AWS-Konsole an.

Stell dir vor, du möchtest später PLA Glow einschalten. Dann meldest du dich als `respool-operator` in AWS an und änderst in der Datenbank einen Schalter. Wenn du dagegen nur PLA Glow auf deinem Handy abonnieren möchtest, öffnest du die Android-App. Damit hast du zwei voneinander unabhängige Anmeldungen. Den bisherigen Root-Login brauchst du für die Ersteinrichtung und für spätere Änderungen an deinen eigenen Berechtigungen, falls du keinen anderen autorisierten Kontoverwalter hast.

| Begriff im Handbuch | Wer verwendet ihn? | Was machst du damit? |
|---|---|---|
| AWS-Konto | Du als Kontoinhaber | Hier liegen Server, Rechnung und Freikontingente. Die zwölfstellige Kontonummer bleibt gleich. |
| Root-Benutzer | Du mit deiner bisherigen E-Mail und deinem bisherigen Passwort | Du sicherst das Konto ab und richtest den ersten Verwaltungszugang ein. Root besitzt sehr weitreichende Rechte. |
| IAM-Benutzer `respool-operator` | Nur du mit eigenem Passwort und zweitem Faktor | Du richtest die Dienste ein und verwaltest später die Familien. IAM ist die Rechteverwaltung von AWS. |
| IAM-Richtlinie, englisch *policy* | AWS wertet diese Liste von Erlaubnissen aus | Du entscheidest, welche Aktionen eine Person oder ein Dienst ausführen darf. |
| IAM-Rolle, englisch *role* | In diesem Projekt ein Dienst oder die angemeldete App | Die Rolle gibt vorübergehende Rechte. Für die fünf Rollen in Abschnitt 6 und 7 erstellst du keine Passwörter. |
| Cognito-Benutzer | Du auf deinem Handy und jede weitere Person auf ihrem Gerät | Jeder erhält ein eigenes App-Konto für die persönliche Filamentauswahl. Auch bei fünf App-Nutzern brauchst du nur einen AWS-Verwalter. |
| Google-Dienstkonto | Die Versandfunktion | Es darf später über Firebase Nachrichten senden. Du meldest dich damit an keiner Benutzeroberfläche an. |

**Warum genau dieser Weg?** AWS empfiehlt für Personen grundsätzlich eine Anmeldung mit kurzlebigen Berechtigungen über einen bestehenden Identitätsanbieter. Für dein privates Einzelkonto mit Root-Anmeldung und dem Ziel, das Freikontingent zu erhalten, beschreibe ich einen IAM-Benutzer mit Konsolenpasswort und MFA. Falls du schon ein eingerichtetes AWS-Zugangsportal hast, kannst du stattdessen den dort vorhandenen autorisierten Verwaltungszugang nutzen. Die folgenden Benutzerrichtlinien mit MFA-Bedingung sind für die direkte IAM-Anmeldung ausgelegt.

**Hier bitte keine AWS-Organisation erstellen.** Falls ein Assistent „Enable IAM Identity Center with AWS Organizations“ anbietet, verlasse diesen Assistenten. AWS weist darauf hin, dass das Anlegen einer Organisation beim Free Plan zum Wechsel auf den kostenpflichtigen Plan und zum sofortigen Verfall von Free-Tier-Guthaben führen kann. Ein weiterer IAM-Benutzer im selben Konto benötigt keine Organisation und erhält kein separates Freikontingent. [AWS zu Identity Center und Free Plan](https://docs.aws.amazon.com/singlesignon/latest/userguide/enable-identity-center.html) · [AWS-Empfehlungen für IAM](https://docs.aws.amazon.com/IAM/latest/UserGuide/best-practices.html)

Die folgenden Klickpfade verwenden die englischen Menübezeichnungen. Die Suche oben in der AWS-Konsole findet die Dienste auch anhand ihrer Namen. Für die deutsche Oberfläche sind die wichtigsten Entsprechungen **Users = Benutzer**, **Policies = Richtlinien**, **Roles = Rollen**, **Permissions = Berechtigungen**, **Security credentials = Sicherheitsanmeldeinformationen**. Verwende einen Passwortmanager und eine Authenticator-App, die zeitbasierte Einmalcodes erzeugt. Bewahre Passwörter, QR-Codes und Einmalcodes privat auf.

### 1.2 Mit dem bisherigen Root-Zugang anmelden und Kontonummer finden

1. Öffne am PC [die AWS-Konsole](https://console.aws.amazon.com/). Wenn AWS eine Auswahl anzeigt, wähle **Root user** bzw. **Stammbenutzer**. Falls AWS stattdessen Kontonummer und Benutzernamen verlangt, wähle **Sign in using root user email** oder wechsle zur anderen Anmeldeart.
2. Gib die E-Mail-Adresse ein, mit der du dein AWS-Konto erstellt hast. Klicke auf **Next**, gib dein bisheriges Root-Passwort ein und melde dich an. Falls dich AWS direkt zur Registrierung eines zweiten Faktors auffordert, erledige zuerst 1.3.
3. Klicke oben rechts auf deinen Kontonamen. Kopiere die **Account ID** mit dem Kopiersymbol. Falls Bindestriche angezeigt werden, entferne sie in deiner privaten Notiz. Die fertige Nummer besteht aus zwölf Ziffern. Eine führende Null bleibt erhalten.
4. Schreib in deine Notiz `ACCOUNT_ID =` und die zwölf Ziffern. Wenn eine spätere Vorlage `ACCOUNT_ID` enthält, setzt du dort genau diese Ziffern ein. Den Wert musst du mir nicht schicken.
5. Prüfe, dass du das richtige private Konto geöffnet hast. Wenn du in diesem Konto bereits andere Personen oder geschäftliche Systeme verwaltest, lies vor einer Rechtevergabe den Hinweis in 1.6 zur Reichweite der Richtlinien.

**Zwischenstand** · Du bist in deinem bestehenden Konto und kennst seine Nummer. Es wurde noch kein ReSpool-Dienst eingerichtet.

### 1.3 Root mit einem zweiten Faktor absichern

MFA bedeutet, dass AWS zusätzlich zum Passwort zum Beispiel einen wechselnden Code vom Handy verlangt. Wenn dein Root-Login bereits durch MFA geschützt ist und du Zugriff darauf hast, überspringe die Registrierung und fahre mit 1.4 fort. Falls AWS dich schon während der ersten Anmeldung zur Einrichtung auffordert, kannst du direkt bei Schritt 2 anfangen und anschließend die Kontonummer aus 1.2 notieren. Lösche kein bestehendes Gerät.

1. Oben rechts Kontoname → **Security credentials**. Suche **Multi-factor authentication (MFA)** und wähle **Assign MFA device**.
2. Als Gerätenamen beispielsweise `aws-root-phone` eintragen. Wähle **Authenticator app** → **Next**. Ein vorhandener Passkey oder Sicherheitsschlüssel ist ebenfalls möglich. Die folgenden Schritte beschreiben die Authenticator-App.
3. **Show QR code** anklicken. Auf dem Handy die Authenticator-App öffnen → **+** bzw. **Konto hinzufügen** → **QR-Code scannen**. Scanne den Code auf dem PC. Gib dem Eintrag auf dem Handy einen eindeutigen Namen wie „AWS Root“.
4. Trage den aktuellen Code in **MFA code 1** ein. Warte, bis die App den nächsten Code anzeigt, und trage diesen in **MFA code 2** ein. Dann **Add MFA** anklicken. Falls AWS nur ein Feld zeigt, folge der angezeigten Abfrage.
5. Kontrolliere, dass das Gerät in der MFA-Liste erscheint. Stelle sicher, dass du weiterhin auf das E-Mail-Postfach und die hinterlegte Telefonnummer für die Kontowiederherstellung zugreifen kannst. Ein zweites, separat verwahrtes MFA-Gerät ist sinnvoll, falls das Handy verloren geht.
6. Bei einer neuen MFA-Einrichtung einmal abmelden und den Root-Login mit dem neuen zweiten Faktor testen. Bei Problemen erst die Anmeldung wiederherstellen, bevor du weitere Rechte vergibst.

[Root-MFA in der AWS-Konsole](https://docs.aws.amazon.com/IAM/latest/UserGuide/enable-virt-mfa-for-root.html) · [Schutz des Root-Zugangs](https://docs.aws.amazon.com/IAM/latest/UserGuide/root-user-best-practices.html)

### 1.4 Zugriff auf die Kostenübersicht vorbereiten

**Angemeldet als Root.** Der neue Benutzer soll in Abschnitt 3 ein Budget anlegen können. AWS trennt dafür zwei Dinge. Der Kontoinhaber muss den IAM-Zugriff auf bestimmte Abrechnungsseiten grundsätzlich zulassen. Zusätzlich braucht der konkrete Benutzer die Rechte aus 1.6.

1. Öffne oben rechts das Kontomenü → **Account**. Scrolle zur Überschrift **IAM User and Role Access to Billing Information**. Bei einer langen Seite hilft die Browsersuche nach `Billing Information`.
2. Steht dort bereits **Activated**, ändere nichts. Sonst klicke **Edit**, markiere **Activate IAM Access** und bestätige mit **Update** bzw. **Save changes**.
3. Prüfe den neuen Status. Die Einstellung gilt für das gesamte AWS-Konto. Andere Benutzer oder Rollen, die passende Abrechnungsrechte bereits besitzen, können diese nun ebenfalls nutzen. Wenn das für ein geteiltes Konto unerwünscht ist, belasse die Einstellung und lasse das Budget vom zuständigen Abrechnungsverwalter einrichten.
4. Falls das Feld fehlt, kontrolliere die Anmeldeart. Diese Kontoeinstellung ist dem Root-Benutzer vorbehalten. [AWS zum Zugriff auf die Abrechnung](https://docs.aws.amazon.com/cost-management/latest/userguide/control-access-billing.html)

### 1.5 Deinen persönlichen IAM-Benutzer anlegen

**Weiterhin als Root angemeldet.** Der folgende Benutzer gehört ausschließlich dir. Er braucht ein eigenes Passwort und einen eigenen zweiten Faktor. Du erzeugst keine AWS-Zugriffsschlüssel.

1. Gib in der Suchleiste oben `IAM` ein und öffne **IAM – Identity and Access Management**. Du kannst auch [direkt zu IAM](https://console.aws.amazon.com/iam/) gehen. Links unter **Access management** auf **Users** klicken.
2. Suche in der Liste nach `respool-operator`. Gibt es bereits einen solchen Benutzer, prüfe zuerst, wem er gehört und welche Rechte er hat. Für einen bereits autorisierten eigenen Zugang brauchst du keinen gleichnamigen zweiten Benutzer. Die Anleitung geht im Folgenden von einem neuen Benutzer aus.
3. Klicke **Create user**. In **User name** genau `respool-operator` eintragen. Das ist der Benutzername, mit dem du später die AWS-Konsole öffnest.
4. Markiere **Provide user access to the AWS Management Console**. Falls AWS Identity Center vorschlägt, wähle für den hier beschriebenen Einzelkonto-Weg **I want to create an IAM user**.
5. Wähle **Custom password**. Lass im Passwortmanager ein neues, langes und eindeutiges Passwort erzeugen und unter „AWS respool-operator“ speichern. Da du den Zugang für dich selbst anlegst und das endgültige Passwort direkt festlegst, kannst du **Users must create a new password at next sign-in** abwählen. Erzwingt dein Konto den Wechsel, lass die Einstellung aktiv und speichere beim ersten Login das neue Passwort.
6. Klicke **Next**. Auf **Set permissions** kannst du **Attach policies directly** wählen und vorerst alle Häkchen leer lassen. Keine Gruppe auswählen und keine Rechte von einem anderen Benutzer kopieren. Die drei passenden Richtlinien kommen nach der MFA-Einrichtung. Die **Permissions boundary** bleibt unverändert.
7. Klicke **Next**, prüfe den Namen und **Console access enabled**. Danach **Create user**. Kopiere die angezeigte **Console sign-in URL** in den Passwortmanager. Sie hat das Format `https://ACCOUNT_ID.signin.aws.amazon.com/console/`. Falls der Assistent einen anderen Link mit deinem Kontoalias angibt, verwende diesen.
8. Öffne wieder **IAM → Users → respool-operator → Security credentials → Assign MFA device**. Wiederhole die Authenticator-Schritte aus 1.3 mit Gerätename `aws-respool-phone`. Auf demselben Handy kannst du einen zweiten Eintrag „AWS ReSpool“ anlegen. Scanne dafür den **neuen** QR-Code. Der Root-Code gehört zum anderen Benutzer.
9. Kontrolliere beim neuen Benutzer **Console access** aktiv, **MFA** zugewiesen, unter **Access keys** keine Schlüssel. Bleibe für 1.6 in der Root-Sitzung.

[AWS-Assistent für IAM-Benutzer](https://docs.aws.amazon.com/IAM/latest/UserGuide/id_users_create.html) · [MFA für den IAM-Benutzer einrichten](https://docs.aws.amazon.com/IAM/latest/UserGuide/id_credentials_mfa_enable_virtual.html)


### 1.6 Welche Rechte soll dieser Benutzer bekommen?

**Die kurze Antwort** · Für das spätere Ein- und Ausschalten der Familien genügt `ReSpoolOperations`. Beim Aufbau muss derselbe Benutzer vorübergehend mehr können, etwa Rollen, Funktionen und Zeitpläne anlegen. Die beiden Einrichtungsrichtlinien enden zu einem von dir gesetzten Zeitpunkt. Du brauchst weder `AdministratorAccess` noch `PowerUserAccess` anzuhängen.

| In AWS zu vergebender Richtlinienname | Zum Kopieren öffnen | Wann brauchst du das? |
|---|---|---|
| `ReSpoolOperations` | [operations.json](templates/iam/operations.json) | Dauerhaft. Tabellennamen in Frankfurt sehen, die ReSpool-Tabelle finden, Familien anlegen und ändern, Freigabeanfragen lesen. |
| `ReSpoolSetupIAM` | [setup-iam.json](templates/iam/setup-iam.json) | Vorübergehend. Rollen für ReSpool einrichten und passenden Diensten zuordnen, Kosten einsehen, Budgets verwalten und bei Bedarf CloudShell für 7.2 nutzen. |
| `ReSpoolSetupServices` | [setup-services.json](templates/iam/setup-services.json) | Vorübergehend. Tabelle, Cognito, Funktionen, Protokolle, Alarme, SNS und Zeitpläne einrichten, App-Konten einladen und die Ergebnisse prüfen. |

**Reichweite** · Diese Vorlagen sind für dich als vertrauenswürdigen Eigentümer des privaten Kontos gedacht. Die Familienrichtlinie kann ganze Zeilen unter `FAMILY_CONFIG` schreiben, also auch Namen oder Slugs. Sie darf keine persönlichen Abos oder Geräte lesen. Während der Einrichtung sind die Rechte umfangreicher. Einige Lese- und Budgetrechte gelten kontoweit, Cognito-Verwaltung kann weitere Pools in Frankfurt betreffen. Wer die Rollenrichtlinien und den Lambda-Code ändern darf, kann sich indirekt weitergehenden Zugriff verschaffen. Die Vorlagen bilden keine sichere Trennung für fremde Administratoren. Die Namen der Aktionen und die Struktur sind offline geprüft. Je nach Konsolenansicht und Kontoeinstellungen können einzelne zusätzliche Berechtigungen nötig sein. In 1.8 findest du die Prüfschritte. Bei einem geteilten oder geschäftlich genutzten Konto zuerst die Kontoverwaltung einbeziehen.

**Die drei Dateien vorbereiten**

1. Öffne die drei Links in der Tabelle einzeln. Kopiere jeweils vom ersten `{` bis zum letzten `}` in eine eigene Datei in einem privaten Arbeitsordner. Verwende einen Texteditor wie VS Code. Bei der Browserfassung findest du die Vorlagen im Anhang. Die Originale im Projekt können unverändert bleiben.
2. Ersetze in jeder Arbeitskopie mit **Suchen und Ersetzen → Alle ersetzen** den Text `ACCOUNT_ID` durch die Nummer aus 1.2. Beispiel mit einer erfundenen Nummer. Aus `arn:aws:dynamodb:eu-central-1:ACCOUNT_ID:table/respool` wird `arn:aws:dynamodb:eu-central-1:123456789012:table/respool`. Die Anführungszeichen in der Datei bleiben erhalten.
3. Lege für die beiden Einrichtungsdateien ein Ende in der nahen Zukunft fest, beispielsweise den Abend des nächsten Tages. `END_UTC` bedeutet Datum und Uhrzeit der Weltzeit UTC. Verwende das Format `YYYY-MM-DDThh:mm:ssZ`. Für **31. Dezember 2026, 20 Uhr in Deutschland** wäre der Wert `2026-12-31T19:00:00Z`. Im deutschen Winter liegt UTC eine Stunde, im Sommer zwei Stunden zurück. Verwende beim Nacharbeiten ein eigenes zukünftiges Datum. Eine Weltuhr mit UTC hilft bei der Umrechnung.
4. Ersetze **alle** Vorkommen von `END_UTC` in `setup-iam.json` und `setup-services.json` durch denselben Wert. `operations.json` hat kein Ablaufdatum. Die wiederholten Bedingungen sind gewollt. Jede einzelne Erlaubnis verlangt eine mit MFA angemeldete Sitzung.
5. Suche abschließend noch einmal nach `ACCOUNT_ID` und `END_UTC`. Es darf keinen Treffer mehr geben. Gib diese Dateien nur in der AWS-Konsole ein. [AWS-Beispiel zu Zeitgrenzen und MFA](https://docs.aws.amazon.com/IAM/latest/UserGuide/reference_policies_examples_aws_mfa-dates.html)

**Jede Richtlinie einmal anlegen**

1. Weiter als Root → **IAM → Policies → Create policy**. Auf Deutsch **Richtlinien → Richtlinie erstellen**. Diese Richtlinie soll später an deinem Benutzer hängen. Die Rollen für den Server folgen erst in 6.
2. Im **Policy editor** rechts oben **JSON** anklicken. Ins Textfeld klicken, den gesamten voreingestellten Inhalt markieren und durch deine vorbereitete Kopie von `operations.json` ersetzen. Keine Überschrift und keine Markdown-Zeichen mitkopieren.
3. Unterhalb des Editors auf rote Fehler achten. Bei einem Fehler in einem Datum, einer Kontonummer oder einer Klammer die Eingabe korrigieren. Erklärt eine Warnung, dass Aktionen Zugriff auf mehrere Ressourcen haben, prüfe die genannte Zeile gegen den Zweck in der Tabelle. Im Zweifel die betroffene Berechtigung vor dem Speichern klären.
4. **Next** wählen. Bei **Policy name** `ReSpoolOperations` eintragen, optional als Beschreibung „Manage ReSpool families“. Keine Tags erforderlich. **Create policy** anklicken.
5. Wiederhole Schritte 1–4 mit `setup-iam.json` unter dem Namen `ReSpoolSetupIAM` und anschließend mit `setup-services.json` unter `ReSpoolSetupServices`. Die drei Dateien bleiben getrennt. AWS begrenzt die [Größe jeder verwalteten Richtlinie](https://docs.aws.amazon.com/IAM/latest/UserGuide/reference_iam-quotas.html). Bei **Policies** kannst du nach `ReSpool` filtern. Du solltest jetzt drei selbst verwaltete Richtlinien sehen.

**Jetzt dem Benutzer zuweisen**

1. **IAM → Users → respool-operator → Permissions → Add permissions → Add permissions** öffnen. **Attach policies directly** wählen. Bei **Filter by Type** kannst du **Customer managed** auswählen.
2. Suche nach `ReSpool`. Markiere genau `ReSpoolOperations`, `ReSpoolSetupIAM` und `ReSpoolSetupServices`. Klicke **Next** und dann **Add permissions**.
3. Beim Benutzer unter **Permissions** prüfen, dass diese drei Richtlinien aufgeführt sind. Eine eventuell von AWS für den ersten Passwortwechsel angelegte zusätzliche Berechtigung ist separat zu erkennen.
4. Wenn du heute nur die Familienrechte vorbereiten willst, hänge zunächst allein `ReSpoolOperations` an. Die Einrichtung ab Abschnitt 3 benötigt zusätzlich die beiden zeitlich begrenzten Freigaben.

Die Vorlagen erlauben `iam:PassRole` nur für bestimmte Rollen und die dazugehörigen Dienste. Damit darfst du z. B. der Prüf-Lambda ihre Rolle zuweisen. Ein Passwort für diese Rolle gibt es nicht. [Richtlinien anlegen](https://docs.aws.amazon.com/IAM/latest/UserGuide/access_policies_create-console.html) · [Berechtigungen zuweisen](https://docs.aws.amazon.com/IAM/latest/UserGuide/id_users_change-permissions.html) · [Bedeutung von PassRole](https://docs.aws.amazon.com/IAM/latest/UserGuide/id_roles_use_passrole.html)

### 1.7 Erste Anmeldung als respool-operator

1. Melde dich über das Kontomenü oben rechts mit **Sign out** aus der Root-Sitzung ab. Verwende für den nächsten Test ein privates Browserfenster. So erkennst du, ob die neue Anmeldung wirklich funktioniert.
2. Öffne die in 1.5 gespeicherte Anmelde-URL. Alternativ [AWS-Anmeldung](https://signin.aws.amazon.com/) → **IAM user** wählen. Bei **Account ID or alias** die zwölfstellige AWS-Kontonummer eingeben, wenn das Feld noch leer ist.
3. Benutzername `respool-operator`, dazu das neue IAM-Passwort. Bei der MFA-Abfrage den Code des Handy-Eintrags **AWS ReSpool** verwenden. Bei einem erzwungenen Passwortwechsel das endgültige Passwort im Passwortmanager speichern und dich noch einmal anmelden.
4. Oben rechts im Kontomenü müssen `respool-operator` und dieselbe zwölfstellige Kontonummer wie zuvor stehen. Kontrolliere in der Regionsauswahl daneben **Europe (Frankfurt) · eu-central-1**. Billing und IAM sind globale Dienste. Nach dem Wechsel in einen regionalen Dienst die Region erneut prüfen.
5. Gib oben `DynamoDB` ein und öffne **Tables**. Vor dem Anlegen der Tabelle darf die Liste leer sein. Der Aufruf der Tabellenliste sollte erlaubt sein. Auf der AWS-Startseite können einzelne fremde Dienst-Kacheln mangels Berechtigung Fehler zeigen. Relevant ist jeweils die für den Schritt benötigte Funktion.
6. Öffne mit den aktiven Einrichtungsrechten **IAM → Roles** und suche nach `respool-`. Prüfe in DynamoDB die Tabelle `respool` und unter **Lambda → Functions** denselben Namensanfang. Findest du bereits solche Ressourcen, zuerst klären, zu welcher Installation sie gehören. Die Anleitung setzt eine neue Installation voraus.
7. Öffne **Billing and Cost Management → Budgets** und kontrolliere, ob die Budgetliste erscheint. Für den ersten Test noch kein Budget erstellen. Bei fehlendem Zugriff zuerst 1.4, die drei Zuweisungen und den Ablaufzeitpunkt kontrollieren. Neue IAM-Änderungen können kurz verzögert wirksam werden.

[Anmeldung mit Kontonummer und IAM-Benutzernamen](https://docs.aws.amazon.com/signin/latest/userguide/introduction-to-iam-user-sign-in-tutorial.html)

**Wann bin ich fertig mit dem AWS-Zugang?**

- [ ] Ich habe weiterhin genau mein bisheriges AWS-Konto mit derselben Kontonummer.
- [ ] Der Root-Login und der Login `respool-operator` haben jeweils ein eigenes Passwort und einen eigenen zweiten Faktor.
- [ ] Die Root-Sitzung ist geschlossen. Im Kontomenü steht `respool-operator`.
- [ ] Die Region für DynamoDB ist Frankfurt. Ich kann die Tabellenliste und mit Einrichtungsrechten die Budgetliste öffnen.
- [ ] Ich kenne das Ende der Einrichtungsberechtigungen und habe keine dauerhaften AWS-Zugriffsschlüssel angelegt.

### 1.8 Was passiert nach Ablauf der Berechtigungen?

Bei `END_UTC` fallen die beiden zusätzlichen Erlaubnisse automatisch weg. Die Richtlinien bleiben in der Liste sichtbar. Die Tabelle, der Server, das Budget und die Zeitpläne laufen unverändert weiter, weil die Dienste eigene Rollen verwenden. Die Freigabe von Familien bleibt über `ReSpoolOperations` möglich. Das Ablaufdatum ist keine Kostensperre.

**Vorzeitig beenden** · Wenn du fertig bist, kannst du vor dem Ablauf beide Einrichtungsrichtlinien über den für IAM zuständigen Kontoverwalter entfernen. Falls in deinem Einzelkonto nur Root die Benutzerrechte verwalten kann, verwende diesen Zugang kurz für die Änderung. **IAM → Users → respool-operator → Permissions** → nur die beiden `ReSpoolSetup…`-Richtlinien markieren → **Remove permissions** → bestätigen. `ReSpoolOperations` bleibt zugewiesen. Anschließend den Verwaltungszugang abmelden.

**Später fortsetzen, einen Nutzer einladen oder Zeitpläne ändern** · Für Aufgaben außerhalb der Familienverwaltung brauchst du wieder passende Rechte. Öffne mit dem für IAM zuständigen Zugang **IAM → Policies → ReSpoolSetupServices → Edit → JSON**. Ersetze sämtliche bisherigen Ablaufzeiten durch einen neuen nahen UTC-Zeitpunkt. **Next → Save changes**, die neue Version als Standardversion setzen. Bei Bedarf für `ReSpoolSetupIAM` wiederholen. Prüfe vor jedem Speichern unter **Entities attached**, dass die Richtlinie ausschließlich für deinen vorgesehenen Zugang gilt. Eine bearbeitete Richtlinie gilt für alle, denen sie zugewiesen ist. Wurde sie abgehängt, weise sie wie in 1.6 erneut zu. Hat AWS bereits fünf Richtlinienversionen gespeichert, vor dem Anlegen einer weiteren Version die ältesten nicht mehr benötigten Versionen prüfen. [IAM-Richtlinienversionen](https://docs.aws.amazon.com/IAM/latest/UserGuide/access_policies_managed-versioning.html)

**Woher kommt „Access denied“?** Lies in der Meldung das Feld für die verweigerte Aktion, z. B. `iam:PassRole`, und den Ressourcennamen. Prüfe zuerst den angemeldeten Benutzernamen, MFA, Region, Uhrzeit in UTC und die Namen der Rollen. Eine Meldung für `dynamodb:Scan` ist bei dieser Einrichtung zu erwarten, wenn der Datenexplorer automatisch die ganze Tabelle laden will. Schalte auf **Query** um und gib `FAMILY_CONFIG` ein. Die Konsole kann zusätzliche Leseaktionen anfordern. Bei einer tatsächlich fehlenden Berechtigung diese einzelne Aktion prüfen. Erweitere den Zugang nicht pauschal auf Administratorrechte.

### 1.9 Diese Werte sammelst du während der Einrichtung

Für den nächsten Abschnitt reicht die AWS-Kontonummer. Die restlichen Werte entstehen erst in den späteren Kapiteln. Lass die entsprechenden Felder bis dahin frei. Das benötigte Google-Konto für Firebase wählst du in Abschnitt 8. Auf dem Android-Gerät müssen Google Play-Dienste und ein Browser vorhanden sein.


| Platzhalter | Fundstelle | Erkennungsmerkmal |
|---|---|---|
| `ACCOUNT_ID` | AWS-Kontomenü | 12 Ziffern |
| `USER_POOL_ID` | Cognito → User pools → ausgewählter Pool | `eu-central-1_AbCd12345` mit Unterstrich |
| `CLIENT_ID` | User pool → App clients → ReSpool Android | ID des öffentlichen App-Clients |
| `LOGIN_URL` | User pool → Domain | `https://YOUR-PREFIX.auth.eu-central-1.amazoncognito.com` ohne abschließenden Schrägstrich |
| `IDENTITY_POOL_ID` | Cognito → Identity pools | `eu-central-1:xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx` mit Doppelpunkt |
| `API_URL` | Lambda → API → Function URL | `https://…lambda-url.eu-central-1.on.aws/` |
| `PROJECT_ID` | Firebase → Project settings → General | Projekt-ID als Text, z. B. `my-respool-abc` |
| `PROJECT_NUMBER` | dieselbe Seite | numerische Google-Projektnummer |
| `SERVICE_ACCOUNT` | Google Cloud → IAM & Admin → Service Accounts | vollständige Dienstkonto-E-Mail |

**Wichtig für spätere Updates** · Diese Einrichtung hat keinen CloudFormation-Stack. Die [automatisierte Variante](betrieb.md) liest Stack-Ausgaben und verwaltet zum Teil dieselben Namen. Verwende für diese manuelle Installation auch für Einladungen, Start, Stopp und Updates die Konsole. Ein späterer Wechsel erfordert eine geplante Übernahme der bestehenden Ressourcen.

## 2. Lokales Paket

**Wo du jetzt arbeitest** · Auf deinem PC in Android Studio. Für diesen Schritt brauchst du keine Anmeldung bei AWS. Unter „Projektstamm“ ist der Ordner gemeint, in dem `gradlew`, `app/`, `shared/` und `server/` nebeneinander liegen.

### 2.1 Projekt öffnen und JDK 21 einrichten

Du brauchst für alle drei Module nur **ein vollständiges JDK 21**. Der Server läuft auch bei AWS mit Java 21. Die App und das gemeinsame Modul erzeugen weiterhin Java-17-Bytecode. Dafür reicht derselbe Compiler aus JDK 21. Für den lokalen Build genügen die Projektdateien aus Git und die unten beschriebenen Werkzeuge. AWS- und Firebase-Konfigurationsdateien brauchst du erst später.

**Falls du bereits einen Fehler mit `languageVersion=17` gesehen hast**, prüfe zuerst deinen lokalen Projektstand. Öffne im Projektfenster `server/build.gradle.kts` und `shared/build.gradle.kts`. In beiden Dateien muss `jvmToolchain(21)` stehen. Siehst du noch die alte Toolchain, übernimm zuerst den aktualisierten Projektstand mit allen drei Gradle-Moduldateien. Die Angaben `JVM_17` und `VERSION_17` für das Ausgabeformat bleiben bestehen. Fahre bei geöffnetem Projekt mit Schritt 2 fort.

1. Öffne in Android Studio **File → Open** und wähle den gesamten Projektstamm. Warte, bis die erste Gradle-Synchronisierung abgeschlossen ist oder eine Fehlermeldung erscheint.
2. Unter Windows öffne **File → Settings** mit **Strg + Alt + S**. Gehe links zu **Build, Execution, Deployment → Build Tools → Gradle**. Wähle bei mehreren Projekten ReSpool.
3. Öffne die Auswahlliste **Gradle JDK**. Ist bereits ein vollständiges JDK 21 wie `jbr-21` oder `temurin-21` vorhanden, wähle es aus. Andernfalls klicke **Download JDK…**. Stelle **Version** auf **21**, wähle als **Vendor** zum Beispiel **Eclipse Temurin**, behalte den vorgeschlagenen Speicherort und klicke **Download**. Warte auf den Abschluss und prüfe, ob das heruntergeladene JDK 21 ausgewählt ist. Bestätige mit **Apply → OK**.
4. Wähle **File → Sync Project with Gradle Files**. Warte auf den Abschluss der Synchronisierung. Die Java-Laufzeit von Android Studio selbst bleibt unverändert. [JDK-Auswahl in Android Studio](https://developer.android.com/build/jdks#gradle-jdk)
5. Zur Kontrolle öffne **View → Tool Windows → Gradle**, klicke **Execute Gradle Task** (Elefantensymbol) und starte `:server:javaToolchains`. Im Ausgabefenster sollte **bei derselben Installation** sowohl `Language Version: 21` als auch `Is JDK: true` stehen. Dann kannst du mit 2.2 fortfahren.

**Falls die Auswahl fehlt oder Gradle kein JDK 21 findet** · Falls du bereits ein JDK 21 hast, verwende dessen Installationsordner. Andernfalls lade [Eclipse Temurin 21](https://adoptium.net/temurin/releases/?version=21&os=windows&arch=x64&package=jdk) für **Windows → x64 → JDK → .msi** herunter und installiere es. Öffne den Installationsordner im Explorer und prüfe, dass er `bin\javac.exe` enthält. Über **Add JDK…** kannst du den Ordner oberhalb von `bin` auswählen. Falls deine Studio-Version nur **Gradle Daemon JVM criteria** anzeigt, kannst du Gradle den Compiler direkt bekannt machen.

1. Drücke **Win + R**, gib `%USERPROFILE%\.gradle` ein und bestätige mit **Enter**. Bei einem selbst gesetzten `GRADLE_USER_HOME` öffne stattdessen diesen Ordner.
2. Öffne dort `gradle.properties` im Texteditor oder erstelle die Datei ohne zusätzliche Endung `.txt`. Ergänze die folgende Zeile. Ersetze den Beispielpfad durch den tatsächlichen JDK-Ordner, verwende Schrägstriche und lasse die Anführungszeichen weg. Falls die Eigenschaft schon existiert, hänge den Pfad mit einem Komma an. Die Einstellung gilt für deinen Windows-Benutzer und bleibt außerhalb des Repositorys.

   ```properties
   org.gradle.java.installations.paths=C:/Program Files/Eclipse Adoptium/jdk-21.0.XX.Y-hotspot
   ```

3. Speichere die Datei. Wiederhole die Synchronisierung und die Kontrolle aus Schritt 4 und 5. Falls Gradle weiterhin die alte Liste anzeigt, beende laufende Builds und öffne im Projektstamm ein PowerShell-Fenster. Setze für dieses Fenster den tatsächlichen JDK-Pfad ein und beende die Gradle-Hintergrundprozesse. Synchronisiere anschließend das Projekt erneut. [Gradle-Dokumentation zur Erkennung von JDKs](https://docs.gradle.org/current/userguide/toolchains.html#sec:custom_loc)

   ```powershell
   $env:JAVA_HOME = 'C:/Program Files/Eclipse Adoptium/jdk-21.0.XX.Y-hotspot'
   .\gradlew.bat --stop
   .\gradlew.bat :server:javaToolchains
   ```

### 2.2 Server-ZIP bauen

1. Öffne **Tools → SDK Manager**. Prüfe unter **SDK Platforms** die Android-Plattform 35 und unter **SDK Tools → Show Package Details** die Android SDK Build-Tools 35.0.0. Installiere fehlende Pakete mit **Apply**. Für ein späteres Update einer vorhandenen ReSpool-App brauchst du denselben Android-Signaturschlüssel.
2. Öffne **View → Tool Windows → Gradle**. Klicke auf **Execute Gradle Task**, gib `:server:lambdaZip` ein und warte auf **BUILD SUCCESSFUL**. Alternativ kannst du im Projektstamm unter Windows in PowerShell `.\gradlew.bat :server:lambdaZip` ausführen. Das Terminal verwendet für den Gradle-Start `JAVA_HOME` oder Java aus dem `PATH`. Wenn Java nur in Android Studio eingerichtet ist, nutze das Gradle-Fenster. Unter Linux oder macOS lautet der Terminalbefehl

```bash
./gradlew :server:lambdaZip
```

3. Öffne `server/build/distributions/respool.zip` im Archivmanager. Auf oberster Ebene liegt `lib/`, darin unter anderem `server.jar` und die weiteren JARs. Dieses Archiv ist der Server. Du lädst es später für Prüfung und API hoch. Der Versand bekommt je nach Google-Konfiguration eine eigene Kopie.
4. Lege außerhalb des Repositorys einen Arbeitsordner für die angepassten [IAM-Vorlagen](templates/iam), die spätere Google-Konfiguration und eine Kopie des ZIPs an. Öffne JSON-Dateien mit einem Texteditor. Die Dateien `operations.json` und `setup-*.json` kennst du aus Abschnitt 1.6. Die übrigen Vorlagen verwendest du für die Rollen ab Abschnitt 6. Ersetze in den Rollen-Kopien **alle** Vorkommen von `ACCOUNT_ID`. `IDENTITY_POOL_ID` folgt in Abschnitt 7. Belasse die Anführungszeichen.
5. Prüfe die vorhandene `app/google-services.json` lokal. Die Felder `project_info.project_id` und `client[].client_info.android_client_info.package_name` müssen zum gewählten Projekt und `de.respool` passen. Falls die Datei fehlt oder nur den früheren Paketnamen enthält, lade sie in Abschnitt 8.1 neu herunter. Ändere den Paketnamen in der Datei niemals von Hand.

Gradle erstellt hier ausschließlich lokale Dateien. Du brauchst weder eine installierte AWS CLI noch einen laufenden Deployment-Prozess. Unter Windows heißt der Wrapper `gradlew.bat`.

## 3. Kosten und Betriebsmeldungen

**Angemeldet als** `respool-operator` mit den drei Richtlinien aus 1.6. Ab jetzt legst du die Betriebsressourcen in deinem bestehenden Konto an. Sieh unter [Billing and Cost Management](https://console.aws.amazon.com/cost-management/) → **Free Tier** und **Bills** nach, welche Kontingente schon belegt sind. Prüfe bei neueren Konten auch Plan, Guthaben und Ablaufdatum im [AWS-Kontomodell](https://docs.aws.amazon.com/awsaccountbilling/latest/aboutv2/free-tier.html).

Die Tabelle reserviert 20 der laut [DynamoDB-Preisseite](https://aws.amazon.com/dynamodb/pricing/) im entsprechenden Freikontingent enthaltenen 25 Lese- und 25 Schreibeinheiten. Die Konfiguration verwendet fünf eigene CloudWatch-Metriken und neun Standardalarme. Prüfe die verbleibenden [CloudWatch-Kontingente](https://aws.amazon.com/cloudwatch/pricing/) und das [Kostenmodell des Projekts](../archive/server-tracking-konzept-v2.md#7-kapazität-und-kosten). Ein bereits genutztes Konto kann schon bei der Einrichtung über einer Grenze liegen.

### 3.1 Kostenwarnung per E-Mail

Ein Budget informiert dich über angefallene Kosten. Das folgende Beispiel setzt die erste Warnung bei zehn US-Cent. Der Betrag von einem Dollar ist der Bezugswert für den Monat. Du überweist ihn nicht an AWS. Abrechnung und Meldung können zeitlich auseinanderliegen.

1. Billing → **Budgets → Create budget → Customize (advanced) → Cost budget**.
2. Name `respool`, Zeitraum **Monthly**, wiederkehrend, Start im aktuellen Monat, **Fixed**, Betrag **1 USD**. Alle Kontokosten einbeziehen. So erfasst die Warnung auch Dienste ohne Projekt-Tag.
3. **Add an alert threshold** → **Actual**, **Absolute value**, `0.10` USD. Alternativ sind 10 % bei einem Monatsbudget von 1 USD gleichwertig. Als Empfänger deine Betriebs-E-Mail eintragen.
4. Keine automatische Aktion auswählen. Vorschau kontrollieren und Budget erstellen. Die Warnung kann verzögert eintreffen und sperrt keine Ausgaben. [AWS-Anleitung für Kostenbudgets](https://docs.aws.amazon.com/cost-management/latest/userguide/create-cost-budget.html)

### 3.2 Technische Warnungen per SNS

1. [Amazon SNS](https://console.aws.amazon.com/sns/v3/home?region=eu-central-1) → **Topics → Create topic**. Typ **Standard**, Name `respool-alerts`. Die Standard-Zugriffsrichtlinie für das eigene Konto belassen.
2. Im Topic **Create subscription** wählen. Protokoll **Email**, Endpoint deine Betriebs-E-Mail. Speichern und in der erhaltenen E-Mail **Confirm subscription** anklicken.
3. Unter **Subscriptions** sollte nach der Bestätigung eine Subscription-ID erscheinen. Steht dort noch **Pending confirmation**, prüfe die E-Mail und den Bestätigungslink. Optional über **Publish message** eine eindeutig bezeichnete Testmail an deine eigenen bestätigten Empfänger senden. [SNS-E-Mail-Einrichtung](https://docs.aws.amazon.com/sns/latest/dg/sns-email-notifications.html)

SNS verschickt Betriebswarnungen. Filamentmeldungen gehen später ausschließlich über Firebase an die berechtigten Geräte.

## 4. DynamoDB

1. [DynamoDB](https://console.aws.amazon.com/dynamodbv2/home?region=eu-central-1) → **Tables → Create table**. Tabellenname `respool`. **Partition key** `pk` als **String**, **Sort key** `sk` ebenfalls als **String**. Kleinbuchstaben sind verbindlich.
2. **Customize settings** wählen. Tabellenklasse **DynamoDB Standard**, Kapazitätsmodus **Provisioned**. Für **Read capacity** und **Write capacity** jeweils **Auto scaling** ausschalten und den festen Wert **20** eintragen. Prüfe beide Werte in der Vorschau. [AWS zur Kapazitätseinstellung](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/AutoScaling.Console.html)
3. AWS-eigene Standardverschlüsselung beibehalten, **Deletion protection** einschalten. Keine sekundären Indizes, Replikate, Streams oder kostenpflichtige Wiederherstellung einrichten. **Create table**, Status **Active** abwarten. Ohne zusätzliche Sicherung kannst du versehentlich gelöschte Messwerte nicht wiederherstellen.
4. Tabelle öffnen → **Additional settings → Time to Live (TTL) → Turn on**. Attribut `expiresAt` exakt so eingeben und bestätigen. Der Server speichert dort Unix-Sekunden. Die automatische Löschung erfolgt zeitversetzt. Die App fragt 30 Tage ab, Messblöcke laufen 35 Tage nach Tagesende ab. [TTL einrichten](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/time-to-live-ttl-how-to.html)
5. **Explore table items** öffnen, die Tabelle auswählen und **Create item** anklicken. Zum Einstieg nur PLA Basic anlegen. Entweder diese vier Felder im Formular eintragen oder den ersten Block aus den [25 Kopiervorlagen](templates/familien.md) im Modus **DynamoDB JSON** einsetzen.

| Attribut | Typ | Wert |
|---|---|---|
| `pk` | String | `FAMILY_CONFIG` |
| `sk` | String | `pla-basic-filament` |
| `name` | String | `PLA Basic` |
| `enabled` | Boolean | `true` |

6. **Create item** bestätigen. Unter **Explore table items → Query** als Partition Key `FAMILY_CONFIG` eingeben, den Sort Key offen lassen und **Run** wählen. Genau ein Eintrag mit einem echten Boolean muss erscheinen. Der Text `"true"` würde die Familie nicht freischalten.

Für den ersten Test bleibt es bei diesem Eintrag. Wer alle Familien direkt anlegen möchte, verwendet die übrigen 24 Blöcke schon jetzt. Der erste Abruf prüft dann alle 17 aktiven Familien. Die Datei [families.json](../../infra/families.json) ist die fachliche Liste. In DynamoDB kommt jede Familie in ein eigenes Item.

## 5. Protokollgruppen

Öffne [CloudWatch](https://console.aws.amazon.com/cloudwatch/home?region=eu-central-1) → **Logs → Log groups**. Lege über **Create log group** jede der drei Gruppen einzeln an. Wähle **Standard** und **Retention 14 days**. Falls die Aufbewahrung erst danach angeboten wird, öffne die Gruppe und ändere **Retention setting** auf zwei Wochen.

- `/aws/lambda/respool-poll`
- `/aws/lambda/respool-dispatch`
- `/aws/lambda/respool-api`

**Kontrolle** · Alle drei Gruppen sind in Frankfurt sichtbar. Die späteren Rollen dürfen jeweils Protokollstreams anlegen und schreiben. Das Anlegen der Gruppen selbst bleibt beim Betreiber.

## 6. IAM-Rollen

**Angemeldet als `respool-operator`** · Die drei Richtlinien aus 1.6 gehören zu deinem persönlichen Zugang. Hier öffnest du **IAM → Roles**, weil die folgenden Rechte für die Serverfunktionen und den Zeitgeber bestimmt sind. Deine persönlichen Richtlinien bleiben beim Benutzer.

Eine Vertrauensrichtlinie legt fest, **wer die Rolle annehmen darf**. Die Berechtigungsrichtlinie legt fest, **was diese Rolle tun darf**. Beide kommen in verschiedene Editoren. Die Vorlagen enthalten nur die Rechte für die oben festgelegten Namen und Frankfurt.

| Rollenname | Vertrauensrichtlinie | Berechtigungsrichtlinie | Zweck |
|---|---|---|---|
| `respool-poll` | [lambda-trust.json](templates/iam/lambda-trust.json) | [poll.json](templates/iam/poll.json) | Messungen, Katalog und Versandaufträge speichern |
| `respool-dispatch` | [lambda-trust.json](templates/iam/lambda-trust.json) | [dispatch.json](templates/iam/dispatch.json) | Empfänger prüfen und Aufträge quittieren |
| `respool-api` | [lambda-trust.json](templates/iam/lambda-trust.json) | [api.json](templates/iam/api.json) | Auswahl, Geräte, Freigabeanfragen und Abgleich verwalten |
| `respool-scheduler` | [scheduler-trust.json](templates/iam/scheduler-trust.json) | [scheduler.json](templates/iam/scheduler.json) | Nur Prüfung und Versand aufrufen |

Wiederhole den folgenden Ablauf **viermal**, einmal pro Tabellenzeile.

1. [IAM](https://console.aws.amazon.com/iam/) → **Roles → Create role → Custom trust policy**. Den Editor vollständig durch die passende vorbereitete Vertrauensrichtlinie ersetzen.
2. **Next**. Keine zusätzlichen verwalteten Berechtigungen anhängen. Weiter zum Rollennamen, den Namen exakt aus der Tabelle übernehmen und **Create role** anklicken.
3. Neue Rolle öffnen → **Permissions → Add permissions → Create inline policy → JSON**. Die zur Rolle gehörende Berechtigungsrichtlinie einsetzen. Nach `ACCOUNT_ID` suchen. Es darf kein Platzhalter übrig sein.
4. **Next** → als Richtlinienname beispielsweise `ReSpoolPoll`, `ReSpoolDispatch`, `ReSpoolApi` bzw. `ReSpoolScheduler` vergeben → **Create policy**.
5. Unter **Trust relationships** und **Permissions** prüfen, dass die beiden Dokumente zur gleichen Zeile gehören. Die ARN der Versandrolle muss bei diesem Aufbau `arn:aws:iam::ACCOUNT_ID:role/respool-dispatch` mit deiner Nummer entsprechen.

Die Scheduler-Rolle akzeptiert ausschließlich die Zeitplangruppe `default` deines Kontos in Frankfurt. Die DynamoDB-Berechtigungen begrenzen die erlaubten Partitionsschlüssel. Keine der Funktionen darf `FAMILY_CONFIG` schreiben. Die fünfte Rolle für Android entsteht im nächsten Schritt. [IAM-Rollen mit eigener Vertrauensrichtlinie](https://docs.aws.amazon.com/IAM/latest/UserGuide/id_roles_create_for-custom.html) · [Rechte für DynamoDB-Transaktionen](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/transaction-apis-iam.html) · [Scheduler-Vertrauensgrenze](https://docs.aws.amazon.com/scheduler/latest/UserGuide/cross-service-confused-deputy-prevention.html)

## 7. Cognito

Bleibe in der AWS-Konsole in Frankfurt. Du brauchst weiterhin die beiden Einrichtungsrichtlinien. Das erste Nutzerkonto für das Handy wird erst in Abschnitt 13 eingeladen. Auch wenn du dieselbe E-Mail-Adresse verwendest, ist das App-Passwort ein eigenes Passwort.

Cognito hat hier zwei Aufgaben. Der **User Pool** meldet Personen an und stellt Tokens aus. Der **Identity Pool** gibt der angemeldeten App kurzlebige AWS-Zugangsdaten zum Signieren der API-Anfragen. Die API ermittelt die Person unabhängig davon anhand des geprüften Access-Tokens.

### 7.1 User Pool und Android-Client

1. [Cognito](https://console.aws.amazon.com/cognito/v2/home?region=eu-central-1) → **User pools → Create user pool**. Falls AWS zuerst die Anwendung abfragt, **Mobile app** wählen, Name `ReSpool Android`. Für diesen Client darf **kein Client Secret** erzeugt werden. Der Client ist öffentlich.
2. Unter **Sign-in identifiers** ausschließlich **Email** wählen. Keine Telefonnummer, keinen separaten Benutzernamen und keine weiteren Pflichtattribute außer E-Mail einrichten. **Self-registration / Enable self-registration** ausschalten. Unter **Return URL** exakt `de.respool://callback` eintragen, mit **zwei** Schrägstrichen nach dem Doppelpunkt. Diese Werte vor dem Erstellen prüfen.
3. Den Pool `respool` nennen, sofern das Namensfeld angeboten wird. Falls der Assistent einen Namen vergibt, kannst du diesen behalten. Entscheidend ist die **User pool ID**. Pool bzw. Anwendung erstellen und `USER_POOL_ID` notieren.
4. Im Pool die Einstellungen kontrollieren. Unter **Feature plan** den Tarif **Essentials** wählen, unter **Sign-up** die Selbstregistrierung deaktiviert lassen und E-Mail-Verifizierung aktivieren. Unter **Sign-in** die Anmeldung mit Passwort und die Wiederherstellung per verifizierter E-Mail wählen. Das Projekt verwendet für die App-Konten keine SMS und keine verpflichtende MFA. Die MFA deines AWS-Verwaltungszugangs bleibt davon unabhängig.
5. Öffne unter **Cognito → User pools** deinen eben erstellten Pool. Prüfe dort drei Einstellungen. Bereits passende Werte kannst du übernehmen.
   - **E-Mail-Versand** prüfen unter **Authentication methods → Email configuration**. Steht dort **Send email with Amazon Cognito**, lass die Einstellung so. Andernfalls über **Edit** auswählen und speichern. Cognito verschickt damit Einladungen und Codes zum Zurücksetzen des Passworts. Du brauchst dafür keinen eigenen Mailserver.
   - **Löschschutz** prüfen unter **Settings → User pool security → Deletion protection**. Ist der Schutz aktiv, bist du hier fertig. Sonst aktiviere ihn und speichere die Änderung. Er schützt den gesamten Benutzerpool vor versehentlichem Löschen.
   - **Token issuer** (Token-Aussteller) ist bei neuen Benutzerpools standardmäßig auf „Original“ eingestellt. Das passt zu ReSpool. Wenn du die Voreinstellung beibehalten hast, gehe direkt zu Punkt 6. Du musst dafür keinen Menüpunkt suchen oder einen Token eingeben. [AWS zu den Issuer-Varianten](https://docs.aws.amazon.com/cognito/latest/developerguide/federation-endpoints.html)
6. Unter **Branding → Domain** eine vom Assistenten erstellte Cognito-Domain übernehmen oder über **Create Cognito domain** einen verfügbaren Präfix wählen, z. B. `respool-ACCOUNT_ID` mit ersetzter Kontonummer. **Managed login** wählen und die vollständige HTTPS-Adresse als `LOGIN_URL` ohne abschließendes `/` speichern.
7. Unter **Applications → App clients → ReSpool Android** die Client-ID kopieren. Ist kein Client vorhanden, jetzt einen mobilen Client anlegen. Falls der Assistent ein Secret angelegt hat, einen öffentlichen mobilen Client ohne Secret erstellen und ab jetzt dessen ID verwenden.
8. Im Client unter **Login pages → Edit** den Anbieter **Cognito user pool**, als **Allowed callback URL** genau `de.respool://callback`, bei **OAuth 2.0 grant types** ausschließlich **Authorization code grant** und bei **OpenID Connect scopes** `openid` und `email` auswählen. Bei einer voreingestellten Beispieladresse diese ersetzen. Keine Abmelde-URL erforderlich. Speichern. Die App erzeugt PKCE beim Anmelden selbst. Dabei verknüpft sie den Start der Anmeldung mit der Rückkehr aus dem Browser. Du musst dafür keinen Schlüssel eingeben.
9. Unter **Edit** des App-Clients Gültigkeit für Access-Token und ID-Token jeweils **60 Minuten**, Refresh-Token **30 Tage**. Token-Widerruf und Unterdrückung von Benutzerexistenzfehlern aktivieren, sofern angeboten. Die Voreinstellung ohne Refresh-Token-Rotation entspricht dem Projekt.
10. Unter **Branding → Managed login** prüfen, dass der Android-Client einen Stil hat. Bei Bedarf **Create a style** mit Cognito-Standardwerten für diesen Client wählen. **View login pages** im Client muss die Anmeldeseite öffnen. Ein Registrierungslink für neue Nutzer darf nicht erscheinen. Auf dem PC brauchst du hier noch keine Anmeldung abzuschließen.

[Anmeldeoberfläche und Domain](https://docs.aws.amazon.com/cognito/latest/developerguide/cognito-user-pools-managed-login.html) · [Client-Einstellungen](https://docs.aws.amazon.com/cognito/latest/developerguide/user-pool-settings-client-apps.html) · [Nur eingeladene Nutzer](https://docs.aws.amazon.com/cognito/latest/developerguide/user-pool-settings-admin-create-user-policy.html)

### 7.2 Identity Pool und fünfte IAM-Rolle

1. Cognito → **Identity pools → Create identity pool**. Nur **Authenticated access** markieren. **Guest access** bleibt aus. Bei den Identitätstypen **Amazon Cognito user pool** wählen.
2. Im Cognito-Assistenten unter „Configure permissions“ für authentifizierte Nutzer **Create a new IAM role** wählen. Name `respool-phone`. Die Rolle muss vorher noch nicht in IAM vorhanden sein. Falls nur „Customize“ erscheint, öffne diese Option, um die Rollenauswahl zu prüfen. Diese Rolle ist ausschließlich für diesen Identity Pool bestimmt. Die spätere Pool-ID ist für ihre Vertrauensrichtlinie erforderlich.
3. Den User Pool und genau den **Android-Client** aus 7.1 auswählen. **Role settings → Use default role** wählen. Keine Attributzuordnungen erforderlich. Falls **Server-side token check** angeboten wird, einschalten.
4. Name `respool`. **Classic flow / Basic flow** auslassen. Zusammenfassung prüfen und erstellen. Die **Identity pool ID** inklusive `eu-central-1:` kopieren.
5. IAM → **Roles → respool-phone → Trust relationships**. Falls die Rolle fehlt, öffne in Cognito „Identity pools → respool → User access“ und prüfe die zugewiesene Rolle für angemeldete Nutzer. Suche in IAM unter „Roles“ nach dem tatsächlichen Namen. Bei abweichendem Namen zuerst die Zuordnung und die Berechtigungen prüfen. Keine gemeinsam genutzte Rolle ändern. Mit [phone-trust.json](templates/iam/phone-trust.json) vergleichen. `IDENTITY_POOL_ID` durch die gesamte gerade kopierte ID ersetzen. `aud` muss auf diesen Pool und `amr` auf `authenticated` beschränkt sein. Falls nötig über **Edit trust policy** korrigieren.
6. Unter **Permissions** wie in Abschnitt 6 die Inline-Policy [phone.json](templates/iam/phone.json) mit ersetzter `ACCOUNT_ID` als `ReSpoolPhone` anlegen. Prüfe bei dieser eigens erstellten Rolle, ob der Assistent weitere Standardberechtigungen eingetragen hat. Entferne hier entbehrliche, automatisch erstellte Rechte für andere Dienste. Übrig bleiben die zwei an die API-URL gebundenen Lambda-Rechte. Die Rolle darf weder Datenbankeinträge lesen noch den Prüfer starten.
7. Zurück im Identity Pool unter **User access / Authenticated access** die Zuordnung zur eben kontrollierten Rolle und den richtigen Anbieter prüfen. [Identity-Pool-Assistent](https://docs.aws.amazon.com/cognito/latest/developerguide/identity-pools.html) · [Vertrauen für authentifizierte Identitäten](https://docs.aws.amazon.com/cognito/latest/developerguide/iam-roles.html)

**„Failed to update authenticated access role“ bei bestehendem Identity Pool** · Lass den Pool bestehen. Prüfe unter IAM → Roles, ob respool-phone vorhanden ist. Bei „AccessDenied“ beim Lesen zuerst die Rechte aus 1.6 prüfen. Ist die Rolle nachweislich noch nicht vorhanden, erstelle sie wie in Abschnitt 6 mit „Custom trust policy“. Verwende phone-trust.json aus Schritt 5 mit der vollständigen Identity-Pool-ID und als Namen exakt respool-phone. Prüfe anschließend Schritte 5 und 6. Wähle im Identity Pool unter „User access“ beim Bearbeiten der „Authenticated role“ die Option „Use another role“, wähle respool-phone und speichere. Falls das fehlschlägt, prüfe die Einrichtungsrechte und Ablaufzeiten aus Abschnitt 1.6.

**Sonderfall, falls die Konsole das Feld für die serverseitige Token-Prüfung nicht zeigt** · Die Projektvorlage aktiviert `ServerSideTokenCheck`. Damit prüft der Identity Pool bei der Ausgabe neuer Zugangsdaten zusätzlich den Status im User Pool. Du kannst den Wert über das **CloudShell**-Symbol in der AWS-Kopfzeile manuell lesen. Die folgenden Einzelbefehle brauchen keine lokale CLI-Installation. Ersetze die Platzhalter vor dem Einfügen. Der erste Befehl liest nur.

```bash
aws cognito-identity describe-identity-pool --region eu-central-1 \
  --identity-pool-id 'IDENTITY_POOL_ID'
```

Bei `"ServerSideTokenCheck": true` ist nichts zu ändern. Fehlt der Wert oder ist er `false`, prüfe die Ausgabe. Der folgende **schreibende** Einzelbefehl ist nur für den hier neu erstellten Pool namens `respool` mit genau einem Cognito-Anbieter und ohne weitere Provider vorgesehen. Er setzt die Anbieterliste neu. Bei abweichendem Pool hier anhalten und zuerst dessen Konfiguration abgleichen.

```bash
aws cognito-identity update-identity-pool --region eu-central-1 \
  --identity-pool-id 'IDENTITY_POOL_ID' --identity-pool-name 'respool' \
  --no-allow-unauthenticated-identities --no-allow-classic-flow \
  --cognito-identity-providers 'ProviderName=cognito-idp.eu-central-1.amazonaws.com/USER_POOL_ID,ClientId=CLIENT_ID,ServerSideTokenCheck=true'
```

Danach den Lesebefehl wiederholen. Wer ausschließlich Formulare verwenden möchte, kann an diesem Punkt pausieren, falls das Feld in der Oberfläche fehlt. [Bedeutung des Felds](https://docs.aws.amazon.com/cognitoidentity/latest/APIReference/API_CognitoIdentityProvider.html) · [AWS-Referenz zur Änderung](https://docs.aws.amazon.com/cli/latest/reference/cognito-identity/update-identity-pool.html)

## 8. Firebase und Google Cloud

### 8.1 Android und Versandkonto

**Wechsel zum Google-Konto** · Öffne für Google einen zweiten Browser-Tab. Bei vorhandener `app/google-services.json` lies im Texteditor unter `project_info` die Zeichenkette hinter `project_id`. Melde dich mit dem Google-Konto an, das dieses Projekt verwaltet. In der Projektliste findest du die ID unter dem Anzeigenamen. Falls sie fehlt, prüfe zuerst oben rechts das aktive Google-Konto. Ein weiteres Firebase-Projekt brauchst du nur, wenn du noch keines für die App hast.

1. In der [Firebase-Konsole](https://console.firebase.google.com/) das Projekt der vorhandenen `google-services.json` öffnen. Fehlt ein Projekt, über **Create project** anlegen. Analytics ist entbehrlich. Unter ⚙ → **Project settings → General** Projekt-ID und Projektnummer notieren.
2. Scrolle unter **General** zu **Your apps**. Für ReSpool zählt der Paketname `de.respool`. Ein geänderter Anzeigename der bisherigen Registrierung genügt nicht.
   - Wenn `de.respool` fehlt, wähle **Add app → Android**. Trage unter **Android package name** exakt `de.respool` ein, als **App nickname** `ReSpool`. Für diesen Anmeldeweg über Cognito kannst du das optionale SHA-1-Feld leer lassen. Klicke **Register app**. Die bisherige Registrierung kann bestehen bleiben.
   - Wenn `de.respool` schon aufgeführt ist, wähle diesen Eintrag aus.
   - Klicke auf **Download google-services.json**. Bewahre die bisherige Datei bei Bedarf außerhalb des Projekts auf. Kopiere den neuen Download als `app/google-services.json` neben `app/build.gradle.kts`. Achte darauf, dass der Browser keine Nummer wie ` (1)` im Dateinamen hinterlassen hat.
   - Öffne die neue Datei im Texteditor. Prüfe, dass `project_info.project_id` mit `PROJECT_ID` übereinstimmt und mindestens ein Eintrag unter `client → client_info → android_client_info → package_name` den Wert `de.respool` hat. Weitere Android-Apps im selben Projekt sind in Ordnung. Gradle und das Messaging-SDK sind bereits eingerichtet. Schließe den Assistenten über **Next → Continue to console** ab. [Android-Registrierung](https://firebase.google.com/docs/android/setup)
3. Unter **Project settings → Cloud Messaging** prüfen, dass **Firebase Cloud Messaging API (HTTP v1)** aktiv ist. Gegebenenfalls über **Manage API in Google Cloud Console** aktivieren. Das Projekt versendet an [registrierte Firebase-Installationen](https://firebase.google.com/docs/cloud-messaging/migrate/tokens-to-fids).
4. In der [Google Cloud Console](https://console.cloud.google.com/) oben dasselbe Projekt anhand seiner ID auswählen. **IAM & Admin → Service Accounts → Create service account**. Name und ID `respool-fcm`. **Create and continue**.
5. Dem Dienstkonto auf Projektebene die Rolle **Firebase Cloud Messaging API Admin** (`roles/firebasecloudmessaging.admin`) zuordnen. Weitere Benutzerrechte überspringen, abschließen und die E-Mail als `SERVICE_ACCOUNT` notieren. Unter **IAM & Admin → IAM** die Zuordnung prüfen. [FCM-Versand und Rollen](https://firebase.google.com/docs/cloud-messaging/send/v1-api)

Wähle jetzt **genau einen** Weg für den Zugriff der Versandfunktion. Weg A verwendet kurzlebige Zugangsdaten. Weg B ist eine Alternative, falls die Föderation in deiner Umgebung nicht einsetzbar ist.

### 8.2 Weg A · Anmeldung ohne privaten Schlüssel

1. Google Cloud → **APIs & Services → Library**. Suche und aktiviere dort bei Bedarf die **Identity and Access Management (IAM) API**, **Cloud Resource Manager API**, **IAM Service Account Credentials API** und **Security Token Service API**. Die FCM-API aus 8.1 bleibt ebenfalls aktiv.
2. **IAM & Admin → Workload Identity Federation → Create pool**. Einen eigenen Workload Identity Pool für ReSpool erstellen, z. B. Name `ReSpool` und ID `respool`. Pool aktiv lassen. Dieser Google-Pool ist von den beiden Cognito-Pools getrennt.
3. **Add provider → AWS**. Als Provider-ID `aws-respool` und als AWS Account ID die zwölfstellige `ACCOUNT_ID` eintragen. Im Pool ausschließlich diesen Provider verwenden.
4. Unter **Map attributes** die folgenden Zuordnungen eintragen. Falls `attribute.aws_role` bereits vorbelegt ist, dessen Ausdruck durch den gezeigten ersetzen. Dadurch liefert das Attribut ausschließlich den Rollennamen, den du im nächsten Schritt als Filter verwendest.

| Google-Attribut | Ausdruck |
|---|---|
| `google.subject` | `assertion.arn` |
| `attribute.aws_role` | `assertion.arn.extract('assumed-role/{role_name}/')` |

5. Unter **Attribute condition** die folgende Bedingung einsetzen und `ACCOUNT_ID` ersetzen. Der letzte Schrägstrich gehört dazu. Speichern.

```text
assertion.arn.startsWith('arn:aws:sts::ACCOUNT_ID:assumed-role/respool-dispatch/')
```

6. Pool öffnen → **Grant access → Grant access using Service Account impersonation**. Das Dienstkonto `respool-fcm` auswählen. **Only identities matching the filter** wählen. Attribut `aws_role` bzw. `attribute.aws_role` aus der Liste auswählen, Wert `respool-dispatch`. Speichern.
7. Beim Dienstkonto unter **Permissions / Manage access** prüfen, dass die Rolle **Workload Identity User** (`roles/iam.workloadIdentityUser`) nur für den folgenden gefilterten Principal vergeben ist. Hier steht die numerische **Google-Projektnummer**. Falls der Assistent die Zuordnung nicht anbietet, kannst du genau diesen Principal über **Grant access** beim Dienstkonto eintragen und ihm diese Rolle geben.

```text
principalSet://iam.googleapis.com/projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/respool/attribute.aws_role/respool-dispatch
```

8. Zurück im Google-Pool → **Connected service accounts** → Download-Symbol beim Versandkonto. Im Dialog **Configure your application** den AWS-Provider wählen und **Download config** anklicken. Speichere die Datei als `google-wif.json`. Der Typ muss `external_account` sein. Prüfe `audience` auf Pool und Provider, `subject_token_type` auf `urn:ietf:params:aws:token-type:aws4_request` und `service_account_impersonation_url` auf die Dienstkonto-E-Mail. Ein Feld `private_key` darf nicht enthalten sein.
9. Kopiere das lokale `respool.zip` als `respool-dispatch.zip` in deinen Arbeitsordner. Öffne die Kopie in einem ZIP-Archivmanager und füge `google-wif.json` ganz oben neben dem Ordner `lib` ein. Alternativ beide in einem leeren Ordner markieren und gemeinsam als ZIP komprimieren. Nach dem Öffnen muss die Struktur so aussehen.

```text
respool-dispatch.zip
├── google-wif.json
└── lib/
    ├── server.jar
    └── weitere JAR-Dateien
```

10. Verwende diese Kopie ausschließlich für den Versand. Die beiden anderen Funktionen erhalten das ursprüngliche `respool.zip`. Weiter bei Abschnitt 9.

[Google-Anleitung für AWS, Attributzuordnung und Download](https://docs.cloud.google.com/iam/docs/workload-identity-federation-with-other-clouds) · [Dienstkonto gezielt freigeben](https://docs.cloud.google.com/iam/docs/workload-download-cred-and-grant-access)

### 8.3 Weg B · Verschlüsselter Schlüssel im Parameter Store

**Nur für Weg B** · Der persönliche Zugang hat für Weg A keine Schreibrechte im Parameter Store. Bereite bei Bedarf [setup-ssm.json](templates/iam/setup-ssm.json) wie in 1.6 mit Kontonummer und Ablaufzeit vor. Erstelle sie als `ReSpoolSetupSSM` und weise sie befristet deinem Benutzer zu. Diese Richtlinie darf nur den angegebenen Parameter schreiben und Metadaten auflisten. Die weiter unten genannte Datei `dispatch-ssm-extra.json` ist dagegen die Leseberechtigung für die Versandrolle. Sie gehört ausschließlich zu dieser Rolle.

1. Google Cloud → **IAM & Admin → Service Accounts** → Versandkonto → **Keys → Add key → Create new key → JSON**. Nur nutzen, wenn deine Organisation die Schlüsselerstellung erlaubt. Bei gesperrter Erstellung Weg A verwenden. [Google zu Dienstkontoschlüsseln](https://docs.cloud.google.com/iam/docs/keys-create-delete)
2. Die Datei geschützt außerhalb des Projekts aufbewahren. Sie enthält einen privaten Schlüssel. Niemals in die App, ein ZIP, ein Git-Repository, einen Online-JSON-Editor oder eine Lambda-Umgebungsvariable kopieren.
3. AWS in Frankfurt → **Systems Manager → Parameter Store → Create parameter**. Name `/respool/fcm`, Tier **Standard**, Type **SecureString**, KMS-Schlüssel **alias/aws/ssm**. Unter **Value** den vollständigen Inhalt der JSON-Datei als ein JSON-Objekt einsetzen. Der Standardparameter fasst maximal 4 KB. Bei Überschreitung Weg A wählen. [AWS-Anleitung](https://docs.aws.amazon.com/systems-manager/latest/userguide/parameter-create-console.html)
4. IAM → nur bei `respool-dispatch` die zusätzliche Inline-Policy [dispatch-ssm-extra.json](templates/iam/dispatch-ssm-extra.json) mit ersetzter Kontonummer als `ReSpoolFcmParameter` hinzufügen. Die bereits vorhandene Versandrichtlinie bleibt erhalten.
5. Für alle drei Funktionen das unveränderte `respool.zip` verwenden. Bei einer späteren Rotation den neuen Schlüssel zuerst hinterlegen, die Versandfunktion neu bereitstellen, eine erfolgreiche Zustellung abwarten und dann den alten Schlüssel bei Google sperren und löschen.


## 9. Lambda

### 9.1 Drei Funktionen anlegen

**Zurück zu AWS** · Kontrolliere im Kontomenü `respool-operator`, in der Regionsauswahl Frankfurt und in deiner Notiz den Ablaufzeitpunkt der Einrichtungsrechte. Halte den Ordner mit den fertigen ZIP-Dateien geöffnet. Denke nach einer längeren Pause an Abschnitt 1.8.

Öffne [AWS Lambda](https://console.aws.amazon.com/lambda/home?region=eu-central-1) → **Functions / Event Functions**. Lege jede Tabellenzeile einzeln an. Alle verwenden **Java 21**, Architektur **x86_64**, **512 MB** Arbeitsspeicher, Standard-Lambda-Ausführung und **keine VPC-Anbindung**. Damit können sie den Shop, öffentliche Cognito-Endpunkte und Google erreichen. Lass SnapStart, Provisioned Concurrency, zusätzliche Insights und Tracing aus.

| Funktionsname und gleichnamige IAM-Rolle | Handler unter Runtime settings | Timeout | ZIP |
|---|---|---|---|
| `respool-poll` | `de.respool.server.PollHandler` | 1 min 30 s | `respool.zip` |
| `respool-dispatch` | `de.respool.server.DispatchHandler` | 0 min 45 s | Weg A `respool-dispatch.zip`, Weg B `respool.zip` |
| `respool-api` | `de.respool.server.ApiHandler` | 0 min 30 s | `respool.zip` |

1. **Create function / Create Event Function → Author from scratch**. Name, Runtime und Architektur eintragen. Unter **Change default execution role → Use an existing role** die gleichnamige Rolle wählen. **Create function**. Noch keine Trigger und keine URL hinzufügen.
2. **Code → Upload from → .zip or .jar file** → passendes ZIP hochladen und **Save**. Warte auf die Bestätigung. Der Code-Editor kann für Java leer bleiben.
3. **Code → Runtime settings → Edit**. Den vollständigen Handler aus der Tabelle einfügen, ohne Dateiendung und ohne `::handleRequest`. Alle drei Klassen implementieren `RequestStreamHandler`. Speichern.
4. **Configuration → General configuration → Edit**. Memory `512` MB und Timeout aus der Zeile setzen. Temporären Speicher auf der Standardeinstellung belassen. Speichern.
5. **Configuration → Monitoring and operations tools → Logging configuration**. Die vorbereitete Gruppe `/aws/lambda/FUNCTION_NAME` prüfen. **Log format Text** wählen. Die Funktionen schreiben ihre eigenen JSON-Zeilen, auf deren oberste Felder die Metrikfilter zugreifen.
6. **Configuration → Environment variables → Edit**. Für jede Funktion die passenden Zeilen aus 9.2 eintragen und speichern. Die Werte im Formular ohne zusätzliche Anführungszeichen eingeben.
7. Nur bei **poll** und **dispatch** unter **Configuration → Asynchronous invocation → Edit** das maximale Ereignisalter auf **2 Minuten** und **Retry attempts** auf **0** setzen. Keine Zielwarteschlange erforderlich. Die Wiederholungen für Push-Nachrichten verwaltet der Versandcode selbst.
8. Vor dem Wechsel zur nächsten Funktion Status **Active**, letzten Update-Status, Handler, Rollennamen und Laufzeit kontrollieren. Noch nicht auf **Test** klicken.

[Java-ZIP in Lambda hochladen](https://docs.aws.amazon.com/lambda/latest/dg/java-package.html) · [Asynchrone Aufrufe konfigurieren](https://docs.aws.amazon.com/lambda/latest/dg/invocation-async-configuring.html)

### 9.2 Umgebungsvariablen

| Funktion | Schlüssel | Wert |
|---|---|---|
| alle drei separat | `TABLE` | `respool` |
| poll | `PAUSE_MS` | `1000` |
| api | `ISSUER` | `https://cognito-idp.eu-central-1.amazonaws.com/USER_POOL_ID` |
| api | `CLIENT_ID` | tatsächliche Android-App-Client-ID aus 7.1 |
| dispatch | `FIREBASE_PROJECT` | tatsächliche Firebase-Projekt-ID aus 8.1 |
| dispatch nur Weg A | `GOOGLE_APPLICATION_CREDENTIALS` | `/var/task/google-wif.json` |
| dispatch nur Weg B | `FCM_PARAMETER` | `/respool/fcm` |

**Kontrolle** · Poll hat zwei, API und Dispatch haben jeweils drei selbst gesetzte Variablen. Bei `ISSUER` die Pool-ID mit Unterstrich einsetzen, ohne abschließendes `/`. Die Login-Domain kommt erst in die Android-Datei. Beim Wechsel auf Weg B den Eintrag `GOOGLE_APPLICATION_CREDENTIALS` vollständig entfernen, weil er im Code Vorrang hat.

`PAUSE_MS` steuert die Pause zwischen zwei Familien. 1.000 ms ist die Untergrenze. Der Server wartet höchstens drei Sekunden auf die Verbindung, fünf Sekunden beim Lesen und acht Sekunden je HTTP-Aufruf insgesamt. Nach drei aufeinanderfolgenden Zeitüberschreitungen endet der Lauf. Bei weniger als 16 Sekunden Restzeit beginnt keine weitere Familie.

### 9.3 Nur die API erhält eine URL

1. `respool-api` → **Configuration → Function URL → Create function URL**.
2. Auth type **AWS_IAM**, Invoke mode **BUFFERED**. CORS für die native Android-App ausgeschaltet lassen. Speichern und die URL als `API_URL` kopieren.
3. Unter **Permissions** prüfen, dass keine öffentliche Freigabe mit `Principal: *` angelegt wurde. Für den Aufruf aus demselben Konto enthält die Telefonrolle beide nötigen Berechtigungen.
4. Öffne die URL mit angehängtem `v1/me` in einem gewöhnlichen Browserfenster, z. B. `https://…on.aws/v1/me`. Ein unsignierter Aufruf sollte mit **403 Forbidden** abgewiesen werden. Auch bei einer Fehlermeldung die Authentifizierung auf **AWS_IAM** belassen.

Die App signiert die Anfrage und sendet zusätzlich das Cognito-Access-Token als `x-respool-access`. Die API verifiziert dieses Token. Ein normaler Browser kann damit nicht auf die Abos zugreifen. [Function-URL-Zugriffsrechte](https://docs.aws.amazon.com/lambda/latest/dg/urls-auth.html)

## 10. EventBridge Scheduler

**Beide Zeitpläne zunächst deaktiviert erstellen.** Verwende [Amazon EventBridge](https://console.aws.amazon.com/events/home?region=eu-central-1) → **Scheduler → Schedules**. Die Gruppe `default` stimmt mit der Vertrauensrichtlinie aus Abschnitt 6 überein.

| Feld | Prüfung | Versand |
|---|---|---|
| Schedule name | `respool-poll` | `respool-dispatch` |
| Schedule pattern | Recurring, Cron-based | Recurring, Rate-based |
| Ausdruck | `cron(0/10 * * * ? *)` | `rate(1 minute)` |
| Ziel | `respool-poll` | `respool-dispatch` |
| Zeitzone | UTC | UTC, soweit angeboten |
| Flexible time window | Off | Off |
| Schedule state | **Disabled** | **Disabled** |

1. **Create schedule** öffnen, Namen und Gruppe setzen. **Recurring schedule** wählen. Bei getrennten Cron-Feldern für Minute, Stunde, Tag im Monat, Monat, Wochentag und Jahr nacheinander `0/10`, `*`, `*`, `*`, `?`, `*` eintragen. Zeigt die Oberfläche `cron( )` schon an, nur den Inhalt einsetzen. Vorschau auf Minuten 00, 10, 20, 30, 40 und 50 prüfen. Für den Versand im zweiten Durchgang den Wert `1` und die Einheit Minute wählen.
2. **Flexible time window → Off**. Start- und Enddatum leer lassen. Weiter zu **Select target → Templated targets → AWS Lambda Invoke**. Genau die in der Zeile genannte Lambda-Funktion ohne Versionsalias auswählen.
3. In **Payload / Input** für beide Zeitpläne exakt dieses JSON eintragen. Die spitzen Klammern gehören zum Scheduler-Platzhalter und bleiben hier stehen.

```json
{"scheduledTime":"<aws.scheduler.scheduled-time>"}
```

4. **Settings** → **Enable schedule** abschalten. **Retry policy** einschalten, maximales Alter **2 Minuten**, maximal **1** erneuter Zustellversuch. Ohne Dead-letter queue. Unter **Permissions → Use existing role** die Rolle `respool-scheduler` wählen.
5. Auf der Übersichtsseite Namen, Ziel, Eingabe, Rolle und **Disabled** kontrollieren. Erstellen. Den Ablauf für den zweiten Zeitplan wiederholen.

Der Scheduler kann die Übergabe an Lambda wiederholen. Die Funktion selbst startet bei einem Ausführungsfehler keine zusätzlichen AWS-Wiederholungen. Der Prüfer reserviert jeden Zehn-Minuten-Zeitpunkt nur einmal. Die minutengenaue Versandfunktion prüft offene Aufträge, ohne den Shop abzufragen.

[AWS Scheduler mit Lambda](https://docs.aws.amazon.com/lambda/latest/dg/with-eventbridge-scheduler.html) · [Geplanten Zeitpunkt übergeben](https://docs.aws.amazon.com/scheduler/latest/UserGuide/managing-schedule-context-attributes.html) · [Status ändern](https://docs.aws.amazon.com/scheduler/latest/UserGuide/managing-schedule-state.html)

## 11. CloudWatch

### 11.1 Fünf Metriken aus Protokollen gewinnen

1. CloudWatch → **Logs → Log groups**. Die Gruppe der jeweiligen Funktion öffnen → **Metric filters → Create metric filter** oder **Actions → Create metric filter**.
2. Das Filtermuster aus der Tabelle einsetzen. Mit dem unten stehenden Beispiel für die jeweilige Gruppe **Test pattern** ausführen. Jede Beispielzeile ist ein eigenes Testereignis. Dieser Formulartest sendet keine Push-Nachrichten und veröffentlicht keine echte Messung.
3. Filtername wie Metrikname. Namespace `ReSpool`, Metrikname und **Metric value** laut Tabelle. Den Ausdruck inklusive `$.` eintragen. Keine Dimensionen und keinen Standardwert setzen. Einheit **None**. Speichern und für die restlichen Zeilen wiederholen.

| Gruppe endet auf | Filtermuster | Metric name | Metric value |
|---|---|---|---|
| `-poll` | `{ $.done = * }` | `SuccessfulFamilies` | `$.done` |
| `-poll` | `{ $.repeatedErrors = * }` | `PollRepeatederrors` | `$.repeatedErrors` |
| `-poll` | `{ $.skipped = * }` | `PollSkipped` | `$.skipped` |
| `-dispatch` | `{ $.errors = * }` | `DispatchErrors` | `$.errors` |
| `-dispatch` | `{ $.pending = * }` | `DispatchPending` | `$.pending` |

```json
{"done":1,"failed":0,"skipped":0,"repeatedErrors":0,"reason":"ok"}
```

```json
{"delivered":1,"discarded":0,"errors":0,"pending":0}
```

Die Schreibweise `PollRepeatederrors` entspricht der [Infrastrukturvorlage](../../infra/stack.py). Metrikfilter verarbeiten neu eintreffende Logzeilen. Leere Versandläufe schreiben keine Zusammenfassung. [AWS-Anleitung für Metrikfilter](https://docs.aws.amazon.com/AmazonCloudWatch/latest/logs/CreateMetricFilterProcedure.html)

### 11.2 Neun Alarme anlegen

1. CloudWatch → **Alarms → All alarms → Create alarm → Select metric**. Bei Lambda **By Function Name**, bei DynamoDB die Dimension **TableName**, bei `ReSpool` die Metrik ohne Dimension auswählen. Drei getrennte Lambda-Fehleralarme anlegen.
2. Unter **Specify metric and conditions** die Statistik aus der Tabelle wählen. Zeitraum **10 Minuten** bzw. benutzerdefiniert **600 Sekunden**, statischer Schwellenwert. Unter **Additional configuration** Datenpunkte und Verhalten bei fehlenden Werten einstellen.
3. **Configure actions** → bei **In alarm** das bestehende SNS-Topic `respool-alerts` wählen. Keine automatischen Änderungen an Ressourcen konfigurieren. Alarmname laut Tabelle, Vorschau prüfen und erstellen.
4. Den letzten Alarm erst bei Aktivierung des Prüfplans einschalten. Solange der Prüfplan aus ist, wäre eine fehlende Messung erwartbar.

| Alarmname | Metrik und Auswahl | Statistik und Grenze | Datenpunkte | Fehlende Daten |
|---|---|---|---|---|
| `respool-poll-error` | AWS/Lambda · Errors · respool-poll | Sum ≥ 1 | 1 von 1 | not breaching |
| `respool-dispatch-error` | AWS/Lambda · Errors · respool-dispatch | Sum ≥ 1 | 1 von 1 | not breaching |
| `respool-api-error` | AWS/Lambda · Errors · respool-api | Sum ≥ 1 | 1 von 1 | not breaching |
| `respool-db-throttle` | AWS/DynamoDB · WriteThrottleEvents · respool | Sum ≥ 3 | 1 von 1 | not breaching |
| `respool-repeat` | ReSpool · PollRepeatederrors | Maximum ≥ 1 | 1 von 1 | not breaching |
| `respool-skipped` | ReSpool · PollSkipped | Maximum ≥ 1 | 1 von 1 | not breaching |
| `respool-delivery` | ReSpool · DispatchErrors | Maximum ≥ 1 | 1 von 1 | not breaching |
| `respool-pending` | ReSpool · DispatchPending | Maximum ≥ 5 | 1 von 1 | not breaching |
| `respool-heartbeat` | ReSpool · SuccessfulFamilies | Sum < 1 | 2 von 2 | breaching |

**Wenn die Metrik noch fehlt** · In **Metrics → All metrics → Source** kannst du eine Metrik manuell als Diagrammquelle eintragen. Das folgende Beispiel zeigt `DispatchErrors`. Passe die zweite Zeichenkette und die Statistik an. Unter **Graphed metrics** die Glocke der betreffenden Zeile anklicken und den Alarm wie oben definieren. Für Lambda lautet ein Metrikeintrag z. B. `["AWS/Lambda","Errors","FunctionName","respool-api"]`, für DynamoDB `["AWS/DynamoDB","WriteThrottleEvents","TableName","respool"]`. Wird der Editor in deiner Ansicht nicht angeboten, offene Alarme notieren und nach den ersten Datenpunkten ergänzen.

```json
{
  "metrics": [["ReSpool", "DispatchErrors"]],
  "region": "eu-central-1",
  "stat": "Maximum",
  "period": 600,
  "view": "timeSeries"
}
```

[Alarme mit festen Grenzen](https://docs.aws.amazon.com/AmazonCloudWatch/latest/monitoring/ConsoleAlarms.html) · [Metrik manuell eintragen](https://docs.aws.amazon.com/AmazonCloudWatch/latest/monitoring/add_old_metrics_to_graph.html) · [Alarm aus einem Diagramm](https://docs.aws.amazon.com/AmazonCloudWatch/latest/monitoring/create_alarm_metric_graph.html)

**Haltepunkt vor dem ersten Shop-Aufruf**

- [ ] Budget gespeichert, SNS-Empfänger bestätigt, keine ungeklärten Kostenpositionen.
- [ ] Tabelle aktiv, TTL auf `expiresAt`, mindestens eine freigegebene Familie.
- [ ] Fünf IAM-Rollen, zwei Cognito-Pools und ein öffentlicher Android-Client.
- [ ] Drei Funktionen aktiv, nur die API hat eine URL, Authentifizierung `AWS_IAM`.
- [ ] Drei Loggruppen, fünf Metrikfilter. Noch fehlende Alarme notiert.
- [ ] Beide Zeitpläne **Disabled**. Noch keine Einladung verschickt.


## 12. Einzeltest

**Erst durchführen, wenn du echte Aufrufe freigeben möchtest.** Prüfe vor dem ersten Abruf, ob der geplante automatisierte Zugriff mit den Shop-Bedingungen vereinbar ist. Beide Zeitpläne bleiben aus. Unter **Lambda → Funktion → Test** jeweils ein privates Testereignis mit einem eindeutigen Namen anlegen. Diese Tests erzeugen Cloud-Aufrufe.

### 12.1 API ohne Anmeldung

Wähle die API und sende dieses Testereignis.

```json
{"headers":{}}
```

Im Ergebnis muss `statusCode` den Wert `401` haben. Die Lambda-Konsole darf gleichzeitig **Succeeded** anzeigen. Die Funktion hat die Anfrage korrekt abgewiesen. Dieser direkte Funktionstest umgeht den vorgeschalteten IAM-Schutz der URL. Der unsignierte Browser-Test aus 9.3 liefert deshalb einen anderen Status.

### 12.2 Erste Messung

1. Prüfe in DynamoDB die Anzahl der eingeschalteten Einträge unter `FAMILY_CONFIG`. Für einen einzigen Shop-Aufruf sollte nur PLA Basic aktiviert sein.
2. Öffne `respool-poll` und bereite das Ereignis `SinglePoll` vor. Das Datum im Beispiel ist ein Platzhalter. Verwende den Beginn des **aktuellen** Zehn-Minuten-Intervalls in **UTC**, Sekunden `00` und am Ende `Z`. Die aktuelle UTC-Zeit kannst du auch mit der Weltuhr des Handys ansehen.
3. Beispiel für eine Ausführung am 30.12.2026 um 12:31 Uhr deutscher Winterzeit. Das ist 11:31 Uhr UTC. Der zugehörige Intervallbeginn ist 11:30 Uhr UTC.

```json
{"scheduledTime":"2026-12-30T11:30:00Z"}
```

4. Ersetze den Beispielzeitpunkt und klicke in den ersten zwei Minuten des Intervalls auf **Test**, möglichst in der ersten Minute. Bei Minute 34 warte bis Minute 40 und passe die Eingabe an. Das wörtliche Scheduler-Token aus Abschnitt 10 wird im Testfenster nicht ersetzt.
5. Prüfe die **Log output**-Zeilen oder öffne **Monitor → View CloudWatch logs** und den neuesten Stream. Der Handler kann eine leere Antwort liefern. Entscheidend ist die Zeile mit `done`, `failed`, `skipped` und `reason`. Bei nur PLA Basic erwartest du `done=1`, `failed=0`, `skipped=0` und `reason="ok"`.
6. DynamoDB → **Explore table items → Query**. Frage die folgenden Partitionen einzeln ab. Die Werte in `body` sind komprimiert. Zur Prüfung genügen die Schlüssel.

| Partition Key `pk` | Erwarteter Sort Key `sk` | Bedeutung |
|---|---|---|
| `RUN` | Zahl für den geplanten Zeitpunkt | Reservierung gegen doppelte Ausführung |
| `HEAD_INDEX` | `pla-basic-filament` | Eintrag im Familienindex |
| `CATALOG` | `pla-basic-filament` | gelesene Varianten |
| `F#pla-basic-filament` | `HEAD` sowie mindestens ein `H#…` | Zustand und Messblock |
| `OUT` | bei der allerersten Messung leer | keine Meldung ohne vorherigen Ausverkauf |

Bei `late` liegt der Zeitpunkt außerhalb des zulässigen Fensters oder abseits des Zehn-Minuten-Rasters. Bei `duplicate` wurde der Zeitpunkt schon reserviert. Auch nach einem Fehler kann die Reservierung bereits bestehen. Im nächsten passenden Intervall erneut prüfen und die `RUN`-Zeilen unverändert lassen.

### 12.3 Versand ohne Auftrag

Prüfe zuerst, dass `OUT` leer ist. Dann für `respool-dispatch` das Ereignis `{}` senden. Die Funktion soll erfolgreich enden. Bei leerer Liste ist eine fehlende Ergebniszeile normal. **Der Test bestätigt den Datenbankzugriff. Google-Zugangsdaten werden erst beim ersten passenden Auftrag geladen.** Bei einem gefüllten `OUT` kann schon dieser manuelle Test echte Nachrichten versenden.

### 12.4 Auf die vereinbarte Auswahl erweitern

Jetzt die restlichen Einträge aus [familien.md](templates/familien.md) einzeln anlegen, sofern sie fehlen. Mit **Query** auf `pk = FAMILY_CONFIG` die Gesamtliste prüfen. Es müssen 25 Einträge vorhanden sein. Ein zusätzlicher Filter auf `enabled`, Typ **Boolean**, Wert **true** ergibt 17 freigegebene Familien. Das entspricht 11 PLA-, 3 PETG- und 3 TPU-Familien. Im nächsten passenden Intervall kannst du 12.2 einmal für die vollständige Auswahl wiederholen. Bei einer fehlerfreien Messung steht `done=17` im Log.

## 13. Android

### 13.1 Konfigurationsdateien

1. In Android Studio oben im Projektfenster zur Ansicht **Project** wechseln. Unter `app/src/main/` bei Bedarf das Verzeichnis `assets` anlegen.
2. Die [Beispieldatei](templates/cloud.example.json) als `app/src/main/assets/cloud.json` kopieren. Alle fünf Platzhalter durch die Werte aus deiner Notiz ersetzen. Den Regionswert beibehalten.

```json
{
  "region": "eu-central-1",
  "pool": "USER_POOL_ID",
  "identityPool": "IDENTITY_POOL_ID",
  "clientId": "CLIENT_ID",
  "login": "LOGIN_URL",
  "url": "API_URL"
}
```

3. `login` ist die HTTPS-Basisadresse der Cognito-Domain ohne abschließendes `/` und ohne `/oauth2/authorize`. `url` ist die Lambda Function URL ohne `/v1`. Die App fügt die Pfade an. `clientId` ist exakt derselbe Wert wie `CLIENT_ID` in der API-Lambda.
4. Überprüfe beide Dateipfade. Die Google-Datei liegt eine Ebene unter dem Projektstamm in `app/`, die AWS-Datei tiefer im Assets-Ordner. Keine privaten Schlüssel, Passwörter oder AWS-Zugriffsschlüssel eintragen.

```text
app/
├── build.gradle.kts
├── google-services.json
└── src/main/assets/cloud.json
```

### 13.2 Erstes Konto einladen

1. **Cognito → User pools → dein Pool → Users → Create user**. Zunächst nur die eigene E-Mail-Adresse eintragen. Das ist die Anmeldeadresse. Zusätzliche Benutzer können später einzeln eingeladen werden.
2. **Send an email invitation** und ein von Cognito erzeugtes temporäres Passwort auswählen. Verwende nur eine gewünschte Empfängeradresse. **Create user** löst den tatsächlichen Versand aus.
3. Posteingang und Spam-Ordner prüfen. Vor der ersten Passwortänderung ist `FORCE_CHANGE_PASSWORD` normal. Etwaige E-Mail-Verifizierung im Anmeldeablauf abschließen. [Benutzer über die Konsole anlegen](https://docs.aws.amazon.com/cognito/latest/developerguide/how-to-create-user-accounts.html)

### 13.3 App bauen und installieren

**Beim ersten Wechsel zu ReSpool** installiert Android wegen der neuen App-ID `de.respool` eine separate App. Die bisherige Installation behält ihre Auswahl und Historie. Notiere dir die gewünschten Varianten und wähle sie in ReSpool erneut aus. Pausiere die bisherigen Prüfungen in der alten App, sobald ReSpool zuverlässig läuft. So vermeidest du doppelte Meldungen. Behalte die alte Installation, solange du ihre lokale Historie brauchst.

1. Nach dem Einfügen der Dateien in Android Studio **Sync Project with Gradle Files** ausführen. Im Gradle-Fenster **Execute Gradle Task → :app:assembleDebug** wählen. Alternativ im Projektstamm bauen.

```bash
./gradlew :app:assembleDebug
```

2. Die neue Datei `app/build/outputs/apk/debug/app-debug.apk` auf das Gerät kopieren, dort öffnen und die Installation bestätigen. Wenn bereits eine lokale Version von ReSpool installiert ist, bestätige das Update. Alternativ bei eingerichtetem USB-Debugging `adb install -r app/build/outputs/apk/debug/app-debug.apk` ausführen. Das zuvor ohne `cloud.json` gebaute APK enthält keine AWS-Anmeldung.
3. **Bei einer Signaturabweichung anhalten.** Mit dem bisherigen Schlüssel neu bauen. Eine Deinstallation oder das Löschen der App-Daten entfernt die lokale Historie. Bei einem bereits genutzten Gerät kann zuerst ein separates Testgerät sinnvoll sein.
4. App öffnen → **Erlauben** bei Benachrichtigungen → **Anmelden**. Im Systembrowser die eigene E-Mail und das temporäre Passwort eingeben, ein dauerhaftes Passwort vergeben und zur App zurückkehren.
5. Bei der ersten erfolgreichen Anmeldung werden fehlende lokale Abos und Pausen aus ReSpool in das Konto übernommen. Vorhandene Serverentscheidungen haben Vorrang. Alte Messungen vor Beginn der Serverhistorie bleiben lokal im 30-Tage-Fenster. Noch nicht freigegebene Familien können als Anfrage unter `REQUEST` erscheinen.
6. **Server-Tracking**, Zeit des letzten Abgleichs und **Push aktiv** prüfen. Falls nötig die App nach kurzer Wartezeit erneut öffnen und aktualisieren. Die Anzeige bestätigt die Gerätebindung bei ReSpool. Erst eine echte Meldung bestätigt die vollständige Versandkette.
7. Eine Variante aus einer erfolgreich gemessenen Familie auswählen und speichern. In DynamoDB sollte es nun Einträge unter `USERS`, `DEV#USER_SUB` und `BINDING` geben. `USER_SUB` ist das Attribut `sub` des betreffenden Cognito-Nutzers. Teile keine Geräte-IDs oder Tokens aus der Konsole.

**Folge der Umstellung** · Die App beendet beide lokalen Shop-Prüfaufträge. Ein Abmelden entfernt die Gerätebindung und den lokalen Cache. Die App bleibt im Servermodus und erwartet danach eine erneute Anmeldung. Wenn du die Zeitpläne jetzt ausgeschaltet lässt, bleibt der letzte Stand sichtbar und es kommen keine regelmäßigen Messungen hinzu.

## 14. Start und Abnahme

**Erst jetzt beginnt der regelmäßige Betrieb.** Falls du heute nur einrichten möchtest, lass beide Zeitpläne deaktiviert.

1. Prüfe nochmals die freigegebenen Familien und das Budget. Für eine kleinere Testphase kannst du zunächst nur eine Familie eingeschaltet lassen.
2. EventBridge → **Scheduler → Schedules** → `respool-dispatch` markieren → **Enable**. Nach einigen Minuten in Lambda unter **Monitor** prüfen, ob regelmäßig Aufrufe ohne Ausführungsfehler ankommen.
3. `respool-poll` ebenfalls **Enable**. Den nächsten UTC-Zeitpunkt auf dem Zehn-Minuten-Raster abwarten. In CloudWatch die Zusammenfassung prüfen. Die Minuten 00, 10, 20 usw. legen den Messzeitpunkt fest. Der tatsächliche Aufruf kann innerhalb der Minute beginnen.
4. Den Alarm `respool-heartbeat` aus Abschnitt 11 anlegen bzw. seine Aktionen einschalten. Prüfe, dass für `SuccessfulFamilies` Datenpunkte erscheinen. Noch offene Alarme vervollständigen. Bei 17 Familien und 144 vollständigen Läufen sind 2.448 Shop-Abrufe pro Tag zu erwarten. Weitere Nutzer erhöhen die Zahl der Shop-Abrufe nicht.
5. App schließen und das Display sperren. Mindestens zwei Prüfintervalle abwarten. App öffnen und im Diagramm Messzeitpunkte aus der Zwischenzeit kontrollieren. Auch ohne Meldung muss der Verlauf wachsen.
6. Für den Push-Test eine aktuell ausverkaufte Variante abonnieren. Auf einen echten Wechsel warten. Eine bereits verfügbare Farbe auszuwählen oder ein Abo fortzusetzen darf keinen Alarm auslösen. Bei offenem Bildschirm und sichtbarer App erscheint ein Hinweis in der App, im Hintergrund eine Android-Benachrichtigung.
7. Bei einem Wechsel den Versand-Logeintrag prüfen. `delivered` zählt von FCM angenommene Nachrichten. Kontrolliere den tatsächlichen Empfang auf dem Gerät und öffne per Antippen die richtige Shop-Variante. Bei einem erzwungenen App-Stopp oder längerem Funkloch kann die Meldung ausbleiben. Die Zehn-Minuten-Frist ab der Messung gilt nur für die Zustellung. [Bereits angezeigte Benachrichtigungen](../../README.md#benachrichtigungen-im-serverbetrieb) bleiben ohne Zeitlimit sichtbar und werden bei erkanntem Ausverkauf beim nächsten App-Abgleich entfernt. Eine Testkampagne aus der Firebase-Konsole prüft den personalisierten Versand von ReSpool nicht.
8. Erst nach diesem Pilotversuch weitere Nutzer wie in 13.2 einladen. Für zwei Testkonten eine gemeinsame und jeweils eine eigene Variante wählen. Eine Person pausiert die gemeinsame Variante. Beim nächsten bestätigten Wechsel darf nur die aktive Person eine Meldung dafür erhalten. Anschließend bei Bedarf auf fünf Personen erweitern.

![Beispiel mit Ausverkauf, fehlgeschlagener Messung, Wechsel und späterem App-Abgleich](../project/diagrams/ablauf.svg)

**Nach 48 Stunden** prüfe Abrufdauer, fehlerhafte und ausgelassene Familien, Drosselung, Versandfehler und bisherige Kosten. Nutze unter Lambda → **Monitor** je Funktion die Summe der `Duration` in Millisekunden. Geteilt durch 1.000 und multipliziert mit 0,5 ergibt das eine Näherung der GB-Sekunden bei 512 MB. Start- und Abrechnungszeiten können abweichen. Vergleiche die hochgerechnete Monatslast aller drei Funktionen mit dem tatsächlich verfügbaren [Lambda-Kontingent](https://aws.amazon.com/lambda/pricing/). Die empfohlenen Prüfpunkte bei 75 % und 90 % sind manuelle Entscheidungen. Auch andere Projekte im Konto berücksichtigen.

## 15. Betrieb

### 15.1 Familien ändern

**Hier genügt der persönliche IAM-Benutzer mit `ReSpoolOperations`.** Öffne den gespeicherten Konsolenlink aus 1.5, melde dich mit dem IAM-Passwort und dem Code „AWS ReSpool“ an und wähle Frankfurt. Ein roter Hinweis auf eine fehlende `Scan`-Berechtigung beim ersten Öffnen des Explorers ist möglich. Wähle im Abfragebereich **Query**. Ein Scan würde alle Benutzer-, Geräte- und Messdaten der Tabelle umfassen.

1. DynamoDB → **Explore table items → Query**, Partition `FAMILY_CONFIG`. Über `sk` die Familie finden, z. B. `pla-palette`.
2. **Edit item** → nur `enabled` als Boolean umschalten → speichern. Nach dem nächsten Prüflauf und App-Abgleich kontrollieren. Zum Abschalten die Zeile behalten. Nach einer erfassten Deaktivierung setzt die erneute Freigabe einen neuen Ausgangswert.
3. Für neue Wünsche `pk = REQUEST` abfragen. Der Sortierschlüssel zeigt den gewünschten Produkt-Slug. Vor Freigabe die passende deutsche EU-Produktseite prüfen. Für neue Slugs ein Item nach Abschnitt 4 anlegen. Die App kann Familien vorschlagen, die Freigabe bleibt beim Betreiber.

**Beispiel für PLA Glow** · Trage bei **Partition key** den Wert `FAMILY_CONFIG` ein. Bei **Sort key** den Vergleich **Equals** auswählen und `pla-glow` eintragen. **Run** anklicken. Die Zeile muss den Namen „PLA Glow“ tragen. Nach **Edit item** bei `enabled` den Wert `False` auswählen und **Save changes** drücken. Wiederhole die Abfrage. Wenn `false` erscheint, ist die Änderung gespeichert. Warte den nächsten Prüfzeitpunkt und einen App-Abgleich ab. Zum Wiederaktivieren wiederholst du denselben Vorgang mit `True`. Du musst dafür kein APK neu bauen und keine Lambda neu hochladen.

### 15.2 Pausieren und Aktualisieren

Die [Update-Anleitung für Server und Android](update.md) erklärt den Paketbau, die Auswahl des Versandpakets und die Kontrolle nach dem Update.

Für Zeitpläne und neue Funktionspakete die befristeten Einrichtungsrechte aus 1.8 erneut aktivieren, falls diese bereits abgelaufen sind. Für Änderungen an Budget oder Benutzerzugängen vorher die Reichweite der gewählten Richtlinien prüfen.

1. Bei geplanter Pause in CloudWatch unter **Alarms → All alarms** den Heartbeat markieren und **Actions → Disable actions** wählen. Das unterdrückt die Benachrichtigung. Der Alarm kann weiterhin den Zustand **ALARM** anzeigen.
2. Im Scheduler beide Pläne deaktivieren, zuerst die Prüfung, dann den Versand. Beide Statuswerte kontrollieren. Begonnene Ausführungen können noch enden. Bereits an FCM übergebene Nachrichten lassen sich damit nicht zurückholen.
3. Die API, die Datenbank und Benutzer bleiben bestehen. Die Zeitplanpause ist keine vollständige Kostensperre. Beim Wiederanlauf können noch frische Aufträge weiterverarbeitet werden.
4. Für ein Serverupdate zuerst die bisher verwendeten ZIPs aufbewahren. Abschnitt 2 wiederholen, bei Weg A die WIF-Datei wieder in die Versandkopie aufnehmen und über **Code → Upload from** die drei Pakete aktualisieren. Handler und Variablen kontrollieren. Nach den Einzeltests die Pläne wie in Abschnitt 14 einschalten und die Heartbeat-Aktionen wieder aktivieren.
5. Solange URL, Login, IDs, Firebase-Konfiguration und App-Code gleich bleiben, genügt bei kompatiblen Serveränderungen der Austausch der ZIPs. Bei App-Änderungen den Build mit demselben Signaturschlüssel wiederholen.

### 15.3 Benutzerzugriff beenden

Eine Abmeldung in der App betrifft das jeweilige Gerät. Für eine Kontosperre den Nutzer im User Pool anhand von E-Mail und `sub` verifizieren, global abmelden und sperren. Bereits ausgestellte Tokens können bis zu ihrem Ablauf wirksam bleiben. Ein gesperrtes Cognito-Konto allein entfernt weder Abos noch Push-Bindungen aus DynamoDB. Für einen sofortigen Versandstopp bei einem verlorenen Gerät den Versandplan pausieren, laufende Aufrufe abwarten und die betroffene Bindung eindeutig zuordnen. In `DEV#USER_SUB` und `BINDING` liegen zusammengehörige, komprimierte Einträge. Keine Bindung allein anhand der Position in der Liste löschen. Die vollständige Kontolöschung bei nicht mehr zugänglichen Geräten erfordert eine gesonderte Prüfung der Zuordnung.

### 15.4 Gesamte Installation stilllegen

**Berechtigungsgrenze** · Die drei Benutzerrichtlinien aus 1.6 erlauben keine vollständige Löschung der Installation. Die folgenden Punkte sind eine Reihenfolge für eine ausdrücklich beschlossene Stilllegung mit gesondert berechtigtem Verwaltungszugang. Beim normalen Pausieren genügt 15.2.

Für eine vorübergehende Pause genügen die Schritte oben. Bei einer endgültigen Löschung zuerst festlegen, welche Verläufe und Benutzerdaten erhalten bleiben sollen. Dann in dieser Reihenfolge vorgehen.

1. Geräte nach Möglichkeit abmelden, beide Zeitpläne stoppen und anschließend löschen.
2. API-URL und alle drei Lambda-Funktionen entfernen. Bei Google die Zuordnung zum Dienstkonto und den nur hierfür verwendeten WIF-Provider entfernen. Bei Weg B auch den privaten Schlüssel widerrufen und den SSM-Parameter löschen.
3. Alarme, Metrikfilter, Loggruppen und das projektspezifische SNS-Topic entfernen. Die fünf IAM-Rollen erst nach den davon abhängigen Ressourcen löschen.
4. Identity Pool prüfen und bei gewollter Aufgabe löschen. Beim User Pool die Domain und den Löschschutz prüfen. Die Löschung des User Pools entfernt die Konten. Die Tabelle enthält die gemeinsamen Messungen. Deren Löschschutz erst bei ausdrücklich gewollter endgültiger Löschung ausschalten.
5. Keine gemeinsam genutzten AWS- oder Google-Projekte löschen. Abschließend in Billing die verbleibenden Kosten prüfen. Eine kontoweite Budgetwarnung kann unabhängig von ReSpool weiter sinnvoll sein.

## 16. Fehlersuche

| Beobachtung | Zuerst prüfen |
|---|---|
| AWS fragt nach einer Kontonummer statt der Root-E-Mail | Du befindest dich beim IAM-Login. Für 1.2 **Root user** wählen. Ab 1.7 die Kontonummer und `respool-operator` verwenden |
| Einmalcode wird abgewiesen | Den richtigen Eintrag „AWS Root“ oder „AWS ReSpool“ wählen. Automatische Zeiteinstellung auf dem Handy prüfen und einen neuen Code abwarten |
| IAM-Benutzer sieht das Budget nicht | Aktivierung für die Abrechnung aus 1.4, Zuweisung und Ablaufzeit der Richtlinie `ReSpoolSetupIAM` kontrollieren |
| Beim Erstellen einer Funktion fehlt die Rolle | Unter IAM den konkreten Rollennamen und die Vertrauensrichtlinie für Lambda kontrollieren. Bei `iam:PassRole` die passende Rolle für genau diesen Dienst wählen |
| Keine Schaltfläche „Anmelden“ | `app/src/main/assets/cloud.json` im richtigen Projekt, gültiges JSON, APK nach Einfügen neu gebaut und installiert |
| Browser meldet `redirect_mismatch` | Callback `de.respool://callback` exakt im richtigen App-Client, ohne abschließenden Schrägstrich, richtige Login-Domain |
| Login-Seite fehlt oder bietet Registrierung an | Domain, zugewiesener Managed-Login-Stil, Selbstregistrierung und App-Client prüfen |
| Login erfolgreich, danach 401 | `ISSUER` mit originaler Pool-URL, `CLIENT_ID` und Uhrzeit prüfen. Neu anmelden. Keine Tokens in öffentliche Debugger kopieren |
| 403 in der App bei allen Aufrufen | Identity-Pool-Anbieter, `phone`-Rolle, `aud`, beide Lambda-Rechte und `API_URL` prüfen. Im unsignierten Browser ist 403 erwartet |
| 403 nur bei einer Familie | In `FAMILY_CONFIG` die Freigabe kontrollieren. Ein inaktives Abo kann auch nach Import vorhanden sein |
| 409 bei einer Änderung | Abgleich ausführen und erneut versuchen. Bei Kontowechsel die alte Gerätebindung über die bisherige Anmeldung lösen |
| Keine Varianten oder 503 | Erfolgreiche Messung der betreffenden Familie, `CATALOG` und `HEAD_INDEX` kontrollieren |
| `ClassNotFoundException` | Handler samt Großschreibung, Java 21 und ZIP-Wurzel `lib/server.jar` prüfen |
| `AccessDeniedException` bei DynamoDB oder Logs | Gleichnamige Funktionsrolle, Kontonummer, Region, Partitionsrechte und vorab erstellte Loggruppen kontrollieren |
| Keine Messungen trotz aktiviertem Plan | Scheduler-Gruppe `default`, Ausführungsrolle, Cron-Felder, Eingabe `scheduledTime`, Poll-Logs und Heartbeat prüfen |
| `backoff`, HTTP 403 oder 429 im Shop | Keine zusätzlichen Versuche erzwingen. Bei 403 pausiert der Prüfer mindestens einen Tag, bei 429 gilt mindestens das nächste Intervall und ggf. eine längere Shop-Wartezeit |
| `deadline` oder `timeouts` | Aktive Familien reduzieren, Laufzeit und Shop-Antworten prüfen. Fehlende Messungen erscheinen als Lücken |
| Build meldet `No matching client found for package name` | Abschnitt 8.1 wiederholen, Android-App mit `de.respool` auswählen, neue `app/google-services.json` ablegen und den Build wiederholen |
| Push bleibt inaktiv | Benachrichtigungsrecht und Kanal „Filament wieder verfügbar“, Play-Dienste, Firebase-Projekt und bei „Nur WLAN“ die WLAN-Verbindung prüfen. App erneut öffnen |
| Push aktiv, aber keine Meldung | Tatsächlichen Wechsel nach Abo und Gerätebindung prüfen, dann `OUT` und Versandlogs. Erfolgreich abgearbeitete Aufträge verschwinden. Ohne passenden Wechsel gibt es keinen Versand |
| Google-Zugriff scheitert | Weg A auf Datei in der ZIP-Wurzel, Projekt**nummer** im Principal, Rollenfilter und Dienstkonto prüfen. Weg B auf Parametername, Region und Leserecht prüfen. Bei beiden die Projekt**ID** in `FIREBASE_PROJECT` kontrollieren |
| Keine Metriken nach erfolgreichem Lauf | Logformat Text, neue Logzeilen nach Anlage des Filters, korrekte Großschreibung und Region prüfen |

Für technische Details sind [Einstiegspunkte](../../server/src/main/kotlin/de/respool/server/Handlers.kt), [Prüfer](../../server/src/main/kotlin/de/respool/server/Polling.kt), [Versand](../../server/src/main/kotlin/de/respool/server/Dispatch.kt) und [Android-Konfiguration](../../app/src/main/java/de/respool/CloudClient.kt) direkt mit der Umsetzung verknüpft.
