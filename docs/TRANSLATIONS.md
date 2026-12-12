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
Der Abgleich beider Hauptdateien pro Modul ergab identische Schlüssel und
übereinstimmende nummerierte Formatargumente. Der Abgleich mit `aapt2 dump resources`
bestätigte alle seit `5a89aa4` hinzugefügten 92 Textpaare auf dem Handy und sieben
auf der Uhr in beiden Buildvarianten. Bei der Geräteabnahme bleiben
Benachrichtigungskanäle nach einem Sprachwechsel und die tatsächliche Sprachausgabe offen.

Die Uhr übernimmt `app_language` über die Begleitdaten. Bei „System“ verwendet sie
die Sprache der Uhr. Navigation, Kernaktionen und Zeitauskunft sind übersetzt.
Die Vorschauen der Komplikationen folgen der Gerätesprache. In App und Wear ist die
Aufteilung nach Sprache für Bundles deaktiviert, damit beide Übersetzungen lokal
verfügbar bleiben. Geprüft wurden die APKs. Die Bundle-Installation bleibt offen.
Einzelne Detailtexte, Fehler, Quellenbezeichnungen, Karten, Widget-Zeilen und
Komplikationen bleiben teilweise deutsch. Die Hauptdateien `strings.xml` enthalten auf dem Handy 357 und auf der Uhr 75 Schlüssel, jeweils deckungsgleich für Deutsch und Englisch. Das belegt nur die vorhandenen Ressourcen.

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
