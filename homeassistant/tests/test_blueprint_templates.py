"""Render the production blueprint templates without connecting to a Home Assistant instance."""
from __future__ import annotations

import unittest
from pathlib import Path

try:
    import yaml
    from jinja2 import StrictUndefined
    from jinja2.nativetypes import NativeEnvironment
except ImportError:
    yaml = None


BLUEPRINTS = Path(__file__).resolve().parents[1] / "blueprints" / "automation" / "mitfahrt"


@unittest.skipIf(yaml is None, "Install PyYAML and Jinja2 to render blueprints")
class BlueprintRenderingTest(unittest.TestCase):
    def render(self, name, trigger, *, source="Live", age=0, **overrides):
        text = (BLUEPRINTS / f"{name}.yaml").read_text(encoding="utf-8")

        class Inputs(yaml.SafeLoader):
            pass

        # Preserve the distinction between !input and plain text with the same spelling.
        class Input(str):
            pass

        Inputs.add_constructor("!input", lambda loader, node: Input(loader.construct_scalar(node)))
        doc = yaml.load(text, Loader=Inputs)
        inputs = {k: item.get("default", k) for k, item in doc["blueprint"]["input"].items()}
        inputs.update(overrides)
        self.assertTrue(overrides.keys() <= doc["blueprint"]["input"].keys())
        context = {
            "trigger": trigger,
            "states": lambda key: source if key == "status_sensor" else "",
            "state_attr": lambda key, attr: {
                ("status_sensor", "data_age_seconds"): age,
                ("binary_sensor.test", trigger.get("attribute")):
                    trigger.get("to_state", {}).get("attributes", {}).get(attr),
                (inputs["kiosk_notice_entity"], "max"): 40,
            }.get((key, attr)),
        }
        env = NativeEnvironment(undefined=StrictUndefined)

        def evaluate(value):
            if isinstance(value, Input):
                return inputs[value]
            if isinstance(value, str):
                output = env.from_string(value.strip()).render(context)
                return output.strip() if isinstance(output, str) else output
            return value

        for key, value in doc["variables"].items():
            context[key] = evaluate(value)

        def allowed(conditions):
            return all(evaluate(item["value_template"]) is True for item in conditions)

        actions = {}
        if allowed(doc["condition"]):
            for group in doc["action"]:
                for choice in group["choose"]:
                    if allowed(choice["conditions"]):
                        for action in choice["sequence"]:
                            actions[evaluate(action["service"])] = {
                                k: evaluate(v) for k, v in action["data"].items()
                            }
                        break
        return doc, actions

    def test_phone_payload_supports_all_three_events_and_independent_outputs(self):
        for event, expected in (("ride_started", "Fahrt gestartet"),
                                ("exit_approaching", "Ausstieg nähert sich"),
                                ("ride_ended", "Fahrt beendet")):
            with self.subTest(event=event):
                trigger = {"json": {"event": event, "line": "F10", "schemaVersion": 1,
                                    "timestamp": "2026-01-01T10:00:00Z"}}
                _, defaults = self.render("ride_status_webhook", trigger)
                self.assertEqual(set(defaults), {"notify.notify", "input_text.set_value"})
                message = defaults["notify.notify"]["message"]
                self.assertIn(expected, message)
                self.assertIn("F10", message)
                _, voice = self.render("ride_status_webhook", trigger, notify_enabled=False,
                                       tts_enabled=True, tts_service="tts.speak_test",
                                       media_player="media_player.test", kiosk_notice_entity="")
                self.assertEqual(voice, {"tts.speak_test": {"entity_id": "media_player.test",
                                                            "message": message}})

    def test_webhook_ignores_non_json_unknown_events_and_disabled_outputs(self):
        for trigger in ({}, {"json": None}, {"json": []}, {"json": {"event": "other"}}):
            with self.subTest(trigger=trigger):
                self.assertFalse(self.render("ride_status_webhook", trigger)[1])
        _, actions = self.render("ride_status_webhook", {"json": {"event": "ride_ended"}},
                                 notify_enabled=False, kiosk_notice_entity="", tts_enabled=True)
        self.assertFalse(actions)

    def event(self, event, attribute, rows, state="on", **kwargs):
        trigger = {"id": event, "entity_id": "binary_sensor.test", "attribute": attribute,
                   "from_state": {"state": "on"},
                   "to_state": {"state": state, "attributes": {attribute: rows}}}
        doc, actions = self.render("disruption_alert", trigger, **kwargs)
        rule = next(row for row in doc["trigger"] if row["id"] == event)
        self.assertEqual(rule["attribute"], attribute)
        self.assertNotIn("to", rule)
        return actions

    def test_consecutive_active_polls_only_announce_new_matching_events(self):
        rows = [{"delay_minutes": 5, "message": "F10 unter Grenze"},
                {"delay_minutes": 12, "message": "F11 zwölf Minuten später."},
                {"delay_minutes": 10, "message": "F12 zehn Minuten später."}]
        actions = self.event("delayed", "delays", rows, age=120, delay_threshold_minutes=10)
        self.assertEqual(actions["notify.notify"]["message"],
                         "F11 zwölf Minuten später. F12 zehn Minuten später.")
        self.assertLessEqual(len(actions["input_text.set_value"]["value"]), 40)
        self.assertFalse(self.event("delayed", "delays", rows, delay_threshold_minutes=13))
        self.assertFalse(self.event("delayed", "delays", []))

    def test_other_events_require_an_active_sensor_fresh_source_and_message(self):
        for event, attribute in (("cancelled", "cancellations"), ("platform_changed", "platform_changes")):
            rows = [{"message": "F10 Testmeldung"}]
            with self.subTest(event=event):
                actions = self.event(event, attribute, rows)
                self.assertEqual(actions["notify.notify"]["message"], rows[0]["message"])
                for case in ({"age": 121}, {"age": None}, {"age": -1}, {"source": "Veraltet"},
                             {"source": "Nicht verfügbar"}, {"state": "off"}):
                    self.assertFalse(self.event(event, attribute, rows, **case))
                self.assertFalse(self.event(event, attribute, []))
                self.assertFalse(self.event(event, attribute, [{}]))
