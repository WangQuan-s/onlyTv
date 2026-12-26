(function (task) {
  // Ask the broadcaster's player to play inline. Do not extract media URLs.
  if (location.protocol !== 'https:' || location.hostname !== task.host) return -1;
  var mango = task.host === 'www.mgtv.com';
  var ysp = location.hostname === 'www.yangshipin.cn';
  var cctv = location.hostname === 'tv.cctv.com';
  var shanxi = location.hostname === 'www.sxrtv.com';
  // Let the browser negotiate the next connections while parsing the page.
  // This does not fetch another programme, script or playlist.
  if (document.head && !window.__onlyTvWarm && (ysp || cctv || mango || shanxi)) {
    window.__onlyTvWarm = true;
    var hosts = ysp ? ['capi.yangshipin.cn','player-api.yangshipin.cn',
      'aatc-api.yangshipin.cn','h5access.yangshipin.cn'] : mango ?
      ['pcweb.api.mgtv.com','pcweb2.api.mgtv.com','web-disp.titan.mgtv.com'] : shanxi ?
      ['apphhplushttps.sxrtv.com','livehhhttps.sxrtv.com'] :
      ['vdnx.live.cntv.cn'];
    for (var n=0; n<hosts.length; n++) {
      var hint = document.createElement('link');
      hint.rel = 'preconnect';
      hint.href = 'https://' + hosts[n];
      hint.crossOrigin = 'anonymous';
      document.head.appendChild(hint);
    }
  }
  if (!document.body) return -1;
  var one = task.name === 'CCTV1' && (ysp || cctv);
  // The CCTV page may explicitly say this programme is unavailable instead
  // of creating a video element. No amount of buffering will resolve that.
  if (one && cctv && !task.playing &&
      (document.body.innerText || '').indexOf('暂不支持播放该时段内容') >= 0) return -8;
  var migu = location.hostname === 'www.miguvideo.com';
  if (location.hostname === 'www.gstv.com.cn') {
    // The broadcaster opens the events tab first. Use the public TV tab.
    if (!window.__jkTvTab) {
      var tabs = document.querySelectorAll('a, button, span, li, div, p');
      for (var j = 0; j < tabs.length; j++) {
        if (tabs[j].textContent.trim() === '电视' && tabs[j].offsetWidth) {
          window.__jkTvTab = true;
          tabs[j].click();
          break;
        }
      }
      return -1;
    }
  }
  // A channel click can update the title and URL while the old video still plays.
  // Accept it only after the player has replaced or reset the media as well.
  var state = window.__jkSwitch;
  // Only consecutive checks of the same selection can confirm an ended
  // programme. A site restarting its own player cancels a pending check.
  var priorEnd = state && state.id === task.id ? state.pendingEnd : null;
  if (state && state.pendingEnd) state.pendingEnd.clear();
  if (!state || state.id !== task.id) {
    if (state && state.release) state.release();
    if (state && state.detach) state.detach();
    if (state && state.detachRow) state.detachRow();
    state = window.__jkSwitch = {id:task.id, clicked:false, tab:false, reset:false};
  }
  // Every early return (wrong row, buffering, media error...) breaks the
  // sequence. Sample only at the ordinary Android polls, never per frame.
  var previousFrames = state.frames;
  state.frames = null;
  function videoStopped(video) {
    if (!task.playing || video.seeking || video.readyState < 3 || document.hidden ||
        typeof video.getVideoPlaybackQuality !== 'function') return false;
    try {
      var q = video.getVideoPlaybackQuality();
      var count = q.totalVideoFrames - q.droppedVideoFrames;
      if (!isFinite(count) || count <= 0 || q.droppedVideoFrames < 0) return false;
      var media = video.currentSrc || video.src || '';
      var prior = previousFrames;
      var sample = state.frames = {video:video,media:media,count:count,time:video.currentTime};
      if (!prior || prior.video !== video || prior.media !== media ||
          count < prior.count || sample.time < prior.time) return false;
      // Some TV WebViews export a constant counter. Trust it only after
      // observing progress on this exact element and media source.
      sample.working = prior.working || count > prior.count;
      return sample.working && count === prior.count;
    } catch (unsupported) { return false; }
  }
  // A live manifest can extend beyond downloaded frames. Never cross a hole
  // or treat the forward buffer as a measurement of broadcast wall-clock lag.
  function containingEnd(ranges, t) {
    if (ranges) for (var i=0; i<ranges.length; i++) {
      var end = ranges.end(i);
      if (isFinite(end) && ranges.start(i) <= t && t < end) return end;
    }
    return -1;
  }
  function followLive(video) {
    var now = performance.now(), t = video.currentTime;
    var s = state.live;
    if (!s || s.video !== video) {
      if (state.release) state.release();
      s = state.live = {video:video, start:now, moves:0, stable:0, until:0, lastMove:-1};
      state.release = function () {
        if (s.unwatch) s.unwatch();
        try {
          if (s.raised && video.playbackRate === s.raised) video.playbackRate = 1;
        } catch (unsupported) {}
        s.raised = 0;
        s.stable = 0;
        s.rebuilding = 0;
      };
    }
    // Android polls every 2.5 s. Return to normal speed immediately when
    // the browser starts buffering, without restarting the page.
    function raise(rate) {
      video.playbackRate = rate;
      s.raised = video.playbackRate;
      var breaks = ['waiting','stalled','pause','seeking','emptied','loadstart','ended','error'];
      function interrupted() {
        if (state.live !== s || !s.raised) return;
        s.until = Math.max(s.until,performance.now()+90000);
        state.release();
      }
      s.unwatch = function () {
        breaks.forEach(function (e) { video.removeEventListener(e,interrupted); });
        s.unwatch = null;
      };
      breaks.forEach(function (e) { video.addEventListener(e,interrupted); });
    }
    var edge = containingEnd(video.seekable,t);
    var loaded = containingEnd(video.buffered,t);
    // Some players expose Infinity, others (notably Yangshipin) grow
    // duration and seekable.end together. Fixed-duration replay is excluded.
    var live = video.duration === Infinity ||
      (ysp && isFinite(video.duration) && Math.abs(video.duration-edge) < 0.25);
    var elapsed = (now-s.at)/1000, delta = t-s.last;
    var advancing = elapsed > 0 && elapsed < 7 && delta > 0.5*elapsed && delta < 1.4*elapsed;
    if (!live || edge < 0 || edge < s.edge || !advancing) {
      s.moves = 0;
      s.lastMove = -1;
    } else if (edge > s.edge+0.25) {
      s.moves++;
      s.lastMove = now;
    }
    s.last = t; s.at = now; s.edge = edge;
    var room = Math.min(edge,loaded)-t;
    // Prefer the HD stream. A single dip or a small live offset shouldn't
    // interrupt the programme. Only give up when the published window
    // repeatedly runs well ahead of the frames the TV can actually download.
    if (task.autoHd && ysp && live && now-s.start >= 20000) {
      if (!s.samples || !advancing) s.samples = [];
      s.samples.push(s.lastMove >= 0 && now-s.lastMove <= 8500 && loaded >= 0 &&
        edge-t >= 13 && edge-loaded >= 6 ? 1 : 0);
      if (s.samples.length > 5) s.samples.shift();
      if (s.samples.length === 5 && s.samples.reduce(function(a,b){return a+b;},0) >= 4) {
        state.release();
        return true;
      }
    }
    // If delivery has already fallen behind, let the normal player rebuild
    // its buffer before trying again. Never spend the last segment to catch up.
    if (elapsed > 0 && (room < 2 || !advancing)) s.until = Math.max(s.until,now+90000);
    if (!live || !advancing || room < 5 || video.readyState < 3 ||
        video.seeking || video.ended || (video.playbackRate !== 1 && video.playbackRate !== s.raised) ||
        s.lastMove < 0 || now-s.lastMove > 8500) {
      state.release();
      return;
    }
    // A brief startup dip previously blocked all catch-up for 90s, even
    // after the connection recovered. Require 12s of uninterrupted headroom
    // and two more live updates, then leave extra reserve on this one seek.
    var recovered = false;
    if (now < s.until) {
      if (!one || !ysp || s.caught || now-s.start >= 75000 || room < 10) {
        state.release();
        return;
      }
      if (!s.rebuilding) {
        s.rebuilding = now;
        s.rebuildMoves = s.moves;
      }
      if (now-s.rebuilding < 12000 || s.moves-s.rebuildMoves < 2 ||
          room < 14 || edge-loaded > 0.5) return;
      recovered = true;
    }
    s.stable++;
    if (!recovered && (s.stable < 2 || (video.duration !== Infinity && s.moves < 2))) return;
    // CCTV-1 may take over 20s to publish the two updates needed to
    // distinguish a live stream from replay. Give it one longer opportunity
    // to catch up. Only seek through downloaded, contiguous frames.
    var startup = now-s.start < (one ? 40000 : 16000) && !s.caught;
    var reserve = recovered ? 10 : one && cctv ? 7.5 : 8;
    // On the HD feed, keep the seek cooldown but allow a short period of
    // gentle catch-up if the player keeps filling its buffer. At most ~1.2s
    // can be reclaimed this way. The low-buffer guard above always wins.
    var coast = one && ysp && s.caught && now < s.seekAfter;
    if (recovered || (startup && room >= reserve+3) || (room >= 20 && !coast)) {
      state.release();
      s.caught = true;
      s.seekAfter = now+60000;
      s.until = one && ysp && !recovered ? now+10000 : s.seekAfter;
      video.currentTime = t+room-reserve;
      s.last = video.currentTime;
    } else if (coast) {
      if (now >= s.seekAfter-20000) {
        if (s.raised) state.release();
      } else if (room >= 8 && !s.raised && video.playbackRate === 1) {
        raise(1.04);
      }
    } else if (s.raised === 1.04) {
      state.release();
    } else if (room >= 10 && edge-t >= 12 && !s.raised && video.playbackRate === 1) {
      raise(1.03);
    } else if (room < 7 || edge-t < 9) {
      state.release();
    }
  }
  function targetName(row) {
    if (!row) return '';
    if (mango) {
      var name = row.querySelector('.name');
      return name ? (name.title || name.textContent).trim() : '';
    }
    var span = row.querySelector('span');
    return span && span.firstChild ? span.firstChild.textContent.trim() : '';
  }
  function selectRow(row, video) {
    if (state.detachRow) state.detachRow();
    state.clicked = true;
    state.previous = video;
    if (video) {
      video.muted = true;
      var reset = function () {
        state.reset = true;
        state.detachRow();
      };
      state.detachRow = function () {
        video.removeEventListener('emptied',reset);
        video.removeEventListener('loadstart',reset);
        state.detachRow = null;
      };
      video.addEventListener('emptied',reset);
      video.addEventListener('loadstart',reset);
    }
    row.click();
    return -3;
  }
  if (ysp || mango) {
    var panel = document.querySelector(mango ? '.live-channel .channels' : '.tv-main-con-r');
    var screen = document.querySelector(mango ? '.live-channel .player-container .player' : '.tv-main-con-l-vid');
    var vid = screen && screen.querySelector('video');
    var selected = panel && panel.querySelector(mango ? '.channel.selected' : '.tvSelect');
    var same = targetName(selected) === task.name;
    var pidOk = !ysp || location.search.slice(1).split('&').indexOf('pid=' + task.pid) >= 0;
    if (!same || !pidOk) {
      if (vid) vid.muted = true;
      if (state.ready) {
        if (state.release) state.release();
        return -2;
      }
      if (!panel || (ysp && !task.fast)) return -3;
      if (state.clicked) {
        // The initial user/profile update can restore the default Mango row.
        // Retry once only after a previously selected target was displaced.
        if (!mango || !state.wasSelected || !selected || state.retried) return -3;
        state.retried = true;
        state.reset = false;
        state.first = -1;
      }
      // A broken default station should not block the other channels.
      if (mango && (!vid || !selected)) {
        if (!state.listSince) state.listSince = Date.now();
        if (Date.now() - state.listSince < 200) return -3;
      }
      var rows = panel.querySelectorAll(mango ? '.list a.channel' : '.tv-main-con-r-list-left > div');
      for (var k=0;k<rows.length;k++) {
        if (targetName(rows[k]) === task.name) return selectRow(rows[k],vid);
      }
      if (ysp && !state.tab) {
        var groups = panel.querySelectorAll('.tv-main-con-r-tab-img');
        var tab = groups[task.name.indexOf('CCTV')===0 ? 0 : 1];
        if (!tab) return -4;
        state.tab = true;
        tab.click();
      }
      return -3;
    }
    state.wasSelected = true;
    if (state.clicked && state.previous === vid && !state.reset) return -3;
    if (state.clicked && (state.reset || (vid && state.previous !== vid))) {
      if (state.detachRow) state.detachRow();
      state.previous = null;
    }
    if (state.clicked && state.previous && !vid) return -3;
  }
  var holder = shanxi ? document.getElementById('showplayerbox') :
    mango ? screen : document.querySelector(ysp ? '.tv-main-con-l-vid' :
     (cctv ? '#player' : '.xgplayer, .prism-player, .video-js, .dplayer, .ckplayer, .jwplayer, .vcp-player, .live-player'));
  // The matching title and pid above confirm a loaded Yangshipin HD page
  // even when the broadcaster is still building its video element.
  var waiting = one && ysp ? -7 : -1;
  if ((ysp || mango || cctv || shanxi) && !holder) {
    if (state.release) state.release();
    return waiting;
  }
  var videoRoot = holder ? (holder.shadowRoot || holder) : document;
  var videos = videoRoot.querySelectorAll('video');
  // Avoid forcing the TV browser to recalculate layout for a single player.
  var v = videos.length === 1 ? videos[0] : null, size = -1;
  for (var i = 0; videos.length > 1 && i < videos.length; i++) {
    var a = videos[i], rect = a.getBoundingClientRect();
    var weight = rect.width * rect.height + (a.paused ? 0 : 1000000);
    if (weight > size) { size = weight; v = a; }
  }
  if (!v) {
    if (state.release) state.release();
    return waiting;
  }
  if (state.live && state.live.video !== v && state.release) state.release();
  // Reserve fast recovery for a previously playing element. A low readyState,
  // waiting event or stale channel selection alone is never a terminal error.
  if (task.playing && state.confirmedVideo === v && !v.seeking && (v.error || v.ended)) {
    if (state.release) state.release();
    if (state.live) state.live.until = performance.now()+90000;
    var reason = v.error ? 'error-' + v.error.code : 'ended';
    var media = v.currentSrc || v.src || '';
    var stamp = isFinite(v.currentTime) ? Math.round(v.currentTime*1000) : -1;
    if (priorEnd && priorEnd.video === v && priorEnd.media === media &&
        priorEnd.reason === reason && priorEnd.stamp === stamp) {
      // Only a confirmed MEDIA_ERR_NETWORK qualifies for delayed recovery.
      return reason === 'error-2' ? -13 : -12;
    }
    var check = state.pendingEnd = {video:v,media:media,reason:reason,stamp:stamp};
    var resets = ['playing','emptied','loadstart','seeking'];
    check.clear = function () {
      resets.forEach(function (e) { v.removeEventListener(e,check.clear); });
      if (state.pendingEnd === check) state.pendingEnd = null;
    };
    resets.forEach(function (e) { v.addEventListener(e,check.clear); });
    return -11;
  }
  if (migu && !v.videoWidth) return -1;
  if (!holder) holder = v.parentElement === document.body ? v : v.parentElement;
  if (!document.getElementById('jiankan-tv-size')) {
    var style = document.createElement('style');
    style.id = 'jiankan-tv-size';
    style.textContent =
      'html,body{margin:0!important;padding:0!important;overflow:hidden!important;background:black!important}' +
      '[data-jiankan-screen]{position:fixed!important;top:0!important;left:0!important;height:100vh!important;width:100vw!important;max-width:none!important;max-height:none!important;min-width:0!important;min-height:0!important;margin:0!important;padding:0!important;z-index:2147483647!important;background:#000!important;transform:none!important}' +
      '.tv-main-con-l-vid>div,.tv-main-con-l-vid .c-container,.tv-main-con-l-vid .video-con,#player>div{width:100%!important;height:100%!important}' +
      '[data-jiankan-video]{width:100%!important;height:100%!important;object-fit:contain!important;max-height:none!important;max-width:none!important}';
    document.head.appendChild(style);
    window.scrollTo(0, 0);
  }
  if (!holder.hasAttribute('data-jiankan-screen')) {
    holder.setAttribute('data-jiankan-screen','');
    if (location.hostname === 'www.gstv.com.cn' || migu || mango) {
      // Place the player above the fixed site navigation, keeping player controls intact.
      for (var parent = holder.parentElement; parent && parent !== document.body; parent = parent.parentElement) {
        if (getComputedStyle(parent).position === 'static') parent.style.position = 'relative';
        parent.style.setProperty('z-index','2147483647','important');
      }
    }
    window.dispatchEvent(new Event('resize'));
  }
  if (!v.hasAttribute('data-jiankan-video')) {
    v.setAttribute('data-jiankan-video','');
    v.setAttribute('playsinline','');
  }
  // Record the first natural sample inside the player. A busy TV can take
  // seconds to get another call from Android, even when frames are moving.
  if (task.confirm && !task.playing && state.watching !== v) {
    if (state.detach) state.detach();
    state.watching = v;
    state.first = -1;
    var clearSample = function () { state.first = -1; };
    var sample = function () {
      if (state.first < 0 && !v.paused && !v.ended && !v.seeking && v.readyState >= 2 && v.videoWidth)
        state.first = Math.round(v.currentTime*1000);
    };
    var breaks = ['waiting','seeking','pause','emptied','loadstart','ended','error'];
    var starts = ['loadeddata','canplay','playing'];
    starts.forEach(function (e) { v.addEventListener(e,sample); });
    breaks.forEach(function (e) { v.addEventListener(e,clearSample); });
    state.detach = function () {
      starts.forEach(function (e) { v.removeEventListener(e,sample); });
      breaks.forEach(function (e) { v.removeEventListener(e,clearSample); });
      state.watching = state.detach = null;
    };
  }
  // Some station sites initialise a player muted even when the TV allows autoplay.
  if (v.muted) v.muted = false;
  if (v.paused && !v.ended && !v.error && (v.currentSrc || v.src) &&
      (!state.playAt || Date.now() - state.playAt >= 1200)) {
    state.playAt = Date.now();
    var p = v.play();
    if (p && p.catch) p.catch(function () {});
  }
  if ((v.error || v.paused || v.readyState < 3 || v.seeking) && state.release) {
    state.release();
    state.live.until = performance.now()+90000;
  }
  if (v.error) return -2;
  if (v.paused || v.ended || v.readyState < 2 || !v.videoWidth ||
      (!task.playing && (v.seeking || v.readyState < 3))) {
    state.first = -1;
    // On older televisions loading metadata and decoding can take longer
    // than selecting a station. Never restart after the new media is bound.
    return v.currentSrc || v.src || v.readyState >= 1 ? -5 : waiting;
  }
  var current = Math.round(v.currentTime * 1000);
  if (videoStopped(v)) {
    // Audio can continue to drive currentTime. Stop our own boost now,
    // then let Android confirm a sustained freeze before reloading.
    if (state.release) state.release();
    if (state.live) state.live.until = performance.now()+90000;
    return -14;
  }
  if (task.confirm && !task.playing) {
    if (!(state.first >= 0 && current > state.first)) {
      state.first = current;
      return -10;
    }
    state.detach();
  }
  state.ready = true;
  state.confirmedVideo = v;
  if ((ysp || mango || cctv) && state.activeVideo !== v) {
    state.activeVideo = v;
    state.suspend = function () {
      state.frames = null;
      if (state.pendingEnd) state.pendingEnd.clear();
      if (state.release) state.release();
      var left = performance.now(), pos = v.currentTime, live = state.live;
      function quiet() {
        v.muted = true;
        v.pause();
      }
      v.addEventListener('play',quiet);
      quiet();
      var all = document.querySelectorAll('video');
      for (var i=0;i<all.length;i++) {
        if (all[i] !== v) { all[i].muted = true; all[i].pause(); }
      }
      state.resume = function () {
        v.removeEventListener('play',quiet);
        state.resume = null;
        // Recover only the time spent away and only on a confirmed live
        // window. Never seek into an unbuffered region or over a gap.
        try {
          var away = (performance.now()-left)/1000;
          if (!live || live.video !== v || live.moves < 2 || away <= 0 || away > 12 ||
              v.seeking || v.ended || v.currentTime < pos || v.currentTime >= pos+away) return;
          var end = Math.min(containingEnd(v.seekable,v.currentTime),containingEnd(v.buffered,v.currentTime));
          var target = Math.min(pos+away,end-8);
          if (target > v.currentTime+0.5) v.currentTime = target;
        } catch (unsupported) {}
      };
      return v.paused && v.muted;
    };
  }
  if (task.playing && v.readyState >= 3 && !v.seeking) {
    // A broadcaster may restrict seeking. Its normal playback always wins.
    try { if (followLive(v)) return -6; } catch (ignored) {
      if (state.release) state.release();
    }
  }
  return current;
})
