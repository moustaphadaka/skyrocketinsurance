/**
 * Coffre chiffré sur l'appareil (§8.5 : « IndexedDB chiffrée pour les brouillons et les pièces en attente »).
 *
 * Chaque utilisateur a sa clé AES-GCM 256, générée non exportable et gardée dans IndexedDB : le navigateur ne la
 * rend jamais en clair, ni à une page, ni à quiconque copie la base. Chaque écriture tire un IV aléatoire de
 * 12 octets et lie le contenu à son emplacement par les données associées « utilisateur|type|identifiant » : un
 * enregistrement recopié sous un autre utilisateur ou un autre identifiant ne se déchiffre plus.
 */

const DATABASE = 'skyrocket-offline';
const VERSION = 1;
const KEYS = 'keys';
const RECORDS = 'records';
const BLOBS = 'blobs';
const BY_USER_KIND = 'byUserKind';
const BY_USER = 'byUser';
const IV_BYTES = 12;

export interface VaultEntry<T> {
  id: string;
  value: T;
  /** Date ISO de la dernière écriture. */
  updatedAt: string;
}

export interface Vault {
  readonly userId: string;
  put<T>(kind: string, id: string, value: T): Promise<void>;
  /** La valeur, ou undefined si elle n'existe pas ; rejette si elle ne se déchiffre pas (altérée ou déplacée). */
  get<T>(kind: string, id: string): Promise<T | undefined>;
  /** Les valeurs lisibles de ce type, de la plus ancienne à la plus récente ; un enregistrement illisible est écarté. */
  list<T>(kind: string): Promise<VaultEntry<T>[]>;
  remove(kind: string, id: string): Promise<void>;
  putBlob(id: string, blob: Blob): Promise<void>;
  getBlob(id: string): Promise<Blob | undefined>;
  removeBlob(id: string): Promise<void>;
  /** Efface les données et la clé de cet utilisateur (déconnexion) ; celles des autres restent. */
  erase(): Promise<void>;
}

interface StoredKey {
  userId: string;
  key: CryptoKey;
}

interface StoredRecord {
  userId: string;
  kind: string;
  id: string;
  iv: Uint8Array;
  data: ArrayBuffer;
  updatedAt: string;
}

interface StoredBlob {
  userId: string;
  id: string;
  type: string;
  iv: Uint8Array;
  data: ArrayBuffer;
  updatedAt: string;
}

function done<T>(request: IDBRequest<T>): Promise<T> {
  return new Promise((resolve, reject) => {
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error ?? new Error('IndexedDB'));
  });
}

function committed(transaction: IDBTransaction): Promise<void> {
  return new Promise((resolve, reject) => {
    transaction.oncomplete = () => resolve();
    transaction.onerror = () => reject(transaction.error ?? new Error('IndexedDB'));
    transaction.onabort = () => reject(transaction.error ?? new Error('IndexedDB : transaction annulée'));
  });
}

function openDatabase(factory: IDBFactory): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    const request = factory.open(DATABASE, VERSION);
    request.onupgradeneeded = () => {
      const db = request.result;
      db.createObjectStore(KEYS, { keyPath: 'userId' });
      const records = db.createObjectStore(RECORDS, { keyPath: ['userId', 'kind', 'id'] });
      records.createIndex(BY_USER_KIND, ['userId', 'kind']);
      records.createIndex(BY_USER, 'userId');
      const blobs = db.createObjectStore(BLOBS, { keyPath: ['userId', 'id'] });
      blobs.createIndex(BY_USER, 'userId');
    };
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error ?? new Error('IndexedDB indisponible'));
  });
}

/** Clé de l'utilisateur ; la première ouverture la crée, une seule fois même si deux onglets s'ouvrent ensemble. */
async function userKey(db: IDBDatabase, userId: string): Promise<CryptoKey> {
  const candidate = await crypto.subtle.generateKey({ name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']);
  return new Promise((resolve, reject) => {
    const transaction = db.transaction(KEYS, 'readwrite');
    const store = transaction.objectStore(KEYS);
    let key = candidate;
    const existing = store.get(userId);
    existing.onsuccess = () => {
      const found = existing.result as StoredKey | undefined;
      if (found) {
        key = found.key;
      } else {
        store.add({ userId, key: candidate } satisfies StoredKey);
      }
    };
    transaction.oncomplete = () => resolve(key);
    transaction.onerror = () => reject(transaction.error ?? new Error('IndexedDB'));
  });
}

const encoder = new TextEncoder();

function associated(userId: string, kind: string, id: string): Uint8Array<ArrayBuffer> {
  return encoder.encode(`${userId}|${kind}|${id}`);
}

/** Ouvre le coffre de l'utilisateur (sub du jeton) ; factory est l'IndexedDB du navigateur par défaut. */
export async function openVault(userId: string, factory: IDBFactory | undefined = globalThis.indexedDB): Promise<Vault> {
  if (!factory) {
    throw new Error('IndexedDB est indisponible sur cet appareil.');
  }
  if (userId === '') {
    throw new Error('Le coffre exige un utilisateur.');
  }
  const db = await openDatabase(factory);
  const key = await userKey(db, userId);

  const seal = async (kind: string, id: string, plain: BufferSource) => {
    const iv = crypto.getRandomValues(new Uint8Array(IV_BYTES));
    const data = await crypto.subtle.encrypt({ name: 'AES-GCM', iv, additionalData: associated(userId, kind, id) }, key, plain);
    return { iv, data };
  };
  const open = (kind: string, id: string, iv: Uint8Array, data: ArrayBuffer) =>
    crypto.subtle.decrypt(
      { name: 'AES-GCM', iv: new Uint8Array(iv), additionalData: associated(userId, kind, id) },
      key,
      data,
    );
  const decode = async <T>(record: StoredRecord): Promise<T> =>
    JSON.parse(new TextDecoder().decode(await open(record.kind, record.id, record.iv, record.data))) as T;

  return {
    userId,
    async put(kind, id, value) {
      const { iv, data } = await seal(kind, id, encoder.encode(JSON.stringify(value)));
      const record: StoredRecord = { userId, kind, id, iv, data, updatedAt: new Date().toISOString() };
      await done(db.transaction(RECORDS, 'readwrite').objectStore(RECORDS).put(record));
    },
    async get<T>(kind: string, id: string) {
      const record = (await done(db.transaction(RECORDS).objectStore(RECORDS).get([userId, kind, id]))) as
        | StoredRecord
        | undefined;
      return record ? decode<T>(record) : undefined;
    },
    async list<T>(kind: string) {
      const records = (await done(
        db.transaction(RECORDS).objectStore(RECORDS).index(BY_USER_KIND).getAll([userId, kind]),
      )) as StoredRecord[];
      const entries: VaultEntry<T>[] = [];
      for (const record of records) {
        try {
          entries.push({ id: record.id, value: await decode<T>(record), updatedAt: record.updatedAt });
        } catch {
          // Illisible (altéré ou déplacé) : écarté plutôt que de bloquer toute la liste.
        }
      }
      return entries.sort((a, b) => a.updatedAt.localeCompare(b.updatedAt));
    },
    async remove(kind, id) {
      await done(db.transaction(RECORDS, 'readwrite').objectStore(RECORDS).delete([userId, kind, id]));
    },
    async putBlob(id, blob) {
      const { iv, data } = await seal('blob', id, await blob.arrayBuffer());
      const stored: StoredBlob = { userId, id, type: blob.type, iv, data, updatedAt: new Date().toISOString() };
      await done(db.transaction(BLOBS, 'readwrite').objectStore(BLOBS).put(stored));
    },
    async getBlob(id) {
      const stored = (await done(db.transaction(BLOBS).objectStore(BLOBS).get([userId, id]))) as StoredBlob | undefined;
      if (!stored) {
        return undefined;
      }
      return new Blob([await open('blob', id, stored.iv, stored.data)], { type: stored.type });
    },
    async removeBlob(id) {
      await done(db.transaction(BLOBS, 'readwrite').objectStore(BLOBS).delete([userId, id]));
    },
    async erase() {
      const transaction = db.transaction([KEYS, RECORDS, BLOBS], 'readwrite');
      const finished = committed(transaction);
      const records = transaction.objectStore(RECORDS);
      const blobs = transaction.objectStore(BLOBS);
      const recordKeys = records.index(BY_USER).getAllKeys(userId);
      recordKeys.onsuccess = () => recordKeys.result.forEach((primary) => records.delete(primary));
      const blobKeys = blobs.index(BY_USER).getAllKeys(userId);
      blobKeys.onsuccess = () => blobKeys.result.forEach((primary) => blobs.delete(primary));
      transaction.objectStore(KEYS).delete(userId);
      await finished;
    },
  };
}
