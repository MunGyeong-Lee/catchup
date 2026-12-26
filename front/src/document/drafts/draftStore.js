const storeName = 'drafts'
const tabKey = 'catchup-new-document-slot'
const tabSlots = new Map()

// An opener may give its child a copy of sessionStorage. Claim the slot
// exclusively for this page and remember it across reloads.
function claimSlot(storageKey, slot) {
  return new Promise((resolve, reject) => {
    navigator.locks.request(storageKey + ':' + slot, { ifAvailable: true }, lock => {
      resolve(Boolean(lock))
      if (lock) return new Promise(() => {})
    }).catch(reject)
  })
}

async function selectSlot(account) {
  const storageKey = tabKey + ':' + account
  const remembered = sessionStorage.getItem(storageKey)
  // A closed tab leaves its draft behind. Offer an unclaimed copy when
  // entering from a fresh tab, without taking a live editor's slot.
  const keys = await transact(account, 'readonly', store =>
    store.getAllKeys(IDBKeyRange.bound([account, 'new'], [account, 'new;'])))
  const candidates = new Set([remembered, ...keys.map(key => key[1]), 'new'])
  for (const slot of candidates) {
    if (slot && await claimSlot(storageKey, slot)) {
      sessionStorage.setItem(storageKey, slot)
      return slot
    }
  }
  const slot = 'new:' + crypto.randomUUID()
  await claimSlot(storageKey, slot)
  sessionStorage.setItem(storageKey, slot)
  return slot
}

function newDraftSlot(account) {
  if (!tabSlots.has(account)) tabSlots.set(account, selectSlot(account))
  return tabSlots.get(account)
}

function openDraftDatabase() {
  return new Promise((resolve, reject) => {
    const request = indexedDB.open('catchup-document-drafts', 1)
    request.onupgradeneeded = () => request.result.createObjectStore(storeName)
    request.onerror = () => reject(request.error)
    request.onsuccess = () => resolve(request.result)
  })
}

// Validate the logout marker and mutate the draft in the same transaction.
async function transact(account, mode, operation) {
  const database = await openDraftDatabase()
  try {
    return await new Promise((resolve, reject) => {
      const transaction = database.transaction(storeName, mode)
      const store = transaction.objectStore(storeName)
      const marker = store.get(account)
      let result
      marker.onsuccess = () => {
        try {
          result = operation(store, marker.result)
        } catch (error) {
          transaction.abort()
          reject(error)
        }
      }
      transaction.onabort = () => reject(transaction.error)
      transaction.oncomplete = () => resolve(result?.result)
    })
  } finally {
    database.close()
  }
}

export function clearAccountDrafts(accountId) {
  const account = String(accountId)
  return transact(account, 'readwrite', store => {
    store.put(crypto.randomUUID(), account)
    store.delete(IDBKeyRange.bound([account], [account, []]))
  })
}

export function createDraftStore(accountId, documentId) {
  const account = String(accountId)
  let key
  let loginMarker

  function mutate(operation, isCurrent) {
    return transact(account, 'readwrite', (store, marker) => {
      if (!isCurrent()) return
      if (!key || marker !== loginMarker) throw new DOMException('Draft session expired', 'AbortError')
      return operation(store)
    })
  }

  return {
    async read() {
      const slot = documentId == null ? await newDraftSlot(account) : String(documentId)
      return transact(account, 'readonly', (store, marker) => {
        if (!key) {
          key = [account, slot]
          loginMarker = marker
        }
        return store.get(key)
      })
    },
    write: (draft, isCurrent) => mutate(store => store.put(draft, key), isCurrent),
    remove: isCurrent => mutate(store => store.delete(key), isCurrent),
    clearAccount: () => clearAccountDrafts(account),
  }
}
