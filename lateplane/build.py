"""Measure the knock-on effect and pack the page into one file: python -m lateplane.build"""

import base64
import json
from collections import Counter, defaultdict
from pathlib import Path

from . import late

HERE = Path(__file__).parent
BIG = ["UA", "B6", "EV", "DL", "AA", "MQ", "US", "9E", "WN"]
ARRIVED = [(-999, 1), (1, 15), (15, 30), (30, 60), (60, 9999)]
SPARE = [(0, 15), (15, 30), (30, 60), (60, 90), (90, 240)]


def share(rows):
    return [len(rows), round(sum(f["out"] >= late.LATE for f in rows) / max(1, len(rows)), 4)]


def evenly(values, n):
    """The same shape in fewer numbers: n values taken at even steps through the sorted list."""
    s = sorted(values)
    return [s[int((i + 0.5) / n * len(s))] for i in range(n)]


def results():
    flights = late.read()
    flown = [f for f in flights if f["out"] is not None]
    names, days, pairs = late.names(), late.days(flights), late.pairs(flights)

    hours = {"all": defaultdict(list), **{c: defaultdict(list) for c in BIG}}
    for f in flown:
        for key in ("all", f["carrier"]):
            if key in hours:
                hours[key][min(21, max(6, f["at"] // 60))].append(f)
    by_hour = {
        k: [share(v[h]) if len(v[h]) >= 100 else None for h in range(6, 22)]
        for k, v in hours.items()
    }

    def inside(value, low, high):
        return low <= value < high

    knock = [[share([b for a, b, _ in pairs if inside(a["in"], *r)])][0] for r in ARRIVED]
    grid = []
    for r in ARRIVED:
        some = [(b, gap) for a, b, gap in pairs if inside(a["in"], *r)]
        grid.append([share([b for b, gap in some if g[0] < gap <= g[1]]) for g in SPARE])
    late_next = [(a, b) for a, b, _ in pairs if b["out"] >= late.LATE]

    # Trouble that starts fresh: the plane was there in good time, or it was its first flight of the day.
    calm = {id(b) for a, b, gap in pairs if a["in"] <= 0 and gap >= 20}
    calm |= {id(legs[0]) for legs in days.values()}
    fresh = [f for legs in days.values() for f in legs if id(f) in calm]
    bands = [(6, 9), (10, 12), (14, 16), (18, 21)]
    own = [evenly([f["out"] for f in fresh if lo <= f["at"] // 60 <= hi], 400) for lo, hi in bands]
    air = evenly([f["in"] - f["out"] for f in flown if f["in"] is not None], 400)

    # Planes worth following: four trips in a day, spread over the year and over how the day went.
    long = [
        (k, v)
        for k, v in days.items()
        if len(v) == 4 and len({f["origin"] for f in v}) == 1 and v[-1]["at"] - v[0]["at"] > 600
    ]
    long.sort(key=lambda kv: (sum(f["out"] >= late.LATE for f in kv[1]), kv[0][1], kv[0][0]))
    worst = sorted(long, key=lambda kv: -kv[1][-1]["out"])[:12]
    picked = [*long[:: max(1, len(long) // 80)], *worst]
    follow = [
        [
            plane,
            list(date),
            v[0]["carrier"],
            v[0]["origin"],
            [[f["at"], f["out"], f["in"], f["dest"], f["air"]] for f in v],
        ]
        for (plane, date), v in picked
    ]
    # Open on a day that starts on time and gets steadily worse.
    follow.sort(key=lambda d: (d[4][0][1] > 5, -min(d[4][3][1], 200) if d[4][3][1] < 200 else 0))
    seen = {f[3] for d in follow for f in d[4]}
    return {
        "flights": len(flights),
        "flown": len(flown),
        "late": round(sum(f["out"] >= late.LATE for f in flown) / len(flown), 4),
        "hours": by_hour,
        "airlines": {c: names["airline", c] for c in Counter(d[2] for d in follow) | Counter(BIG)},
        "airports": {c: names["airport", c] for c in sorted(seen)},
        "pairs": len(pairs),
        "knock": knock,
        "grid": grid,
        "blame": round(sum(a["in"] >= late.LATE for a, _ in late_next) / len(late_next), 4),
        "own": own,
        "air": air,
        "follow": follow,
    }


def page(text):
    font = base64.b64encode((HERE / "page/text.woff2").read_bytes()).decode()
    day = (HERE / "day.js").read_text(encoding="utf-8").replace("export ", "")
    code = (HERE / "page/page.js").read_text(encoding="utf-8")
    code = "\n".join(line for line in code.split("\n") if not line.startswith("import "))
    source = (HERE / "page/source.html").read_text(encoding="utf-8")
    source = source.replace("@@FONT@@", font).replace("@@CODE@@", day + code)
    return source.replace("@@DATA@@", text)


def main():
    data = results()
    text = json.dumps(data, separators=(",", ":"))
    (HERE / "results.json").write_text(text + "\n", encoding="utf-8", newline="\n")
    (HERE / "index.html").write_text(page(text), encoding="utf-8", newline="\n")
    print(data["flights"], data["late"], data["pairs"], data["knock"], data["blame"])
    print(data["grid"], len(data["follow"]), data["follow"][0])


if __name__ == "__main__":
    main()
