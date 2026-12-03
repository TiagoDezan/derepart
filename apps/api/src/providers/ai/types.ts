import type { ParsedLabel } from '@derepart/shared';

export interface AiUsage {
  /** Model that actually answered (may differ from the requested one after a fallback). */
  model: string;
  inputTokens: number;
  outputTokens: number;
  cacheReadTokens: number;
  cacheWriteTokens: number;
}

export interface AiLabelResult {
  fields: ParsedLabel;
  /** Model's self-reported confidence 0–1 (used only as one signal among others). */
  confidence: number;
  /** Token usage, for the monthly spend cap (absent when the provider does not report it). */
  usage?: AiUsage;
}

/**
 * AI used to interpret shipping labels when the rule-based parser is not confident.
 * Implementations: anthropic, openai, none (AI_PROVIDER in apps/api/.env).
 */
export interface AiProvider {
  /** null when AI is disabled. */
  readonly name: string | null;
  readonly supportsImages: boolean;
  interpretText(ocrText: string): Promise<AiLabelResult>;
  interpretImage(imageBase64: string, mimeType: string, ocrText?: string | null): Promise<AiLabelResult>;
}
