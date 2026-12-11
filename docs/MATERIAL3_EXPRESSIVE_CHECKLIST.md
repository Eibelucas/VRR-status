# Material 3 Expressive — Compliance-Checkliste

Versionierte Prüfliste für Phone (Compose Material 3) und Wear OS
(Compose Material 3, Version 1.5.0). Grundlage sind die offiziellen Android-Entwickler-Dokumentationen zu Material 3,
Wear OS Compose und Barrierefreiheit.
Posten mit `[ ] Offen (Wave 3)` sind bewusst für Welle 3 reserviert und gelten
noch nicht als umgesetzt.

| Bereich | Anforderung | Bildschirme | Status | Nachweis |
|---|---|---|---|---|
| Telefon · Designsystem | Material 3 (Expressive) Farbschema aus dynamischen/Systemfarben ableiten, Kontraste gegen WCAG prüfen | Alle Phone-Screens | [ ] Offen (Wave 3) | Screenshot-Vergleich Hell/Dunkel |
| Telefon · Navigation | Navigation-Bar mit Icons + Labels, Touch-Ziele ≥ 48 dp | Start, In der Nähe, Berichte, Einstellungen | [ ] Offen (Wave 3) | Lint + Screenshot |
| Telefon · Listen & Karten | Karten/Listen in M3-Shapes, Status-Chips (`Live`, `Veraltet`, `Ausfall`) mit Text statt nur Farbe | Abfahrten, Karte, Fahrt | [ ] Offen (Wave 3) | Screenshot mit Status-Texten |
| Telefon · Barrierefreiheit | TalkBack-Beschriftungen, Schriftgrößen-Skalierung respektieren, reduzierte Bewegung respektieren | Alle Phone-Screens | [ ] Offen (Wave 3) | TalkBack-Durchlauf im Emulator |
| Wear OS · M3 1.5.0 | Wear-M3-Komponenten (`Scaffold`, `ScreenScaffold`/`TimeText`, `ListHeader`, `Button`) in der Version 1.5.0-API verwenden | Watch: Fahrt, Routen, Favoriten | [ ] Offen (Wave 3) | `:wear:assembleDebug` + Screenshot |
| Wear OS · Lesbarkeit | Status immer als Text (`Live`, `Fahrplan`, `Gleis`), nicht nur über Farbe; große Touch-Ziele rundem Display angepasst | Watch: Fahrt/Abfahrten | [ ] Offen (Wave 3) | Screenshot auf Wear-Emulator |
| Wear OS · Hardware | Galaxy-Watch-Verhalten (u. a. One-UI-Watch-Besonderheiten) auf echter Hardware prüfen | Watch gesamt | [ ] Offen (Wave 3) | Hardware-gated, kein Emulator-Ersatz |
| Plattformübergreifend | String-Ressourcen statt hartcodierter Texte (siehe `docs/TRANSLATIONS.md`), Fallback Deutsch | Phone + Wear | [x] Scaffolding vorhanden | `values*/strings.xml` in App und Wear |

## Bewertungsmaßstab

- `[x]` nur mit Screenshot-/Testnachweis im PR.
- `[ ] Offen (Wave 3)` heißt: geplant, aber in der aktuellen Welle nicht umgesetzt
  und nicht als danach aussehen lassen. Keine dieser Zeilen darf ohne physischen
  Wear-Nachweis als „erledigt“ markiert werden (Galaxy-Watch-Gate).
