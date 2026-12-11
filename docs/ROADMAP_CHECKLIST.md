# Roadmap-Checkliste (Roadmap 1–5, Issues #5/#6, Audit-Fixes)

Einheitliche Master-Checkliste. `[x]` = erledigt und durch Code/Tests belegt,
`[ ]` = offen. Beispiele in Doku und Tests sind fiktiv
(„Musterstadt Nordbahnhof“, „Linie F10“).

## Roadmap 1 — Kern & Regionen

- [x] Deklarative, schema-versionierte Regionsprofile ohne ausführbaren Code
      (`DeclarativeSourceProfile`, Vertrag in `docs/ADAPTER_CONTRACT.md`)
- [x] Selbst gehosteter Server `/api/v1/*` (Health, Profile, Stops, Departures,
      Trips, Vehicles) ohne Request-Logging
- [x] Offene Quellen mit Lizenzregeln und Aktivierungs-Offenlegung
      (`docs/OPEN_SOURCES_GUIDE.md`); VRS Live gesperrt bis zur Freigabe
- [ ] Weitere Regionen/Quellen mit dokumentierter Lizenzfreigabe aktivieren

## Roadmap 2 — i18n / Übersetzungen

- [x] `app_language`-Einstellung (system/de/en, unabhängig von der Region)
- [x] `AppLocale` (LocaleManager API 33+, Wrapper API 29–32, Fallback Deutsch)
- [x] String-Gerüst App + Wear (`values/` Deutsch, `values-en/` Englisch)
- [ ] Weitere Sprachen per Community-PR (`docs/TRANSLATIONS.md`)
- [ ] GTFS-`translations.txt` des Betreibers unverändert übernehmen (nur mitgelieferte Texte)

## Roadmap 3 — (Wave 3) Material 3 Expressive

- [ ] Phone Compose M3 Expressive vollständig umstellen — siehe
      `docs/MATERIAL3_EXPRESSIVE_CHECKLIST.md` (dort `[ ] Offen (Wave 3)`)
- [ ] Wear OS Compose Material 3 1.5.0 vollständig nachziehen
- [ ] **Hardware-gated:** Galaxy-Watch-Nachweis auf physischem Gerät steht aus;
      Emulator-Ergebnisse zählen nicht als Abschluss

## Roadmap 4 — Opt-in Analytics-Kern

- [x] `OptInAnalytics`: Standard aus, keine Events/Schreibvorgänge/Netzwerk vor Opt-in
- [x] Strikte Allowlist grober Zähler (keine Koordinaten/Haltestellen/Routen/IDs)
- [x] Lokale Aggregation, `revoke()` löscht alles und blockiert künftige Sends
- [ ] Optionaler Versand an nutzerg-eigenen Endpunkt in der UI verdrahten/freischalten

## Roadmap 5 — Opt-in Home Assistant Webhook

- [x] `HomeAssistantWebhook`: nur `{event, line, timestamp, schemaVersion: 1}`
- [x] URL-Validierung (HTTPS oder lokal/LAN), Ereignis-Filter, URL nie im Export
- [x] Verdrahtung in `RideService` (Start, Ausstiegsalarm, manuelles/GPS-Ende, `Dispatchers.IO`)
- [x] Keine GPS-Daten, keine Hintergrund-Ortung für dieses Feature

## Issue #5

- [x] Berichte/PDF/Archiv/Sicherung auditiert und korrigiert (s. u. „Audit-Fixes“)

## Issue #6

- [x] Updates & CI auditiert und korrigiert (s. u. „Audit-Fixes“)

## Audit-Fixes (diese Welle)

### Berichte / PDF / Archiv / Sicherung

- [x] PDF-Seiten werden vor `close()` sicher abgeschlossen (`runCatching`)
- [x] „MITFAHRT“-Y-Offset nach Senderzeilen korrigiert (`y + 10f` nach `need(...)`)
- [x] `ReportBlock.Field` misst Wert fett und `maxOf(label, value)`
- [x] `ReportBlock.StopRow` misst alle vier Spalten mit ihren Fett-Flags
- [x] Mobilitätsgarantie: Ausfall nur zur betroffenen Fahrt (`legKey`), betroffene
      Fahrt wird berichtet; Abrufdatum aus `capturedInstant`; kein „unbekannt Uhr“
- [x] Verspätung: Ankunft-zu-Ankunft bzw. Abfahrt-zu-Abfahrt (keine Vermischung)
- [x] Pünktlichkeit strikt nach `serviceDay >= cutoff`; Sammelbericht-Fenster
      an die gelisteten Fahrten angeglichen
- [x] Archiv-Statistiken gruppieren Routen nach `key` (keine Duplikat-Chips)
- [x] `plannedLegs()`-Meldungen mit `plainNotice()` bereinigt (kein rohes HTML)
- [x] Export setzt `updatedAt = now`; stale Batch-PDFs (>24 h) werden entfernt;
      `clear()` löscht auch `batch/`
- [x] Dateinamen: aufeinanderfolgende Punkte werden ersetzt (`".."` unmöglich)
- [x] `BackupMerge`: nicht-kollidierende Exporte werden zusammengeführt; nur
      im persistierten `<id>.json` verzeichnete PDFs landen auf Platte
      (keine verwaisten PDFs); Exportmeldung inkl. Alt-Belege

### Updates & CI

- [x] Watch-APK-Cache wird vor Anzeige, Senden und Teilen per SHA-256 + Identität
      geprüft; ungültige Dateien werden gelöscht
- [x] `minSdk > watch.sdkInt` wird in `onWatchInfo`, `downloadWatch` und `sendWatch`
      erzwungen; Buttons bei `ERROR`/zu alter Uhr deaktiviert
- [x] `connectionJob` getrennt von `watchJob`
- [x] Watch-Transfer: atomares `infoByNode.update`, `IOException`-Abfang mit
      deutschem Fehlerstatus der Uhr
- [x] `UpdateScheduler`: Startverzögerung aus `last_check` (kein Starving durch
      erneutes Öffnen); `ACTION_MY_PACKAGE_REPLACED` behandelt
- [x] `androidRelease`: `36 -> "16"`
- [x] CI: `watchface` in `verify` (assemble+lint); Release-APKs gegen
      `release-signing.sha256` geprüft (soweit Secrets konfiguriert);
      `publish-prebuilt` mit WatchFace-APK, nicht-leerem `asset_ref`,
      Titel `Mitfahrt v$VERSION`
