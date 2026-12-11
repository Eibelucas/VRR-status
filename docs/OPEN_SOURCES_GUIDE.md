# Offene Quellen — Leitfaden

Stand: Diese Datei beschreibt Lizenz- und Aktivierungsregeln für offene Verkehrsquellen.
Beispiele hier sind fiktiv (z. B. „Musterstadt Nordbahnhof“, „Linie F10“).

## Grundregel

Keine Quelle wird automatisch aktiviert. Jede neue Quelle braucht eine vor der
Aktivierung sichtbare Offenlegung (Name, Fähigkeiten, Lizenz) — siehe
`docs/ADAPTER_CONTRACT.md`. Was eine Lizenz nicht erlaubt, wird nicht eingebaut.

## Quellen und Lizenzen

| Quelle | Lizenz (Angabe des Anbieters) | Nutzung in Mitfahrt |
|---|---|---|
| GTFS.de (Fahrplandaten DE) | CC BY 4.0 oder CC BY-SA 4.0, je nach Feed | Nur mit Quellenangabe; bei CC BY-SA die ShareAlike-Bedingung der Datenweitergabe beachten |
| DB FaSta (Fahrplan- und Haltestellendaten) | CC BY 4.0 | Mit Namensnennung; keine Echtdaten behaupten, wenn nur Fahrplan geliefert wird |
| VBB (Berlin/Brandenburg, offene Daten) | CC BY 4.0 | Mit Namensnennung |
| Mobility Database (Katalog) | CC0 nur für Katalog-Metadaten | **Nur Katalog-/Metadaten-Einträge** (Feedname, URL, Lizenzfeld) lesen. Die verlinkten GTFS-Feeds selbst stehen unter ihren eigenen Lizenzen und brauchen eine eigene Prüfung |
| VRS Live-Daten (Echtzeit) | aktuell **keine** freigegebene Live-Nutzung | Live-Kapazität wird nicht aus Daten abgeleitet, die nicht freigegeben sind; siehe Sperrvermerk unten |

## Sperrvermerke

- **VRS live ist abgesagt/gesperrt**, solange keine Freigabe für die Live-Weitergabe
  vorliegt. Ein Profil darf `PREDICTIONS`/`LIVE_ADAPTER` für VRS-Live nur mit
  dokumentierter Freigabe führen.
- **Nie automatisch aktiviert:** Neue Regionprofile und neue Quellen starten
  deaktiviert bzw. werden erst nach der Offenlegungs-Anzeige aktiviert
  (`enabledByDefault` ehrlich setzen und in der App anzeigen).
- **Attribution immer mitliefern:** Quellenname und Lizenzhinweis erscheinen in der
  Quellenanzeige der App; Exporte/Berichte nennen die Datenbasis.

## Prüfliste vor Aufnahme einer Quelle

1. Lizenztext des konkreten Feeds gelesen (nicht nur der Katalogseite).
2. Attributionstext notiert und im Profil unter `notes` hinterlegt.
3. Fähigkeiten ehrlich deklariert (Fahrplan ≠ Prognose ≠ Fahrzeugpositionen).
4. Keine Zugangsdaten ins Profil oder in die Doku schreiben.
5. Fiktives Beispiel („Musterstadt Nordbahnhof“, „Linie F10“) statt echter
   Nutzerdaten in Doku und Tests verwenden.
