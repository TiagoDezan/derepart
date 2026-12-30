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
