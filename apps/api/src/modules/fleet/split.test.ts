import { describe, expect, it } from 'vitest';
import { splitTour } from './split';

/** Stops on a line, one minute per unit; the drivers leave from 0. */
const line = (...at: number[]) => {
  const p = [0, ...at];
  return p.map((a) => p.map((b) => Math.abs(a - b) * 60));
};

describe('splitTour', () => {
  it('gives each side of the warehouse to one driver', () => {
    const d = line(5, 6, 7, -5, -6, -7);
    expect(splitTour([1, 2, 3, 6, 5, 4], d, 60, 2, true)).toEqual([[1, 2, 3], [6, 5, 4]]);
  });

  it('makes the longest day as short as possible, not the number of stops equal', () => {
    // one stop very far away, three around the corner
    const pieces = splitTour([1, 2, 3, 4], line(1, 2, 3, 100), 60, 2, false);
    expect(pieces).toEqual([[1, 2, 3], [4]]);
  });

  it('keeps every stop once and leaves nobody without work', () => {
    const order = [3, 1, 2, 5, 4];
    const pieces = splitTour(order, line(4, 9, 2, 20, 15), 180, 5, true);
    expect(pieces.flat()).toEqual(order);
    expect(pieces.every((p) => p.length === 1)).toBe(true);
    expect(() => splitTour([1], line(1), 0, 2, false)).toThrow();
  });
});
