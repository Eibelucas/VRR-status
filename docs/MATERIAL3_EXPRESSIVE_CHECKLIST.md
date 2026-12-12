# Material 3 Expressive in Mitfahrt 26.12.1

Stand 12. Dezember 2026 auf dem lokalen Testzweig. Die Prüfliste trennt Komponenten,
automatisierte Nachweise und die noch ausstehende Geräteabnahme.

## Abhängigkeiten und Entscheidung

- **Handy** verwendet die Compose BOM `2025.10.01` und explizit
  `androidx.compose.material3:material3:1.5.0-alpha06`. Die Expressive-APIs sind
  experimentell. Die gleiche BOM gilt für die UI-Tests mit Robolectric 4.17.
- Zwei lokale Versuche mit Material 3 `1.5.0` und BOM `2026.12.00` bzw.
  `2026.03.00` scheiterten bei `:app:checkDebugAarMetadata`. Die aufgelösten
  Bibliotheken verlangen AGP ab 9.1 und compileSdk ab 37. Das Projekt bleibt bei
  AGP 8.13.2 und compileSdk 36. Vor einem Wechsel der Werkzeugkette sind erneut
  die vollständigen Tests, R8 und ein installiertes Update zu prüfen.
- **Uhr** verwendet `androidx.wear.compose:compose-material3:1.5.0`. Das Zifferblatt
  ist ein eigenes Watch-Face-Format-Paket ohne Compose-Code.

Referenzen für die API-Auswahl sind die [Material-3-Versionshinweise](https://developer.android.com/jetpack/androidx/releases/compose-material3),
die [Compose-Referenz für MaterialExpressiveTheme und Komponenten](https://developer.android.com/reference/kotlin/androidx/compose/material3/package-summary),
[MotionScheme](https://developer.android.com/reference/kotlin/androidx/compose/material3/MotionScheme),
[Wear Compose 1.5.0](https://developer.android.com/jetpack/androidx/releases/wear-compose#1.5.0)
und die [Compose-Semantik](https://developer.android.com/develop/ui/compose/accessibility/semantics).

## Umgesetzt und überprüfbar

| Bereich | Umsetzung | Nachweis und Grenze |
|---|---|---|
| Theme und Bewegung | `MaterialExpressiveTheme`, `MotionScheme.expressive()`, abgeleitete Flächen, Formen, tabellarische Ziffern. Bei reduzierter Bewegung verwendet `StillMotion` sechs sofortige Übergänge und ein statisches Ladesymbol ersetzt `LoadingIndicator`. | `ExpressiveAccessibilityTest` prüft die App-Einstellung und separat eine simulierte Animator-Skala von null bei ausgeschalteter App-Option. Die Ladeanzeige hat eine zugängliche Beschreibung. Systemweite Animator-Skala auf einem Gerät offen. |
| Start und Suche | Hervorgehobene Zielaktion, Startort bei großer Schrift unter dem Label, umbrechende Zeitwahl. | Deutsch und Englisch bei 360 dp Breite und 150 % Schrift. Der Text „From“ muss vollständig und einzeilig bleiben. |
| Steige und Abfahrten | Ausgewählter Steig mit Umrandung und Auswahlzustand, umbrechende Linien, getrennte Bezeichnungen für Steig und Gleis. | Sechs fiktive Linien, zwei Bahnsteigtypen, Buchungshinweis und bedienbare Quellenangabe. Der Offline-Abgleich mit dem NRW-Archiv ist bestanden. Die Darstellung am Knoten auf einem Gerät bleibt offen. |
| Schmale Abfahrtstafel | Bei 320 dp, 150 % Schrift und deaktivierten Systemanimationen bleibt die Zeitquelle einer ausgefallenen Fahrt bedienbar. | Robolectric API 36 prüft die englische Einstiegsaktion, fehlenden Steig, Restzeit und Verspätung. Der Einstieg ist bei Ausfall gesperrt. Die Zeitquelle hat mindestens 48 dp Höhe und öffnet und schließt die Erklärung. |
| Widgets | Deutsch und Englisch für Steig, Gleis, Prognosealter, Einstieg, Ziel und Ausfall. | `WidgetRendererTest` prüft die englische Zeilenbeschreibung und das Chronometer in `RemoteViews`. Die Ansage im Launcher mit TalkBack ist offen. |
| Umstieg | Die Überschrift und das Ziel stehen in getrennten Zeilen. Ziel und Steig dürfen umbrechen. Bei einem gemeldeten Ausfall bleibt die Alternativsuche erreichbar. | `ExpressiveAccessibilityTest` prüft die englische Karte mit 320 dp, 150 % Schrift und API 36. Nach 121 Sekunden erscheinen die geplanten Daten. Der Test betätigt die wieder freigegebene Schaltfläche, schaltet VRR aus und wieder ein. |
| Aktive Fahrt | Aufgelöste Zeit und Herkunft, zugänglicher Auslöser und scrollbare Detailansicht. | `TimeProvenanceSheetTest` und `Roadmap4UiTest` prüfen Herkunft und veraltete Werte. Bei 150 % öffnet und schließt der Test die Erklärung direkt aus der Fahrtkarte. |
| Einstellungen | Sieben Akzentoptionen, Statusvorschau, adaptive Symbolvorschau und Auswahlgruppe, Sprachwahl unabhängig vom Gebiet. | `AppIconManagerTest` prüft alle vier Aliaswechsel bei API 35 und 36. Der Komponententest wählt das dunkle Symbol aus und prüft Auswahlzustand und Sprache bei 150 % Schrift. Die tatsächliche Launcher-Darstellung ist offen. |
| Lokaler Fahrplan | Vorschau mit getrennten Schaltflächen für Bestätigung und Abbruch. | Robolectric API 35 mit echtem fiktivem ZIP und Wiederöffnen des Speichers. Die Android-Dateiauswahl bleibt offen. |
| Kontrast | Vordergrundwahl für Akzente und hoher Kontrast. | `AppAppearanceThemesTest` prüft ausgewählte Hell-/Dunkel- und Statuspaare sowie 256 Graustufen auf mindestens 4,5 zu 1. Keine vollständige WCAG-AA-Abnahme. |
| Wear | `AppScaffold`, `ScreenScaffold`, `TransformingLazyColumn` und `EdgeButton` zum Aktualisieren. Schätzungen und veraltete Meldungen haben Textkennzeichnungen. | `WatchProvenanceTest` und Paritätstests prüfen die Zeitbasis, keine Messung auf dem runden Display. |

Die Symbolwahl ist eine exklusive Auswahlgruppe mit Radio-Semantik. Bestätigung und
Abbruch beim Import bleiben eigenständig zugänglich. `ButtonGroup` und `SplitButton`
wurden dafür nicht eingeführt. Die App verwendet weiterhin auch bestehende Komponenten.

## Ausstehende Abnahme

- [ ] Headless-Android-35 mit installierter Release-APK, Update, Prozessneustart und Systemanimationen.
- [ ] TalkBack-Fokus, Ansagen und Bedienbarkeit über vollständige Abläufe, auch in kleinen Fenstern.
- [ ] Dynamische Systempaletten, Fehlerzustände und Kontraste aller übrigen Screens.
- [ ] Samsung One UI und zweiter Launcher, physische Galaxy Watch 5 Pro mit Kachel und Komplikationen.

Die acht PNGs in `app/build/reports/expressive/` sind native Robolectric-Renderings einzelner
Produktionskomponenten mit fiktiven Daten. Sie entstehen bei einem ausgeführten
`ExpressiveAccessibilityTest`. Der Android-35-Emulator erreichte in diesem Prüflauf
keinen nutzbaren ADB-Zustand.
