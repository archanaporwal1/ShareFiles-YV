const SHARE_DB_NAME = 'sharefiles_yv_share_target';
const SHARE_STORE_NAME = 'pending_shares';

interface StoredSharedFile {
  name: string;
  type: string;
  lastModified: number;
  buffer: ArrayBuffer;
}

interface PendingSharePayload {
  id: string;
  files: StoredSharedFile[];
  textSnippet: string;
  timestamp: number;
}

function openShareDb(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    const req = indexedDB.open(SHARE_DB_NAME, 1);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains(SHARE_STORE_NAME)) {
        db.createObjectStore(SHARE_STORE_NAME, { keyPath: 'id' });
      }
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
}

export async function consumePendingSharedPayload(): Promise<{ files: File[]; textSnippet: string } | null> {
  const db = await openShareDb();
  const payload = await new Promise<PendingSharePayload | undefined>((resolve, reject) => {
    const tx = db.transaction(SHARE_STORE_NAME, 'readonly');
    const req = tx.objectStore(SHARE_STORE_NAME).get('latest');
    req.onsuccess = () => resolve(req.result as PendingSharePayload | undefined);
    req.onerror = () => reject(req.error);
  });

  if (!payload) return null;

  await new Promise<void>((resolve, reject) => {
    const tx = db.transaction(SHARE_STORE_NAME, 'readwrite');
    tx.objectStore(SHARE_STORE_NAME).delete('latest');
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
  });

  const reconstructedFiles = (payload.files || []).map(
    (entry) => new File([entry.buffer], entry.name, { type: entry.type, lastModified: entry.lastModified })
  );

  return {
    files: reconstructedFiles,
    textSnippet: payload.textSnippet || ''
  };
}
