// Exercise the exact content script against public broadcaster pages in an
// isolated test browser. Only collect media time ranges and clocked screenshots.
const {chromium}=require('playwright');
const fs=require('node:fs');
const root=require('node:path').resolve(__dirname,'..');
process.chdir(root);
const [run='baseline', secs='30', ...ids]=process.argv.slice(2);
if(!/^[a-z0-9_-]+$/i.test(run)) throw Error('run name');
const out='build/delay/'+run;
fs.mkdirSync(out,{recursive:true});
const js=fs.readFileSync('app/assets/screen.js','utf8').trim();
const lines=fs.readFileSync('app/assets/channels.tsv','utf8').trim().split(/\r?\n/).filter(x=>x[0]!=='[').map(x=>x.split('\t'));
const time=()=>new Date(Date.now()+8*3600000).toISOString().slice(11,23);
async function test(browser,id){
 // Prefix the channel with a zero to leave the site's own timing untouched.
 const [no,index=0]=id.split('-').map(Number);
 const url=lines[no-1][index+2], host=new URL(url).hostname;
 const task={id:1,host,pid:new URL(url).searchParams.get('pid')||'',fast:false,name:no<=17?'CCTV'+no:lines[no-1][0]};
 const ua=host==='tv.cctv.com'?'Mozilla/5.0 (Linux; Android 12; Android TV; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.0.0 Mobile Safari/537.36':'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';
 const p=await browser.newPage({viewport:{width:960,height:540},deviceScaleFactor:1,userAgent:ua,isMobile:true,hasTouch:true,timezoneId:'Asia/Shanghai'});
 try{
  let start=Date.now(),playing=0,hits=0;
  await p.goto(url,{waitUntil:'domcontentloaded',timeout:32000});
  while(Date.now() - (playing||start) < (playing?Number(secs)*1000:75000)){
   const t=await p.evaluate(js+'('+JSON.stringify({...task,playing:!!playing&&!id.startsWith('0')})+')');
   if(t>0&&!playing) {playing=Date.now();console.log(id,'start',(playing-start)/1000)}
   if(!playing){await p.waitForTimeout(360);continue;}
   const a=await p.evaluate(()=>{
     const v=document.querySelector('[data-jiankan-video]');if(!v)return null;
     const ranges=r=>Array.from({length:r.length},(_,i)=>[r.start(i),r.end(i)]);
     return {t:v.currentTime,dur:String(v.duration),buf:ranges(v.buffered),seek:ranges(v.seekable),paused:v.paused,rate:v.playbackRate,ready:v.readyState,sw:v.videoWidth};
   });
   const name=id+'-'+hits;
   const snap=hits===1||hits===5||hits%10===0||Date.now()-playing>(Number(secs)-2.5)*1000;
   let before=time();
   if(snap)await p.screenshot({path:out+'/'+name+'.jpg',type:'jpeg',quality:92,timeout:8000});
   const row=[name,before,time(),t,a];
   fs.appendFileSync(out+'/'+id+'.jsonl',JSON.stringify(row)+'\n');
   if(snap)console.log(JSON.stringify(row));
   if(Date.now()-playing>Number(secs)*1000)break;
   hits++;
   await p.waitForTimeout(2450);
  }
  if(!playing)console.log(id,'no progress');
 }catch(e){console.log(id,e.message.slice(0,150))}finally{await p.close()}
}
(async()=>{
 const browser=await chromium.launch({headless:true,channel:'chrome',args:['--autoplay-policy=no-user-gesture-required','--mute-audio']});
 try{await Promise.all((ids.length?ids:['13','13-1','51']).map(id=>test(browser,id)))}finally{await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
