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
