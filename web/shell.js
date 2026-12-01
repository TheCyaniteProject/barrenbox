const $ = id => document.getElementById(id);
let apps = [], active = null, selected = null, toastTimer, managementBusy = false;
let navigationSession=0, navigationReady=false, navigationInitializing=false, bridgeClient=null;
const androidPending = new Map(); let androidSequence = 0;
function bridgeError(value){const error=new Error(typeof value==='string'?value:value?.message||'Operation failed');error.name=value?.name||'Error';return error;}
window.hostReply = (id, result, error) => { const p = androidPending.get(id); if (p) {androidPending.delete(id); error ? p.reject(bridgeError(error)) : p.resolve(result);} };
function host(method, args = {}) {
  return new Promise((resolve,reject) => {const id = ++androidSequence; androidPending.set(id,{resolve,reject}); window.Android.postMessage(JSON.stringify({id,method,args}));});
}
function toast(message) { $('toast').textContent = message; $('toast').hidden = false; clearTimeout(toastTimer); toastTimer = setTimeout(()=>$('toast').hidden=true,4500); }
const gridReorder=createGridReorder($('apps'),$('library'),async ids=>{
  const previous=apps;
  const byId=new Map(apps.map(app=>[app.id,app]));
  apps=ids.map(id=>byId.get(id));
  try{await host('reorder',{ids});}
  catch(e){apps=previous;await refreshLibrary().catch(()=>{});toast(e.message);}
});
async function refreshLibrary() {
  apps = await host('list'); $('apps').replaceChildren();
  for (const app of apps) {
    const launch = document.createElement('button');
    launch.className='app-icon';
    launch.setAttribute('aria-label',app.title); launch.title=app.title;
    launch.id='icon-'+app.id;launch.dataset.appId=app.id;renderAppIcon(launch,app);
    bindAppGesture(launch,()=>openApp(app),()=>settings(app),gridReorder);
    $('apps').append(launch);
  }
}
function renderAppIcon(button, app) {
  button.replaceChildren();
  const fallback=()=>{button.textContent=[...(app.title.trim() || '?')][0].toUpperCase();};
  if (typeof app.icon === 'string' && /^data:image\//i.test(app.icon)) {
    const icon=document.createElement('img');icon.src=app.icon;icon.alt='';icon.draggable=false;icon.onerror=fallback;button.append(icon);
  } else fallback();
}
function updateAppIcon(id, icon) {
  const app=apps.find(item=>item.id===id); if(!app)return;
  app.icon=icon; const button=$('icon-'+id); if(button)renderAppIcon(button,app);
  if(active?.id===id){active.icon=icon;renderTitleIcon(active);}
}
function renderTitleIcon(app) {
  const icon=$('site-icon');icon.hidden=true;icon.removeAttribute('src');
  if(typeof app?.icon==='string' && /^data:image\//i.test(app.icon)) {
    icon.onerror=()=>{icon.hidden=true;};icon.src=app.icon;icon.hidden=false;
  }
}
function updateNavigation(state) {
  if(!active || state.session!==navigationSession)return;
  $('back').disabled=!state.back; $('forward').disabled=!state.forward;
}
function openApp(app) {
  navigationSession++;navigationReady=false;navigationInitializing=false;
  active=app;updateNavigation({session:navigationSession,back:false,forward:false});renderTitleIcon(app);
  $('toolbar').hidden=false;$('title').textContent=app.title;$('library').hidden=true;$('app').hidden=false;bridgeClient=null;const epoch=navigationSession;
  host('appActivate',{id:app.id,epoch}).then(()=>{if(active?.id===app.id && navigationSession===epoch)$('app').src=app.url;}).catch(e=>toast(e.message));
}
function stopApp() {
  navigationSession++;navigationReady=false;navigationInitializing=false;bridgeClient=null;
  host('navigationEnd').catch(()=>{});
  $('app').src='about:blank';$('app').hidden=true;$('toolbar').hidden=true;active=null;renderTitleIcon(null);$('library').hidden=false;$('title').textContent='BarrenBox';
}
$('app').onload=async()=>{
  if(!active || navigationInitializing)return;
  const session=navigationSession;
  try {
    if(!navigationReady){
      navigationInitializing=true;
      const state=await host('navigationStart',{id:active.id,session});
      if(!active || session!==navigationSession)return;
      navigationReady=true;updateNavigation(state);
    }else updateNavigation(await host('navigationState',{session}));
  }catch(e){if(active && session===navigationSession)toast(e.message);}
  finally{if(session===navigationSession)navigationInitializing=false;}
};
async function navigate(direction) {
  if(!active || !navigationReady || $(direction).disabled)return;
  try{updateNavigation(await host('navigate',{session:navigationSession,direction}));}catch(e){toast(e.message);}
}
$('back').onclick=()=>navigate('back');
$('forward').onclick=()=>navigate('forward');

function settings(app) {
  selected=app;$('settings-title').textContent=app.title;$('permissions').replaceChildren();
  for (const permission of ['camera','microphone','location','clipboard','documents','sensors']) {
    const label=document.createElement('label');label.textContent=({documents:'Files & folders',sensors:'Phone sensors'})[permission]||permission[0].toUpperCase()+permission.slice(1);
    const input=document.createElement('input');input.type='checkbox';input.checked=!!app.permissions[permission];
    input.onchange=async()=>{try{await host('permission',{id:app.id,permission,enabled:input.checked});app.permissions[permission]=input.checked;if(active?.id===app.id)openApp(app);}catch(e){input.checked=!input.checked;toast(e.message);}};
    label.append(input);$('permissions').append(label);
  }
  $('settings').showModal();refreshDocumentGrants(app).catch(e=>toast(e.message));
}
$('tray').onclick=()=>{if(active)stopApp();};
$('refresh').onclick=()=>{if(active)openApp(active);else refreshLibrary().catch(e=>toast(e.message));};
$('import').onclick=async()=>{try{await host('import');await refreshLibrary();}catch(e){toast(e.message);}};
async function manageApp(method) {
  if (managementBusy) return;
  const app=selected;
  const question=method==='remove' ? 'Remove '+app.title+' and all its data?' : 'Delete all saved files, cookies and browser storage for '+app.title+'?';
  if (!confirm(question)) return;
  managementBusy=true;
  const controls=[...$('settings').querySelectorAll('button,input')]; controls.forEach(control=>control.disabled=true);
  const action=$(method); const label=action.textContent; action.textContent=method==='remove'?'Removing…':'Clearing…';
  try {
    if(active?.id===app.id)stopApp();
    await host(method,{id:app.id}); await refreshLibrary(); $('settings').close();
    if(method==='clear')toast('App data cleared');
  } catch(e) { toast(e.message); }
  finally { managementBusy=false;controls.forEach(control=>control.disabled=false);action.textContent=label; }
}
$('clear').onclick=()=>manageApp('clear');
$('remove').onclick=()=>manageApp('remove');
$('settings').addEventListener('cancel',event=>{if(managementBusy)event.preventDefault();});
function permissionsChanged(id,permissions){for(const app of apps)if(app.id===id)app.permissions=permissions;if(active?.id===id)active.permissions=permissions;}
function sensorSamples(event){
  if(!active || event.appId!==active.id || event.epoch!==navigationSession || event.client!==bridgeClient)return;
  $('app').contentWindow.postMessage({...event,barrenboxSamples:true},new URL(active.url).origin);
}
const appActions=new Set(['runtimeReady','runtimeStop','write','read','files','delete','clipboardRead','clipboardWrite','permissionsHas','permissionsRequest','sensorList','sensorWatch','sensorStop','sensorStopAll','documentsOpen','documentsSave','documentsFolder','documentsGrants','documentsRead','documentsWrite','documentsList','documentsCreateFile','documentsCreateDirectory','documentsRemove','documentsRevoke','errorsReport','errorsList','errorsClear']);
addEventListener('message',async event=>{
  if(!active || event.source!==$('app').contentWindow || event.origin!==new URL(active.url).origin || event.data?.epoch!==navigationSession)return;
  if(typeof event.data?.barrenboxTitle==='string')$('title').textContent=event.data.barrenboxTitle||active.title;
  if(!event.data?.barrenbox || !appActions.has(event.data.method) || typeof event.data.client!=='string')return;
  const {method,client,id}=event.data;
  if(method==='runtimeReady')bridgeClient=client;
  if(client!==bridgeClient && method!=='runtimeStop')return;
  const target=event.source,origin=event.origin,appId=active.id;
  try{const result=await host(method,{...event.data.args,id:appId,epoch:navigationSession,client});target.postMessage({barrenboxReply:true,id,client,result},origin);}
  catch(e){target.postMessage({barrenboxReply:true,id,client,error:{name:e.name,message:e.message}},origin);}
});
async function refreshDocumentGrants(app){
  const grants=await host('documentsGrants',{id:app.id});if(selected?.id!==app.id)return;
  $('document-grants').replaceChildren();
  for(const grant of grants){
    const row=document.createElement('div');row.className='grant';const name=document.createElement('span');name.textContent=grant.name;
    const revoke=document.createElement('button');revoke.type='button';revoke.textContent='Revoke';
    revoke.onclick=async()=>{try{await host('documentsRevoke',{id:app.id,handle:grant.id});await refreshDocumentGrants(app);}catch(e){toast(e.message);}};
    row.append(name,revoke);$('document-grants').append(row);
  }
}
$('show-errors').onclick=async()=>{
  try{const entries=await host('errorsList',{id:selected.id});$('error-output').textContent=entries.map(entry=>new Date(entry.timestamp).toLocaleString()+' '+entry.name+': '+entry.message+'\n'+(entry.stack||'')).join('\n\n')||'No errors logged.';$('error-log').showModal();}catch(e){toast(e.message);}
};
$('clear-errors').onclick=async()=>{try{await host('errorsClear',{id:selected.id});$('error-output').textContent='No errors logged.';}catch(e){toast(e.message);}};
$('close-errors').onclick=()=>$('error-log').close();
bindLogoHold($('brand-logo'),async()=>{try{if(await host('exportDocs'))toast('Bridge documentation exported');}catch(e){toast(e.message);}});
refreshLibrary().catch(e=>toast(e.message));
