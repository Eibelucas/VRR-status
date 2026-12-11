# Praxistest: Busauswahl, Uhr und Fahrplanvorschau

## Dieselbe Fahrt am Handy und auf der Galaxy Watch

1. Handy und Galaxy Watch auf den gleichen Teststand bringen und in Mitfahrt eine
   Fahrt von einer Haltestelle in Mönchengladbach öffnen, z. B. Linie 015.
2. Wenn keine frische Betreiberprognose angezeigt wird, einen Bus mit frischer
   Position zuordnen. Dieselbe geschätzte Restzeit muss am Handy und in der
   aktiven Fahrt auf der Uhr erscheinen. Die Uhr bezeichnet sie als Schätzung
   aus der Busposition, nicht als Live-Prognose des Betreibers.
3. Bleibt die letzte Fahrzeugposition gleich, soll die Restzeit auf der Uhr
   nicht von selbst herunterzählen. Mit einer neuen Position darf sie sich ändern.
4. Bei einer frischen Betreiberprognose bleibt diese vorrangig. Ist weder eine
   frische Prognose noch eine gültige Positionsschätzung verfügbar, auf der Uhr
   eine vorhandene Planzeit oder „Keine Live-Zeit“ prüfen.
5. Die Verbindung zur Uhr kurz trennen. Wenn die letzte Positionsmessung
   abgelaufen ist, darf auf der Uhr keine alte Positionsschätzung stehen
   bleiben. Nach dem Wiederverbinden darf ein bereits gewechselter Bus die
   zuvor gespeicherte Schätzung nicht zurückbekommen.

## Fahrplan nur nach Bestätigung ersetzen

1. Eine Fahrplan-ZIP auswählen. In der Vorschau Betreiber, Quelle, Gültigkeit,
   Haltestellen und die Lizenzangabe (falls vorhanden) prüfen.
2. Mit „Abbrechen“ zurückgehen. Eine vorhandene aktive Datei muss unverändert
   bleiben. Ohne früheren Import darf noch kein Fahrplan aktiv sein.
3. Dieselbe ZIP erneut auswählen und „Fahrplan übernehmen“ bzw. „Fahrplan
   ersetzen“ wählen. Erst jetzt ändern sich aktive Daten und Haltestellenliste.
   „Nur lokaler Fahrplan“ lässt sich weiterhin separat einschalten.

Die Schritte auf einer echten Galaxy Watch sind durch Unit-Tests nicht ersetzt.

## Bereits verfügbaren lokalen Fahrplan schützen

Nach einer ungültigen Importdatei müssen die alten Haltestellen und Abfahrtszeiten
auch nach einem Neustart noch da sein. Die automatisierten Tests prüfen zusätzlich
zwei Unterbrechungen beim Wechsel: Steht nur die Sicherung bereit, wird der alte
Fahrplan wiederhergestellt. Wurde der neue Fahrplan schon aktiviert, bleibt er
aktiv. Beim ausdrücklichen Entfernen darf kein alter Fahrplan wieder auftauchen.

## Fahrtziel im lokalen Fahrplan

Fehlt im Fahrplan ein Zieltext, zeigt Mitfahrt die Endhaltestelle der Fahrt
statt erneut der Liniennummer. Ein für den Halt hinterlegter Zieltext hat
Vorrang vor dem Zieltext der Fahrt. Der Abfahrtssteig stammt ausschließlich
aus den Haltestellendaten. Bei einem bereits importierten Fahrplan den Feed
erneut importieren, damit die neuen Fahrtziele im lokalen Index stehen.

Für einen Test mit echten Soll-Daten eignet sich die NEW-Linie 015 aus
[„Soll-Fahrplandaten NRW – Dezember 2026“](https://www.govdata.de/suche/daten/soll-fahrplandaten-vrr619fd)
des Verkehrsverbunds Rhein-Ruhr AöR. Bei Hehn Pauen und am Mönchengladbacher
Hauptbahnhof die Ziele beider Richtungen und unveränderte Planzeiten prüfen.
Das prüft keine Live-Daten, temporären Steige oder Umleitungen.
