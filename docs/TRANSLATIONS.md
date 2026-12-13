# Übersetzungen (Open i18n, Roadmap 2)

## Aufbau

- App-Sprache ist eine eigene Einstellung (`app_language`: `system`, `de`, `en`;
  Gruppe „Darstellung“) und **unabhängig von der Betriebsregion**.
- Umsetzung: `data/AppLocale.kt` — API 33+ über `LocaleManager`, API 29–32 über einen
  Configuration-Context-Wrapper. **Fallback ist immer Deutsch.**
- String-Ressourcen (offen, per PR erweiterbar):
  - `app/src/main/res/values/strings.xml` (Deutsch, Standard/Fallback)
  - `app/src/main/res/values-en/strings.xml` (Englisch)
  - `wear/src/main/res/values/strings.xml` und `wear/src/main/res/values-en/strings.xml`

Abgedeckte Kernbegriffe: Navigation (`Live`, `Fahrplan`/`Schedule`), Status
(`Veraltet`/`Stale`, `Ausfall`/`Cancelled`, `Anmeldung / Rufbus`/`On-demand`) sowie
`Steig`/`Platform` und `Gleis`/`Track`, dazu Einstellungen und Barrierefreiheit.

## Stand der Umstellung in 26.12.1

Die Handy-App verwendet die Sprachwahl in der Einrichtung, Navigation, Startsuche,
Abfahrtstafel, Zeitauskunft, GTFS-Vorschau sowie für Teile der Fahrtansicht,
Einstellungen, Benachrichtigungen und Widgets. Bei „System“ wird die lokale
Sprachvorgabe ab Android 13 aufgehoben. Compose verwendet die konfigurierten
Ressourcen auch auf älteren Android-Versionen.

Die Abfahrtstafel übersetzt auch die Einstiegsaktion, Verspätung, Restzeit,
Ausfall und Quellenhinweise. Widgets übersetzen die Zeilenbeschreibung für
Bedienungshilfen, das Alter der Prognose und die Einträge der aktiven Fahrt.
Alte gespeicherte Leermeldungen für intelligente Routen bleiben lesbar.
Namen und Hinweise aus den Datenquellen bleiben in der gelieferten Sprache.

Die Umstiegskarte auf dem Handy, die laufende Fahrtmeldung, ihre Kartenschaltflächen,
Steigwechsel sowie die Hinweise zu Verspätungen und Anschlüssen berücksichtigen
die Sprachwahl. Auf der Uhr gilt dies auch für die Umstiegsaktion, Steig und Gleis,
leere Listen und den Schnellstart. Texte aus eigenen Vorlagen bleiben unverändert.
Auch Favoriten, Haltestellen in der Nähe, die Kartenansicht im Widget,
die Quellenanzeige auf der Uhr und die Meldungen zu Größenlimits beim
Fahrplanimport folgen der App-Sprache. Ein Sprachwechsel kann selbst eine
bereits sichtbare Fehlermeldung zum importierten Archiv neu beschriften.

### Geprüfte Sprachressourcen

| Modul | XML-Paare Deutsch und Englisch | Debug-APK | Release-APK |
|---|---:|---:|---:|
| Handy | 748 Texte und 8 Pluralgruppen | 756 | 754 |
| Widgets | 23 Texte | 23 | 23 |
| Wear | 164 Texte und 7 Pluralgruppen | 171 | 167 |
| **Summe** | **950** | **950** | **944** |

Die Tests vergleichen Schlüssel, Pluralformen und nummerierte Formatargumente.
Für die APKs wurden die Texte und Pluralformen aus `aapt2 dump resources` mit
den deutschen und englischen XML-Werten abgeglichen. Der Release-Build entfernt
sechs unreferenzierte Schlüssel. Auf dem Handy betrifft das `nav_nearby` und
`nav_reports`, auf der Uhr `action_board`, `action_exit`, `nav_home` und
`status_on_demand`. Alle seit `96de4c0` hinzugekommenen 399 Hauptschlüssel auf
dem Handy und 97 auf der Uhr liegen in beiden APK-Varianten vor. Die Zahlen
beschreiben die Ressourcen. Sie messen keinen Übersetzungsgrad der gesamten App.
Die Sprachausgabe und die Kanäle nach einem Sprachwechsel bleiben am Gerät zu prüfen.

Die Uhr übernimmt `app_language` über die Begleitdaten. Bei „System“ verwendet sie
die Sprache der Uhr. Navigation, Kernaktionen und Zeitauskunft sind übersetzt.
Die Vorschauen der Komplikationen folgen der Gerätesprache. In App und Wear ist die
Aufteilung nach Sprache für Bundles deaktiviert, damit beide Übersetzungen lokal
verfügbar bleiben. Geprüft wurden die APKs. Die Bundle-Installation bleibt offen.
Einzelne Detailtexte, Fehler, Quellenbezeichnungen, Karten, Widget-Zeilen und
Komplikationen bleiben teilweise deutsch.

`ExpressiveAccessibilityTest` wechselt bei konstantem lokalem Betriebsgebiet
und ausgeschaltetem VRR von Deutsch auf Englisch. Der Test prüft auch den
Rückwechsel zur Systemsprache. Der Abgleich mit der gekoppelten Uhr ist offen.

## Regeln für Community-PRs

1. Neue Sprachen als `values-<code>/strings.xml` anlegen; **alle** Schlüssel aus
   `values/strings.xml` (Handy und Wear) übersetzen, keine Schlüssel umbenennen.
2. Platzhalter (z. B. `%1$d`) unverändert übernehmen.
3. Keine personenbezogenen oder echten Beispieldaten einfügen; Beispielorte in Doku
   und Tests bleiben fiktiv („Musterstadt Nordbahnhof“, „Linie F10“).
4. Nach dem Hinzufügen muss der Build mit den Sprachdateien laufen
   (`:app:assembleDebug :wear:assembleDebug`).

## GTFS `translations.txt`

GTFS erlaubt mitgelieferte offizielle Übersetzungen von Haltestellen- und
Routennamen in `translations.txt`. Mitfahrt übernimmt diese Texte **nur unverändert**
aus dem Feed des Betreibers. Es werden keine Haltestellen- oder Liniennamen selbst
erraten oder automatisch übersetzt; fehlt die Datei, bleibt der Originalname stehen.
