import { inArray } from 'drizzle-orm';
import { mkdir, readdir, readFile, rename, rm, stat, statfs, writeFile } from 'node:fs/promises';
import path from 'node:path';
import type { Db } from '../db/client';
import { deliveryProofs } from '../db/schema';
import type { FieldCipher } from '../lib/crypto';
import { AppError } from '../lib/errors';

export const PROOF_KINDS = ['photo', 'signature'] as const;
export type ProofKind = (typeof PROOF_KINDS)[number];

/** The disk is shared with other services: the phones keep their proofs and send them again later. */
const MIN_FREE_BYTES = 5 * 1024 ** 3;

/** Photos and signatures of company deliveries: one encrypted file each, named after the delivery. */
export class ProofStore {
  constructor(
    private readonly dir: string,
    private readonly cipher: FieldCipher,
  ) {}

  private file(deliveryId: string, kind: ProofKind) {
    return path.join(this.dir, `${deliveryId}.${kind}`);
  }

  async write(deliveryId: string, kind: ProofKind, data: Buffer) {
    await mkdir(this.dir, { recursive: true });
    const disk = await statfs(this.dir);
    if (disk.bavail * disk.bsize < MIN_FREE_BYTES) throw new AppError('PROVIDER_UNAVAILABLE', undefined, { cause: 'proofs: disk almost full' });
    const file = this.file(deliveryId, kind);
    const temp = `${file}.${crypto.randomUUID()}.tmp`;
    await writeFile(temp, this.cipher.encryptBytes(data), { mode: 0o600 });
    await rename(temp, file);
  }

  async read(deliveryId: string, kind: ProofKind): Promise<Buffer | null> {
    try {
      return this.cipher.decryptBytes(await readFile(this.file(deliveryId, kind)));
    } catch (err) {
      if ((err as NodeJS.ErrnoException).code === 'ENOENT') return null;
      throw err;
    }
  }

  async remove(deliveryId: string, kind: ProofKind) {
    await rm(this.file(deliveryId, kind), { force: true });
  }

  /** Files whose delivery is gone (route or company deleted, personal data expired). Recent ones may still be being saved. */
  async sweep(db: Db, now = Date.now()): Promise<number> {
    const names = await readdir(this.dir).catch(() => [] as string[]);
    let removed = 0;
    for (let i = 0; i < names.length; i += 500) {
      const batch = names.slice(i, i + 500);
      const ids = [...new Set(batch.map((n) => n.split('.')[0]))].filter((id) => /^[0-9a-f-]{36}$/.test(id));
      const kept = new Set(
        ids.length ? (await db.select({ id: deliveryProofs.deliveryId }).from(deliveryProofs).where(inArray(deliveryProofs.deliveryId, ids))).map((r) => r.id) : [],
      );
      for (const name of batch) {
        if (kept.has(name.split('.')[0]) && !name.endsWith('.tmp')) continue;
        const file = path.join(this.dir, name);
        const info = await stat(file).catch(() => null);
        if (!info || now - info.mtimeMs < 3_600_000) continue;
        await rm(file, { force: true });
        removed++;
      }
    }
    return removed;
  }
}
