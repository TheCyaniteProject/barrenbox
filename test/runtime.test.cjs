const {test}=require('node:test');const assert=require('node:assert/strict');const vm=require('node:vm');const fs=require('node:fs');
function runtime(){const listeners={},messages=[];const parent={postMessage:(data,origin)=>messages.push({data,origin})};const context={window:{},navigator:{},parent,setTimeout,clearTimeout,addEventListener:(type,fn)=>listeners[type]=fn};vm.runInNewContext(fs.readFileSync('web/runtime.js','utf8'),context);const ready=messages.shift().data;listeners.message({source:parent,data:{barrenboxReply:true,id:ready.id,client:ready.client,result:true}});return {...context,listeners,messages,client:ready.client};}
test('file API routes text requests, accepts only parent replies, propagates host errors',async()=>{const r=runtime();const promise=r.window.barrenbox.files.write('notes.txt','hello');const request=r.messages[0].data;assert.equal(request.method,'write');assert.equal(request.args.name,'notes.txt');assert.equal(request.args.text,'hello');r.listeners.message({source:{},data:{barrenboxReply:true,client:r.client,id:request.id,result:'wrong sender'}});r.listeners.message({source:r.parent,data:{barrenboxReply:true,client:r.client,id:request.id,result:true}});assert.equal(await promise,true);const read=r.window.barrenbox.files.read('missing.txt');const id=r.messages[1].data.id;r.listeners.message({source:r.parent,data:{barrenboxReply:true,client:r.client,id,error:'File not found'}});await assert.rejects(read,/File not found/);});
test('clipboard calls use the permission-checked host API',async()=>{const r=runtime();const p=r.navigator.clipboard.writeText('copied');const request=r.messages[0].data;assert.equal(request.method,'clipboardWrite');assert.equal(request.args.text,'copied');r.listeners.message({source:r.parent,data:{barrenboxReply:true,client:r.client,id:request.id,error:'Enable Clipboard'}});await assert.rejects(p,/Enable Clipboard/);});
function reply(r,request,result,error){r.listeners.message({source:r.parent,data:{barrenboxReply:true,client:r.client,id:request.id,result,error}});}
test('explicit denial is false, denied operations retain NotAllowedError, and picker cancellation is null',async()=>{
  const r=runtime();const permission=r.window.barrenbox.permissions.request('documents');reply(r,r.messages.at(-1).data,false);assert.equal(await permission,false);
  const denied=r.window.barrenbox.documents.openFolder();reply(r,r.messages.at(-1).data,null,{name:'NotAllowedError',message:'Access declined'});await assert.rejects(denied,error=>error.name==='NotAllowedError');
  const canceled=r.window.barrenbox.documents.openFolder();reply(r,r.messages.at(-1).data,null);assert.equal(await canceled,null);
});
test('document methods pass opaque handles and preserve text/binary encoding',async()=>{
  const r=runtime();const read=r.window.barrenbox.documents.readText({id:'owned-file'});const request=r.messages.at(-1).data;assert.equal(request.args.handle,'owned-file');assert.equal(request.args.encoding,'utf8');reply(r,request,'Hello');assert.equal(await read,'Hello');
  const write=r.window.barrenbox.documents.writeBase64('owned-file','aGVsbG8=');const q=r.messages.at(-1).data;assert.equal(q.args.encoding,'base64');assert.equal(q.args.data,'aGVsbG8=');reply(r,q,true);assert.equal(await write,true);
  assert.throws(()=>r.window.barrenbox.documents.readText({uri:'content://not-a-handle'}),/handle/);
});
test('sensor subscriptions receive only their own client data and stop cleanly',async()=>{
  const r=runtime(),readings=[],errors=[];const start=r.window.barrenbox.sensors.watch('gyroscope',{rateHz:100},reading=>readings.push(reading),error=>errors.push(error));const request=r.messages.at(-1).data;assert.equal(request.args.rateHz,100);reply(r,request,'watch-1');const watch=await start;
  r.listeners.message({source:r.parent,data:{client:'old-document',barrenboxSamples:true,watchId:'watch-1',samples:[{values:[9]}]}});assert.equal(readings.length,0);
  r.listeners.message({source:r.parent,data:{client:r.client,barrenboxSamples:true,watchId:'watch-1',samples:[{timestamp:1,values:[1,2,3]},{timestamp:2,values:[4,5,6]}]}});assert.equal(readings.length,2);
  const stopping=watch.stop();reply(r,r.messages.at(-1).data,true);await stopping;
  r.listeners.message({source:r.parent,data:{client:r.client,barrenboxSamples:true,watchId:'watch-1',samples:[{values:[7]}]}});assert.equal(readings.length,2);assert.equal(errors.length,0);
});
test('revoked sensor access reaches the app error callback',async()=>{
  const r=runtime();let received;const pending=r.window.barrenbox.sensors.watch('light',()=>{},error=>received=error);reply(r,r.messages.at(-1).data,'watch-light');await pending;
  r.listeners.message({source:r.parent,data:{client:r.client,barrenboxSamples:true,watchId:'watch-light',error:{name:'NotAllowedError',message:'Revoked'}}});assert.equal(received.name,'NotAllowedError');
});
test('errors serialize for explicit reporting and uncaught failures; closing aborts pending work',async()=>{
  const r=runtime();const error=new TypeError('Bad input');const reporting=r.window.barrenbox.errors.report(error,{show:true,source:'test'});const q=r.messages.at(-1).data;assert.equal(q.args.name,'TypeError');assert.equal(q.args.message,'Bad input');assert.equal(q.args.show,true);reply(r,q,{id:'logged'});assert.equal((await reporting).id,'logged');
  r.listeners.error({error:new Error('Uncaught'),filename:'index.html'});const automatic=r.messages.at(-1).data;assert.equal(automatic.method,'errorsReport');assert.equal(automatic.args.message,'Uncaught');reply(r,automatic,{id:'auto'});
  const pending=r.window.barrenbox.documents.openFile();r.listeners.pagehide();await assert.rejects(pending,error=>error.name==='AbortError');assert.equal(r.messages.at(-1).data.method,'runtimeStop');
});
test('a document restored from browser history reestablishes its bridge client',()=>{
  const listeners={},messages=[],parent={postMessage:data=>messages.push(data)},context={window:{},document:{title:'Restored'},navigator:{},parent,addEventListener:(type,fn)=>listeners[type]=fn};
  vm.runInNewContext(fs.readFileSync('web/runtime.js','utf8'),context);const first=messages.shift();listeners.message({source:parent,data:{barrenboxReply:true,id:first.id,client:first.client,result:true}});
  listeners.pageshow({persisted:true});assert.equal(messages[0].method,'runtimeReady');assert.equal(messages[0].client,first.client);assert.equal(messages[1].barrenboxTitle,'Restored');
  listeners.message({source:parent,data:{barrenboxReply:true,id:messages[0].id,client:first.client,result:true}});
});
