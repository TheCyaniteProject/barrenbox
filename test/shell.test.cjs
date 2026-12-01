const {test}=require('node:test');const assert=require('node:assert/strict');const vm=require('node:vm');const fs=require('node:fs');
class Element {
  constructor(){this.children=[];this.hidden=false;this.disabled=false;this.attributes={};this.dataset={};}
  append(...items){this.children.push(...items);}
  replaceChildren(...items){this.children=[...items];this.textContent='';}
  setAttribute(name,value){this.attributes[name]=value;}
  removeAttribute(name){delete this.attributes[name];if(name==='src')delete this.src;}
  addEventListener(){}
  querySelectorAll(){return [];}
}
const example={id:'app1',title:'Example',url:'https://app1.invalid/index.html',permissions:{},icon:'data:image/png;base64,example'};
async function shell(native=()=>({session:1,back:false,forward:false})) {
  const elements=new Map(),calls=[],handlers={};
  const get=id=>{if(!elements.has(id))elements.set(id,new Element());return elements.get(id);};
  const context=vm.createContext({document:{getElementById:get,createElement:()=>new Element()},bindAppGesture(){},bindLogoHold(){},createGridReorder(){return {};},addEventListener:(type,fn)=>handlers[type]=fn,setTimeout:()=>0,clearTimeout(){},URL,confirm:()=>true});
  context.window=context;
  context.Android={postMessage:raw=>{const request=JSON.parse(raw);calls.push(request);Promise.resolve().then(()=>request.method==='list'?[{...example}]:native(request.method,request.args)).then(result=>context.hostReply(request.id,result,null),error=>context.hostReply(request.id,null,{name:error.name,message:error.message}));}};
  vm.runInContext(fs.readFileSync('web/shell.js','utf8'),context);
  await new Promise(resolve=>setImmediate(resolve));
  return {context,get,calls,handlers};
}
test('site bar displays an existing icon, updates downloaded icons, and hides missing/broken icons',async()=>{
  const r=await shell();r.context.openApp({...example});
  assert.equal(r.get('site-icon').hidden,false);assert.equal(r.get('site-icon').src,example.icon);
  r.context.updateAppIcon('app1','data:image/png;base64,updated');assert.equal(r.get('site-icon').src,'data:image/png;base64,updated');
  r.get('site-icon').onerror();assert.equal(r.get('site-icon').hidden,true);
  r.context.openApp({...example,icon:''});assert.equal(r.get('site-icon').hidden,true);assert.equal(r.get('site-icon').src,undefined);
});
test('back/forward stay disabled at root, use native history, and reflect availability in both directions',async()=>{
  const r=await shell((method,args)=>method==='navigate'?{session:args.session,back:false,forward:true}:{session:args.session,back:false,forward:false});
  r.context.openApp({...example});assert.equal(r.get('back').disabled,true);assert.equal(r.get('forward').disabled,true);
  await r.get('app').onload();await r.get('back').onclick();assert.equal(r.calls.filter(call=>call.method==='navigate').length,0);
  r.context.updateNavigation({session:1,back:true,forward:false});assert.equal(r.get('back').disabled,false);assert.equal(r.get('forward').disabled,true);
  await r.get('back').onclick();assert.equal(r.get('back').disabled,true);assert.equal(r.get('forward').disabled,false);
  await r.get('forward').onclick();assert.deepEqual(r.calls.filter(call=>call.method==='navigate').map(call=>call.args.direction),['back','forward']);
});
test('a late result from a previous app cannot enable navigation in the next app',async()=>{
  let resolveOld;
  const r=await shell((method,args)=>method==='navigationStart'&&args.session===1?new Promise(resolve=>resolveOld=resolve):{session:args.session,back:false,forward:false});
  r.context.openApp({...example});const firstLoad=r.get('app').onload();await new Promise(resolve=>setImmediate(resolve));
  r.context.openApp({...example,id:'app2',url:'https://app2.invalid/index.html'});await r.get('app').onload();
  resolveOld({session:1,back:true,forward:true});await firstLoad;
  assert.equal(r.get('back').disabled,true);assert.equal(r.get('forward').disabled,true);
  r.context.updateNavigation({session:2,back:true,forward:false});assert.equal(r.get('back').disabled,false);
  r.context.stopApp();r.context.updateNavigation({session:2,back:true,forward:true});assert.equal(r.get('toolbar').hidden,true);
});
test('bridge forwarding binds requests to the active app and preserves structured denials',async()=>{
  const r=await shell((method)=>{if(method==='documentsOpen'){const error=Error('Denied');error.name='NotAllowedError';throw error;}return true;});
  const replies=[];const frame={postMessage:(data,origin)=>replies.push({data,origin})};r.get('app').contentWindow=frame;r.context.openApp({...example});
  const event=(data,source=frame)=>({source,origin:'https://app1.invalid',data:{barrenbox:true,epoch:1,client:'document-1',id:5,args:{},...data}});
  await r.handlers.message(event({method:'runtimeReady'}));
  await r.handlers.message(event({method:'documentsOpen',args:{id:'another-app',epoch:999,client:'spoof'}}));
  const call=r.calls.find(item=>item.method==='documentsOpen');assert.equal(call.args.id,'app1');assert.equal(call.args.epoch,1);assert.equal(call.args.client,'document-1');
  assert.equal(replies.at(-1).data.error.name,'NotAllowedError');assert.equal(replies.at(-1).data.client,'document-1');
  const count=r.calls.length;await r.handlers.message(event({method:'remove'}));await r.handlers.message(event({method:'documentsOpen',epoch:0}));await r.handlers.message(event({method:'documentsOpen'},{}));assert.equal(r.calls.length,count);
});
