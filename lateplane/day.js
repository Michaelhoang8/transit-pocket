// One plane flies four round trips. How should the spare time between them be shared out?
export const TRIPS = 4,
  BREAKS = TRIPS - 1;

export function seeded(s) {
  return () => {
    s = (s + 0x6d2b79f5) | 0;
    let t = Math.imul(s ^ (s >>> 15), 1 | s);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}
const draw = (list, u) => list[Math.min(list.length - 1, Math.floor(u * list.length))];

// Draw the luck first, so every plan is judged on exactly the same days.
export function luck(own, air, days, random) {
  return Array.from({ length: days }, () =>
    Array.from({ length: TRIPS }, (_, i) => ({
      own: Math.max(-5, draw(own[i], random())), // trouble that has nothing to do with the plane being late
      air: draw(air, random()) + draw(air, random()), // time gained or lost on the way out and back
    })),
  );
}
// Lateness is passed on only when it's bigger than the spare time waiting for it.
export function fly(day, spare) {
  const out = [];
  let owed = 0;
  day.forEach((leg, i) => {
    const late = owed + leg.own;
    out.push(late);
    if (i < BREAKS) owed = Math.max(0, late + leg.air - spare[i]);
  });
  return out;
}
export function judge(days, spare) {
  const late = new Array(TRIPS).fill(0);
  for (const d of days) fly(d, spare).forEach((m, i) => (late[i] += m >= 15));
  return late.map((n) => n / days.length);
}
export const mean = (a) => a.reduce((x, y) => x + y, 0) / a.length;
export function plans(total, step = 15) {
  const out = [];
  for (let a = 0; a <= total; a += step) for (let b = 0; a + b <= total; b += step) out.push([a, b, total - a - b]);
  return out;
}
export function best(days, total, step = 15) {
  return plans(total, step)
    .map((p) => [mean(judge(days, p)), p])
    .sort((a, b) => a[0] - b[0])[0][1];
}
