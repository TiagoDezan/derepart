import { z } from 'zod';
import {
  CLIENT_EVENT_TYPES,
  DELIVERY_SOURCES,
  PACKAGE_SIZES,
  FAILURE_REASONS,
  NAV_APPS,
  OPTIMIZATION_MODES,
  PRIORITIES,
  PLACE_KINDS,
  VEHICLE_TYPES,
} from './domain';

// ---- primitives -----------------------------------------------------------

const trimmed = (max: number) => z.string().trim().max(max);
const optionalText = (max: number) =>
  z
    .string()
    .trim()
    .max(max)
    .transform((v) => (v === '' ? null : v))
    .nullish()
    .transform((v) => v ?? null);

export const latLngSchema = z.object({
  lat: z.number().min(-90).max(90),
  lng: z.number().min(-180).max(180),
});

/** "HH:MM", 24h. */
export const timeOfDaySchema = z.string().regex(/^([01]\d|2[0-3]):[0-5]\d$/, 'Use o formato HH:MM');

/** Spanish postal code: 5 digits, province prefix 01–52. Other countries: free text up to 10. */
export const SPANISH_POSTAL_CODE = /^(0[1-9]|[1-4]\d|5[0-2])\d{3}$/;

// ---- auth -----------------------------------------------------------------

export const registerSchema = z.object({
  name: trimmed(80).min(1, 'Informe seu nome'),
  email: z.email('E-mail inválido').max(160).transform((v) => v.toLowerCase()),
  password: z.string().min(8, 'A senha precisa de pelo menos 8 caracteres').max(200),
});
export type RegisterInput = z.infer<typeof registerSchema>;

export const loginSchema = z.object({
  email: z.email('E-mail inválido').max(160).transform((v) => v.toLowerCase()),
  password: z.string().min(1).max(200),
});
export type LoginInput = z.infer<typeof loginSchema>;

// ---- address / geocoding ----------------------------------------------------

export const addressFieldsSchema = z.object({
  street: trimmed(160).min(1, 'Informe a rua'),
  number: optionalText(20),
  complement: optionalText(80),
  postalCode: optionalText(10),
  city: optionalText(80),
  province: optionalText(80),
  country: z.string().trim().length(2).default('ES'),
});
export type AddressFields = z.infer<typeof addressFieldsSchema>;

export const geocodeRequestSchema = addressFieldsSchema.partial({ street: true }).extend({
  /** Free-text query (e.g. start point search). Either `query` or `street` is required. */
  query: optionalText(250),
});
export type GeocodeRequest = z.input<typeof geocodeRequestSchema>;

export const reverseGeocodeSchema = z.object({
  lat: z.coerce.number().min(-90).max(90),
  lng: z.coerce.number().min(-180).max(180),
});

/** Search as you type (places, businesses, addresses); lat/lng only bias the order. */
export const placeSearchSchema = z.object({
  q: trimmed(120).min(3),
  lat: z.number().min(-90).max(90).optional(),
  lng: z.number().min(-180).max(180).optional(),
});

/** Turn-by-turn directions from the driver to one stop. */
export const directionsSchema = z.object({
  from: latLngSchema,
  to: latLngSchema,
  /** The route being driven: its vehicle decides the roads. Without it, the driver's own vehicle. */
  routeId: z.uuid().nullish().transform((v) => v ?? null),
});

// ---- skills -----------------------------------------------------------------

/** Two spellings of the same skill are one: "Frío" and "FRÍO". */
export const skillKey = (s: string) => s.trim().toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '');
export const skillsSchema = z
  .array(trimmed(30).min(1))
  .max(10)
  .transform((v) => [...new Map(v.map((s) => [skillKey(s), s] as const)).values()]);

// ---- deliveries -------------------------------------------------------------

const deliveryBase = addressFieldsSchema.extend({
  recipientName: optionalText(120),
  phone: optionalText(30),
  notes: optionalText(500),
  formattedAddress: trimmed(300).min(1),
  lat: z.number().min(-90).max(90),
  lng: z.number().min(-180).max(180),
  priority: z.enum(PRIORITIES).default('normal'),
  packageSize: z.enum(PACKAGE_SIZES).nullish().transform((v) => v ?? null),
  parcels: z.number().int().min(1).max(999).default(1),
  skills: skillsSchema.default([]),
  timeWindowStart: timeOfDaySchema.nullish().transform((v) => v ?? null),
  timeWindowEnd: timeOfDaySchema.nullish().transform((v) => v ?? null),
  source: z.enum(DELIVERY_SOURCES).default('manual'),
  confidence: z.number().min(0).max(1).nullish().transform((v) => v ?? null),
});

const windowRefinement = <T extends { timeWindowStart: string | null; timeWindowEnd: string | null }>(
  v: T,
  ctx: z.RefinementCtx,
) => {
  if (v.timeWindowStart && v.timeWindowEnd && v.timeWindowStart >= v.timeWindowEnd) {
    ctx.addIssue({ code: 'custom', path: ['timeWindowEnd'], message: 'O fim da janela deve ser depois do início' });
  }
};

export const createDeliverySchema = deliveryBase.superRefine(windowRefinement);
export type CreateDeliveryInput = z.input<typeof createDeliverySchema>;

// Defaults belong to new stops: kept here, saving a note would also reset priority, country and source.
export const updateDeliverySchema = deliveryBase
  .extend({
    country: deliveryBase.shape.country.unwrap(),
    priority: deliveryBase.shape.priority.unwrap(),
    source: deliveryBase.shape.source.unwrap(),
    parcels: deliveryBase.shape.parcels.unwrap(),
    skills: skillsSchema,
  })
  .partial()
  .superRefine((v, ctx) =>
  windowRefinement({ timeWindowStart: v.timeWindowStart ?? null, timeWindowEnd: v.timeWindowEnd ?? null }, ctx),
);
export type UpdateDeliveryInput = z.input<typeof updateDeliverySchema>;

// ---- routes -----------------------------------------------------------------

export const routeStartSchema = latLngSchema.extend({ label: trimmed(300).min(1) });

export const createRouteSchema = z.object({
  name: optionalText(80),
  start: routeStartSchema,
  returnToStart: z.boolean().default(false),
  optimizationMode: z.enum(OPTIMIZATION_MODES).default('balanced'),
  vehicleId: z.uuid().nullish().transform((v) => v ?? null),
});
export type CreateRouteInput = z.input<typeof createRouteSchema>;

const companyDay = {
  driverId: z.uuid().nullish().transform((v) => v ?? null),
  scheduledOn: z.iso.date(),
  departTime: timeOfDaySchema.nullish().transform((v) => v ?? null),
};
export const createCompanyRouteSchema = createRouteSchema.omit({ vehicleId: true }).extend(companyDay);
export type CreateCompanyRouteInput = z.input<typeof createCompanyRouteSchema>;

/** Only what is sent changes; `driverId: null` takes the route away from its driver. */
export const updateCompanyRouteSchema = z.object({
  driverId: z.uuid().nullish(),
  scheduledOn: z.iso.date().optional(),
  departTime: timeOfDaySchema.nullish(),
});
export type UpdateCompanyRouteInput = z.infer<typeof updateCompanyRouteSchema>;

export const MAX_SPLIT_DRIVERS = 15;
export const splitPreviewSchema = z.object({
  driverIds: z
    .array(z.uuid())
    .min(2, 'Escolha pelo menos dois motoristas')
    .max(MAX_SPLIT_DRIVERS)
    .refine((v) => new Set(v).size === v.length, 'Motorista repetido'),
});
/** What the manager saw in the preview, as it is. */
export const splitRouteSchema = z.object({
  pieces: z
    .array(z.object({ driverId: z.uuid(), deliveryIds: z.array(z.uuid()).min(1).max(150) }))
    .min(2)
    .max(MAX_SPLIT_DRIVERS)
    .refine((v) => new Set(v.map((p) => p.driverId)).size === v.length, 'Motorista repetido')
    .refine((v) => new Set(v.flatMap((p) => p.deliveryIds)).size === v.reduce((n, p) => n + p.deliveryIds.length, 0), 'Entrega repetida'),
});
export type SplitRouteInput = z.infer<typeof splitRouteSchema>;

export const companySchema = z.object({ name: trimmed(80).min(1, 'Informe o nome da empresa') });
export const inviteSchema = z.object({ role: z.enum(['dispatcher', 'driver']).default('driver') });
export const memberRoleSchema = z.object({ role: z.enum(['dispatcher', 'driver']) });
/** Typed by hand: spaces, dashes and lower case do not matter. */
export const joinCompanySchema = z.object({
  code: z
    .string()
    .max(40)
    .transform((v) => v.toUpperCase().replace(/[^A-Z0-9]/g, '')),
});
export const memberSkillsSchema = z.object({ skills: skillsSchema });
/** Both empty forgets the door. */
export const doorSchema = z.object({ note: optionalText(500), point: latLngSchema.nullish().transform((v) => v ?? null) });
const base64 = (max: number) => z.string().regex(/^[A-Za-z0-9+/]+={0,2}$/).max(max);
export const proofSchema = z
  .object({
    at: z.iso.datetime({ offset: true }),
    addedAt: z.iso.datetime({ offset: true }).nullish().transform((v) => v ?? null),
    receivedBy: optionalText(120),
    /** JPEG. */
    photo: base64(2_000_000).nullish().transform((v) => v ?? null),
    /** PNG. */
    signature: base64(700_000).nullish().transform((v) => v ?? null),
  })
  .refine((v) => v.photo || v.signature || v.receivedBy, 'Comprovante vazio');
export type ProofInput = z.infer<typeof proofSchema>;
export const importFileSchema = z.object({ file: base64(2_700_000).min(1) });
export const reportQuerySchema = z
  .object({ from: z.iso.date(), to: z.iso.date() })
  .refine((v) => v.from <= v.to && Date.parse(v.to) - Date.parse(v.from) <= 366 * 86_400_000, 'Período inválido');
export const shareLocationSchema = z.object({ shareLocation: z.boolean() });

export const updateRouteSchema = z.object({
  name: optionalText(80),
  start: routeStartSchema.optional(),
  returnToStart: z.boolean().optional(),
  optimizationMode: z.enum(OPTIMIZATION_MODES).optional(),
  vehicleId: z.uuid().nullish(),
});
export type UpdateRouteInput = z.input<typeof updateRouteSchema>;

export const optimizeRouteSchema = z.object({
  /** Current position; when given, remaining stops are planned from here. */
  position: latLngSchema.nullish().transform((v) => v ?? null),
  /** ISO datetime of departure, defaults to now. Used for time windows and ETAs. */
  departureAt: z.iso.datetime({ offset: true }).nullish().transform((v) => v ?? null),
  optimizationMode: z.enum(OPTIMIZATION_MODES).optional(),
  /** The driver wants to visit this stop first; the rest is planned from it. */
  firstDeliveryId: z.uuid().nullish().transform((v) => v ?? null),
  /** Only measure the current order (distances, times, line on the map): the driver decides the sequence. */
  keepOrder: z.boolean().default(false),
});
export type OptimizeRouteInput = z.input<typeof optimizeRouteSchema>;

export const clientEventSchema = z
  .object({
    id: z.uuid(),
    type: z.enum(CLIENT_EVENT_TYPES),
    deliveryId: z.uuid().nullish().transform((v) => v ?? null),
    occurredAt: z.iso.datetime({ offset: true }),
    reason: z.enum(FAILURE_REASONS).nullish().transform((v) => v ?? null),
    note: optionalText(300),
  })
  .superRefine((v, ctx) => {
    if (v.type !== 'off_route_detected' && !v.deliveryId) {
      ctx.addIssue({ code: 'custom', path: ['deliveryId'], message: 'deliveryId obrigatório' });
    }
    if (v.type === 'delivery_failed' && !v.reason) {
      ctx.addIssue({ code: 'custom', path: ['reason'], message: 'Informe o motivo' });
    }
  });
export type ClientEvent = z.input<typeof clientEventSchema>;

export const submitEventsSchema = z.object({ events: z.array(clientEventSchema).min(1).max(200) });

export const completeRouteSchema = z.object({
  /** Mark still-open deliveries as skipped. */
  skipRemaining: z.boolean().default(true),
});

// ---- vehicles / settings / places ---------------------------------------------

/** Plates are written with or without spaces and dashes: kept in capitals with single spaces. */
const plateSchema = z.string().max(20).transform((v) => v.toUpperCase().replace(/[^A-Z0-9]+/g, ' ').trim() || null);
/** Left as they are when not sent: older apps know nothing of them. */
const vehicleIdentity = {
  plate: plateSchema.nullish(),
  brand: optionalText(40).optional(),
  model: optionalText(60).optional(),
  capacity: z.number().int().min(1).max(9999).nullish(),
};

export const vehicleSchema = z.object({
  ...vehicleIdentity,
  name: trimmed(60).min(1).default('Meu veículo'),
  type: z.enum(VEHICLE_TYPES),
  fuelConsumptionL100: z.number().min(0).max(60).nullish().transform((v) => v ?? null),
  fuelPriceEurL: z.number().min(0).max(10).nullish().transform((v) => v ?? null),
  isDefault: z.boolean().default(true),
});
export type VehicleInput = z.input<typeof vehicleSchema>;
export const memberVehicleSchema = z.object({ type: z.enum(VEHICLE_TYPES), ...vehicleIdentity });
export type MemberVehicleInput = z.infer<typeof memberVehicleSchema>;

export const settingsSchema = z.object({
  defaultMode: z.enum(OPTIMIZATION_MODES),
  navApp: z.enum(NAV_APPS),
  serviceTimeS: z.number().int().min(0).max(1800),
  allowAiImages: z.boolean(),
  retentionDays: z.number().int().min(1).max(3650),
});
export type SettingsInput = z.infer<typeof settingsSchema>;

export const savedPlaceSchema = z.object({
  kind: z.enum(PLACE_KINDS).default('other'),
  label: trimmed(60).min(1),
  address: trimmed(300).min(1),
  /** Parts of the address, so the place can also be added as a stop. */
  street: optionalText(160),
  number: optionalText(20),
  postalCode: optionalText(10),
  city: optionalText(100),
  province: optionalText(100),
  lat: z.number().min(-90).max(90),
  lng: z.number().min(-180).max(180),
});
export type SavedPlaceInput = z.infer<typeof savedPlaceSchema>;

// ---- recognition --------------------------------------------------------------

export const parseLabelSchema = z.object({
  text: z.string().max(5000),
  /** 0–100 as reported by Tesseract. */
  ocrConfidence: z.number().min(0).max(100).nullish().transform((v) => v ?? null),
  allowAi: z.boolean().default(true),
});

export const MAX_IMAGE_BASE64_CHARS = 2_800_000; // ≈ 2 MB binary

export const recognizeImageSchema = z.object({
  imageBase64: z.string().min(100).max(MAX_IMAGE_BASE64_CHARS),
  mimeType: z.enum(['image/jpeg', 'image/png', 'image/webp']),
  ocrText: z.string().max(5000).nullish(),
});

export const statsQuerySchema = z.object({
  from: z.iso.date().optional(),
  to: z.iso.date().optional(),
});
