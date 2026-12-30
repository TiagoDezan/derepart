/**
 * Cuts one round trip through all the stops into `parts` consecutive pieces, one per driver, so that
 * the longest day is as short as possible (and, among equals, so is the total). Neighbours in the
 * trip are neighbours on the map, so each driver gets one area.
 *
 * `order`: matrix nodes in visiting order; node 0 is where every driver leaves from.
 */
export function splitTour(order: number[], durations: number[][], serviceS: number, parts: number, returnToStart: boolean): number[][] {
  const n = order.length;
  if (parts > n) throw new Error('more parts than stops');
  // day[i][j]: time of one driver who does the stops i..j
  const day = order.map((first, i) => {
    const row: number[] = [];
    let t = durations[0][first] + serviceS;
    for (let j = i; j < n; j++) {
      if (j > i) t += durations[order[j - 1]][order[j]] + serviceS;
      row[j] = t + (returnToStart ? durations[order[j]][0] : 0);
    }
    return row;
  });
  type Cut = { longest: number; total: number; from: number };
  const better = (a: Cut, b: Cut | undefined) => !b || a.longest < b.longest - 1e-6 || (a.longest <= b.longest + 1e-6 && a.total < b.total);
  // best[p][j]: the first j stops shared by p drivers
  const best: (Cut | undefined)[][] = [[{ longest: 0, total: 0, from: 0 }]];
  for (let p = 1; p <= parts; p++) {
    best[p] = [];
    for (let j = p; j <= n; j++) {
      for (let i = p - 1; i < j; i++) {
        const prev = best[p - 1][i];
        if (!prev) continue;
        const cut = { longest: Math.max(prev.longest, day[i][j - 1]), total: prev.total + day[i][j - 1], from: i };
        if (better(cut, best[p][j])) best[p][j] = cut;
      }
    }
  }
  const pieces: number[][] = [];
  for (let p = parts, j = n; p > 0; p--) {
    const { from } = best[p][j]!;
    pieces.unshift(order.slice(from, j));
    j = from;
  }
  return pieces;
}

export interface SplitDriver {
  /** Parcels that fit; Infinity when nobody has said. */
  capacity: number;
  can: (node: number) => boolean;
}

/**
 * Moves stops between the drivers until each one can do theirs and has room for them, keeping the
 * longest day short. `pieces[i]` is what `drivers[i]` does. Untouched when everything already fits.
 *
 * One stop moves at a time: when the vehicles are almost full there may be a better share that
 * needs a swap. What can't be solved is left as it is and the manager sees it.
 */
export function fitPieces(pieces: number[][], drivers: SplitDriver[], parcels: (node: number) => number, durations: number[][], serviceS: number, returnToStart: boolean): number[][] {
  const load = (p: number[]) => p.reduce((s, n) => s + parcels(n), 0);
  const time = (p: number[]) => {
    let t = p.length * serviceS;
    p.forEach((n, i) => (t += durations[i ? p[i - 1] : 0][n]));
    return t + (returnToStart && p.length ? durations[p[p.length - 1]][0] : 0);
  };
  /** Someone who can't do a stop is worse than any overload. */
  const wrong = (d: number, p: number[]) => p.filter((n) => !drivers[d].can(n)).length * 1e6 + Math.max(0, load(p) - drivers[d].capacity);

  // Which driver gets which piece: the best pairs first.
  const now: number[][] = pieces.map(() => []);
  const left = new Set(pieces.keys());
  if (pieces.reduce((s, p, d) => s + wrong(d, p), 0) === 0) return pieces;
  const pairs = pieces.flatMap((p, i) => drivers.map((_, d) => ({ i, d, w: wrong(d, p) + (i === d ? 0 : 1e-3) }))).sort((a, b) => a.w - b.w);
  const free = new Set(drivers.keys());
  for (const { i, d } of pairs) {
    if (!left.has(i) || !free.has(d)) continue;
    now[d] = [...pieces[i]];
    left.delete(i);
    free.delete(d);
  }

  type Part = { wrong: number; time: number };
  type Score = [wrong: number, longest: number, total: number];
  const measure = (d: number, p: number[]): Part => ({ wrong: wrong(d, p), time: time(p) });
  const score = (parts: Part[]): Score => {
    const s: Score = [0, 0, 0];
    for (const p of parts) {
      s[0] += p.wrong;
      s[1] = Math.max(s[1], p.time);
      s[2] += p.time;
    }
    return s;
  };
  const less = (a: Score, b: Score) => (a[0] !== b[0] ? a[0] < b[0] : Math.abs(a[1] - b[1]) > 1 ? a[1] < b[1] : a[2] < b[2] - 1);

  /** Where a stop costs least inside a piece. */
  const insert = (p: number[], n: number) => {
    let best = 0;
    let cost = Infinity;
    for (let i = 0; i <= p.length; i++) {
      const before = i ? p[i - 1] : 0;
      const after = i < p.length ? p[i] : returnToStart ? 0 : null;
      const c = durations[before][n] + (after === null ? 0 : durations[n][after] - durations[before][after]);
      if (c < cost) [best, cost] = [i, c];
    }
    return [...p.slice(0, best), n, ...p.slice(best)];
  };

  let parts = now.map((p, d) => measure(d, p));
  let current = score(parts);
  for (let round = 0; round < 300; round++) {
    let best: { from: number; to: number; less: number[]; more: number[]; s: Score } | null = null;
    for (const [from, p] of now.entries()) {
      if (p.length < 2) continue; // nobody is left without work
      for (const n of p) {
        const without = p.filter((x) => x !== n);
        const gives = measure(from, without);
        for (const to of now.keys()) {
          if (to === from || !drivers[to].can(n)) continue;
          const more = insert(now[to], n);
          const takes = measure(to, more);
          const s = score(parts.map((x, d) => (d === from ? gives : d === to ? takes : x)));
          if (less(s, best?.s ?? current)) best = { from, to, less: without, more, s };
        }
      }
    }
    if (!best) break;
    now[best.from] = best.less;
    now[best.to] = best.more;
    parts = now.map((p, d) => measure(d, p));
    current = best.s;
  }
  return now;
}
