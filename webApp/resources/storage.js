'use strict';
let databasePromise;
function openDatabase() {
  if (databasePromise) return databasePromise;
  databasePromise = new Promise((resolve, reject) => {
    const request = indexedDB.open('stash', 11);
    let blocked = false;
    request.onupgradeneeded = event => {
      if (event.oldVersion < 1) {
        request.result.createObjectStore('items', { keyPath: 'id' });
        request.result.createObjectStore('outbox', { keyPath: 'id' });
      }
      if (event.oldVersion < 2) {
        const mutations = request.result.createObjectStore('favoriteMutations', { keyPath: 'sequence', autoIncrement: true });
        mutations.createIndex('id', 'id', { unique: true });
      }
      if (event.oldVersion < 3) {
        const mutations = request.result.createObjectStore('readLaterMutations', { keyPath: 'sequence', autoIncrement: true });
        mutations.createIndex('id', 'id', { unique: true });
      }
      if (event.oldVersion < 4) {
        const mutations = request.result.createObjectStore('archivedMutations', { keyPath: 'sequence', autoIncrement: true });
        mutations.createIndex('id', 'id', { unique: true });
      }
      if (event.oldVersion < 5) {
        const mutations = request.result.createObjectStore('trashedMutations', { keyPath: 'sequence', autoIncrement: true });
        mutations.createIndex('id', 'id', { unique: true });
      }
      if (event.oldVersion < 6) {
        request.result.createObjectStore('collections', {keyPath: 'id'});
        const mutations = request.result.createObjectStore('collectionMutations', {keyPath: 'sequence', autoIncrement: true});
        mutations.createIndex('id', 'id', {unique: true});
      }
      if (event.oldVersion < 7) {
        const deletions = request.result.createObjectStore('collectionDeletions', {keyPath: 'sequence', autoIncrement: true});
        deletions.createIndex('id', 'id', {unique: true});
        deletions.createIndex('collectionId', 'collectionId', {unique: true});
      }
      if (event.oldVersion < 8) {
        const renames = request.result.createObjectStore('collectionRenames', {keyPath: 'sequence', autoIncrement: true});
        renames.createIndex('id', 'id', {unique: true});
      }
      if (event.oldVersion < 9) {
        request.result.createObjectStore('tags', {keyPath:'id'});
        const mutations = request.result.createObjectStore('tagMutations', {keyPath:'sequence', autoIncrement:true});
        mutations.createIndex('id', 'id', {unique:true});
      }
      if (event.oldVersion < 10) {
        const renames = request.result.createObjectStore('tagRenames', {keyPath:'sequence', autoIncrement:true});
        renames.createIndex('id', 'id', {unique:true});
      }
      if (event.oldVersion < 11) {
        const deletions = request.result.createObjectStore('tagDeletions', {keyPath:'sequence', autoIncrement:true});
        deletions.createIndex('id', 'id', {unique:true});
        deletions.createIndex('profileTag', ['profile', 'tagId'], {unique:true});
      }
    };
    request.onsuccess = () => {
      if (blocked) { request.result.close(); return; }
      request.result.onversionchange = () => { request.result.close(); databasePromise = undefined; };
      resolve(request.result);
    };
    request.onerror = () => reject(request.error);
    request.onblocked = () => { blocked = true; reject(new Error('Close other Stash tabs and retry.')); };
  }).catch(error => { databasePromise = undefined; throw error; });
  return databasePromise;
}

globalThis.stashCapture = async (id, text, kind, createdAt, profile) => {
  const db = await openDatabase();
  return new Promise((resolve, reject) => {
    const unsupported = () => {
      const error = new Error('Strict transaction durability is unavailable in this browser.');
      error.name = 'CaptureDurabilityUnavailable';
      return error;
    };
    let tx;
    try { tx = db.transaction(['items', 'outbox'], 'readwrite', {durability: 'strict'}); }
    catch (error) { reject(error instanceof TypeError ? unsupported() : error); return; }
    // Older browsers may ignore the options argument. Do not acknowledge a weaker write.
    if (tx.durability !== 'strict') {
      tx.abort();
      reject(unsupported());
      return;
    }
    const items = tx.objectStore('items');
    const request = items.get(id);
    let conflict = false;
    request.onsuccess = () => {
      const previous = request.result;
      if (previous) {
        if (previous.text !== text || previous.kind !== kind || previous.createdAt !== createdAt || previous.profile !== profile) {
          conflict = true;
          tx.abort();
        }
      } else {
        items.add({ id, text, kind, createdAt, profile });
        tx.objectStore('outbox').add({ id, itemId: id, profile });
      }
    };
    tx.oncomplete = () => resolve();
    tx.onabort = () => {
      if (conflict) {
        const error = new Error('This capture ID already belongs to different content.');
        error.name = 'CaptureConflict';
        reject(error);
      } else reject(tx.error || new Error('Save was aborted.'));
    };
    tx.onerror = () => {};
  });
};

globalThis.stashSetFavorite = async (itemId, favorite, mutationId) => {
  const db = await openDatabase();
  return new Promise((resolve, reject) => {
    let tx;
    try { tx = db.transaction(['items', 'favoriteMutations'], 'readwrite', {durability: 'strict'}); }
    catch (error) { reject(error); return; }
    if (tx.durability !== 'strict') { tx.abort(); reject(new Error('Strict durability unavailable.')); return; }
    const items = tx.objectStore('items');
    const mutations = tx.objectStore('favoriteMutations');
    let failure;
    const previous = mutations.index('id').get(mutationId);
    previous.onsuccess = () => {
      if (previous.result) {
        const m = previous.result;
        if (m.itemId !== itemId || m.profile !== 'local' || m.favorite !== favorite) { failure = new Error('Mutation ID conflict.'); tx.abort(); }
        return;
      }
      const itemRequest = items.get(itemId);
      itemRequest.onsuccess = () => {
        const item = itemRequest.result;
        if (!item || item.profile !== 'local') { failure = new Error('Item not found.'); tx.abort(); return; }
        item.favorite = favorite;
        items.put(item);
        mutations.add({id: mutationId, itemId, profile: 'local', favorite});
      };
    };
    tx.oncomplete = () => resolve();
    tx.onabort = () => reject(failure || tx.error || new Error('Save was aborted.'));
    tx.onerror = () => {};
  });
};

globalThis.stashSetReadLater = async (itemId, readLater, mutationId) => {
  const db = await openDatabase();
  return new Promise((resolve, reject) => {
    let tx;
    try { tx = db.transaction(['items', 'readLaterMutations'], 'readwrite', {durability: 'strict'}); }
    catch (error) { reject(error); return; }
    if (tx.durability !== 'strict') { tx.abort(); reject(new Error('Strict durability unavailable.')); return; }
    const items = tx.objectStore('items');
    const mutations = tx.objectStore('readLaterMutations');
    let failure;
    const previous = mutations.index('id').get(mutationId);
    previous.onsuccess = () => {
      if (previous.result) {
        const m = previous.result;
        if (m.itemId !== itemId || m.profile !== 'local' || m.readLater !== readLater) { failure = new Error('Mutation ID conflict.'); tx.abort(); }
        return;
      }
      const itemRequest = items.get(itemId);
      itemRequest.onsuccess = () => {
        const item = itemRequest.result;
        if (!item || item.profile !== 'local') { failure = new Error('Item not found.'); tx.abort(); return; }
        item.readLater = readLater;
        items.put(item);
        mutations.add({id: mutationId, itemId, profile: 'local', readLater});
      };
    };
    tx.oncomplete = () => resolve();
    tx.onabort = () => reject(failure || tx.error || new Error('Save was aborted.'));
    tx.onerror = () => {};
  });
};

globalThis.stashSetArchived = async (itemId, archived, mutationId) => {
  const db = await openDatabase();
  return new Promise((resolve, reject) => {
    let tx;
    try { tx = db.transaction(['items', 'archivedMutations'], 'readwrite', {durability: 'strict'}); }
    catch (error) { reject(error); return; }
    if (tx.durability !== 'strict') { tx.abort(); reject(new Error('Strict durability unavailable.')); return; }
    const items = tx.objectStore('items');
    const mutations = tx.objectStore('archivedMutations');
    let failure;
    const previous = mutations.index('id').get(mutationId);
    previous.onsuccess = () => {
      if (previous.result) {
        const m = previous.result;
        if (m.itemId !== itemId || m.profile !== 'local' || m.archived !== archived) { failure = new Error('Mutation ID conflict.'); tx.abort(); }
        return;
      }
      const itemRequest = items.get(itemId);
      itemRequest.onsuccess = () => {
        const item = itemRequest.result;
        if (!item || item.profile !== 'local') { failure = new Error('Item not found.'); tx.abort(); return; }
        item.archived = archived;
        items.put(item);
        mutations.add({id: mutationId, itemId, profile: 'local', archived});
      };
    };
    tx.oncomplete = () => resolve();
    tx.onabort = () => reject(failure || tx.error || new Error('Save was aborted.'));
    tx.onerror = () => {};
  });
};

globalThis.stashSetTrashed = async (itemId, trashed, mutationId) => {
  const db = await openDatabase();
  return new Promise((resolve, reject) => {
    let tx;
    try { tx = db.transaction(['items', 'trashedMutations'], 'readwrite', {durability: 'strict'}); }
    catch (error) { reject(error); return; }
    if (tx.durability !== 'strict') { tx.abort(); reject(new Error('Strict durability unavailable.')); return; }
    const items = tx.objectStore('items');
    const mutations = tx.objectStore('trashedMutations');
    let failure;
    const previous = mutations.index('id').get(mutationId);
    previous.onsuccess = () => {
      if (previous.result) {
        const m = previous.result;
        if (m.itemId !== itemId || m.profile !== 'local' || m.trashed !== trashed) { failure = new Error('Mutation ID conflict.'); tx.abort(); }
        return;
      }
      const itemRequest = items.get(itemId);
      itemRequest.onsuccess = () => {
        const item = itemRequest.result;
        if (!item || item.profile !== 'local') { failure = new Error('Item not found.'); tx.abort(); return; }
        item.trashed = trashed;
        items.put(item);
        mutations.add({id: mutationId, itemId, profile: 'local', trashed});
      };
    };
    tx.oncomplete = () => resolve();
    tx.onabort = () => reject(failure || tx.error || new Error('Save was aborted.'));
    tx.onerror = () => {};
  });
};

globalThis.stashCreateCollection = async (id, name) => {
  if (!name.trim()) throw new Error('Enter a collection name.');
  const db = await openDatabase();
  return new Promise((resolve, reject) => {
    let tx;
    try { tx = db.transaction(['collections'], 'readwrite', {durability:'strict'}); }
    catch (error) { reject(error); return; }
    if (tx.durability !== 'strict') { tx.abort(); reject(new Error('Strict durability unavailable.')); return; }
    let failure;
    const store = tx.objectStore('collections');
    const request = store.get(id);
    request.onsuccess = () => {
      if (request.result) {
        if (request.result.name !== name || request.result.profile !== 'local') { failure = new Error('Collection ID conflict.'); tx.abort(); }
      } else store.add({id, name, profile:'local'});
    };
    tx.oncomplete = () => resolve();
    tx.onabort = () => reject(failure || tx.error || new Error('Save was aborted.'));
    tx.onerror = () => {};
  });
};
globalThis.stashCreateTag = async (id, name) => {
  if (!name.trim()) throw new Error('Enter a tag name.');
  const db = await openDatabase();
  return new Promise((resolve, reject) => {
    let tx;
    try { tx = db.transaction('tags', 'readwrite', {durability:'strict'}); } catch (error) { reject(error); return; }
    if (tx.durability !== 'strict') { tx.abort(); reject(new Error('Strict durability unavailable.')); return; }
    let failure;
    const store = tx.objectStore('tags'), previous = store.get(id);
    previous.onsuccess = () => {
      if (previous.result) {
        if (previous.result.name !== name || previous.result.profile !== 'local') { failure = new Error('Tag ID conflict.'); tx.abort(); }
      } else store.add({id, name, profile:'local'});
    };
    tx.oncomplete = () => resolve();
    tx.onabort = () => reject(failure || tx.error || new Error('Save was aborted.'));
    tx.onerror = () => {};
  });
};
globalThis.stashDeleteTag = async (id, mutationId) => {
  const db = await openDatabase();
  return new Promise((resolve, reject) => {
    let tx;
    try { tx = db.transaction(['tags', 'tagDeletions'], 'readwrite', {durability:'strict'}); } catch (error) { reject(error); return; }
    if (tx.durability !== 'strict') { tx.abort(); reject(new Error('Strict durability unavailable.')); return; }
    let failure;
    const deletions = tx.objectStore('tagDeletions'), previous = deletions.index('id').get(mutationId);
    previous.onsuccess = () => {
      if (previous.result) {
        if (previous.result.tagId !== id || previous.result.profile !== 'local') { failure = new Error('Mutation ID conflict.'); tx.abort(); }
        return;
      }
      const tag = tx.objectStore('tags').get(id), deleted = deletions.index('profileTag').get(['local', id]);
      deleted.onsuccess = () => {
        if (!tag.result || tag.result.profile !== 'local' || deleted.result) { failure = new Error('Tag not found.'); tx.abort(); return; }
        deletions.add({id:mutationId, tagId:id, profile:'local'});
      };
    };
    tx.oncomplete = () => resolve();
    tx.onabort = () => reject(failure || tx.error || new Error('Delete was aborted.'));
    tx.onerror = () => {};
  });
};
globalThis.stashRenameTag = async (id, name, mutationId) => {
  if (!name.trim()) throw new Error('Enter a tag name.');
  const db = await openDatabase();
  return new Promise((resolve, reject) => {
    let tx;
    try { tx = db.transaction(['tags', 'tagRenames', 'tagDeletions'], 'readwrite', {durability:'strict'}); } catch (error) { reject(error); return; }
    if (tx.durability !== 'strict') { tx.abort(); reject(new Error('Strict durability unavailable.')); return; }
    let failure;
    const renames = tx.objectStore('tagRenames'), previous = renames.index('id').get(mutationId);
    previous.onsuccess = () => {
      if (previous.result) {
        const r = previous.result;
        if (r.tagId !== id || r.name !== name || r.profile !== 'local') { failure = new Error('Mutation ID conflict.'); tx.abort(); }
        return;
      }
      const tag = tx.objectStore('tags').get(id), deleted = tx.objectStore('tagDeletions').index('profileTag').get(['local', id]);
      deleted.onsuccess = () => {
        if (!tag.result || tag.result.profile !== 'local' || deleted.result) { failure = new Error('Tag not found.'); tx.abort(); return; }
        renames.add({id:mutationId, tagId:id, profile:'local', name});
      };
    };
    tx.oncomplete = () => resolve();
    tx.onabort = () => reject(failure || tx.error || new Error('Rename was aborted.'));
    tx.onerror = () => {};
  });
};
globalThis.stashSetTag = async (itemId, tagId, present, mutationId) => {
  const db = await openDatabase();
  return new Promise((resolve, reject) => {
    let tx;
    try { tx = db.transaction(['items', 'tags', 'tagMutations', 'tagDeletions'], 'readwrite', {durability:'strict'}); } catch (error) { reject(error); return; }
    if (tx.durability !== 'strict') { tx.abort(); reject(new Error('Strict durability unavailable.')); return; }
    let failure;
    const mutations = tx.objectStore('tagMutations'), previous = mutations.index('id').get(mutationId);
    previous.onsuccess = () => {
      if (previous.result) {
        const m = previous.result;
        if (m.itemId !== itemId || m.tagId !== tagId || m.present !== present || m.profile !== 'local') { failure = new Error('Mutation ID conflict.'); tx.abort(); }
        return;
      }
      const item = tx.objectStore('items').get(itemId), tag = tx.objectStore('tags').get(tagId), deleted = tx.objectStore('tagDeletions').index('profileTag').get(['local', tagId]);
      deleted.onsuccess = () => {
        if (!item.result || item.result.profile !== 'local' || !tag.result || tag.result.profile !== 'local' || deleted.result) { failure = new Error('Item or tag not found.'); tx.abort(); return; }
        mutations.add({id:mutationId, itemId, tagId, profile:'local', present});
      };
    };
    tx.oncomplete = () => resolve();
    tx.onabort = () => reject(failure || tx.error || new Error('Save was aborted.'));
    tx.onerror = () => {};
  });
};
globalThis.stashRenameCollection = async (collectionId, name, mutationId) => {
  if (!name.trim()) throw new Error('Enter a collection name.');
  const db = await openDatabase();
  return new Promise((resolve, reject) => {
    let tx;
    try { tx = db.transaction(['collections', 'collectionDeletions', 'collectionRenames'], 'readwrite', {durability:'strict'}); }
    catch (error) { reject(error); return; }
    if (tx.durability !== 'strict') { tx.abort(); reject(new Error('Strict durability unavailable.')); return; }
    const renames = tx.objectStore('collectionRenames');
    let failure;
    const previous = renames.index('id').get(mutationId);
    previous.onsuccess = () => {
      if (previous.result) {
        if (previous.result.collectionId !== collectionId || previous.result.name !== name || previous.result.profile !== 'local') { failure = new Error('Mutation ID conflict.'); tx.abort(); }
        return;
      }
      const collection = tx.objectStore('collections').get(collectionId);
      collection.onsuccess = () => {
        if (!collection.result || collection.result.profile !== 'local') { failure = new Error('Collection not found.'); tx.abort(); return; }
        const deleted = tx.objectStore('collectionDeletions').index('collectionId').get(collectionId);
        deleted.onsuccess = () => {
          if (deleted.result) { failure = new Error('Collection not found.'); tx.abort(); return; }
          renames.add({id:mutationId, collectionId, profile:'local', name});
        };
      };
    };
    tx.oncomplete = () => resolve();
    tx.onabort = () => reject(failure || tx.error || new Error('Save was aborted.'));
    tx.onerror = () => {};
  });
};
globalThis.stashDeleteCollection = async (collectionId, mutationId) => {
  const db = await openDatabase();
  return new Promise((resolve, reject) => {
    let tx;
    try { tx = db.transaction(['items', 'collections', 'collectionDeletions'], 'readwrite', {durability:'strict'}); }
    catch (error) { reject(error); return; }
    if (tx.durability !== 'strict') { tx.abort(); reject(new Error('Strict durability unavailable.')); return; }
    const deletions = tx.objectStore('collectionDeletions');
    let failure;
    const previous = deletions.index('id').get(mutationId);
    previous.onsuccess = () => {
      if (previous.result) {
        if (previous.result.collectionId !== collectionId || previous.result.profile !== 'local') { failure = new Error('Mutation ID conflict.'); tx.abort(); }
        return;
      }
      const collection = tx.objectStore('collections').get(collectionId);
      collection.onsuccess = () => {
        if (!collection.result || collection.result.profile !== 'local') { failure = new Error('Collection not found.'); tx.abort(); return; }
        const deleted = deletions.index('collectionId').get(collectionId);
        deleted.onsuccess = () => {
          if (deleted.result) { failure = new Error('Collection not found.'); tx.abort(); return; }
          deletions.add({id:mutationId, collectionId, profile:'local'});
          const cursor = tx.objectStore('items').openCursor();
          cursor.onsuccess = () => {
            const row = cursor.result;
            if (!row) return;
            if (row.value.profile === 'local' && row.value.collectionId === collectionId) { const item = row.value; item.collectionId = null; row.update(item); }
            row.continue();
          };
        };
      };
    };
    tx.oncomplete = () => resolve();
    tx.onabort = () => reject(failure || tx.error || new Error('Save was aborted.'));
    tx.onerror = () => {};
  });
};
globalThis.stashSetCollection = async (itemId, collectionId, mutationId) => {
  const db = await openDatabase();
  return new Promise((resolve, reject) => {
    let tx;
    try { tx = db.transaction(['items', 'collections', 'collectionMutations', 'collectionDeletions'], 'readwrite', {durability:'strict'}); }
    catch (error) { reject(error); return; }
    if (tx.durability !== 'strict') { tx.abort(); reject(new Error('Strict durability unavailable.')); return; }
    const items = tx.objectStore('items'), collections = tx.objectStore('collections'), mutations = tx.objectStore('collectionMutations');
    let failure;
    const previous = mutations.index('id').get(mutationId);
    previous.onsuccess = () => {
      if (previous.result) {
        const m = previous.result;
        if (m.itemId !== itemId || m.collectionId !== collectionId || m.profile !== 'local') { failure = new Error('Mutation ID conflict.'); tx.abort(); }
        return;
      }
      const item = items.get(itemId);
      item.onsuccess = () => {
        if (!item.result || item.result.profile !== 'local') { failure = new Error('Item not found.'); tx.abort(); return; }
        const save = () => { item.result.collectionId = collectionId; items.put(item.result); mutations.add({id:mutationId, itemId, collectionId, profile:'local'}); };
        if (collectionId === null) { save(); return; }
        const collection = collections.get(collectionId);
        collection.onsuccess = () => {
          if (!collection.result || collection.result.profile !== 'local') { failure = new Error('Collection not found.'); tx.abort(); return; }
          const deleted = tx.objectStore('collectionDeletions').index('collectionId').get(collectionId);
          deleted.onsuccess = () => { if (deleted.result) { failure = new Error('Collection not found.'); tx.abort(); } else save(); };
        };
      };
    };
    tx.oncomplete = () => resolve();
    tx.onabort = () => reject(failure || tx.error || new Error('Save was aborted.'));
    tx.onerror = () => {};
  });
};
// Encode UTF-16 code units so even unpaired surrogates round-trip unchanged.
const encode = value => Array.from({length: value.length}, (_, i) => value.charCodeAt(i).toString(16).padStart(4, '0')).join('');
globalThis.stashItems = async () => {
  const db = await openDatabase();
  return new Promise((resolve, reject) => {
    const tx = db.transaction('items', 'readonly');
    const request = tx.objectStore('items').getAll();
    tx.oncomplete = () => resolve(request.result.filter(item => item.profile === 'local')
      .sort((a, b) => b.createdAt - a.createdAt || b.id.localeCompare(a.id))
      .map(item => [encode(item.id), encode(item.text), item.kind, item.createdAt, encode(item.profile), item.favorite ? '1' : '0', item.readLater ? '1' : '0', item.archived ? '1' : '0', item.trashed ? '1' : '0', encode(item.collectionId || '')].join('\t')).join('\n'));
    tx.onabort = () => reject(tx.error || new Error('Read was aborted.'));
  });
};

globalThis.stashTags = async () => {
  const db = await openDatabase();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(['tags', 'tagRenames', 'tagDeletions']), request = tx.objectStore('tags').getAll(), renames = tx.objectStore('tagRenames').getAll(), deletions = tx.objectStore('tagDeletions').getAll();
    tx.oncomplete = () => {
      const latest = new Map();
      for (const r of renames.result) if (r.profile === 'local') latest.set(r.tagId, r.name);
      resolve(request.result.filter(t => t.profile === 'local' && !deletions.result.some(d => d.profile === t.profile && d.tagId === t.id)).map(t => ({...t, name:latest.get(t.id) ?? t.name})).sort((a,b) => a.name.localeCompare(b.name) || a.id.localeCompare(b.id)).map(t => [encode(t.id), encode(t.name)].join('\t')).join('\n'));
    };
    tx.onabort = () => reject(tx.error || new Error('Read was aborted.'));
  });
};
// Mutations are returned in IndexedDB's auto-increment sequence order.
function activeTagIds(mutations, deletions) {
  const deleted = new Set(deletions.filter(d => d.profile === 'local').map(d => d.tagId));
  const latest = new Map();
  for (const mutation of mutations) if (mutation.profile === 'local') {
    if (!latest.has(mutation.itemId)) latest.set(mutation.itemId, new Map());
    latest.get(mutation.itemId).set(mutation.tagId, mutation.present);
  }
  return new Map([...latest].map(([itemId, tags]) => [itemId,
    [...tags].filter(([tagId, present]) => present && !deleted.has(tagId)).map(([tagId]) => tagId)]));
}
globalThis.stashItemTags = async () => {
  const db = await openDatabase();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(['tagMutations', 'tagDeletions']), request = tx.objectStore('tagMutations').getAll(), deletions = tx.objectStore('tagDeletions').getAll();
    tx.oncomplete = () => {
      const rows = [];
      for (const [itemId, tagIds] of activeTagIds(request.result, deletions.result)) {
        for (const tagId of tagIds) rows.push([encode(itemId), encode(tagId)].join('\t'));
      }
      resolve(rows.join('\n'));
    };
    tx.onabort = () => reject(tx.error || new Error('Read was aborted.'));
  });
};
globalThis.stashCollections = async () => {
  const db = await openDatabase();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(['collections', 'collectionDeletions', 'collectionRenames', 'tags', 'tagMutations'], 'readonly');
    const request = tx.objectStore('collections').getAll();
    const deletions = tx.objectStore('collectionDeletions').getAll();
    const renames = tx.objectStore('collectionRenames').getAll();
    tx.oncomplete = () => resolve(request.result.map(c => ({...c, name: renames.result.filter(r => r.collectionId === c.id).at(-1)?.name ?? c.name})).filter(c => c.profile === 'local' && !deletions.result.some(d => d.collectionId === c.id)).sort((a,b) => a.name.localeCompare(b.name) || a.id.localeCompare(b.id)).map(c => [encode(c.id), encode(c.name)].join('\t')).join('\n'));
    tx.onabort = () => reject(tx.error || new Error('Read was aborted.'));
  });
};
globalThis.stashPersist = (ok, fail) => {
  if (!navigator.storage || !navigator.storage.persist) { fail('Persistent storage is unavailable in this browser.'); return; }
  navigator.storage.persist().then(granted => ok(granted ? 'Persistent storage granted.' : 'Persistent storage was not granted; your browser may evict saved items.'), () => fail('Could not request persistent storage.'));
};
// These browser-wide values are estimates for this origin, not a backup guarantee.
globalThis.stashStorageHealth = async report => {
  let persistence = 'unavailable';
  let estimate = 'unavailable';
  try {
    if (navigator.storage && navigator.storage.persisted) {
      persistence = await navigator.storage.persisted() ? 'granted' : 'not granted';
    }
  } catch (_) { /* Report the other value if available. */ }
  try {
    if (navigator.storage && navigator.storage.estimate) {
      const {usage, quota} = await navigator.storage.estimate();
      if (Number.isFinite(usage) && usage >= 0 && Number.isFinite(quota) && quota >= 0) {
        const mib = bytes => (bytes / (1024 * 1024)).toFixed(1);
        estimate = `${mib(usage)} MiB used of approximately ${mib(quota)} MiB`;
      }
    }
  } catch (_) { /* The estimate is optional. */ }
  report(`Persistent storage: ${persistence}. Storage estimate: ${estimate}. Export backups regularly.`);
};
globalThis.stashExport = async () => {
  const db = await openDatabase();
  const tx = db.transaction(['items', 'outbox', 'favoriteMutations', 'readLaterMutations', 'archivedMutations', 'trashedMutations', 'collections', 'collectionMutations', 'collectionDeletions', 'collectionRenames', 'tags', 'tagMutations', 'tagRenames', 'tagDeletions'], 'readonly');
  const items = tx.objectStore('items').getAll();
  const outbox = tx.objectStore('outbox').getAll();
  const favoriteMutations = tx.objectStore('favoriteMutations').getAll();
  const readLaterMutations = tx.objectStore('readLaterMutations').getAll();
  const archivedMutations = tx.objectStore('archivedMutations').getAll();
  const trashedMutations = tx.objectStore('trashedMutations').getAll();
  const collections = tx.objectStore('collections').getAll();
  const collectionMutations = tx.objectStore('collectionMutations').getAll();
  const collectionDeletions = tx.objectStore('collectionDeletions').getAll();
  const collectionRenames = tx.objectStore('collectionRenames').getAll();
  const tags = tx.objectStore('tags').getAll();
  const tagMutations = tx.objectStore('tagMutations').getAll();
  const tagRenames = tx.objectStore('tagRenames').getAll();
  const tagDeletions = tx.objectStore('tagDeletions').getAll();
  return new Promise((resolve, reject) => {
    tx.oncomplete = () => {
      const blob = new Blob([JSON.stringify({version: 11, items: items.result, outbox: outbox.result, favoriteMutations: favoriteMutations.result, readLaterMutations: readLaterMutations.result, archivedMutations: archivedMutations.result, trashedMutations: trashedMutations.result, collections: collections.result, collectionMutations: collectionMutations.result, collectionDeletions: collectionDeletions.result, collectionRenames: collectionRenames.result, tags: tags.result, tagMutations: tagMutations.result, tagRenames: tagRenames.result, tagDeletions: tagDeletions.result}, null, 2)], {type: 'application/json'});
      const url = URL.createObjectURL(blob);
      const link = document.createElement('a'); link.href = url; link.download = 'stash-export.json'; link.click();
      URL.revokeObjectURL(url); resolve();
    };
    tx.onabort = () => reject(tx.error || new Error('Export was aborted.'));
  });
};
// Markdown includes a readable copy and JSON metadata for exact text recovery.
globalThis.stashExportMarkdown = async () => {
  const db = await openDatabase();
  const tx = db.transaction(['items', 'tagMutations', 'tagDeletions'], 'readonly');
  const items = tx.objectStore('items').getAll();
  const mutations = tx.objectStore('tagMutations').getAll();
  const deletions = tx.objectStore('tagDeletions').getAll();
  return new Promise((resolve, reject) => {
    tx.oncomplete = () => {
      try {
        const tags = activeTagIds(mutations.result, deletions.result);
        const sections = items.result.filter(item => item.profile === 'local').map(item => {
          const record = {id: item.id, text: item.text, kind: item.kind, createdAt: item.createdAt,
            favorite: !!item.favorite, readLater: !!item.readLater, archived: !!item.archived, trashed: !!item.trashed, collectionId: item.collectionId || null, tagIds: tags.get(item.id) || []};
          let longest = 2;
          for (const match of item.text.matchAll(/`+/g)) longest = Math.max(longest, match[0].length);
          const fence = '`'.repeat(longest + 1);
          return `## Item\n\n${fence}text\n${item.text}\n${fence}\n\nExact record (JSON):\n\n${fence}json\n${JSON.stringify(record)}\n${fence}\n`;
        });
        const blob = new Blob(['# Stash export\n\n', ...sections], {type: 'text/markdown;charset=utf-8'});
        const url = URL.createObjectURL(blob);
        try {
          const link = document.createElement('a'); link.href = url; link.download = 'stash-export.md'; link.click();
        } finally { URL.revokeObjectURL(url); }
        resolve();
      } catch (error) { reject(error); }
    };
    tx.onabort = () => reject(tx.error || new Error('Export was aborted.'));
  });
};
globalThis.stashOfflineStatus = (ok, fail) => {
  if (!('serviceWorker' in navigator)) { fail('Offline reopening is unavailable in this browser.'); return; }
  const success = () => ok('Offline app ready.');
  const failure = () => fail('Offline app could not be cached. Keep this page open or reconnect.');
  navigator.serviceWorker.register('service-worker.js')
    .then(registration => {
      if (registration.active) { success(); return; }
      const worker = registration.installing || registration.waiting;
      if (!worker) { failure(); return; }
      const checkState = () => {
        if (worker.state === 'activated') { worker.removeEventListener('statechange', checkState); success(); }
        else if (worker.state === 'redundant') { worker.removeEventListener('statechange', checkState); failure(); }
      };
      worker.addEventListener('statechange', checkState);
      checkState();
    }, failure);
};
