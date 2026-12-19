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
// CCTV-16 must be the selected HD channel and match the requested Yangshipin PID.
{
  const host='www.yangshipin.cn', task={id:1,host,name:'CCTV16-HD',pid:'600098637',confirm:true};
  const location={hostname:host,protocol:'https:',search:'?pid=600098637'};
  let title='CCTV16-4K', video=null;
  const row={querySelector:()=>({firstChild:{textContent:title}})};
  const panel={querySelector:()=>row};
  const holder={querySelector:()=>video,querySelectorAll:()=>video?[video]:[],hasAttribute:()=>true};
  const document={body:{},getElementById:()=>true,
    querySelector:sel=>sel==='.tv-main-con-r'?panel:holder};
  const read=vm.runInNewContext(probe,{window:{},document,location});
  assert.equal(read(task),-3,'wrong selected channel');
  title=task.name;
  location.search='?pid=6000986370';
  assert.equal(read(task),-3,'partial PID match');
  location.search='?from=guide&pid=600098637';
  assert.equal(read(task),-7,'CCTV-16 HD page ready, no video yet');
  video=Object.assign(makeVideo(),{readyState:0,videoWidth:0});
  assert.equal(read(task),-5,'bound player may still be buffering');
  Object.assign(video,{readyState:4,videoWidth:1280});
  assert.equal(read(task),-10);
  video.currentTime+=.25;
  assert.equal(read(task),34250);
}
{
  const host='tv.cctv.com', task={id:1,host,name:'CCTV16-HD'};
  const location={hostname:host,protocol:'https:',pathname:'/live/cctv1/m/index.shtml'};
  const document={body:{innerText:'暂不支持播放该时段内容'},querySelector:()=>null};
  const read=vm.runInNewContext(probe,{window:{},document,location});
  assert.equal(read(task),-1,'ignore the previous CCTV channel');
  location.pathname='/live/cctv160/m/index.shtml';
  assert.equal(read(task),-1,'partial channel path');
  location.pathname='/live/cctv16/m/index.shtml';
  assert.equal(read(task),-8,'CCTV-16 explicitly unavailable');
  assert.equal(read({...task,playing:true}),-1,'do not interrupt playback');
  document.body.innerText='加载中';
  assert.equal(read(task),-1,'ordinary loading is not an error');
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
console.log('Passed CCTV-16 identity, fallback and Shanxi player checks.');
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
