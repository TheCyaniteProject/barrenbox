const {test}=require('node:test');
const assert=require('node:assert/strict');
const http=require('node:http');
const fs=require('node:fs/promises');
const os=require('node:os');
const path=require('node:path');
const {promisify}=require('node:util');
const execFile=promisify(require('node:child_process').execFile);

test('host policy loads a cross-origin website and preserves inline-only app scripts',async t=>{
  const chrome=process.env.BARRENBOX_CHROME || '/opt/google/chrome/chrome';
  try{await fs.access(chrome);}catch{t.skip('Set BARRENBOX_CHROME to a Chrome/Chromium executable');return;}
  const source=await fs.readFile('android/app/src/main/java/dev/barrenbox/WebContentPolicy.kt','utf8');
  const shellPolicy=source.match(/const val SHELL = "([^"]+)"/)[1];
  const appPolicy=source.match(/const val IMPORTED_APP = "([^"]+)"/)[1];
  let forbiddenRequests=0,port;
  const server=http.createServer((req,res)=>{
    res.setHeader('Content-Type','text/html');
    if(req.url==='/shell'){
      res.setHeader('Content-Security-Policy',shellPolicy);
      res.end(`<p id="result">waiting</p><script src="/shell.js"></script><iframe src="http://127.0.0.1:${port}/app"></iframe>`);
    }else if(req.url==='/shell.js'){
      res.setHeader('Content-Type','text/javascript');
      res.end(`addEventListener('message',event=>{if(event.origin==='http://127.0.0.1:${port}'&&event.data==='remote-loaded-and-external-script-blocked')document.getElementById('result').textContent=event.data;});`);
    }else if(req.url==='/app'){
      res.setHeader('Content-Security-Policy',appPolicy);
      res.end(`<script>
        let remote=false,blocked=false;
        function report(){if(remote&&blocked)parent.postMessage('remote-loaded-and-external-script-blocked','*');}
        addEventListener('message',event=>{if(event.data==='remote-loaded'){remote=true;report();}});
        addEventListener('securitypolicyviolation',event=>{if(event.effectiveDirective==='script-src-elem'){blocked=true;report();}});
      </script><script src="http://localhost:${port}/forbidden.js"></script><iframe src="http://localhost:${port}/remote"></iframe>`);
    }else if(req.url==='/remote'){
      res.end(`<script>parent.postMessage('remote-loaded','*')</script><p>Embedded web content</p>`);
    }else if(req.url==='/forbidden.js'){
      forbiddenRequests++;res.setHeader('Content-Type','text/javascript');res.end('throw Error("External app script should be blocked")');
    }else{res.writeHead(404);res.end();}
  });
  await new Promise(resolve=>server.listen(0,'0.0.0.0',resolve));port=server.address().port;
  const profile=await fs.mkdtemp(path.join(os.tmpdir(),'barrenbox-policy-'));
  t.after(async()=>{await new Promise(resolve=>server.close(resolve));await fs.rm(profile,{recursive:true,force:true,maxRetries:5,retryDelay:100});});
  const {stdout}=await execFile(chrome,['--headless','--no-sandbox','--disable-gpu','--disable-dev-shm-usage','--no-first-run','--no-default-browser-check',`--user-data-dir=${profile}`,'--virtual-time-budget=3000','--dump-dom',`http://localhost:${port}/shell`],{timeout:20000,maxBuffer:1024*1024});
  assert.match(stdout,/<p id="result">remote-loaded-and-external-script-blocked<\/p>/);
  assert.equal(forbiddenRequests,0);
});
