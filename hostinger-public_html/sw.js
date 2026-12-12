const SHARE_DB_NAME = 'sharefiles_yv_share_target';
const SHARE_STORE_NAME = 'pending_shares';

self.addEventListener('install', (event) => {
  event.waitUntil(self.skipWaiting());
});

self.addEventListener('activate', (event) => {
  event.waitUntil(self.clients.claim());
});

function openShareDb() {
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

async function storePendingShare(payload) {
  const db = await openShareDb();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(SHARE_STORE_NAME, 'readwrite');
    tx.objectStore(SHARE_STORE_NAME).put(payload);
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
  });
}

self.addEventListener('fetch', (event) => {
  const url = new URL(event.request.url);
  if (event.request.method === 'POST' && url.pathname === '/share-target') {
    event.respondWith(
      (async () => {
        try {
          const formData = await event.request.formData();
          const title = String(formData.get('title') || '').trim();
          const text = String(formData.get('text') || '').trim();
          const sharedUrl = String(formData.get('url') || '').trim();
          const rawFiles = formData.getAll('files').filter((item) => item instanceof File && item.size > 0);

          const serializedFiles = await Promise.all(
            rawFiles.map(async (file) => ({
              name: file.name,
              type: file.type || 'application/octet-stream',
              lastModified: file.lastModified || Date.now(),
              buffer: await file.arrayBuffer(),
            }))
          );

          const combinedText = [title, text, sharedUrl].filter(Boolean).join('\n');
          await storePendingShare({
            id: 'latest',
            files: serializedFiles,
            textSnippet: combinedText,
            timestamp: Date.now(),
          });
        } catch (err) {
          console.error('ShareFiles-YV SW share-target error:', err);
        }
        return Response.redirect('/send?shared=true', 303);
      })()
    );
  }
});
