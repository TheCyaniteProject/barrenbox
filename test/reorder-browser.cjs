const {test}=require('node:test');const assert=require('node:assert/strict');
const fs=require('node:fs/promises');const http=require('node:http');const path=require('node:path');const os=require('node:os');const {spawn}=require('node:child_process');
const sleep=ms=>new Promise(resolve=>setTimeout(resolve,ms));
test('real touch input reorders, persists across reload, preserves settings and scrolling, and cancels safely',{timeout:30000},async t=>{
  const chrome=process.env.BARRENBOX_CHROME||'/opt/google/chrome/chrome';try{await fs.access(chrome);}catch{t.skip('Set BARRENBOX_CHROME');return;}
  const directory=await fs.mkdtemp(path.join(os.tmpdir(),'barrenbox-reorder-'));
  const library=path.join(directory,'library.json');let saves=0;
  await fs.writeFile(library,JSON.stringify(Array.from({length:48},(_,i)=>({id:'a'+i,title:'App '+i,permissions:{},icon:'',url:'about:blank'}))));
  const policy=(await fs.readFile('android/app/src/main/java/dev/barrenbox/WebContentPolicy.kt','utf8')).match(/const val SHELL = "([^"]+)"/)[1];
  const server=http.createServer(async(req,res)=>{try{
    if(req.url==='/host'){
      let raw='';for await(const chunk of req)raw+=chunk;const q=JSON.parse(raw);let result=null;
      if(q.method==='documentsGrants'||q.method==='errorsList')result=[];
      else if(q.method==='list')result=JSON.parse(await fs.readFile(library,'utf8'));
      else if(q.method==='reorder'){
        const items=JSON.parse(await fs.readFile(library,'utf8'));const byId=new Map(items.map(item=>[item.id,item]));
        assert.equal(q.args.ids.length,items.length);assert.equal(new Set(q.args.ids).size,items.length);
        await fs.writeFile(library,JSON.stringify(q.args.ids.map(id=>{assert.ok(byId.has(id));return byId.get(id);})));saves++;result=true;
      }
      res.setHeader('Content-Type','application/json');res.end(JSON.stringify(result));return;
    }
    if(req.url==='/mock-host.js'){
      res.setHeader('Content-Type','text/javascript');res.end(`window.Android={postMessage(raw){const q=JSON.parse(raw);fetch('/host',{method:'POST',body:raw}).then(r=>r.json()).then(value=>hostReply(q.id,value,null),error=>hostReply(q.id,null,error.message));}};`);return;
    }
    const file=req.url==='/'?'index.html':req.url.slice(1);
    if(!['index.html','shell.css','shell.js','runtime.js','gestures.js','reorder.js','icon2.png'].includes(file)){res.writeHead(404);res.end();return;}
    let body=await fs.readFile(file==='icon2.png'?'icon2.png':path.join('web',file));
    if(file==='index.html'){body=body.toString().replace('<script src="reorder.js">','<script src="/mock-host.js"></script><script src="reorder.js">');res.setHeader('Content-Security-Policy',policy);}
    res.setHeader('Content-Type',file.endsWith('.js')?'text/javascript':file.endsWith('.css')?'text/css':file.endsWith('.png')?'image/png':'text/html');res.end(body);
  }catch(error){res.writeHead(500);res.end(error.message);}});
  await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
  const profile=path.join(directory,'profile');
  const browser=spawn(chrome,['--headless','--no-sandbox','--disable-gpu','--disable-dev-shm-usage','--no-first-run','--no-default-browser-check','--remote-debugging-port=0',`--user-data-dir=${profile}`,'about:blank'],{stdio:'ignore'});
  let socket;
  t.after(async()=>{
    socket?.close();const exited=new Promise(resolve=>browser.once('exit',resolve));browser.kill();if(browser.exitCode===null)await exited;
    server.closeAllConnections();await new Promise(resolve=>server.close(resolve));await fs.rm(directory,{recursive:true,force:true,maxRetries:5,retryDelay:100});
  });
  let debugPort;
  for(let i=0;i<100;i++){try{debugPort=(await fs.readFile(path.join(profile,'DevToolsActivePort'),'utf8')).split('\n')[0];break;}catch{await sleep(50);}}
  assert.ok(debugPort,'Chrome did not start');
  const target=await(await fetch(`http://127.0.0.1:${debugPort}/json/new?about:blank`,{method:'PUT'})).json();
  socket=new WebSocket(target.webSocketDebuggerUrl);await new Promise((resolve,reject)=>{socket.onopen=resolve;socket.onerror=reject;});
  let sequence=0;const pending=new Map();
  socket.onmessage=event=>{const data=JSON.parse(event.data);const item=pending.get(data.id);if(item){pending.delete(data.id);clearTimeout(item.timer);data.error?item.reject(Error(data.error.message)):item.resolve(data.result);}};
  function send(method,params={}){return new Promise((resolve,reject)=>{const id=++sequence;const timer=setTimeout(()=>{pending.delete(id);reject(Error('CDP timeout: '+method));},5000);pending.set(id,{resolve,reject,timer});socket.send(JSON.stringify({id,method,params}));});}
  async function evaluate(expression){const result=await send('Runtime.evaluate',{expression,returnByValue:true,awaitPromise:true});if(result.exceptionDetails)throw Error(result.exceptionDetails.text);return result.result.value;}
  async function until(expression){for(let i=0;i<100;i++){if(await evaluate(expression))return;await sleep(30);}throw Error('Timed out: '+expression);}
  async function rect(id){return evaluate(`(()=>{const r=document.getElementById('icon-${id}').getBoundingClientRect();return {x:r.left+r.width/2,y:r.top+r.height/2}})()`);}
  async function touch(type,point){await send('Input.dispatchTouchEvent',{type,touchPoints:point?[{x:point.x,y:point.y}]:[]});}
  const order=()=>evaluate(`[...document.querySelectorAll('#apps>button')].map(item=>item.dataset.appId)`);
  await send('Page.enable');await send('Emulation.setDeviceMetricsOverride',{width:412,height:915,deviceScaleFactor:1,mobile:true});await send('Emulation.setTouchEmulationEnabled',{enabled:true,maxTouchPoints:1});
  await send('Page.navigate',{url:`http://127.0.0.1:${server.address().port}/`});await until(`document.querySelectorAll('#apps>button').length===48`);
  await touch('touchStart',await rect('a0'));await sleep(550);await touch('touchMove',await rect('a2'));await touch('touchEnd');
  await until(`document.querySelector('#apps>button').dataset.appId==='a1'`);for(let i=0;i<100&&saves<1;i++)await sleep(20);
  assert.deepEqual((await order()).slice(0,3),['a1','a2','a0']);assert.equal(saves,1);assert.equal(await evaluate(`document.getElementById('settings').open`),false);assert.equal(await evaluate(`document.getElementById('toolbar').hidden`),true);
  await send('Page.reload');await until(`document.querySelectorAll('#apps>button').length===48`);assert.deepEqual((await order()).slice(0,3),['a1','a2','a0']);
  const first=await rect('a1');await touch('touchStart',first);await sleep(550);await touch('touchMove',await rect('a0'));await touch('touchCancel');assert.deepEqual((await order()).slice(0,3),['a1','a2','a0']);assert.equal(saves,1);
  await touch('touchStart',await rect('a1'));await sleep(550);await touch('touchEnd');await until(`document.getElementById('settings').open`);assert.equal(await evaluate(`document.getElementById('settings-title').textContent`),'App 1');await evaluate(`document.getElementById('settings').close()`);
  await touch('touchStart',{x:first.x,y:first.y});await touch('touchMove',{x:first.x,y:first.y-70});await touch('touchEnd');assert.ok(await evaluate(`document.getElementById('library').scrollTop>0`));assert.equal(saves,1);
  await evaluate(`document.getElementById('library').scrollTop=0`);await touch('touchStart',await rect('a1'));await sleep(550);await touch('touchMove',{x:200,y:900});await sleep(250);assert.ok(await evaluate(`document.getElementById('library').scrollTop>0`));await touch('touchCancel');assert.equal(saves,1);
});
