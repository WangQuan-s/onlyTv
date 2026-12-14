// Compare identical pictures on public CCTV-1 live web players. No media
// URLs, session cookies or page credentials are collected. Clock observations
// only contain times and segment durations from the browser's current playlist.
const {chromium}=require('playwright');
const fs=require('node:fs'), path=require('node:path');
process.chdir(path.resolve(__dirname,'..'));
const [label='one',duration='85',...ids]=process.argv.slice(2);
if(!/^[a-z0-9_-]+$/i.test(label))throw Error('Invalid run name');
const out='build/delay/'+label;
if(fs.existsSync(out)&&fs.readdirSync(out).length)throw Error('Use a new capture folder');
fs.mkdirSync(out,{recursive:true});
const script=fs.readFileSync('app/assets/screen.js','utf8').trim();
const urls={
 ysp:'https://www.yangshipin.cn/tv/home?pid=600001859',
 cctv:'https://tv.cctv.com/live/cctv1/m/index.shtml',
 desktop:'https://tv.cctv.com/live/cctv1/',
 migu:'https://www.miguvideo.com/p/detail/608807420',
 migum:'https://m.miguvideo.com/m/detail/608807420'
};
const mobile='Mozilla/5.0 (Linux; Android 12; Android TV; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.0.0 Mobile Safari/537.36';
const desktop='Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';
async function test(browser,id,begin){
 const prior=id.startsWith('v14-');
 const actual=prior?fs.readFileSync('build/delay/screen14.js','utf8').trim():script;
 const which=id.replace(/^(old|v14)-/,'');
 const url=urls[which];
 const p=await browser.newPage({viewport:{width:640,height:360},deviceScaleFactor:1,userAgent:which==='cctv'||which==='migum'?mobile:desktop,isMobile:true,hasTouch:true,timezoneId:'Asia/Shanghai'});
 let prev=0,started=0,check=0,n=0,t=-1;
 const task={id:1,name:'CCTV1',pid:'600001859',host:new URL(url).hostname,fast:false,playing:false,autoHd:which==='ysp'};
 if(which==='ysp'&&!prior&&!id.startsWith('old-')) {
  // Equivalent to blocking nonessential WebView images for this page.
  await p.route('**/*',r=>r.request().resourceType()==='image'?r.abort():r.continue());
 }
 p.on('response',async r=>{
   if(!/\.m3u8(?:\?|$)/i.test(r.url())&&!/mpegurl/i.test(r.headers()['content-type']||''))return;
   const ts=Date.now()/1000,server=Date.parse(r.headers().date)/1000;
   try {
    const info=await r.text();
    if(!info.startsWith('#EXTM3U')||!info.includes('#EXTINF:'))return;
    const parts=[];
    let clock=null,duration=null;
    for(const line of info.split(/\r?\n/)) {
     if(line.startsWith('#EXT-X-PROGRAM-DATE-TIME:'))clock=Date.parse(line.slice(line.indexOf(':')+1))/1000;
     if(line.startsWith('#EXTINF:'))duration=parseFloat(line.slice(8));
     // Either tag may come first. Finalize the entry only at its media URI.
     if(duration>0&&line.trim()&&!line.startsWith('#')){
      parts.push({clock,duration});
      if(clock)clock+=duration;
      duration=null;
     }
    }
    fs.appendFileSync(out+'/'+id+'-clock.jsonl',JSON.stringify({ts,server,parts})+'\n');
   }catch(e){/* page closed or response not available */}
 });
 try{
  await p.goto(url,{waitUntil:'commit',timeout:35000});
  while(Date.now()-begin<Number(duration)*1000) {
   const due=Date.now();
   if (due>=check) {
    task.playing=!!started&&!id.startsWith('old-');
    t=await p.evaluate(actual+'('+JSON.stringify(task)+')');
    if(t===-6) {console.log(id,'player requested fallback at',(Date.now()-begin)/1000);break}
    if(t===-8) {console.log(id,'programme unavailable at',(Date.now()-begin)/1000);break}
    if(!started&&prev>=0&&t>prev&&check) {
     started=Date.now();
     console.log(id,'playing',(started-begin)/1000,await p.title().then(s=>s.slice(0,40)));
    }
    prev=t;
    check=due+(started?2450:prior?310:170);
   }
   if(!started){await p.waitForTimeout(prior?330:180);continue;}
   const status=await p.evaluate(()=>{
    const v=document.querySelector('[data-jiankan-video]');
    if(!v)return {};
    const end=r=>r.length?r.end(r.length-1):null;
    const l=window.__jkSwitch?.live;
    const follow=l?{moves:l.moves,stable:l.stable,caught:!!l.caught,hold:Math.max(0,Math.round(l.until-performance.now()))}:null;
    return {pos:v.currentTime,ready:v.readyState,width:v.videoWidth,height:v.videoHeight,speed:v.playbackRate,edge:end(v.seekable),load:end(v.buffered),duration:String(v.duration),follow};
   });
   const a=Date.now(),file=id+'_'+String(n++).padStart(4,'0')+'.jpg';
   await p.screenshot({path:out+'/'+file,type:'jpeg',quality:72,timeout:7000});
   const b=Date.now();
   fs.appendFileSync(out+'/'+id+'.jsonl',JSON.stringify({file,startSec:(started-begin)/1000,ts:(a+b)/2000,ms:b-a,t,...status})+'\n');
   await p.waitForTimeout(Math.max(5,490-(Date.now()-due)));
  }
  if(!started) {
   console.log(id,'no playback',t);
   await p.screenshot({path:out+'/'+id+'-check.jpg',type:'jpeg',timeout:5000});
  }
  console.log(id,'samples',n);
 }catch(e){console.log(id,e.message.slice(0,128))}
 finally{await p.close()}
}
(async()=>{
 const b=await chromium.launch({channel:'chrome',headless:true,args:['--autoplay-policy=no-user-gesture-required','--mute-audio']});
 try{const begin=Date.now();await Promise.all((ids.length?ids:['ysp','cctv']).map(id=>test(b,id,begin)))}finally{await b.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
