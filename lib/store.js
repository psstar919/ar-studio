// Projects are saved in this browser (IndexedDB) — free, no server, survives refresh.
// To share a project, export its scene file and upload it to the site's assets folder.
const DB = 'universe3d-webar', STORE = 'projects';

function open() {
  return new Promise((res, rej) => {
    const r = indexedDB.open(DB, 1);
    r.onupgradeneeded = () => r.result.createObjectStore(STORE, { keyPath: 'id' });
    r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error);
  });
}
async function tx(mode, fn) {
  const db = await open();
  return new Promise((res, rej) => {
    const t = db.transaction(STORE, mode), s = t.objectStore(STORE);
    const req = fn(s);
    t.oncomplete = () => res(req.result); t.onerror = () => rej(t.error);
  });
}
export const saveProject = (p) => tx('readwrite', (s) => s.put({ ...p, updated: Date.now() }));
export const getProject = (id) => tx('readonly', (s) => s.get(id));
export const deleteProject = (id) => tx('readwrite', (s) => s.delete(id));
export const listProjects = async () => (await tx('readonly', (s) => s.getAll())).sort((a, b) => b.updated - a.updated);
