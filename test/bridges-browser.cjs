const {test}=require('node:test');const assert=require('node:assert/strict');const http=require('node:http');const fs=require('node:fs/promises');const path=require('node:path');
test('cross-origin app bridges return denials/cancellations, stream sensors, report errors, and export docs',{timeout:25000},async t=>{
  const chrome=process.env.BARRENBOX_CHROME||'/opt/google/chrome/chrome';try{await fs.access(chrome);}catch{t.skip('Set BARRENBOX_CHROME');return;}
  const source=await fs.readFile('android/app/src/main/java/dev/barrenbox/WebContentPolicy.kt','utf8');const shellPolicy=source.match(/const val SHELL = "([^"]+)"/)[1],appPolicy=source.match(/const val IMPORTED_APP = "([^"]+)"/)[1];
  const requests=[],logs=[];let port,epoch=0,client='',folderCount=0,watchCount=0,exported=false;const files=new Map();
  const app={id:'fixture',title:'Bridge integration',permissions:{},icon:'',url:''};
  const fixture=`<!doctype html><title>Bridge integration</title><script src="/runtime.js"></script><script>
  (async()=>{const assert=(value,message)=>{if(!value)throw Error(message);};
    assert(await barrenbox.permissions.request('sensors')===false,'Permission denial was not false');
    let denied=false;try{await barrenbox.sensors.watch('light',()=>{});}catch(e){denied=e.name==='NotAllowedError';}assert(denied,'Operation denial lost its name');
    assert(await barrenbox.documents.openFolder()===null,'Cancellation was not null');
    const folder=await barrenbox.documents.openFolder();const file=await barrenbox.documents.createFile(folder,'hello.txt');
    await barrenbox.documents.writeText(file,'hello');assert(await barrenbox.documents.readText(file)==='hello','Text round trip failed');
    await barrenbox.documents.writeBase64(file,'aGVsbG8=');assert(await barrenbox.documents.readBase64(file)==='aGVsbG8=','Binary round trip failed');
    assert((await barrenbox.documents.list(folder))[0].id===file.id,'Folder listing failed');
    const reading=new Promise((resolve,reject)=>{barrenbox.sensors.watch('light',{rateHz:50},sample=>resolve(sample),reject).then(stream=>window.testStream=stream,reject);});
    const sample=await reading;assert(sample.values[0]===123,'Sensor sample was not delivered');await window.testStream.stop();
    await barrenbox.errors.report(new TypeError('Explicit test'),{show:true,source:'fixture'});
    setTimeout(()=>{throw Error('Automatic uncaught test');},0);
    setTimeout(()=>Promise.reject(Error('Automatic rejection test')),0);
    await new Promise(resolve=>setTimeout(resolve,250));const entries=await barrenbox.errors.list();
    assert(entries.some(e=>e.message==='Explicit test'&&e.show),'Explicit error report failed');
    assert(entries.some(e=>e.message==='Automatic uncaught test'),'Uncaught error was not logged');
    assert(entries.some(e=>e.message==='Automatic rejection test'),'Unhandled rejection was not logged');
    parent.postMessage({fixtureDone:true},'*');
  })().catch(error=>parent.postMessage({fixtureFailed:error.stack||error.message},'*'));
  </script>`;
  const server=http.createServer(async(req,res)=>{try{
    if(req.url==='/host'){
      let body='';for await(const chunk of req)body+=chunk;const q=JSON.parse(body);requests.push(q);let result=true,error=null;const args=q.args||{};
      switch(q.method){
        case 'list':result=[app];break;
        case 'appActivate':epoch=args.epoch;break;
        case 'runtimeReady':client=args.client;break;
        case 'permissionsRequest':result=false;break;
        case 'documentsFolder':result=folderCount++===0?null:{id:'folder',name:'Folder',kind:'directory'};break;
        case 'documentsCreateFile':result={id:'file',name:args.name,kind:'file'};break;
        case 'documentsWrite':files.set(args.handle,args.data);break;
        case 'documentsRead':result=files.get(args.handle);break;
        case 'documentsList':result=[{id:'file',name:'hello.txt',kind:'file'}];break;
        case 'sensorWatch':if(watchCount++===0)error={name:'NotAllowedError',message:'User declined sensors'};else result='watch';break;
        case 'errorsReport':result={...args,id:String(logs.length),timestamp:Date.now()};logs.push(result);break;
        case 'errorsList':result=logs;break;
        case 'navigationStart':case 'navigationState':result={session:args.session,back:false,forward:false};break;
        case 'exportDocs':exported=true;break;
      }
      res.setHeader('Content-Type','application/json');res.end(JSON.stringify({result,error}));return;
    }
    if(req.url==='/host.js'){
      res.setHeader('Content-Type','text/javascript');res.end(`window.Android={postMessage(raw){const q=JSON.parse(raw);fetch('/host',{method:'POST',body:raw}).then(r=>r.json()).then(value=>{hostReply(q.id,value.result,value.error);if(q.method==='sensorWatch'&&!value.error)setTimeout(()=>sensorSamples({appId:q.args.id,epoch:q.args.epoch,client:q.args.client,watchId:value.result,samples:[{timestamp:100,accuracy:3,values:[123]}]}),100);});}};`);return;
    }
    if(req.url==='/bootstrap.js'){
      res.setHeader('Content-Type','text/javascript');res.end(`addEventListener('message',event=>{if(event.data?.fixtureFailed)document.getElementById('test-result').textContent=event.data.fixtureFailed;if(event.data?.fixtureDone){stopApp();const logo=document.getElementById('brand-logo');logo.dispatchEvent(new PointerEvent('pointerdown',{isPrimary:true,button:0,clientX:20,clientY:20}));setTimeout(()=>document.getElementById('test-result').textContent='bridges-ok',900);}});addEventListener('load',()=>refreshLibrary().then(()=>openApp(apps[0])));`);return;
    }
    if(req.url==='/fixture'){res.setHeader('Content-Security-Policy',appPolicy);res.setHeader('Content-Type','text/html');res.end(fixture);return;}
    if(req.url==='/runtime.js'){res.setHeader('Content-Type','text/javascript');res.end(`window.__barrenboxEpoch=${epoch};\n`+await fs.readFile('web/runtime.js','utf8'));return;}
    const file=req.url==='/'?'index.html':req.url.slice(1);if(!['index.html','shell.js','shell.css','gestures.js','reorder.js','icon2.png'].includes(file)){res.writeHead(404);res.end();return;}
    let body=await fs.readFile(file==='icon2.png'?'icon2.png':path.join('web',file));
    if(file==='index.html'){res.setHeader('Content-Security-Policy',shellPolicy);body=body.toString().replace('<script src="reorder.js">','<div id="test-result">waiting</div><script src="/host.js"></script><script src="/bootstrap.js"></script><script src="reorder.js">');}
    res.setHeader('Content-Type',file.endsWith('.js')?'text/javascript':file.endsWith('.css')?'text/css':file.endsWith('.png')?'image/png':'text/html');res.end(body);
  }catch(error){res.writeHead(500);res.end(error.message);}});
  await new Promise(resolve=>server.listen(0,'0.0.0.0',resolve));port=server.address().port;app.url=`http://127.0.0.1:${port}/fixture`;
  t.after(async()=>{server.closeAllConnections();await new Promise(resolve=>server.close(resolve));});
  const browser=await require('./browser-session.cjs').openBrowser(t,chrome);
  await browser.send('Page.navigate',{url:`http://localhost:${port}/`});
  try{await browser.until(`document.getElementById('test-result')?.textContent!=='waiting' && !!document.getElementById('test-result')`);}
  catch(error){throw Error(error.message+' REQUESTS '+JSON.stringify(requests.map(q=>q.method))+' LOGS '+JSON.stringify(logs));}
  const stdout=await browser.evaluate('document.documentElement.outerHTML');
  assert.match(stdout,/<div id="test-result">bridges-ok<\/div>/,JSON.stringify(requests.map(q=>({method:q.method,args:q.args})))+' LOGS '+JSON.stringify(logs));assert.ok(client);assert.equal(exported,true);assert.ok(requests.some(q=>q.method==='sensorStop'));assert.ok(requests.every(q=>q.method!=='write'||q.args.id==='fixture'));
});
