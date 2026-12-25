"""Follow aircraft through the day and measure how one late flight makes the next one late."""

import csv
import gzip
from collections import defaultdict
from pathlib import Path
from statistics import median

HERE = Path(__file__).parent
LATE = 15  # minutes, the threshold the industry reports against
TAXI = 30  # rough taxi time for one flight, out and in
TURN = 35  # rough time to unload and reload, once at the far end and once back in New York


def read():
    flights = []
    with gzip.open(HERE / "flights.csv.gz", "rt", encoding="utf-8", newline="") as f:
        for r in csv.DictReader(f):
            clock = int(r["sched"])
            flights.append(
                {
                    "date": (int(r["month"]), int(r["day"])),
                    "at": clock // 100 * 60 + clock % 100,
                    "out": int(r["dep_delay"]) if r["dep_delay"] else None,
                    "in": int(r["arr_delay"]) if r["arr_delay"] else None,
                    "carrier": r["carrier"],
                    "plane": r["plane"],
                    "origin": r["origin"],
                    "dest": r["dest"],
                    "air": int(r["air_time"]) if r["air_time"] else None,
                }
            )
    return flights


def names():
    with (HERE / "names.csv").open(encoding="utf-8", newline="") as f:
        return {(r["kind"], r["code"]): r["name"] for r in csv.DictReader(f)}


def flying(flights):
    """The usual time in the air to each airport."""
    times = defaultdict(list)
    for f in flights:
        if f["air"]:
            times[f["dest"]].append(f["air"])
    return {k: median(v) for k, v in times.items()}


def days(flights):
    """Each plane's flights out of New York on one day, in order."""
    out = defaultdict(list)
    for f in flights:
        if f["plane"] and f["out"] is not None and f["in"] is not None:
            out[f["plane"], f["date"]].append(f)
    return {k: sorted(v, key=lambda f: f["at"]) for k, v in out.items()}


def spare(first, second, air):
    """Minutes left over after flying there and back, taxiing twice and turning around twice."""
    return second["at"] - first["at"] - 2 * air[first["dest"]] - 2 * (TAXI + TURN)


def pairs(flights):
    """A flight and the same plane's next one from the same airport that day, with the spare time between."""
    air, out = flying(flights), []
    for legs in days(flights).values():
        for a, b in zip(legs, legs[1:]):
            if a["origin"] == b["origin"] and b["at"] > a["at"]:
                gap = spare(a, b, air)
                if 0 < gap <= 240:
                    out.append((a, b, gap))
    return out
