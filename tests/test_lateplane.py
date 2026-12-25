"""Check the late-plane numbers by a different route, and the schedule puzzle against hand-worked days."""

import gzip
import json
import shutil
import subprocess
import unittest
from collections import defaultdict
from pathlib import Path

from lateplane import build, late

HERE = Path(__file__).resolve().parents[1] / "lateplane"
SAVED = json.loads((HERE / "results.json").read_text(encoding="utf-8"))


def node(script):
    run = subprocess.run(
        ["node", "--input-type=module", "-e", script],
        cwd=HERE,
        capture_output=True,
        text=True,
        check=True,
    )
    return json.loads(run.stdout)


class LatePlane(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with gzip.open(HERE / "flights.csv.gz", "rt", encoding="utf-8") as f:
            next(f)
            cls.rows = [line.rstrip("\n").split(",") for line in f]

    def test_known_totals(self):
        # nycflights13 documents 336,776 flights, 8,255 of them without a departure time.
        self.assertEqual(len(self.rows), 336776)
        self.assertEqual(sum(r[3] == "" for r in self.rows), 8255)
        self.assertEqual(SAVED["flown"], 336776 - 8255)

    def test_hours(self):
        for hour, (n, p) in zip(range(6, 22), SAVED["hours"]["all"], strict=True):
            some = [
                int(r[3]) for r in self.rows if r[3] and min(21, max(6, int(r[2]) // 100)) == hour
            ]
            self.assertEqual(len(some), n)
            self.assertAlmostEqual(sum(d > 14 for d in some) / n, p, places=3)

    def test_knock_on(self):
        air = defaultdict(list)
        for r in self.rows:
            if r[9]:
                air[r[8]].append(int(r[9]))
        middle = {}
        for k, v in air.items():
            v.sort()
            middle[k] = (v[(len(v) - 1) // 2] + v[len(v) // 2]) / 2
        chains = defaultdict(list)
        for i, r in enumerate(self.rows):
            if r[6] and r[3] and r[4]:
                at = int(r[2]) // 100 * 60 + int(r[2]) % 100
                chains[r[6], r[0], r[1]].append((at, i, int(r[3]), int(r[4]), r[7], r[8]))
        tally = [[0, 0] for _ in range(5)]
        for legs in chains.values():
            legs.sort(key=lambda x: x[0])
            for a, b in zip(legs, legs[1:]):
                gap = b[0] - a[0] - 2 * middle[a[5]] - 130
                if a[4] == b[4] and b[0] > a[0] and 0 < gap <= 240:
                    k = sum(a[3] >= edge for edge in (1, 15, 30, 60))
                    tally[k][0] += 1
                    tally[k][1] += b[2] >= 15
        for (n, hit), (saved_n, saved_p) in zip(tally, SAVED["knock"], strict=True):
            self.assertEqual(n, saved_n)
            self.assertAlmostEqual(hit / n, saved_p, places=3)
        self.assertGreater(tally[4][1] / tally[4][0], 4 * tally[0][1] / tally[0][0])

    def test_spare_time_counts_both_turnarounds(self):
        first, second = {"at": 480, "dest": "X"}, {"at": 780}
        self.assertEqual(late.spare(first, second, {"X": 60}), 300 - 120 - 60 - 70)

    @unittest.skipUnless(shutil.which("node"), "needs Node")
    def test_schedule_puzzle(self):
        out = node("""
          import { readFileSync } from "node:fs";
          import { best, fly, judge, luck, mean, plans, seeded } from "./day.js";
          const leg = (own, air = 0) => ({ own, air });
          const D = JSON.parse(readFileSync("results.json"));
          const days = luck(D.own, D.air, 4000, seeded(2013)), top = best(days, 180);
          const score = (p) => mean(judge(days, p));
          console.log(JSON.stringify({
            soaked: fly([leg(40), leg(0), leg(0), leg(0)], [40, 0, 0]),
            passed: fly([leg(40), leg(0), leg(5), leg(0)], [10, 10, 0]),
            early: fly([leg(-5, -20), leg(3), leg(0), leg(0)], [0, 0, 0]),
            count: plans(180).length, top, topScore: score(top), even: score([60, 60, 60]),
            front: score([180, 0, 0]), back: score([0, 0, 180]), none: score([0, 0, 0]),
            least: Math.min(...plans(180).map(score)),
          }));
        """)
        self.assertEqual(out["soaked"], [40, 0, 0, 0])
        self.assertEqual(out["passed"], [40, 30, 25, 25])
        self.assertEqual(out["early"], [-5, 3, 3, 3])
        self.assertEqual(out["count"], 91)
        self.assertEqual(sum(out["top"]), 180)
        self.assertAlmostEqual(out["topScore"], out["least"])
        self.assertLess(out["even"] - out["topScore"], 0.005)
        for poor in ("front", "back"):
            self.assertGreater(out[poor], out["even"] + 0.04)
            self.assertLess(out[poor], out["none"])

    def test_saved_results_and_page_are_current(self):
        self.assertEqual(json.loads(json.dumps(build.results())), SAVED)
        text = json.dumps(SAVED, separators=(",", ":"))
        saved = (HERE / "index.html").read_text(encoding="utf-8")
        self.assertEqual(build.page(text), saved, "run python -m lateplane.build")


if __name__ == "__main__":
    unittest.main()
