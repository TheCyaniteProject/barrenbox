(() => {
  const pending = new Map(); let sequence = 0;
  function call(method, args = {}) {
    return new Promise((resolve, reject) => {
      const id = ++sequence;
      const timer = setTimeout(() => { pending.delete(id); reject(new Error('Host request timed out')); }, 30000);
      pending.set(id, {resolve, reject, timer});
      parent.postMessage({barrenbox: true, id, method, args}, '*');
    });
  }
  addEventListener('message', event => {
    if (event.source !== parent || !event.data?.barrenboxReply) return;
    const item = pending.get(event.data.id); if (!item) return;
    clearTimeout(item.timer); pending.delete(event.data.id);
    event.data.error ? item.reject(new Error(event.data.error)) : item.resolve(event.data.result);
  });
  window.barrenbox = Object.freeze({
    files: Object.freeze({write:(name,text)=>call('write',{name,text}), read:name=>call('read',{name}), list:()=>call('files'), remove:name=>call('delete',{name})})
  });
  Object.defineProperty(navigator, 'clipboard', {value: Object.freeze({
    readText: () => call('clipboardRead'),
    writeText: text => call('clipboardWrite', {text: String(text)})
  })});
  const reportTitle = () => parent.postMessage({barrenboxTitle: document.title}, '*');
  addEventListener('DOMContentLoaded', () => { reportTitle(); new MutationObserver(reportTitle).observe(document.head, {subtree:true,childList:true,characterData:true}); });
})();
