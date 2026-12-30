import { normalizeForCompare, type DoorDto, type LatLng } from '@derepart/shared';
import { and, eq, inArray, lt } from 'drizzle-orm';
import type { Db } from '../../db/client';
import { companyDoors, users } from '../../db/schema';
import { sha256, type FieldCipher } from '../../lib/crypto';

type Address = { street: string | null; number: string | null; postalCode: string | null; city: string | null };

/** The building: the flat is left out because the door and its code are the same. */
export function placeHash(orgId: string, a: Address): string | null {
  const street = normalizeForCompare(a.street, { dropStreetType: true });
  if (!street) return null;
  const town = a.postalCode?.trim() || normalizeForCompare(a.city);
  return sha256([orgId, street, (a.number ?? '').toLowerCase().replace(/[^a-z0-9]/g, ''), town].join('|'));
}

/** What the company knows about the doors of these stops, by stop id. */
export async function doorsFor(db: Db, cipher: FieldCipher, orgId: string, stops: (Address & { id: string })[]): Promise<Map<string, DoorDto>> {
  const hashes = new Map(stops.map((s) => [s.id, placeHash(orgId, s)]));
  const wanted = [...new Set([...hashes.values()].filter((h) => h !== null))];
  if (!wanted.length) return new Map();
  const rows = await db
    .select({ door: companyDoors, by: users.name })
    .from(companyDoors)
    .leftJoin(users, eq(users.id, companyDoors.updatedBy))
    .where(and(eq(companyDoors.orgId, orgId), inArray(companyDoors.placeHash, wanted)));
  const known = new Map(
    rows.map(({ door: d, by }): [string, DoorDto] => [d.placeHash, { note: cipher.decrypt(d.noteEnc), lat: d.lat, lng: d.lng, by, updatedAt: d.updatedAt.toISOString() }]),
  );
  return new Map([...hashes].flatMap(([id, h]) => (h && known.has(h) ? [[id, known.get(h)!] as const] : [])));
}

export async function saveDoor(db: Db, cipher: FieldCipher, orgId: string, hash: string, userId: string, note: string | null, point: LatLng | null) {
  const which = and(eq(companyDoors.orgId, orgId), eq(companyDoors.placeHash, hash));
  if (!note && !point) return void (await db.delete(companyDoors).where(which));
  const now = new Date();
  const row = { noteEnc: cipher.encrypt(note), lat: point?.lat ?? null, lng: point?.lng ?? null, updatedBy: userId, updatedAt: now, usedAt: now };
  await db
    .insert(companyDoors)
    .values({ orgId, placeHash: hash, ...row })
    .onConflictDoUpdate({ target: [companyDoors.orgId, companyDoors.placeHash], set: row });
}

/** Someone delivered there. */
export async function doorUsed(db: Db, orgId: string, a: Address) {
  const hash = placeHash(orgId, a);
  if (hash) await db.update(companyDoors).set({ usedAt: new Date() }).where(and(eq(companyDoors.orgId, orgId), eq(companyDoors.placeHash, hash)));
}

const FORGET_DAYS = 365;
export async function forgetOldDoors(db: Db, now: Date) {
  await db.delete(companyDoors).where(lt(companyDoors.usedAt, new Date(now.getTime() - FORGET_DAYS * 86_400_000)));
}
