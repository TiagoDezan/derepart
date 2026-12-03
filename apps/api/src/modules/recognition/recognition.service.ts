import type { GeocodeResponse, ParsedLabel, RecognitionResult } from '@derepart/shared';
import { eq } from 'drizzle-orm';
import type { AppDeps, AuthContext } from '../../context';
import { userSettings } from '../../db/schema';
import { AppError } from '../../lib/errors';
import { AiBudget } from '../../services/aiBudget';
import { isPro } from '../billing.http';
import { parseLabel } from './labelParser';

const LOW_CONFIDENCE_MESSAGE = 'Verifique este endereço. Algumas informações podem não ter sido identificadas corretamente.';
/** Below this, the rule-based result is not trusted and AI is consulted (text only). */
const AI_THRESHOLD = 0.7;
const GEOCODE_FACTOR: Record<GeocodeResponse['status'], number> = { ok: 1, needs_review: 0.8, ambiguous: 0.6, not_found: 0.3 };

/**
 * AddressRecognitionService — pipeline:
 *   OCR text (done on the device) → rule-based parse → [AI on text if needed]
 *   → geocoding + cross-validation → result for user confirmation.
 * Images are sent to AI only through `recognizeImage`, after explicit user consent,
 * and are never stored.
 */
export class AddressRecognitionService {
  private readonly budget: AiBudget;

  constructor(private readonly deps: AppDeps) {
    this.budget = new AiBudget(deps.db, deps.config);
  }

  /**
   * AI is a Rutea Pro feature, limited per user and month and by the monthly spend cap.
   * 'unavailable' is shown to the user as a temporary unavailability, without the reason.
   */
  private async aiAccess(ctx: AuthContext): Promise<'ok' | 'not_pro' | 'unavailable'> {
    if (!(await isPro(this.deps.db, ctx.userId))) return 'not_pro';
    return (await this.budget.reserve(ctx.userId)) ? 'ok' : 'unavailable';
  }

  async parseText(
    ctx: AuthContext,
    input: { text: string; ocrConfidence: number | null; allowAi: boolean },
  ): Promise<RecognitionResult> {
    const text = input.text.trim();
    if (text.length < 5) throw new AppError('OCR_FAILED');
    const parsed = parseLabel(text);
    const ocrFactor = input.ocrConfidence != null ? input.ocrConfidence / 100 : 0.7;
    let confidence = 0.75 * parsed.confidence + 0.25 * ocrFactor;
    let fields: ParsedLabel = parsed.fields;
    let usedAi = false;
    let aiUnavailable = false;
    const warnings: string[] = [];

    const incomplete = !fields.street || (!fields.postalCode && !fields.city);
    const needsAi = confidence < AI_THRESHOLD || incomplete;
    const ai = this.deps.ai;
    const access = needsAi && input.allowAi && ai.name ? await this.aiAccess(ctx) : null;
    if (access === 'unavailable') aiUnavailable = true;
    if (access === 'ok') {
      try {
        const res = await ai.interpretText(text);
        await this.budget.record(ctx.userId, res.usage);
        fields = mergeFields(fields, res.fields);
        usedAi = true;
        confidence = Math.max(confidence, 0.5 * res.confidence + 0.5 * completeness(fields));
      } catch (err) {
        await this.budget.release(ctx.userId);
        aiUnavailable = true;
        if (!(err instanceof AppError)) throw err;
      }
    }
    return this.finish(fields, confidence, {
      usedAi,
      aiSuggested: needsAi && !usedAi && !!ai.name && access !== 'unavailable',
      aiUnavailable,
      warnings,
    });
  }

  async recognizeImage(ctx: AuthContext, input: { imageBase64: string; mimeType: string; ocrText?: string | null }): Promise<RecognitionResult> {
    const [s] = await this.deps.db.select().from(userSettings).where(eq(userSettings.userId, ctx.userId));
    if (!s?.allowAiImages) throw new AppError('AI_IMAGES_DISABLED');
    if (!this.deps.ai.name || !this.deps.ai.supportsImages) throw new AppError('AI_NOT_CONFIGURED');
    const access = await this.aiAccess(ctx);
    if (access === 'not_pro') throw new AppError('FORBIDDEN');
    if (access === 'unavailable') throw new AppError('AI_NOT_CONFIGURED');
    // The image lives only in this request's memory.
    let res;
    try {
      res = await this.deps.ai.interpretImage(input.imageBase64, input.mimeType, input.ocrText ?? null);
    } catch (err) {
      await this.budget.release(ctx.userId);
      throw err;
    }
    await this.budget.record(ctx.userId, res.usage);
    const confidence = 0.5 * res.confidence + 0.5 * completeness(res.fields);
    return this.finish(res.fields, confidence, { usedAi: true, aiSuggested: false, warnings: [] });
  }

  private async finish(
    fields: ParsedLabel,
    baseConfidence: number,
    extra: { usedAi: boolean; aiSuggested: boolean; aiUnavailable?: boolean; warnings: string[] },
  ): Promise<RecognitionResult> {
    let geocode: GeocodeResponse | null = null;
    const warnings = [...extra.warnings];
    if (fields.street) {
      try {
        geocode = await this.deps.maps.geocode({
          street: fields.street,
          number: fields.number,
          postalCode: fields.postalCode,
          city: fields.city,
          province: fields.province,
          country: fields.country,
        });
      } catch (err) {
        if (!(err instanceof AppError)) throw err;
        warnings.push('Não foi possível localizar o endereço agora. Você pode confirmar no mapa.');
      }
    }
    const confidence = Math.round(baseConfidence * (geocode ? GEOCODE_FACTOR[geocode.status] : 0.5) * 100) / 100;
    if (confidence < 0.75) warnings.unshift(LOW_CONFIDENCE_MESSAGE);
    return {
      fields,
      confidence,
      usedAi: extra.usedAi,
      aiProvider: extra.usedAi ? this.deps.ai.name : null,
      aiSuggested: extra.aiSuggested,
      ...(extra.aiUnavailable ? { aiUnavailable: true } : {}),
      geocode,
      warnings,
    };
  }
}

function completeness(f: ParsedLabel): number {
  return (f.street ? 0.35 : 0) + (f.number ? 0.15 : 0) + (f.postalCode ? 0.3 : 0) + (f.city ? 0.2 : 0);
}

/** AI fields win; rule-based values fill what the AI left empty. */
function mergeFields(rule: ParsedLabel, ai: ParsedLabel): ParsedLabel {
  const out = { ...rule };
  for (const k of Object.keys(ai) as (keyof ParsedLabel)[]) {
    if (ai[k] != null && ai[k] !== '') (out as Record<string, unknown>)[k] = ai[k];
  }
  return out;
}
