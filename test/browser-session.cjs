const fs=require('node:fs/promises');const path=require('node:path');const os=require('node:os');const {spawn}=require('node:child_process');
const sleep=ms=>new Promise(resolve=>setTimeout(resolve,ms));
async function openBrowser(t,chrome){
  const profile=await fs.mkdtemp(path.join(os.tmpdir(),'barrenbox-browser-'));
  const process=spawn(chrome,['--headless','--no-sandbox','--disable-gpu','--disable-dev-shm-usage','--no-first-run','--no-default-browser-check','--remote-debugging-port=0',`--user-data-dir=${profile}`,'about:blank'],{stdio:'ignore'});
  let socket;const pending=new Map();let sequence=0;
  t.after(async()=>{socket?.close();for(const item of pending.values()){clearTimeout(item.timer);item.reject(Error('Browser closed'));}const exited=new Promise(resolve=>process.once('exit',resolve));process.kill();if(process.exitCode===null)await exited;await fs.rm(profile,{recursive:true,force:true,maxRetries:5,retryDelay:100});});
  let port;for(let i=0;i<100;i++){try{port=(await fs.readFile(path.join(profile,'DevToolsActivePort'),'utf8')).split('\n')[0];break;}catch{await sleep(50);}}
  if(!port)throw Error('Chrome did not start');
  const target=await(await fetch(`http://127.0.0.1:${port}/json/new?about:blank`,{method:'PUT'})).json();
  socket=new WebSocket(target.webSocketDebuggerUrl);await new Promise((resolve,reject)=>{socket.onopen=resolve;socket.onerror=reject;});
  socket.onmessage=event=>{const data=JSON.parse(event.data),item=pending.get(data.id);if(item){pending.delete(data.id);clearTimeout(item.timer);data.error?item.reject(Error(data.error.message)):item.resolve(data.result);}};
  function send(method,params={}){return new Promise((resolve,reject)=>{const id=++sequence,timer=setTimeout(()=>{pending.delete(id);reject(Error('CDP timeout: '+method));},5000);pending.set(id,{resolve,reject,timer});socket.send(JSON.stringify({id,method,params}));});}
  async function evaluate(expression){const result=await send('Runtime.evaluate',{expression,returnByValue:true,awaitPromise:true});if(result.exceptionDetails)throw Error(result.exceptionDetails.exception?.description||result.exceptionDetails.text);return result.result.value;}
  async function until(expression){for(let i=0;i<200;i++){if(await evaluate(expression))return;await sleep(40);}throw Error('Timed out: '+expression);}
  await send('Page.enable');return {send,evaluate,until};
}
module.exports={openBrowser};
