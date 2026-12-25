# Transit Pocket

<p align="center"><img src="docs/media/transit-pocket.webp" alt="An Android phone showing what's leaving a stop, with each departure drawn as the train or bus itself. Tapping one shows every stop it makes" width="100%"></p>

An Android app that tells you when the next bus or train is, even with no signal.

The whole Calgary timetable is on the phone: 6,213 stops, 261 routes and 927,070 times something stops somewhere. Each
departure is drawn as the bus or train itself, in its line's own colour, with its name on the front. Tap one to see every
stop it makes.

It's written in Kotlin with Jetpack Compose, and keeps the timetable in SQLite.

## What it's careful about

- **Night buses.** A bus at ten past midnight belongs to yesterday's timetable. The app says which day it really comes.
- **Holidays.** Extra service, missing service and swapped days are all followed.
- **The clocks.** Alberta stopped changing its clocks, but lots of phones still think they'll go back in November. The app
  uses its own copy of the rules, so it's right even when the phone's wrong.
- **Getting a new timetable.** The new one is downloaded, checked and built next to the old one, then swapped in one go. If
  the phone dies halfway, you still have a timetable that works.
- **Big text, dark mode and turning the phone sideways** all work.

<p>
  <img src="docs/media/board.webp" width="32%" alt="Trains leaving City Hall station, drawn in red and blue">
  <img src="docs/media/trip.webp" width="32%" alt="Every stop on one trip, joined up like a line on a map">
  <img src="docs/media/dark.webp" width="32%" alt="The same board in dark mode">
</p>

## Why is my plane late?

Usually because it was late somewhere else first. This page follows real planes through their day,
using all **336,776 flights that left New York in 2013**, and then lets you write the schedule yourself.

![Following one plane through its day, then sharing out spare time to keep four trips on schedule](docs/media/late-plane.webp)

- **Take the early one.** 8% of flights due out before 7 a.m. left 15 or more minutes late. By 8 p.m. it was 37%.
- **Lateness gets handed on.** When a plane landed on time, its next flight left late 17% of the time. When it
  landed over an hour late, that was 85%.
- **Spare time works best shared out.** In the schedule puzzle, three hours split evenly between trips beats
  putting it all at the start or saving it all for the evening.

Open [`lateplane/index.html`](lateplane/index.html) in a browser. It is one file and works offline.
Rebuild it with `python -m lateplane.build`.

<details>
<summary>How it works and where it falls short</summary>

- A plane's tail number links its flights through the day. The next flight counts when it leaves the same
  airport on the same day with up to four hours to spare: 54,306 pairs.
- The records only cover flights **leaving** New York. The trip home is estimated from the flying time out, plus
  30 minutes of taxiing and 35 minutes on the ground at each end. So "spare time" is an estimate too.
- The knock-on numbers show what tends to happen together. Bad weather can delay a plane and also its next
  flight, so not all of it is handed on by the plane.
- The puzzle draws each trip's own delay from real flights and passes on whatever the spare time does not soak up.
  It is too hopeful: for planes landing 30 to 60 minutes late with about 45 minutes to spare, it expects 34% of
  next flights to be late, and the records show 59%. Use it to compare plans, not to predict a day.
- Cancelled flights are left out of the delay figures.
- The tests rebuild the hourly and knock-on tables a second way from the raw rows, and check the puzzle against
  days worked out by hand.

Flights come from the U.S. Bureau of Transportation Statistics through the
[nycflights13](https://github.com/tidyverse/nycflights13) package (CC0). The typeface is
[Lexend](https://github.com/googlefonts/lexend) (SIL Open Font License).

</details>

## How it's checked

CI starts a real Android 15 phone in an emulator, installs the app and uses it: search, save a stop, open a trip, go back,
turn the phone, make the text twice as big. It also:

- compares **every one of the 927,070 times** in the phone's database with the city's original file
- works out 463 departures a second way, straight from that file, and checks the app gives the same ones
- kills the app at four different moments while it's changing timetables, and checks it comes back with one that works
- feeds it broken downloads, half-finished files and connections that drop in the middle

## Run it

You need JDK 21, Android SDK platform 36 with build tools 35.0.0, and a phone or emulator on Android 11 or newer.

```bash
bash gradlew :core:test :app:assembleDebug
python -m unittest discover -s tests
python scripts/verify_projection.py
```

On Windows use `gradlew.bat`. The timetable that comes with it runs from 13 October to 20 December 2026. After that, tap
the **i** at the top to get a newer one or look at a day it does cover.

There's more in [running and testing it](docs/RUNBOOK.md), [how it's built](docs/ARCHITECTURE.md),
[how it reads the timetable](docs/DATA_CONTRACT.md) and [the clock rules](docs/TIME_POLICY.md).

## Good to know

- It's a timetable. It doesn't know where the buses are right now or if one's running late.
- It doesn't plan routes, and it isn't an official Calgary Transit app.
- If the city starts using a part of the file format the app doesn't know, it says so and keeps the old timetable.
- It's been tested on an emulator, not on a drawer full of real phones.

## Licences

Contains information licensed under the Open Government Licence – City of Calgary: the
[Calgary Transit timetable](https://data.calgary.ca/Transportation-Transit/Calgary-Transit-GTFS/npk7-z3bj), downloaded on
29 November 2026 ([licence](data/LICENSE.txt)). The clock rules are from the IANA time zone database. The lettering is Sofia
Sans, under the SIL Open Font License, with a copy in `docs/fonts`.
