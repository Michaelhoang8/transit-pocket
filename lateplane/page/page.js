import { TRIPS, best, judge, luck, mean, seeded } from "./day.js";
const $ = (id) => document.getElementById(id),
  pct = (x) => Math.round(100 * x) + "%",
  PLUM = "#3a1240",
  hour = (h) => (h % 24 === 0 ? "midnight" : h % 24 === 12 ? "noon" : `${h % 12} ${h % 24 < 12 ? "a.m." : "p.m."}`),
  clock = (m) => `${Math.floor(m / 60) % 12 || 12}:${String(m % 60).padStart(2, "0")} ${Math.floor(m / 60) % 24 < 12 ? "a.m." : "p.m."}`,
  span = (m) => (m < 60 ? `${m} minutes` : `${Math.floor(m / 60)} h${m % 60 ? ` ${m % 60} min` : ""}`),
  MONTH = "January February March April May June July August September October November December".split(" ");

/* ---------- one plane, one day ---------- */
let day = D.follow[0],
  turn = 0;
function sky() {
  const c = $("sky"),
    w = c.clientWidth,
    small = w < 640,
    h = small ? 300 : 430,
    d = Math.min(2, devicePixelRatio || 1);
  c.width = w * d;
  c.height = h * d;
  c.style.height = h + "px";
  const g = c.getContext("2d");
  g.scale(d, d);
  const legs = day[4],
    end = (f, late) => f[0] + late + 2 * f[4] + 60 + 35,
    from = Math.floor(Math.min(...legs.map((f) => f[0])) / 60) * 60 - 20,
    to = Math.max(...legs.map((f) => Math.max(end(f, 0), end(f, f[1])))) + 30,
    X = (m) => ((m - from) / (to - from)) * w,
    ground = h - 62,
    G = g.createLinearGradient(0, 0, w, 0);
  // the sky runs from sunrise on the left to night on the right
  for (const [m, col] of [
    [5, "#ffb27a"],
    [8, "#ffd7a3"],
    [13, "#bfe3f2"],
    [17, "#ffc08a"],
    [19.5, "#e8507f"],
    [22, "#4a1f63"],
    [25, "#1f0f38"],
  ])
    G.addColorStop(Math.min(1, Math.max(0, X(m * 60) / w)), col);
  g.fillStyle = G;
  g.fillRect(0, 0, w, h);
  g.fillStyle = PLUM;
  g.fillRect(0, ground, w, h - ground);
  g.font = `600 ${small ? 11 : 14}px Jet`;
  g.fillStyle = "#fff";
  g.textAlign = "center";
  for (let H = Math.ceil(from / 60); H * 60 < to; H++) if (H % (small ? 4 : 2) === 0) g.fillText(hour(H), Math.max(24, Math.min(w - 30, X(H * 60))), h - 12);
  legs.forEach((f) => {
    const hop = (late, solid) => {
      const a = X(f[0] + late),
        b = X(end(f, late)),
        top = ground - Math.min(ground - 46, 70 + f[4] * (small ? 0.7 : 1.05));
      g.beginPath();
      g.moveTo(a, ground);
      g.bezierCurveTo(a + (b - a) * 0.22, top - 30, b - (b - a) * 0.22, top - 30, b, ground);
      g.lineWidth = solid ? 5 : 2;
      g.setLineDash(solid ? [] : [5, 6]);
      if (!solid) {
        // a pale line under the dashes keeps the plan visible against the night
        g.setLineDash([]);
        g.strokeStyle = "rgba(255,255,255,.38)";
        g.stroke();
        g.setLineDash([5, 6]);
      }
      g.strokeStyle = solid ? "#fff" : "rgba(58,18,64,.8)";
      g.stroke();
      g.setLineDash([]);
      return [(a + b) / 2, ground - (ground - top + 30) * 0.75];
    };
    hop(0, false);
    if (f[1] > 0) {
      g.fillStyle = "#ffc75f";
      g.fillRect(X(f[0]), ground - 5, X(f[0] + f[1]) - X(f[0]), 10);
    }
    const [x, y] = hop(f[1], true);
    g.fillStyle = PLUM;
    g.font = `750 ${small ? 13 : 20}px Jet`;
    const tw = g.measureText(f[3]).width + 18;
    g.beginPath();
    g.roundRect(x - tw / 2, y - 14, tw, small ? 24 : 32, 9);
    g.fill();
    g.fillStyle = "#fff";
    g.fillText(f[3], x, y + (small ? 3 : 9));
    g.font = `700 ${small ? 11 : 16}px Jet`;
    g.fillStyle = f[1] >= 15 ? "#ffc75f" : "#fff";
    g.textAlign = "left";
    g.fillText(f[1] > 0 ? `+${f[1]}` : "on time", Math.min(w - 60, X(f[0]) + 2), ground + 24);
    g.textAlign = "center";
  });
  c.setAttribute("aria-label", "Four trips by one plane. " + legs.map((f) => `${clock(f[0])} to ${D.airports[f[3]]}, ${f[1] > 0 ? f[1] + " minutes late" : "on time"}`).join(". "));
}
function tale() {
  const [plane, [m, dd], airline, origin, legs] = day,
    last = legs.at(-1),
    from = { JFK: "Kennedy", LGA: "LaGuardia", EWR: "Newark" }[origin];
  $("who").textContent = `${D.airlines[airline].replace(/ (Inc|Co|Corporation|LLC)\.?$/, "")} plane ${plane}, ${dd} ${MONTH[m - 1]} 2013, out of ${from}. Dashed is the plan and white is what happened. Yellow is time spent waiting to leave.`;
  const start = legs[0][1] >= 15 ? `It was ${span(legs[0][1])} late on its first flight` : "It started the day on time",
    worst = legs.reduce((a, b) => (b[1] > a[1] ? b : a));
  $("story").textContent = `${start}. By its last flight, to ${D.airports[last[3]]}, it left ${last[1] >= 15 ? `${span(last[1])} late` : "on time or close to it"}.${worst !== last && worst[1] >= 15 ? ` Its worst delay was ${span(worst[1])}, and it won some of that back.` : ""}`;
}
const follow = (d) => ((day = d), sky(), tale());
$("other").onclick = () => follow(D.follow[(turn += 17) % D.follow.length]);
let bad = 0;
const awful = [...D.follow].sort((a, b) => b[4].at(-1)[1] - a[4].at(-1)[1]).slice(0, 12);
$("bad").onclick = () => follow(awful[++bad % awful.length]);

/* ---------- hours ---------- */
const SKY = ["#ffb27a", "#ffc48c", "#ffd7a3", "#e8dcc0", "#cfe0de", "#bfe3f2", "#bfe3f2", "#c9dff0", "#d9d6e4", "#efc6ae", "#ffc08a", "#ff9a6b", "#f3717a", "#e8507f", "#a63a80", "#6b2a7d"];
const short = (s) => s.replace(/ (Inc|Co|Corporation|LLC)\.?$/, "").replace(/ Airlines| Air Lines| Airways/, "");
$("line").innerHTML = `<option value="all">Every airline</option>` + Object.keys(D.hours).filter((k) => k !== "all").map((k) => `<option value="${k}">${short(D.airlines[k])}</option>`).join("");
function hours() {
  const row = D.hours[$("line").value],
    peak = Math.max(0.45, ...row.map((v) => (v ? v[1] : 0)));
  $("hours").innerHTML = row
    .map((v, i) => `<div>${v ? pct(v[1]) : ""}<i style="height:${v ? (v[1] / peak) * 235 : 0}px;background:${SKY[i]}"></i><small>${i % 2 ? "&nbsp;" : i === 6 ? "noon" : `${(i + 6) % 12 || 12}${i < 6 ? "am" : "pm"}`}</small></div>`)
    .join("");
}
$("line").onchange = hours;

/* ---------- handed on ---------- */
const LANDED = ["On time or early", "Up to 15 min late", "15 to 30 min late", "30 to 60 min late", "Over an hour late"],
  GAPS = ["any", "under 15 minutes", "15 to 30 minutes", "30 to 60 minutes", "60 to 90 minutes", "over 90 minutes"];
function handed() {
  const s = +$("gap").value;
  $("gv").textContent = GAPS[s];
  $("gap").setAttribute("aria-valuetext", GAPS[s]);
  $("bars").innerHTML = LANDED.map((n, i) => {
    const [, p] = s ? D.grid[i][s - 1] : D.knock[i];
    return `<div><span>${n}</span><span><i style="width:${100 * p}%"></i></span><b>${pct(p)}</b></div>`;
  }).join("");
}
$("gap").oninput = handed;

/* ---------- the schedule ---------- */
const BLOCKS = 12,
  days = luck(D.own, D.air, 4000, seeded(2013)),
  even = mean(judge(days, [60, 60, 60])),
  top = best(days, 15 * BLOCKS);
let spare = [0, 0, 0];
function plan(note = "") {
  const used = spare.reduce((a, b) => a + b, 0) / 15,
    late = judge(days, spare);
  $("plan").innerHTML = Array.from({ length: TRIPS }, (_, i) => {
    const trip = `<div class="trip${late[i] >= 0.4 ? " bad" : ""}"><small>${["Morning", "Midday", "Afternoon", "Evening"][i]}</small><b>${pct(late[i])}</b><small>leave late</small></div>`;
    return i === TRIPS - 1 ? trip : `${trip}<div class="gap"><button data-i="${i}" data-d="-15" aria-label="Take 15 minutes from gap ${i + 1}" ${spare[i] ? "" : "disabled"}>−</button><span>${spare[i]} min</span><button data-i="${i}" data-d="15" aria-label="Add 15 minutes to gap ${i + 1}" ${used < BLOCKS ? "" : "disabled"}>+</button></div>`;
  }).join("");
  $("score").textContent = pct(mean(late));
  $("left").textContent = `of flights leave late. ${used < BLOCKS ? `${(BLOCKS - used) * 15} minutes left to place.` : "All your spare time is used."}`;
  $("say").textContent = note || (used === BLOCKS ? `The best possible plan gets ${(100 * mean(judge(days, top))).toFixed(1)}%. Yours gets ${(100 * mean(late)).toFixed(1)}%.` : "");
}
$("plan").onclick = (e) => {
  const b = e.target.closest("button");
  if (!b) return;
  const { i, d } = b.dataset;
  spare[i] += +d;
  plan();
  (document.querySelector(`[data-i="${i}"][data-d="${d}"]:not(:disabled)`) ?? $("solve")).focus({ preventScroll: true });
};
$("reset").onclick = () => ((spare = [0, 0, 0]), plan());
$("solve").onclick = () => {
  spare = [...top];
  plan(`Spread it out, leaning a little towards the evening. That gets ${(100 * mean(judge(days, top))).toFixed(1)}%. An even hour in each gap does ${100 * even - 100 * mean(judge(days, top)) < 0.15 ? "just as well" : `almost as well, at ${(100 * even).toFixed(1)}%`}. Saving it all for the end or spending it all early is much worse. And about 1 flight in 5 leaves late for its own reasons, whatever you do.`);
};
document.fonts.ready.then(() => {
  follow(D.follow[0]);
  hours();
  handed();
  plan();
});
let wide = innerWidth;
addEventListener("resize", () => innerWidth !== wide && ((wide = innerWidth), sky()));
