import datetime
import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "tools"))
import update_events


class UpdateEventsTests(unittest.TestCase):
    def test_parse_event_page_jsonld(self):
        html = """
        <html><head>
        <script type="application/ld+json">
        {
          "@context": "https://schema.org",
          "@type": "Event",
          "name": "Riverfront Concert &amp; Market",
          "startDate": "2026-12-26T19:00:00-05:00",
          "endDate": "2026-12-26T21:30:00-05:00",
          "location": {"@type": "Place", "name": "Hardy Park"}
        }
        </script>
        </head><body></body></html>
        """
        parsed = update_events.parse_event_page(html)
        self.assertIsNotNone(parsed)
        self.assertEqual(parsed["name"], "Riverfront Concert & Market")
        self.assertEqual(parsed["location"], "Hardy Park")

    def test_parse_event_page_html_fallback(self):
        html = """
        <html><body>
          <h1>Winter Skate Night</h1>
          <p>Dec 27, 2026 6:30 PM at Rotary Park</p>
        </body></html>
        """
        parsed = update_events.parse_event_page(html)
        self.assertIsNotNone(parsed)
        self.assertEqual(parsed["name"], "Winter Skate Night")
        self.assertEqual(parsed["start"], "2026-12-27 18:30:00")

    def test_preserves_previous_feed_on_403(self):
        with tempfile.TemporaryDirectory() as td:
            out = Path(td) / "events.json"
            out.write_text(
                json.dumps(
                    {
                        "events": [
                            {
                                "title": "Saved Event",
                                "url": "https://example.com/e1",
                                "start": "2026-12-26 10:00:00",
                                "end": "2026-12-26 12:00:00",
                                "location": "Brockville",
                            }
                        ],
                        "notices": [
                            {
                                "title": "Saved Notice",
                                "date": "2026-12-25",
                                "url": "https://example.com/n1",
                                "excerpt": "Notice text",
                            }
                        ],
                    }
                ),
                encoding="utf-8",
            )
            with mock.patch.object(
                update_events,
                "get",
                side_effect=RuntimeError("HTTP Error 403: Forbidden"),
            ), mock.patch.object(
                sys, "argv", ["update_events.py", "--out", str(out)]
            ):
                update_events.main()

            data = json.loads(out.read_text(encoding="utf-8"))
            self.assertEqual(len(data["events"]), 1)
            self.assertEqual(data["events"][0]["title"], "Saved Event")
            self.assertEqual(len(data["notices"]), 1)
            self.assertEqual(data["notices"][0]["title"], "Saved Notice")

    def test_fails_when_no_previous_feed_exists(self):
        with tempfile.TemporaryDirectory() as td:
            out = Path(td) / "missing.json"
            with mock.patch.object(
                update_events,
                "get",
                side_effect=RuntimeError("HTTP Error 403: Forbidden"),
            ), mock.patch.object(
                sys, "argv", ["update_events.py", "--out", str(out)]
            ):
                with self.assertRaises(RuntimeError):
                    update_events.main()


if __name__ == "__main__":
    unittest.main()
