// Response shapes of the HTTP API.
import type {
  DeliverySource,
  DeliveryStatus,
  FailureReason,
  NavApp,
  OptimizationMode,
  MembershipRole,
  PackageSize,
  PlaceKind,
  Priority,
  RouteEventType,
  RouteStatus,
  VehicleType,
} from './domain';

export interface LatLng {
  lat: number;
  lng: number;
}

export interface UserDto {
  id: string;
  name: string;
  email: string;
  orgId: string;
  createdAt: string;
}

export interface SettingsDto {
  defaultMode: OptimizationMode;
  navApp: NavApp;
  serviceTimeS: number;
  allowAiImages: boolean;
  retentionDays: number;
}

export interface VehicleDto {
  id: string;
  name: string;
  type: VehicleType;
  fuelConsumptionL100: number | null;
  fuelPriceEurL: number | null;
  isDefault: boolean;
  plate: string | null;
  brand: string | null;
  model: string | null;
  /** Parcels that fit; null = nobody has said. */
  capacity: number | null;
}

/** What tells one vehicle from another in the street. */
export type VehicleIdentityDto = Pick<VehicleDto, 'type' | 'plate' | 'brand' | 'model' | 'capacity'>;

export interface SavedPlaceDto {
  id: string;
  kind: PlaceKind;
  label: string;
  address: string;
  street: string | null;
  number: string | null;
  postalCode: string | null;
  city: string | null;
  province: string | null;
  lat: number;
  lng: number;
}

export interface MeDto {
  user: UserDto;
  settings: SettingsDto;
}

/** What the company knows about a door, written by any of its people. */
export interface DoorDto {
  note: string | null;
  /** Exact spot; null when nobody has marked it. */
  lat: number | null;
  lng: number | null;
  /** Who wrote it last; null when they are gone. */
  by: string | null;
  updatedAt: string;
}

export interface DeliveryProofDto {
  at: string;
  addedAt: string | null;
  receivedBy: string | null;
  hasPhoto: boolean;
  hasSignature: boolean;
}

export interface DeliveryDto {
  id: string;
  routeId: string;
  recipientName: string | null;
  phone: string | null;
  street: string | null;
  number: string | null;
  complement: string | null;
  postalCode: string | null;
  city: string | null;
  province: string | null;
  country: string;
  formattedAddress: string;
  lat: number | null;
  lng: number | null;
  notes: string | null;
  priority: Priority;
  packageSize: PackageSize | null;
  parcels: number;
  /** What the driver needs to be able to do for this stop. */
  skills: string[];
  timeWindowStart: string | null;
  timeWindowEnd: string | null;
  status: DeliveryStatus;
  failureReason: FailureReason | null;
  failureNote: string | null;
  /** 1-based position in the optimized route; null before optimization. */
  sequence: number | null;
  /** Leg from the previous stop (or start) to this one. */
  legDistanceM: number | null;
  legDurationS: number | null;
  etaAt: string | null;
  /** Arrival outside its time window, according to the last plan. */
  windowViolated: boolean;
  deliveredAt: string | null;
  source: DeliverySource;
  confidence: number | null;
  createdAt: string;
  /** Only on company routes. */
  door?: DoorDto | null;
  proof?: DeliveryProofDto | null;
}

export interface RouteComplexity {
  maneuvers: number;
  roadChanges: number;
  maneuversPerKm: number;
}

export interface PlanTotals {
  distanceM: number;
  /** Driving time only. */
  drivingS: number;
  /** Driving + service time at stops + waiting for time windows. */
  durationS: number;
}

export interface RoutePlanDto {
  provider: string;
  trafficAware: boolean;
  computedAt: string;
  departureAt: string;
  method: string;
  /** Encoded polyline (precision 5) of the remaining planned route. */
  geometry: string | null;
  /** Totals of the whole route (executed legs + remaining plan), from the detailed route. */
  totals: PlanTotals;
  /** Remaining part only (what was optimized in the last calculation). */
  remaining: PlanTotals;
  /**
   * Original (insertion) order vs. optimized order of the stops optimized in the last
   * calculation — both measured with the same distance matrix, so the difference is fair.
   */
  comparison: { baseline: PlanTotals; optimized: PlanTotals } | null;
  /** Number of stops included in the last optimization (remaining stops on a recalculation). */
  stopsOptimized: number;
  returnLeg: { distanceM: number; durationS: number } | null;
  complexity: RouteComplexity | null;
  serviceTimeS: number;
  warnings: string[];
  /** Deliveries changed after this plan was computed — recalculation recommended. */
  stale: boolean;
}

export interface RouteSummaryDto {
  id: string;
  name: string;
  status: RouteStatus;
  optimizationMode: OptimizationMode;
  returnToStart: boolean;
  start: { label: string | null; lat: number | null; lng: number | null };
  deliveriesTotal: number;
  deliveriesDone: number;
  deliveriesFailed: number;
  plannedDistanceM: number | null;
  plannedDurationS: number | null;
  baselineDistanceM: number | null;
  baselineDurationS: number | null;
  actualDistanceM: number | null;
  actualDurationS: number | null;
  startedAt: string | null;
  completedAt: string | null;
  createdAt: string;
  piiPurged: boolean;
  /** Set on the routes of a company; null on the driver's own. */
  company: { id: string; name: string } | null;
  /** null = a company route nobody has yet. */
  driver: { id: string; name: string } | null;
  /** Day of a company route, 'YYYY-MM-DD'. */
  scheduledOn: string | null;
  /** When the driver leaves, 'HH:MM'. */
  departTime: string | null;
}

export interface RouteDto extends RouteSummaryDto {
  vehicle: {
    id: string | null;
    type: VehicleType;
    fuelConsumptionL100: number | null;
    fuelPriceEurL: number | null;
  };
  plan: RoutePlanDto | null;
  deliveries: DeliveryDto[];
}

export type AddressIssue =
  | 'number_mismatch'
  | 'number_missing'
  | 'postal_code_mismatch'
  | 'postal_code_invalid'
  | 'province_mismatch'
  | 'city_mismatch'
  | 'street_mismatch'
  | 'low_precision';

export interface AddressCorrection {
  field: 'street' | 'number' | 'postalCode' | 'city' | 'province';
  from: string | null;
  to: string | null;
}

export interface GeocodeCandidate {
  formattedAddress: string;
  street: string | null;
  number: string | null;
  postalCode: string | null;
  city: string | null;
  province: string | null;
  country: string;
  lat: number;
  lng: number;
  precision: 'rooftop' | 'street' | 'locality' | 'approximate';
  provider: string;
  /** 0–1 agreement between the input and this candidate. */
  score: number;
  issues: AddressIssue[];
  corrections: AddressCorrection[];
}

export interface GeocodeResponse {
  status: 'ok' | 'needs_review' | 'ambiguous' | 'not_found';
  best: GeocodeCandidate | null;
  candidates: GeocodeCandidate[];
  /** Human-readable explanation for the user (pt-BR). */
  messages: string[];
  /**
   * Only when the address was not found: places close to it (same street, district or town).
   * They are approximations, never the address itself: the user has to pick and confirm one.
   */
  nearby?: GeocodeCandidate[];
}

/** One search-as-you-type result: a business, a public building or an address. */
/** A maneuver (OSRM vocabulary) and the stretch that follows it. The apps write the sentences, in the driver's language. */
export interface DirectionStep {
  type: string;
  modifier: string | null;
  /** Street or road the driver goes onto. */
  road: string | null;
  /** Roundabouts: which exit to take. */
  exit: number | null;
  distanceM: number;
  lat: number;
  lng: number;
}

export interface DirectionsDto {
  distanceM: number;
  durationS: number;
  /** Encoded polyline, precision 5. */
  geometry: string;
  steps: DirectionStep[];
}

export interface PlaceSuggestion {
  /** "Ayuntamiento de Yunquera", "Mercadona" or "Calle Real, 4". */
  name: string;
  /** "Calle Blas Infante, 29410 Yunquera". */
  detail: string;
  street: string | null;
  number: string | null;
  postalCode: string | null;
  city: string | null;
  province: string | null;
  country: string;
  lat: number;
  lng: number;
  provider: string;
}

export interface ParsedLabel {
  recipientName: string | null;
  phone: string | null;
  street: string | null;
  number: string | null;
  complement: string | null;
  postalCode: string | null;
  city: string | null;
  province: string | null;
  country: string;
  notes: string | null;
}

export interface RecognitionResult {
  fields: ParsedLabel;
  /** 0–1 overall confidence (parse completeness + OCR + geocoder agreement). */
  confidence: number;
  usedAi: boolean;
  aiProvider: string | null;
  /** True when the AI step would help but was not available / not allowed. */
  aiSuggested: boolean;
  /** AI would have been used but is not available right now (the app shows a neutral message). */
  aiUnavailable?: boolean;
  geocode: GeocodeResponse | null;
  warnings: string[];
}

export interface RouteEventDto {
  id: string;
  type: RouteEventType;
  deliveryId: string | null;
  payload: Record<string, unknown>;
  occurredAt: string;
}

export interface OptimizeResultDto {
  route: RouteDto;
  /** Savings vs. original order; null when not comparable. */
  savings: { distanceM: number; durationS: number } | null;
}

export interface StatsDto {
  routes: number;
  deliveriesDone: number;
  deliveriesFailed: number;
  deliveriesSkipped: number;
  successRate: number | null;
  distanceKm: number;
  timeOnRouteS: number;
  kmPerDelivery: number | null;
  savedDistanceKm: number;
  savedDurationS: number;
  savedFuelL: number | null;
}

// ---- companies ----

/** Rutea Empresas, paid by the owner. Without it nobody joins and no route is planned. */
export interface CompanyPlanDto {
  active: boolean;
  /** Drivers the plan covers (0 without a plan) and how many there are; managers don't count. */
  maxDrivers: number;
  drivers: number;
  until: string | null;
  /** Where the owner changes or cancels it. */
  store: 'apple' | 'google' | null;
}

export interface CompanyDto {
  id: string;
  name: string;
  role: MembershipRole;
  /** The caller lets the company see where they are while driving one of its routes. */
  shareLocation: boolean;
  /** Only for managers. */
  plan: CompanyPlanDto | null;
}

export interface CompanyMemberDto {
  userId: string;
  name: string;
  email: string;
  role: MembershipRole;
  shareLocation: boolean;
  vehicle: VehicleIdentityDto;
  skills: string[];
}

/** One driver's share of a route being divided, stops in visiting order. */
export interface SplitPieceDto {
  driverId: string;
  deliveryIds: string[];
  distanceM: number;
  durationS: number;
  parcels: number;
  /** They don't all fit in this driver's vehicle. */
  overCapacity: boolean;
  /** What some stop needs and this driver can't do. */
  missingSkills: string[];
}

/** One driver's work in a period; `driver: null` = people who are no longer there, or routes nobody took. */
export interface DriverReportDto {
  driver: { id: string; name: string } | null;
  routes: number;
  delivered: number;
  failed: number;
  skipped: number;
  distanceM: number;
  timeS: number;
}

/** One line of a spreadsheet, still to be found on the map. */
export interface ImportRowDto {
  /** Line in the file, as the spreadsheet numbers it. */
  line: number;
  recipientName: string | null;
  phone: string | null;
  street: string | null;
  number: string | null;
  complement: string | null;
  postalCode: string | null;
  city: string | null;
  notes: string | null;
  timeWindowStart: string | null;
  timeWindowEnd: string | null;
  parcels: number;
  skills: string[];
}

/** What the recipient of a parcel sees. Nothing here says who or where they are, except the door on the map. */
export interface TrackingDto {
  company: string;
  status: 'planned' | 'on_route' | 'next' | 'delivered' | 'failed';
  /** First name only. */
  driver: string | null;
  /** 'YYYY-MM-DD' of the route. */
  day: string | null;
  etaAt: string | null;
  /** Stops before this one. */
  stopsBefore: number | null;
  deliveredAt: string | null;
  door: LatLng | null;
  /** Only while this is the next stop and the driver shares their location. */
  position: (LatLng & { at: string }) | null;
}

export interface CompanyInviteDto {
  id: string;
  code: string;
  role: MembershipRole;
  expiresAt: string;
}

export interface DriverPositionDto extends LatLng {
  driver: { id: string; name: string };
  routeId: string;
  at: string;
}

export interface PublicConfigDto {
  /** Companies with several drivers can be created and joined on this server. */
  fleet: boolean;
  /** 'supabase': sign in with Supabase Auth in the app; 'local': /api/auth/* endpoints. */
  authProvider: 'local' | 'supabase';
  mapProvider: string;
  trafficAware: boolean;
  roadPreferences: boolean;
  geocoders: string[];
  aiProvider: string | null;
  maxStops: number;
}
