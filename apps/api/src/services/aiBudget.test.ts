import { describe, expect, it } from 'vitest';
import { costUsd } from './aiBudget';

describe('AI cost', () => {
  it('prices a Haiku label reading at a fraction of a cent', () => {
    const c = costUsd({ model: 'claude-haiku-5-5', inputTokens: 900, outputTokens: 300, cacheReadTokens: 0, cacheWriteTokens: 0 });
    expect(c).toBeCloseTo(0.00024, 6);
  });

  it('applies the 5x rate to Haiku prompts above 100K tokens', () => {
    const c = costUsd({ model: 'claude-haiku-5-5', inputTokens: 200_000, outputTokens: 0, cacheReadTokens: 0, cacheWriteTokens: 0 });
    expect(c).toBeCloseTo(0.1, 6);
  });

  it('prices unknown models high so the cap stays safe', () => {
    expect(costUsd({ model: 'mystery', inputTokens: 1000, outputTokens: 0, cacheReadTokens: 0, cacheWriteTokens: 0 })).toBeCloseTo(0.01, 6);
    expect(costUsd(undefined)).toBeGreaterThan(0);
  });
});
