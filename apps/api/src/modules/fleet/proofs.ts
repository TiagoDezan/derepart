import type { DeliveryProofDto, ProofInput } from '@derepart/shared';
import { eq, inArray } from 'drizzle-orm';
import type { Db } from '../../db/client';
import { deliveryProofs } from '../../db/schema';
import type { FieldCipher } from '../../lib/crypto';
import { AppError } from '../../lib/errors';
import type { ProofKind, ProofStore } from '../../services/proofStore';

export async function proofsFor(db: Db, cipher: FieldCipher, deliveryIds: string[]): Promise<Map<string, DeliveryProofDto>> {
  if (!deliveryIds.length) return new Map();
  const rows = await db.select().from(deliveryProofs).where(inArray(deliveryProofs.deliveryId, deliveryIds));
  return new Map(
    rows.map((p) => [
      p.deliveryId,
      { at: p.at.toISOString(), addedAt: p.addedAt?.toISOString() ?? null, receivedBy: cipher.decrypt(p.receivedByEnc), hasPhoto: p.hasPhoto, hasSignature: p.hasSignature },
    ]),
  );
}

const MAGIC: Record<ProofKind, Buffer> = { photo: Buffer.from([0xff, 0xd8, 0xff]), signature: Buffer.from([0x89, 0x50, 0x4e, 0x47]) };

/** The phone sends it again until it gets an answer: the last one stays. */
export async function saveProof(db: Db, cipher: FieldCipher, store: ProofStore, deliveryId: string, input: ProofInput) {
  const images = { photo: input.photo, signature: input.signature };
  for (const kind of ['photo', 'signature'] as const) {
    const data = images[kind] && Buffer.from(images[kind], 'base64');
    if (!data) continue;
    if (!data.subarray(0, MAGIC[kind].length).equals(MAGIC[kind])) throw new AppError('VALIDATION', { fields: { [kind]: 'Imagem inválida' } });
    await store.write(deliveryId, kind, data);
  }
  const row = {
    at: new Date(input.at),
    addedAt: input.addedAt ? new Date(input.addedAt) : null,
    receivedByEnc: cipher.encrypt(input.receivedBy),
    hasPhoto: !!images.photo,
    hasSignature: !!images.signature,
  };
  await db.insert(deliveryProofs).values({ deliveryId, ...row }).onConflictDoUpdate({ target: deliveryProofs.deliveryId, set: row });
  for (const kind of ['photo', 'signature'] as const) if (!images[kind]) await store.remove(deliveryId, kind);
}

export async function proofImage(db: Db, store: ProofStore, deliveryId: string, kind: ProofKind): Promise<Buffer> {
  const [p] = await db.select().from(deliveryProofs).where(eq(deliveryProofs.deliveryId, deliveryId));
  const data = p && (kind === 'photo' ? p.hasPhoto : p.hasSignature) ? await store.read(deliveryId, kind) : null;
  if (!data) throw new AppError('NOT_FOUND');
  return data;
}
