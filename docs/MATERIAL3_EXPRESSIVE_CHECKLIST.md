# Material 3 Expressive in Mitfahrt 26.12.1

Stand 13. Dezember 2026 auf dem Testzweig. Die Prüfliste trennt Komponenten,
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
[Wear Compose 1.5.0](https://developer.android.com/jetpack/androidx/releases/wear-compose#1.5.0),
[Wear MotionScheme](https://developer.android.com/reference/kotlin/androidx/wear/compose/material3/MotionScheme),
[LocalReduceMotion](https://developer.android.com/reference/kotlin/androidx/wear/compose/foundation/package-summary#LocalReduceMotion())
und die [Compose-Semantik](https://developer.android.com/develop/ui/compose/accessibility/semantics).

## Umgesetzt und überprüfbar

| Bereich | Umsetzung | Nachweis und Grenze |
|---|---|---|
| Theme und Bewegung | `MaterialExpressiveTheme`, `MotionScheme.expressive()`, abgeleitete Flächen, Formen, tabellarische Ziffern. Bei reduzierter Bewegung verwendet `StillMotion` sechs sofortige Übergänge und ein statisches Ladesymbol ersetzt `LoadingIndicator`. | `ExpressiveAccessibilityTest` prüft die App-Einstellung und separat eine simulierte Animator-Skala von null bei ausgeschalteter App-Option. Die Ladeanzeige hat eine zugängliche Beschreibung. Systemweite Animator-Skala auf einem Gerät offen. |
| Start und Suche | Hervorgehobene Zielaktion, Startort bei großer Schrift unter dem Label, umbrechende Zeitwahl. | Deutsch und Englisch bei 360 dp Breite und 150 % Schrift. Der Text „From“ muss vollständig und einzeilig bleiben. |
| Steige und Abfahrten | Ausgewählter Steig mit Umrandung und Auswahlzustand, umbrechende Linien, getrennte Bezeichnungen für Steig und Gleis. | Sechs fiktive Linien, zwei Bahnsteigtypen, Buchungshinweis und bedienbare Quellenangabe. Der Offline-Abgleich mit dem NRW-Archiv ist bestanden. Die Darstellung am Knoten auf einem Gerät bleibt offen. |
| Schmale Abfahrtstafel | Bei 320 dp, 150 % Schrift und deaktivierten Systemanimationen bleibt die Zeitquelle einer ausgefallenen Fahrt bedienbar. | Robolectric API 36 prüft die englische Einstiegsaktion, fehlenden Steig, Restzeit und Verspätung. Der Einstieg ist bei Ausfall gesperrt. Die Zeitquelle hat mindestens 48 dp Höhe und öffnet und schließt die Erklärung. |
| Widgets | Deutsch und Englisch für Steig, Gleis, Prognosealter, Einstieg, Ziel, Ausfall sowie die Beschreibung und Bedienung der Kartenansicht. | `WidgetRendererTest` prüft die englische Zeilenbeschreibung und das Chronometer in `RemoteViews`. Die Ansage im Launcher mit TalkBack ist offen. |
| Umstieg | Die Überschrift und das Ziel stehen in getrennten Zeilen. Ziel und Steig dürfen umbrechen. Bei einem gemeldeten Ausfall bleibt die Alternativsuche erreichbar. | `ExpressiveAccessibilityTest` prüft die englische Karte mit 320 dp, 150 % Schrift und API 36. Nach 121 Sekunden erscheinen die geplanten Daten. Der Test betätigt die wieder freigegebene Schaltfläche, schaltet VRR aus und wieder ein. |
| Aktive Fahrt | Aufgelöste Zeit und Herkunft, zugänglicher Auslöser und scrollbare Detailansicht. | `TimeProvenanceSheetTest` und `Roadmap4UiTest` prüfen Herkunft und veraltete Werte. Bei 150 % öffnet und schließt der Test die Erklärung direkt aus der Fahrtkarte. |
| Nähe und Favoriten | Kartenbeschreibung mit Anzahl der Halte, Aktionen für Favoriten sowie ein eigener Zustand bei ausgeschalteter Standortnutzung. | Bei 320 dp und 150 % Schrift verschwinden zuvor geladene Umgebungsdaten, sobald die Nutzung gesperrt ist. |
| Einstieg und Korrektur | Breite Aktionen stehen bei großer Schrift untereinander. Die Zeitquelle unterscheidet GPS, Fahrzeugposition, Betreiberprognose und Fahrplan. | Die englischen Korrekturen und die Rückkehr zur Planzeit werden in `ExpressiveAccessibilityTest` geprüft. |
| Darstellung | Die sechs Farbfelder umbrechen und sind mindestens 48 × 48 dp groß. | Der Test wechselt zwischen kompakt, großzügig und Standard. `normal` ist wieder der gespeicherte Standardwert. Er bedient die Schalter für hohen Kontrast und reduzierte Bewegung. |
| Integrationen | Analyse- und Webhook-Adressen sind im einfachen und im erweiterten Editor verdeckt. Die Eingabe lässt sich einblenden und löschen. | Tests prüfen Maskierung, Ereigniswahl und fehlerhafte Profilvorschauen. Nach `ON_PAUSE` ist die Anzeige wieder verdeckt. |
| Einstellungen | Sieben Akzentoptionen, Statusvorschau, adaptive Symbolvorschau und Auswahlgruppe, Sprachwahl unabhängig vom Gebiet. | `AppIconManagerTest` prüft alle vier Aliaswechsel bei API 35 und 36. Der Komponententest wählt das dunkle Symbol aus und prüft Auswahlzustand und Sprache bei 150 % Schrift. Der API-35-Emulator prüft alle vier Paketmanager-Einträge einzeln durch einen Kaltstart. Die sichtbaren Symbole in One UI und einem zweiten Launcher bleiben offen. |
| Lokaler Fahrplan | Getrennte Schaltflächen für Abbruch und Übernahme. Die Rückmeldung nach einem Import ist für Bedienungshilfen als `LiveRegionMode.Polite` markiert und folgt der Sprachwahl. | `MainActivityOfflineTest` startet die echte Activity auf Robolectric API 35. Ein simulierter Anbieter beantwortet `ACTION_OPEN_DOCUMENT`. Abbruch, Übernahme, Fehler beim nächsten Archiv und Sprachwechsel sind abgedeckt. Der Android-15-Emulator führt zusätzlich einen Import über den Systemdialog mit beiden veröffentlichten Handy-APKs durch. |
| Kontrast | Vordergrundwahl für Akzente und hoher Kontrast. | `AppAppearanceThemesTest` prüft ausgewählte Hell-/Dunkel- und Statuspaare sowie 256 Graustufen auf mindestens 4,5 zu 1. Keine vollständige WCAG-AA-Abnahme. |
| Wear | `AppScaffold`, `ScreenScaffold`, `TransformingLazyColumn` und `EdgeButton`. Das Wear-Theme verwendet `MotionScheme.expressive()`. Die Handy-Einstellung, `LocalReduceMotion` und deaktivierte Systemanimationen können die Bewegung unterbinden. | `WatchScreenAccessibilityTest` prüft die Einstellung und die Wear-Vorgabe getrennt. Bei 225 dp und 150 % Schrift sind Zeitansage und Quelle auf Deutsch und Englisch erreichbar. Der Auslöser ist mindestens 48 dp hoch. Bei 192 dp und normaler Schrift verschwinden Livezeit und Steig nach Abschalten von VRR. Acht ausgewählte Farbpaare erreichen 4,5 zu 1. |

Die Symbolwahl ist eine exklusive Auswahlgruppe mit Radio-Semantik. Bestätigung und
Abbruch beim Import bleiben eigenständig zugänglich. `ButtonGroup` und `SplitButton`
wurden dafür nicht eingeführt. Die App verwendet weiterhin auch bestehende Komponenten.

## Ausstehende Abnahme

- [ ] Bedienung mit eingeschalteten Systemanimationen und unterschiedlichen Geschwindigkeiten auf einem Gerät.
- [ ] TalkBack-Fokus, Ansagen und Bedienbarkeit über vollständige Abläufe, auch in kleinen Fenstern.
- [ ] Dynamische Systempaletten, Fehlerzustände und Kontraste aller übrigen Screens.
- [ ] Samsung One UI und zweiter Launcher, physische Galaxy Watch 5 Pro mit Kachel und Komplikationen.

Die automatischen Tests erzeugen 18 PNGs mit fiktiven Daten. Zwölf Handyansichten
aus `ExpressiveAccessibilityTest` und eine Aufnahme der `MainActivity` liegen unter
`app/build/reports/expressive/`. Alle 13 verwenden 150 % Schrift. Die fünf Aufnahmen
aus `WatchScreenAccessibilityTest` liegen unter `wear/build/reports/expressive/`.
Drei davon verwenden 150 % Schrift und zwei normale Schriftgröße. Die Uhr läuft
unter Robolectric mit runder Konfiguration. Die gespeicherten Bildflächen sind
quadratisch.

### Installierte Release-APKs

Der [Test ohne sichtbares Emulatorfenster auf Android 15](https://github.com/Eibelucas/VRR-status/actions/runs/49141555631/job/151168494655) startet die veröffentlichten
Handy-Versionen 26.12.0 und 26.12.1 mit dem Android-Paketmanager. Bei 150 % Schrift
und hohem Kontrast prüft er die GTFS-Vorschau, die Übernahme und die Erklärung
der Planzeit im Dialog für reduzierte Bewegung. Die Android-Systemanimationen
waren im Test ausgeschaltet. Die Aufnahmen zeigen weiterhin deutsche
Detailtexte in der englischen Version 26.12.1, darunter „GTFS lokal“ in der
Zeitquelle und die Karte für persönliche Ankünfte. Der Hardwaretest bleibt offen.
