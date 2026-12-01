// Runs only in a disposable frame at the retired app origin, never in the app HTML.
(async () => {
  const jobs = [];
  try { localStorage.clear(); sessionStorage.clear(); } catch (_) {}
  // Local apps are served only at /index.html; remove every cookie visible there.
  for (const cookie of document.cookie.split(';')) {
    const name = cookie.split('=')[0].trim(); if (!name) continue;
    for (const path of ['/', '/index.html']) {
      for (const domain of ['', '; Domain='+location.hostname]) {
        document.cookie = name+'=; Max-Age=0; Path='+path+domain+'; Secure; SameSite=None';
      }
    }
  }
  if (navigator.serviceWorker) jobs.push(navigator.serviceWorker.getRegistrations().then(items=>Promise.all(items.map(item=>item.unregister()))));
  if (typeof caches !== 'undefined') jobs.push(caches.keys().then(keys=>Promise.all(keys.map(key=>caches.delete(key)))));
  if (typeof indexedDB !== 'undefined' && indexedDB.databases) {
    jobs.push(indexedDB.databases().then(items=>Promise.all(items.filter(item=>item.name).map(item=>new Promise(resolve=>{
      const request=indexedDB.deleteDatabase(item.name);
      request.onsuccess=request.onerror=request.onblocked=resolve;
    })))));
  }
  await Promise.allSettled(jobs);
  Cleanup.postMessage('done');
})();
