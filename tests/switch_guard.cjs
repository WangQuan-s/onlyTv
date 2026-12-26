// Offline regression checks for live channel selection without real broadcasts.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const probe = fs.readFileSync(__dirname + '/../app/assets/screen.js', 'utf8');
function makeVideo() {
  const events = {};
  return { currentTime: 34, paused:false, videoWidth:640, readyState:4, muted:false,
    currentSrc:'active', hasAttribute:()=>true, play(){}, events,
    addEventListener(e,cb){events[e]=cb}, removeEventListener(e){delete events[e]} };
}
function setup(mango,one=false) {
  const host = mango ? 'www.mgtv.com' : 'www.yangshipin.cn';
  const task = {host,fast:!mango,pid:'2',name:mango?'湖南经视':one?'CCTV1':'CCTV2',id:3};
  const location = {hostname:host,protocol:'https:',search:'?pid=1'};
  const page = {video:makeVideo(),clicks:0};
  const holder = {querySelector:()=>page.video,querySelectorAll:()=>page.video?[page.video]:[],hasAttribute:()=>true};
  function row(name) {
    return {querySelector:()=>({title:name,firstChild:{textContent:name}}),
      click(){page.selected=this;location.search='?pid=2';page.clicks++}};
  }
  const rows = [row(mango?'金鹰卡通':one?'CCTV2':'CCTV1'),row(task.name)];
  page.selected=rows[0];
  const panel = {querySelector:()=>page.selected, querySelectorAll:()=>rows};
  const document = {body:{},getElementById:()=>true,
    querySelector:sel=>sel.includes('.channels')||sel==='.tv-main-con-r'?panel:holder};
  page.window={};
  page.document=document;
  document.querySelectorAll=()=>[page.video];
  const run = vm.runInNewContext(probe,{window:page.window,document,location,Date:{now:()=>page.ms},performance:{now:()=>page.ms}});
  page.task=task;
  page.read = ()=>run(task);
  page.ms=1;
  return page;
}
// Changing the title and pid must not let the previous TV picture through.
let c = setup(false);
assert.equal(c.read(),-3);
assert.equal(c.video.muted,true);
assert.equal(c.read(),-3);
assert.equal(c.clicks,1);
c.video.events.loadstart();
c.video.readyState=0;
assert.equal(c.read(),-5);
c.video.readyState=4;
assert.equal(c.read(),34000);
assert.equal(c.video.muted,false);
for (const event of ['normal','early','poll','seeking','waiting','pause','emptied','replace','repeat']) {
  const p=setup(false,true);
  p.task.confirm=true;
  assert.equal(p.read(),-3);
  p.video=makeVideo();
  p.video.readyState=1;
  assert.equal(p.read(),-5);
  p.video.readyState=4;
  if(event==='early'){
    p.video.events.loadeddata();
    p.video.currentTime+=.25;
    p.video.events.canplay();
    p.video.events.playing();
    assert.equal(p.read(),34250,'retain earliest moving sample');
    continue;
  }
  if(event==='poll') assert.equal(p.read(),-10);
  else p.video.events.playing();
  if(event==='replace') p.video=makeVideo();
  else if(p.video.events[event]) p.video.events[event]();
  if(event!=='repeat') p.video.currentTime+=.25;
  if(event!=='normal' && event!=='poll'){
    assert.equal(p.read(),-10,event);
    p.video.currentTime+=.25;
  }
  assert.equal(p.read(),Math.round(p.video.currentTime*1000),event);
  assert.equal(p.video.events.playing,undefined);
  assert.equal(p.video.events.waiting,undefined);
}
// A poster frame or a clock jump during a seek isn't moving video.
for (const pending of [{readyState:2},{seeking:true},{ended:true}]) {
  const p=setup(false);
  assert.equal(p.read(),-3);
  p.video=Object.assign(makeVideo(),pending);
  assert.equal(p.read(),-5);
}
{
  const host='www.yangshipin.cn', hints=[];
  const document={head:{appendChild:hint=>hints.push(hint)},createElement:()=>({})};
  const read=vm.runInNewContext(probe,{window:{},document,location:{hostname:host,protocol:'https:'}});
  assert.equal(read({host:'other.example'}),-1);
  assert.equal(hints.length,0);
  assert.equal(read({host}),-1);
  assert.equal(read({host}),-1);
  assert.equal(hints.length,4);
  assert(hints.every(h=>h.rel==='preconnect' && /^https:\/\/[a-z0-9-]+\.yangshipin\.cn$/.test(h.href)));
}
{
  const hd=setup(false,true);
  assert.equal(hd.read(),-3);
  hd.video=null;
  // An old stream that hasn't reset must stay hidden.
  assert.equal(hd.read(),-3);
  hd.video=makeVideo();
  Object.assign(hd.video,{currentSrc:'',readyState:0,videoWidth:0});
  assert.equal(hd.read(),-7,'HD page matched, decoder not attached yet');
  hd.video.currentSrc='active';
  assert.equal(hd.read(),-5,'decoder is preparing the programme');
  const host='tv.cctv.com';
  const document={body:{innerText:'由于播出安排变更，暂不支持播放该时段内容'},querySelector:()=>null};
  const read=vm.runInNewContext(probe,{window:{},document,location:{hostname:host,protocol:'https:'}});
  assert.equal(read({id:1,host,name:'CCTV1',playing:false}),-8);
  assert.equal(read({id:1,host,name:'CCTV1',playing:true}),-1);
  assert.equal(read({id:2,host,name:'CCTV2',playing:false}),-1);
  document.body.innerText='加载中';
  assert.equal(read({id:3,host,name:'CCTV1',playing:false}),-1);
}
// CCTV-1's fallback must match the requested title and the entire PID.
{
  const host='www.yangshipin.cn', task={id:1,host,name:'CCTV1',pid:'600001859',confirm:true};
  const location={hostname:host,protocol:'https:',search:'?pid=600001859'};
  let title='CCTV17', video=null;
  const row={querySelector:()=>({firstChild:{textContent:title}})};
  const panel={querySelector:()=>row};
  const holder={querySelector:()=>video,querySelectorAll:()=>video?[video]:[],hasAttribute:()=>true};
  const document={body:{},getElementById:()=>true,
    querySelector:sel=>sel==='.tv-main-con-r'?panel:holder};
  const read=vm.runInNewContext(probe,{window:{},document,location});
  assert.equal(read(task),-3,'wrong selected channel');
  title=task.name;
  location.search='?pid=6000018590';
  assert.equal(read(task),-3,'partial PID match');
  location.search='?from=guide&pid=600001859';
  assert.equal(read(task),-7,'CCTV-1 HD page ready, no video yet');
  video=Object.assign(makeVideo(),{readyState:0,videoWidth:0});
  assert.equal(read(task),-5,'bound player may still be buffering');
  Object.assign(video,{readyState:4,videoWidth:1280});
  assert.equal(read(task),-10);
  video.currentTime+=.25;
  assert.equal(read(task),34250);
}
// Only the designated Shanxi programme container can confirm video progress.
{
  const host='www.sxrtv.com', hints=[], task={id:1,host,name:'山西卫视',confirm:true};
  const location={hostname:host,protocol:'https:',pathname:'/tv/'};
  const unrelated=makeVideo(), programme=makeVideo();
  unrelated.muted=true;
  let holder=null;
  const document={head:{appendChild:hint=>hints.push(hint)},createElement:()=>({}),body:{},
    getElementById:id=>id==='showplayerbox'?holder:true,
    querySelector:()=>null,querySelectorAll:()=>[unrelated]};
  const read=vm.runInNewContext(probe,{window:{},document,location});
  assert.equal(read({...task,host:'other.example'}),-1);
  assert.equal(hints.length,0);
  assert.equal(read(task),-1,'wait for the intended player');
  unrelated.currentTime+=.5;
  assert.equal(read(task),-1);
  assert.equal(unrelated.muted,true);
  assert.deepEqual(hints.map(h=>h.href).sort(),
    ['https://apphhplushttps.sxrtv.com','https://livehhhttps.sxrtv.com']);
  assert(hints.every(h=>h.rel==='preconnect'));
  holder={querySelectorAll:()=>[programme],hasAttribute:()=>true};
  assert.equal(read(task),-10);
  programme.currentTime+=.25;
  assert.equal(read(task),34250);
  assert.equal(hints.length,2,'preconnect only once per document');
}
console.log('Passed CCTV-1 identity, fallback and Shanxi player checks.');
// A late refresh may reselect the default row while the target is starting.
{
  const h = setup(true);
  const original = h.selected;
  assert.equal(h.read(),-3);
  assert.equal(h.read(),-3);
  h.selected = original;
  assert.equal(h.read(),-3);
  assert.equal(h.clicks,2);
  assert.equal(h.read(),-3,'do not reveal a stale frame');
  h.selected = original;
  assert.equal(h.read(),-3);
  assert.equal(h.clicks,2,'limit retries');
}
// Mango may replace the video node or fail to create its default channel.
for (let withVideo of [true,false]) {
  let h=setup(true);
  if (!withVideo) h.video=null;
  assert.equal(h.read(),-3);
  h.ms+=1000;
  assert.equal(h.read(),-3);
  assert.equal(h.clicks,1);
  h.video=makeVideo();
  assert.equal(h.read(),34000);
  h.selected=null;
  assert.equal(h.read(),-2);
  assert.equal(h.video.muted,true);
}
console.log('Passed same-player, replacement-player, missing default and stale channel tests.');
for (const change of ['switch','replace']) {
  const p=setup(true),old=p.video;
  assert.equal(p.read(),-3);
  assert.equal(typeof old.events.emptied,'function');
  if(change==='switch')p.task.id++;
  else p.video=makeVideo();
  p.read();
  assert.equal(old.events.emptied,undefined);
  assert.equal(old.events.loadstart,undefined);
}
function ranges(...pairs) {
  return {length:pairs.length,start:i=>pairs[i][0],end:i=>pairs[i][1]};
}
function live(mango=true,one=false) {
  const p=setup(mango,one);
  assert.equal(p.read(),-3);
  p.video=makeVideo();
  Object.assign(p.video,{duration:Infinity,playbackRate:1,currentTime:1});
  p.task.playing=true;
  p.step=(edge,buffer,change=2.5)=>{
    const v=p.video;
    p.ms+=2500;
    v.currentTime+=change;
    v.seekable=ranges([0,edge]);
    v.buffered=typeof buffer==='number'?ranges([0,buffer]):buffer;
    const before=v.currentTime, result=p.read();
    if (result === -6) return 'fallback';
    assert.equal(result,Math.round(before*1000),'seek must not masquerade as natural progress');
    return v.currentTime-before;
  };
  return p;
}
let h=live();
// A playing media clock can follow audio while the last video frame is
// stuck. Only a counter that actually advanced can supply stall evidence.
for (const mango of [true,false]) {
  const p=live(mango),v=p.video;
  let frames=100, drops=1;
  v.getVideoPlaybackQuality=()=>({totalVideoFrames:frames,droppedVideoFrames:drops});
  p.step(15,15);
  for(const n of [17,21]) {
    frames+=60;
    p.step(n,v.currentTime+13);
  }
  assert.equal(v.playbackRate,1.03);
  for(let i=0;i<6;i++) {
    // Frames dropped before presentation must not look like a recovery.
    if(i%2) {frames+=60;drops+=60;}
    p.ms+=2500;v.currentTime+=2.5;
    assert.equal(p.read(),-14,'clock advances without video');
    assert.equal(v.playbackRate,1,'pause catch-up until real frames resume');
  }
  frames+=5;
  assert.equal(p.step(45,45),0);
  assert.equal(v.playbackRate,1);
}
for(const mode of ['zero','fixed','unsupported','invalid','reset','source','replace','switch','seeking','hidden','buffering']){
  const p=live(),v=p.video;
  let frames=mode==='zero'?0:20;
  v.getVideoPlaybackQuality=()=>({totalVideoFrames:frames,droppedVideoFrames:0});
  p.step(10,10);
  if(!['zero','fixed'].includes(mode))frames+=30;
  p.step(12,12);
  if(mode==='unsupported')v.getVideoPlaybackQuality=()=>{throw Error('no counter')};
  if(mode==='invalid')v.getVideoPlaybackQuality=()=>({totalVideoFrames:NaN,droppedVideoFrames:0});
  if(mode==='reset')frames=2;
  if(mode==='source')v.currentSrc='new-stream';
  if(mode==='replace')p.video=Object.assign(makeVideo(),{getVideoPlaybackQuality:v.getVideoPlaybackQuality});
  if(mode==='switch')p.task.id++;
  if(mode==='seeking')v.seeking=true;
  if(mode==='hidden')p.document.hidden=true;
  if(mode==='buffering')v.readyState=2;
  for(let i=0;i<8;i++){
    p.ms+=2500;p.video.currentTime+=2.5;
    assert.equal(p.read(),Math.round(p.video.currentTime*1000),mode);
    v.seeking=false;p.document.hidden=false;v.readyState=4;
  }
}
console.log('Passed video stall, counter reset and fallback checks.');
// A web player that is still preparing or temporarily buffering keeps its
// usual grace period. Two checks must concern the same stopped programme.
for (const mango of [true,false]) {
  for (const failure of [{ended:true,paused:true},...[1,2,3,4].map(code=>({error:{code},readyState:0}))]) {
    const p=live(mango),v=p.video;
    p.step(15,15);
    Object.assign(v,failure);
    assert.equal(p.read(),-11);
    p.ms+=1000;
    assert.equal(p.read(),failure.error?.code===2 ? -13 : -12);
    assert.equal(p.window.__jkSwitch.pendingEnd,null);
    for (const e of ['playing','emptied','loadstart','seeking']) assert.equal(v.events[e],undefined);
  }
}
for (const mango of [true,false]) {
  const p=live(mango),v=p.video;
  p.step(15,15);
  v.error={code:2};
  assert.equal(p.read(),-11);
  v.error=null;
  p.step(18,18);
  v.error={code:2};
  assert.equal(p.read(),-11,'an intervening recovery cancels network evidence');
  v.error={code:3};
  assert.equal(p.read(),-11,'decoder error starts a new check');
  assert.equal(p.read(),-12);
}
for (const mode of ['playing','emptied','loadstart','seeking','changed','advance','source',
                     'replace','mismatch','missing','recovered','switch','suspend']) {
  const p=live(),v=p.video;
  p.step(15,15);
  v.ended=true;
  assert.equal(p.read(),-11);
  p.ms+=1000;
  let expected=-11;
  if (v.events[mode]) v.events[mode]();
  if (mode==='changed') v.error={code:3};
  if (mode==='advance') v.currentTime+=.25;
  if (mode==='source') v.currentSrc='new-source';
  if (mode==='replace') { p.video=Object.assign(makeVideo(),{ended:true}); expected=-5; }
  if (mode==='mismatch') { p.selected=null; expected=-2; }
  if (mode==='missing') { p.video=null; expected=-3; }
  if (mode==='recovered') { v.ended=false; expected=Math.round(v.currentTime*1000); }
  if (mode==='switch') { p.task.id++; expected=-5; }
  if (mode==='suspend') {
    v.pause=()=>{v.paused=true;};
    assert.equal(p.window.__jkSwitch.suspend(),true);
    assert.equal(p.window.__jkSwitch.pendingEnd,null);
    p.window.__jkSwitch.resume();
  }
  assert.equal(p.read(),expected,mode);
  if (expected!==-11) assert.equal(v.events.playing,undefined,mode);
}
{
  const p=live(),v=p.video;
  p.step(15,15);
  v.readyState=1;
  for(let i=0;i<5;i++) assert.equal(p.read(),-5,'do not reconnect while buffering');
  v.readyState=4;
  assert.equal(p.step(18,18),0);
  p.task.playing=false;
  v.error={code:2};
  assert.equal(p.read(),-2,'unchanged startup error handling');
}
console.log('Passed web error, end, buffer and self-recovery checks.');
for(const mode of ['resume','buffer','gap','stale','replay','site']) {
  const p=live(false,true), v=p.video;
  v.pause=()=>{v.paused=true;};
  for(const edge of [18,23,23,28]) {
    v.duration=mode==='replay'?500:edge;
    p.step(edge,edge);
  }
  const before=v.currentTime, state=p.window.__jkSwitch;
  assert.equal(state.suspend(),true);
  assert(v.muted && v.paused);
  v.muted=false;
  v.paused=false;
  v.events.play();
  assert(v.muted && v.paused);
  p.ms+=mode==='stale'?14000:3000;
  v.duration=mode==='replay'?500:before+16;
  v.seekable=ranges([0,before+16]);
  v.buffered=mode==='gap'?ranges([0,before+2],[before+4,before+16]):
    ranges([0,before+(mode==='buffer'?9:16)]);
  if(mode==='site') v.currentTime+=5;
  state.resume();
  assert.equal(v.events.play,undefined);
  const skip=mode==='site'?5:mode==='resume'?3:mode==='buffer'?1:0;
  assert.equal(v.currentTime,before+skip,mode);
}
assert.equal(h.step(18,18),0);
assert.equal(h.step(20,20),0);
assert.equal(h.step(25,23),6.5);
assert.equal(h.video.currentTime,15,'leave eight seconds of contiguous buffer');
for(let i=0;i<8;i++)assert.equal(h.step(45+3*i,45+3*i),0,'cooldown');
for (const mode of ['startup','replay','fixed','hole','invalid','unsupported','otherSpeed','seeking','empty','stationary','rollback']) {
  const p=live(),v=p.video;
  if(mode==='startup')p.task.playing=false;
  if(mode==='otherSpeed')v.playbackRate=1.1;
  if(mode==='replay')v.duration=500;
  if(mode==='seeking')v.seeking=true;
  if(mode==='unsupported')Object.defineProperty(v,'seekable',{get:()=>{throw Error('no range access')},set(){}});
  for(let i=0;i<8;i++) {
    if(mode==='rollback')p.ms-=3000;
    let buf=mode==='hole'?ranges([0,v.currentTime+3],[40,70]):
       mode==='empty'?ranges():mode==='invalid'?ranges([0,Infinity]):70;
    assert.equal(p.step(mode==='fixed'?70:40+i*3,buf,mode==='stationary'?0:2.5),0,mode);
    assert.equal(v.playbackRate,mode==='otherSpeed'?1.1:1,mode);
  }
}
let y=live(false);
for (const edge of [18,23,23,28]) {
  y.video.duration=edge;
  assert.equal(y.step(edge,edge),edge===28?9:0,'growing YSP duration');
}
// A delayed second live update was outside the old startup catch-up window.
// One seek is allowed for CCTV-1 only, with eight contiguous seconds left.
for (const mode of ['one','other','gap','late','stalled']) {
  const p=live(false,mode!=='other');
  p.task.autoHd=mode!=='other';
  const updates=mode==='late'?18:9;
  for(let i=0;i<=updates;i++) {
    const t=p.video.currentTime+2.5;
    const edge=i===updates?t+15:i<5?19:mode==='late'?t+8:36;
    p.video.duration=edge;
    const buffered=mode==='gap'?ranges([0,t+4],[t+5,edge]):edge;
    if(mode==='stalled'&&i===4) p.video.readyState=2;
    else p.video.readyState=4;
    if(mode==='late' && i>4 && i<updates) {
      assert.equal(p.step(edge,t+7),0,mode);
      continue;
    }
    const expected=mode==='one' && i===updates?7:0;
    assert.equal(p.step(edge,buffered),expected,mode);
    if(expected)assert.equal(p.video.currentTime,edge-8);
  }
}
for (const mode of ['recovered','thin','hole','late','incomplete','other']) {
  const p=live(false,mode!=='other'),v=p.video;
  function tick(room,edge=room) {
    const t=v.currentTime+2.5;
    v.duration=t+edge;
    return p.step(v.duration,room==='gap'?ranges([0,t+2],[t+3,v.duration]):t+room);
  }
  tick(5);
  tick(1,7);
  for(let i=0;i<(mode==='late'?30:10);i++)assert.equal(tick(6),0);
  for(let i=0;i<6;i++) {
    const buffer=i===3&&mode==='hole'?'gap':i===3&&mode==='thin'?8:18;
    const expected=mode==='recovered' && i===5?8:0;
    assert.equal(tick(buffer,mode==='incomplete'?22:18),expected,mode);
    assert.equal(v.playbackRate,1,mode);
    if(expected)assert.equal(v.currentTime,v.duration-10,'retain 10s on recovery');
  }
}
for (const mode of ['low','switch','steady','site']) {
  const p=live(false,true),v=p.video;
  for (const edge of [18,23,23,28]) {
    v.duration=edge;
    assert.equal(p.step(edge,edge),edge===28?9:0);
  }
  function refill(room) {
    v.duration=v.currentTime+2.5+8.5;
    assert.equal(p.step(v.duration,v.currentTime+2.5+room),0,'no extra jump');
  }
  for(let i=0;i<6;i++)refill(9);
  assert.equal(v.playbackRate,1.04);
  if(mode==='low')refill(4);
  if(mode==='switch'){p.task.id++;p.read();}
  if(mode==='steady')for(let i=0;i<11;i++)refill(9);
  if(mode==='site'){v.playbackRate=1.1;refill(9);}
  assert.equal(v.playbackRate,mode==='site'?1.1:1,mode);
}
for(const event of ['buffer','switch','pause','site']) {
  let p=live();
  for (const n of [15,17,21]) p.step(n,p.video.currentTime+13);
  assert.equal(p.video.playbackRate,1.03);
  if(event==='buffer')p.step(23,p.video.currentTime+5);
  if(event==='switch'){p.task.id++;p.read();}
  if(event==='pause'){p.video.paused=true;p.read();}
  if(event==='site'){p.video.playbackRate=1.1;p.read();}
  assert.equal(p.video.playbackRate,event==='site'?1.1:1,event);
}
// Events can interrupt catch-up between Android polls. Return only our
// own rate, and leave no watchers on a replaced or released player.
const interruptions=['waiting','stalled','pause','seeking','emptied','loadstart','ended','error'];
for(const event of [...interruptions,'site','replace','switch']) {
  const p=live(),v=p.video;
  for (const n of [15,17,21]) p.step(n,v.currentTime+13);
  assert.equal(v.playbackRate,1.03);
  if (event==='site') v.playbackRate=1.1;
  if (event==='replace') {
    p.video=Object.assign(makeVideo(),{readyState:1});
    assert.equal(p.read(),-5);
  } else if (event==='switch') {
    p.task.id++;
    p.read();
  } else v.events[event==='site'?'waiting':event]();
  assert.equal(v.playbackRate,event==='site'?1.1:1,event);
  for (const name of interruptions) assert.equal(v.events[name],undefined,name);
  if (interruptions.includes(event)) {
    for (const edge of [24,27,30]) assert.equal(p.step(edge,v.currentTime+13),0);
    assert.equal(v.playbackRate,1,'let the buffer recover');
  }
}
console.log('Passed immediate speed reset and event cleanup checks.');
let slow=live();
slow.step(15,10);
slow.step(20,6.2);
for (let i=0;i<8;i++) {
  assert.equal(slow.step(26+i*3,26+i*3),0,'protect weak network after low buffer');
  assert.equal(slow.video.playbackRate,1);
}
// Prefer full HD even when the buffer is small. A moving live window and
// sustained under-delivery are both required before changing to the other feed.
for(const mode of ['normal','brief','persistent','other','fixed']) {
  const p=live(false);
  p.task.autoHd=mode!=='other';
  for(let i=0;i<13;i++) {
    const t=p.video.currentTime+2.5;
    const late=mode!=='normal' && (mode!=='brief'||i===10||i===11);
    const edge=mode==='fixed'?75:t+(late?16:7);
    p.video.duration=edge;
    assert.equal(p.step(edge,t+4),mode==='persistent' && i===12?'fallback':0,mode);
  }
}
console.log('Passed automatic HD fallback, playback, cooldown, replay and gap checks.');

// Exercise the exact web-page preparation script embedded in GuidePage.
{
  const java = fs.readFileSync(__dirname + '/../app/src/cn/jiankan/livetv/GuidePage.java','utf8');
  const source = java.split('String probe = ')[1].split('view.evaluateJavascript(probe')[0];
  const script = source.match(/"[^"]*"/g).map(s=>JSON.parse(s)).join('');
  class HTMLMediaElement { constructor() { this.muted = false; } }
  const listeners = new Map(), window = {}, audio = new HTMLMediaElement();
  let video;
  const document = {
    querySelectorAll(){return video ? [audio,video] : [audio];},
    querySelector(){return video;},
    addEventListener(key,fn,capture){assert(capture && !listeners.has(key));listeners.set(key,fn);},
    removeEventListener(key,fn){assert.equal(fn,listeners.get(key));listeners.delete(key);}
  };
  const env = vm.createContext({document,window,HTMLMediaElement});
  const check = () => vm.runInContext(script,env);
  assert.equal(check(),false);
  assert.equal(audio.muted,true);
  video = new HTMLMediaElement();
  listeners.get('play')({target:video});
  assert.equal(video.muted,true);
  assert.equal(check(),true,'A prepared Hunan video can take over from the previous channel');
  audio.muted=false;
  listeners.get('volumechange')({target:audio});
  assert.equal(audio.muted,true);
  assert.equal(listeners.size,3);
  window.__onlyTvQuiet();
  assert.equal(listeners.size,0);
  assert.equal(window.__onlyTvQuiet,undefined);
  assert(video.muted && audio.muted,'Only the selected programme can be unmuted by the playback probe');
  assert.equal(check(),true);
  window.__onlyTvQuiet();
  assert.equal(listeners.size,0);
  console.log('Passed Hunan readiness, audio and video muting and release checks.');
}
