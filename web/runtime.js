(() => {
  const client=typeof crypto!=='undefined' && crypto.randomUUID ? crypto.randomUUID() : Date.now()+'-'+Math.random();
  const epoch=window.__barrenboxEpoch ?? 1;
  const pending=new Map(),watches=new Map();let sequence=0;
  function errorOf(value){const error=new Error(typeof value==='string'?value:value?.message||'Operation failed');error.name=value?.name||'Error';return error;}
  function post(id,method,args){parent.postMessage({barrenbox:true,id,method,args,client,epoch},'*');}
  function call(method,args={}){return new Promise((resolve,reject)=>{const id=++sequence;pending.set(id,{resolve,reject});post(id,method,args);});}
  function handle(value){const id=typeof value==='string'?value:value?.id;if(typeof id!=='string'||!id)throw new TypeError('Expected a file or folder handle');return id;}
  function report(error,options={}){
    return call('errorsReport',{name:String(error?.name||'Error'),message:String(error?.message??error??'Unknown error'),stack:String(error?.stack||''),source:String(options.source||'app'),show:!!options.show});
  }
  addEventListener('message',event=>{
    if(event.source!==parent || event.data?.client!==client)return;
    const data=event.data;
    if(data.barrenboxSamples){
      const watch=watches.get(data.watchId);if(!watch)return;
      if(data.error){watches.delete(data.watchId);const error=errorOf(data.error);if(watch.onError)watch.onError(error);else report(error,{source:'sensor'}).catch(()=>{});return;}
      for(const sample of data.samples||[])try{watch.callback(sample);}catch(error){report(error,{source:'sensor callback'}).catch(()=>{});}
      return;
    }
    if(!data.barrenboxReply)return;
    const item=pending.get(data.id);if(!item)return;pending.delete(data.id);
    data.error?item.reject(errorOf(data.error)):item.resolve(data.result);
  });
  const documents=Object.freeze({
    openFile:(options={})=>call('documentsOpen',options),
    saveFile:(options={})=>call('documentsSave',options),
    openFolder:()=>call('documentsFolder'),
    grants:()=>call('documentsGrants'),
    readText:file=>call('documentsRead',{handle:handle(file),encoding:'utf8'}),
    writeText:(file,text)=>call('documentsWrite',{handle:handle(file),data:String(text),encoding:'utf8'}),
    readBase64:file=>call('documentsRead',{handle:handle(file),encoding:'base64'}),
    writeBase64:(file,data)=>call('documentsWrite',{handle:handle(file),data,encoding:'base64'}),
    list:folder=>call('documentsList',{handle:handle(folder)}),
    createFile:(folder,name,mimeType='text/plain')=>call('documentsCreateFile',{handle:handle(folder),name,mimeType}),
    createDirectory:(folder,name)=>call('documentsCreateDirectory',{handle:handle(folder),name}),
    remove:file=>call('documentsRemove',{handle:handle(file)}),
    revoke:file=>call('documentsRevoke',{handle:handle(file)})
  });
  const sensors=Object.freeze({
    list:()=>call('sensorList'),
    async watch(sensor,options,callback,onError){
      if(typeof options==='function'){onError=callback;callback=options;options={};}
      options=options||{};
      if(typeof callback!=='function')throw new TypeError('A sensor callback is required');
      const id=await call('sensorWatch',{sensor,rateHz:options.rateHz??50});
      watches.set(id,{callback,onError:onError||options.onError});
      return Object.freeze({id,async stop(){watches.delete(id);return call('sensorStop',{watchId:id});}});
    },
    async stopAll(){watches.clear();return call('sensorStopAll');}
  });
  window.barrenbox=Object.freeze({
    files:Object.freeze({write:(name,text)=>call('write',{name,text}),read:name=>call('read',{name}),list:()=>call('files'),remove:name=>call('delete',{name})}),
    documents,sensors,
    permissions:Object.freeze({has:name=>call('permissionsHas',{name}),request:name=>call('permissionsRequest',{name})}),
    errors:Object.freeze({report,list:()=>call('errorsList'),clear:()=>call('errorsClear')})
  });
  Object.defineProperty(navigator,'clipboard',{value:Object.freeze({readText:()=>call('clipboardRead'),writeText:text=>call('clipboardWrite',{text:String(text)})})});
  const reportTitle=()=>parent.postMessage({barrenboxTitle:document.title,client,epoch},'*');
  addEventListener('DOMContentLoaded',()=>{reportTitle();new MutationObserver(reportTitle).observe(document.head,{subtree:true,childList:true,characterData:true});});
  addEventListener('error',event=>{report(event.error||event.message,{source:event.filename||'window.error'}).catch(()=>{});});
  addEventListener('unhandledrejection',event=>{report(event.reason,{source:'unhandledrejection'}).catch(()=>{});});
  addEventListener('pagehide',()=>{
    post(0,'runtimeStop',{});watches.clear();
    for(const item of pending.values())item.reject(errorOf({name:'AbortError',message:'The app document was closed'}));pending.clear();
  });
  addEventListener('pageshow',event=>{if(event.persisted){call('runtimeReady').catch(()=>{});reportTitle();}});
  call('runtimeReady').catch(()=>{});
})();
