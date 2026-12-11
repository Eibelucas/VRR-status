# Material 3 Expressive — Compliance-Checkliste

Versionierte Prüfliste für Phone (Compose Material 3, BOM 2025.04.01) und Wear OS
(Compose Material 3, Version 1.5.0). Grundlage sind die offiziellen Android-Entwickler-Dokumentationen zu Material 3,
Wear OS Compose und Barrierefreiheit.

Upgrade-Hinweis: Ein Upgrade auf eine neuere Material-3-Version wurde geprüft und bewusst
**nicht** vorgenommen — BOM 2025.04.01 bleibt, damit Robolectric 4.17 und die vorhandene
Kompilierung stabil bleiben. Alle Expressive-Tokens (tonale Container-Hierarchie, Shape-Skala,
Spring-Motion, Tabular-Zahlen) werden daher über die vorhandenen Rollen abgebildet.

| Bereich | Anforderung | Bildschirme | Status | Nachweis |
|---|---|---|---|---|
| Telefon · Designsystem | Material 3 (Expressive) Farbschema aus dynamischen/Systemfarben ableiten, Kontraste gegen WCAG prüfen | Alle Phone-Screens | [x] Umgesetzt (Code + Tests) | `AppAppearance.kt` (tonale Hierarchie `surfaceContainerLowest…Highest`, Expressive-Shapes 6/14/24/28, `tnum`), `AppAppearanceThemesTest` (WCAG-AA-Paare) |
| Telefon · Navigation | Navigation-Bar mit Icons + Labels, Touch-Ziele ≥ 48 dp | Start, In der Nähe, Berichte, Einstellungen | [x] Umgesetzt (Code) | `MitfahrtApp.kt`: aktive Indikator-Pille (`secondaryContainer`), `heightIn(min=64.dp)`, bei `fontScale > 1.25` Label stapeln/ausblenden, TalkBack-`stateDescription` |
| Telefon · Listen & Karten | Karten/Listen in M3-Shapes, Status-Chips (`Live`, `Veraltet`, `Ausfall`) mit Text statt nur Farbe | Abfahrten, Karte, Fahrt | [x] Umgesetzt (Code + Tests) | `DepartureRow`/`RideHero` mit Steig/Gleis neben der Zeit, Buchungs-Badge „Anmeldung / Rufbus“, Zeitquellen-Badge; `TimeProvenanceSheetTest` |
| Telefon · Barrierefreiheit | TalkBack-Beschriftungen, Schriftgrößen-Skalierung respektieren, reduzierte Bewegung respektieren | Alle Phone-Screens | [x] Teilweise umgesetzt (Code) | `reduceMotion` → Snap statt Spring (`expressiveSpring`), `heading()`/`contentDescription`/`stateDescription` an Navigation, Boards und Provenance; kein vollständiger TalkBack-Durchlauf im Emulator in dieser Welle |
| Telefon · „Woher kommt diese Zeit?“ | Zeit + Quelle antippen → Fahrplan, Prognose/Basis, Quelle+Kennung, Datenalter, Gültigkeit | Abfahrten, Fahrt | [x] Umgesetzt (Code + Tests) | `ui/TimeProvenance.kt` (`ModalBottomSheet`/`AlertDialog`), `Roadmap4UiTest` |
| Telefon · Themen | Mehr Akzentfarben (`new`/`system`/`ocean`/`forest`/`amber`/`mono`/`custom`), Live-Vorschau aller Status | Einstellungen → Darstellung | [x] Umgesetzt (Code + Tests) | `AppSettings.kt`, `AppAppearance.kt` (`ThemePreviewCard`, benannte Akzent-Chips), `AppAppearanceThemesTest` |
| Telefon · App-Symbole | 4 `<activity-alias>`-Icons (Standard/Dunkel/Minimal/Retro), genau eines aktiv, Adaptive + Monochrome Icons | Launcher, Einstellungen → Darstellung | [x] Umgesetzt (Code + Tests) | `AndroidManifest.xml`, `res/mipmap-anydpi-v26/ic_launcher_*.xml`, `AppIconManager`, `AppIconManagerTest`; kein Screenshot auf echter Hardware in dieser Welle |
| Wear OS · M3 1.5.0 | Wear-M3-Komponenten (`AppScaffold`, `ScreenScaffold`, `FilledTonalButton`) in der Version 1.5.0-API verwenden | Watch: Fahrt, Routen, Favoriten | [x] Umgesetzt (Code) | `WatchScreen.kt` (`AppScaffold`/`ScreenScaffold`, expressive Button-Hierarchie), `:wear:assembleDebug` |
| Wear OS · Lesbarkeit | Status immer als Text (`Live`, `Fahrplan`, `Gleis`), nicht nur über Farbe; große Touch-Ziele rundem Display angepasst; „Woher kommt diese Zeit?“ inkl. „Vom Handy: HH:mm“ | Watch: Fahrt/Abfahrten | [x] Umgesetzt (Code + Tests) | `WatchProvenance.kt` + Karte in `WatchScreen.kt`, Tabular-Zahlen in der Fahrten-Headline, `WatchProvenanceTest` |
| Wear OS · Hardware | Galaxy-Watch-Verhalten (u. a. One-UI-Watch-Besonderheiten) auf echter Hardware prüfen | Watch gesamt | [ ] Offen | Hardware-gated, kein Emulator-Ersatz — bewusst nicht als erledigt markiert |
| Plattformübergreifend | String-Ressourcen statt hartcodierter Texte (siehe `docs/TRANSLATIONS.md`), Fallback Deutsch | Phone + Wear | [x] Scaffolding vorhanden | `values*/strings.xml` in App und Wear |

## Bewertungsmaßstab

- `[x]` nur mit Code- und (wo möglich) Testnachweis in dieser Welle.
- Hardware-Nachweise (echte Galaxy Watch, Launcher-Screenshot, vollständiger TalkBack-Durchlauf)
  sind ausdrücklich als offen markiert und werden nicht als „erledigt“ ausgegeben.
- `[ ] Offen` heißt: geplant, aber noch nicht umgesetzt.
