import { IDBFactory } from 'fake-indexeddb';
import { beforeEach, describe, expect, test } from 'vitest';
import { openVault } from './vault';

interface Draft {
  partyName: string;
  answers: Record<string, string>;
}

const draft: Draft = { partyName: 'Mamadou DIALLO', answers: { usage: 'TAXI-BROUSSE' } };

let factory: IDBFactory;

beforeEach(() => {
  factory = new IDBFactory();
});

/** Ouvre la base brute, sans le coffre, comme le ferait quiconque lit le stockage du téléphone. */
async function raw(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    const request = factory.open('skyrocket-offline');
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error);
  });
}

async function all(db: IDBDatabase, store: string): Promise<unknown[]> {
  return new Promise((resolve, reject) => {
    const request = db.transaction(store).objectStore(store).getAll();
    request.onsuccess = () => resolve(request.result as unknown[]);
    request.onerror = () => reject(request.error);
  });
}

async function put(db: IDBDatabase, store: string, value: unknown): Promise<void> {
  return new Promise((resolve, reject) => {
    const tx = db.transaction(store, 'readwrite');
    tx.objectStore(store).put(value);
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
  });
}

/** Tout le contenu stocké, octets compris, en une chaîne où chercher un texte en clair. */
function dump(values: unknown[]): string {
  const parts: string[] = [];
  const visit = (value: unknown) => {
    if (value instanceof ArrayBuffer) {
      parts.push(new TextDecoder('latin1').decode(value));
    } else if (ArrayBuffer.isView(value)) {
      parts.push(new TextDecoder('latin1').decode(value as Uint8Array));
    } else if (typeof value === 'string') {
      parts.push(value);
    } else if (value && typeof value === 'object') {
      Object.values(value).forEach(visit);
    }
  };
  values.forEach(visit);
  return parts.join('\n');
}

describe('coffre chiffré', () => {
  test('un_brouillon_se_relit_apres_reouverture', async () => {
    const vault = await openVault('agent-1', factory);
    await vault.put('draft', 'b1', draft);

    const reopened = await openVault('agent-1', factory);
    expect(await reopened.get<Draft>('draft', 'b1')).toEqual(draft);
    const listed = await reopened.list<Draft>('draft');
    expect(listed.map(({ id, value }) => ({ id, value }))).toEqual([{ id: 'b1', value: draft }]);
    expect(Date.parse(listed[0]!.updatedAt)).not.toBeNaN();
    expect(await reopened.get('draft', 'inconnu')).toBeUndefined();
  });

  test('rien_n_est_lisible_en_clair_dans_indexeddb', async () => {
    const vault = await openVault('agent-1', factory);
    await vault.put('draft', 'b1', draft);
    await vault.putBlob('p1', new Blob([new TextEncoder().encode('SPECIMEN-OCTETS-PASSEPORT')], { type: 'image/jpeg' }));

    const db = await raw();
    const stored = dump([...(await all(db, 'records')), ...(await all(db, 'blobs'))]);
    db.close();
    expect(stored).not.toContain('DIALLO');
    expect(stored).not.toContain('TAXI-BROUSSE');
    expect(stored).not.toContain('SPECIMEN-OCTETS');
  });

  test('la_cle_n_est_pas_exportable', async () => {
    await openVault('agent-1', factory);

    const db = await raw();
    const keys = (await all(db, 'keys')) as { userId: string; key: CryptoKey }[];
    db.close();
    expect(keys).toHaveLength(1);
    expect(keys[0]!.key.extractable).toBe(false);
    await expect(crypto.subtle.exportKey('raw', keys[0]!.key)).rejects.toThrow();
  });

  test('un_autre_utilisateur_ne_lit_pas_les_brouillons', async () => {
    const first = await openVault('agent-1', factory);
    await first.put('draft', 'b1', draft);
    await first.putBlob('p1', new Blob(['photo'], { type: 'image/jpeg' }));

    const second = await openVault('agent-2', factory);
    expect(await second.list('draft')).toEqual([]);
    expect(await second.get('draft', 'b1')).toBeUndefined();
    expect(await second.getBlob('p1')).toBeUndefined();

    // L'enregistrement du premier, recopié sous le nom du second, ne se déchiffre pas avec la clé du second.
    const db = await raw();
    const [record] = (await all(db, 'records')) as Record<string, unknown>[];
    await put(db, 'records', { ...record, userId: 'agent-2' });
    db.close();
    await expect(second.get('draft', 'b1')).rejects.toThrow();
    expect(await second.list('draft')).toEqual([]);
  });

  test('un_enregistrement_deplace_ne_se_dechiffre_pas', async () => {
    const vault = await openVault('agent-1', factory);
    await vault.put('draft', 'b1', draft);

    const db = await raw();
    const [record] = (await all(db, 'records')) as Record<string, unknown>[];
    await put(db, 'records', { ...record, id: 'b2' });
    await put(db, 'records', { ...record, kind: 'sent' });
    db.close();
    await expect(vault.get('draft', 'b2')).rejects.toThrow();
    await expect(vault.get('sent', 'b1')).rejects.toThrow();
    expect((await vault.list('draft')).map(({ id }) => id)).toEqual(['b1']);
  });

  test('une_piece_se_relit_a_l_octet_pres', async () => {
    const bytes = new Uint8Array(4096).map((_, index) => (index * 31) % 256);
    const vault = await openVault('agent-1', factory);
    await vault.putBlob('p1', new Blob([bytes], { type: 'image/jpeg' }));

    const blob = await (await openVault('agent-1', factory)).getBlob('p1');
    expect(blob?.type).toBe('image/jpeg');
    expect(new Uint8Array(await blob!.arrayBuffer())).toEqual(bytes);

    await vault.removeBlob('p1');
    expect(await vault.getBlob('p1')).toBeUndefined();
  });

  test('effacer_supprime_donnees_et_cle', async () => {
    const vault = await openVault('agent-1', factory);
    await vault.put('draft', 'b1', draft);
    await vault.put('draft', 'b2', draft);
    await vault.remove('draft', 'b2');
    expect((await vault.list('draft')).map(({ id }) => id)).toEqual(['b1']);
    await vault.putBlob('p1', new Blob(['photo']));
    const other = await openVault('agent-2', factory);
    await other.put('draft', 'x', draft);

    await vault.erase();

    const db = await raw();
    const records = (await all(db, 'records')) as { userId: string }[];
    const blobs = await all(db, 'blobs');
    const keys = (await all(db, 'keys')) as { userId: string }[];
    db.close();
    expect(records.map(({ userId }) => userId)).toEqual(['agent-2']);
    expect(blobs).toEqual([]);
    expect(keys.map(({ userId }) => userId)).toEqual(['agent-2']);
    expect(await other.get('draft', 'x')).toEqual(draft);
  });
});
