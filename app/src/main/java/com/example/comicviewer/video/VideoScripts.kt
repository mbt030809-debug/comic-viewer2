package com.example.comicviewer.video

/**
 * [영상 계층 4: 웹 영상 제어] 웹 페이지의 영상에 넣는 JavaScript 모음.
 * 대상 영상 고르기(FS_V), 한 번에 하나만 재생, 앱 플레이어로 넘길 때 멈춤·잡아 두기·이어 재생, 주소 수집기(MEDIA_HOOK).
 *
 * 전체화면 한 번 = 영상 세션 하나(window.__cvS = {v: 대상 영상}).
 * - 만들기: 영상 꾹 누르기(__cvOpen) 또는 사이트 자체 전체화면 직후, 전체화면이 된 프레임(iframe 포함)이 한 번 정하고
 *   그 영상의 주소·위치·목록·길이를 앱에 직접 알린다(videoSession). 메인 프레임의 [VIDEO_INFO]는 알림이 없을 때만
 * - 쓰기: 이후 모든 스크립트(FS_V)는 세션 영상만 대상으로 함
 * - 버리기: 전체화면을 닫을 때 [SESSION_END]. 페이지 전체에 남는 '마지막으로 누른 영상' 같은 값은 두지 않는다
 * 영상 주소도 영상마다 붙인다(video.__cvMan: 그 영상이 불러온 HLS/DASH 목록, 영상을 다시 쓰면 지움).
 */
object VideoScripts {
    /**
     * (메인 프레임) 회전 직후 다시 열기: __cvWantFs=2면 합성 클릭 안에서 가장 잘 보이는 영상을 연다.
     * 꾹 눌러 여는 것은 모든 프레임의 [MEDIA_HOOK]이 한다. 화면 탭으로는 메뉴바·상태표시줄을 바꾸지 않는다(스와이프로만).
     */
    const val VIDEO_PICK = """(function(){
if(window.__cvPick)return;window.__cvPick=1;
document.addEventListener('click',function(e){
 if(window.__cvWantFs!=2)return;window.__cvWantFs=0;e.stopImmediatePropagation();e.preventDefault();
 var v=null,bs=0;[].forEach.call(document.querySelectorAll('video'),function(x){var b=x.getBoundingClientRect();
  var s=Math.max(0,Math.min(b.right,innerWidth)-Math.max(b.left,0))*Math.max(0,Math.min(b.bottom,innerHeight)-Math.max(b.top,0));
  if(s>bs){bs=s;v=x}});
 if(v&&window.__cvOpen)window.__cvOpen(v);
},true);
})()"""

    /**
     * 탭 없이 소리 켜고 시작하는 영상(광고 등)은 음소거. 최근 3초 안에 탭했거나 앱이 재생시킨 경우(__cvTap)는 그대로.
     * 미디어 이벤트는 버블링되지 않아 document 캡처 단계에서 받는다.
     */
    const val AUTOPLAY_MUTE = """(function(){
if(window.__cvMute)return;window.__cvMute=1;
function tap(){window.__cvTap=Date.now()}
['click','keydown'].forEach(function(t){window.addEventListener(t,tap,true)}); // 스크롤 터치는 제외
function chk(v){if(v&&v.tagName=='VIDEO'&&!v.muted&&!(Date.now()-(window.__cvTap||0)<3000))v.muted=true}
document.addEventListener('play',function(e){chk(e.target)},true);
[].forEach.call(document.querySelectorAll('video'),function(v){if(!v.paused)chk(v)});
})()"""

    /**
     * 모든 프레임에 페이지 스크립트보다 먼저 넣는다. 사용자가 누르지 않았는데 페이지·플레이어가 스스로 focus()를 부르면
     * 초점은 주되 화면은 옮기지 않는다(영상 플레이어가 뜨면서 처음 연 페이지가 영상 위치로 내려가던 문제).
     * 누른 직후(userActivation)의 초점과, 이를 모르는 옛 WebView에서는 원래대로 동작한다.
     */
    const val FOCUS_STILL = """(function(){
if(window.__cvFocus)return;window.__cvFocus=1;
[window.HTMLElement,window.SVGElement].forEach(function(C){
 var f=C&&C.prototype.focus;if(!f)return;
 C.prototype.focus=function focus(o){var u=navigator.userActivation;
  return f.call(this,u&&!u.isActive?Object.assign({},o,{preventScroll:true}):o)}});
})()"""

    /**
     * 모든 프레임에 페이지 스크립트보다 먼저 넣는 영상 주소 수집기(앱 플레이어용).
     * - XHR/fetch 응답 내용이 HLS(#EXTM3U)·DASH(<MPD)면 주소를 알림(확장자 없는·위장 주소, iframe 플레이어 포함)
     * - 직접 주소(mp4 등)로 재생되는 영상, DRM 사용 여부, 재생 위치를 알림
     * - 앱 플레이어로 넘길 때 모든 프레임의 영상 일시정지·잡아 두기/이어 재생(postMessage로 하위 프레임에 전달)
     * - 한 번에 영상 하나: 사용자가 탭해 재생한 영상이 있으면 다른 프레임 것까지 모두 멈춤
     */
    const val MEDIA_HOOK = """(function(){
if(window.__cvHook)return;window.__cvHook=1;
var seen={};
function B(){return window.__cvBridge}
function rep(u,k){try{if(k!='drm'){if(!u||!/^https?:/i.test(u))return;u=new URL(u,location.href).href}
 if(k=='hls'||k=='dash'){var L=window.__cvLd;if(L&&!L.v.__cvMan&&Date.now()-L.t<8000)L.v.__cvMan={u:u,k:k}}
 if(seen[k+u])return;seen[k+u]=1;var b=B();if(b&&b.mediaFound)b.mediaFound(u,k,location.href)}catch(e){}}
function sniff(t){if(typeof t!='string')return '';var s=t.slice(0,1024).replace(/^\uFEFF/,'').replace(/^\s+/,'');
 if(s.indexOf('#EXTM3U')==0)return 'hls';if(/<MPD[\s>]/.test(t.slice(0,4096)))return 'dash';return ''}
try{var XO=XMLHttpRequest.prototype.open,XS=XMLHttpRequest.prototype.send;
 XMLHttpRequest.prototype.open=function(m,u){this.__cvu=u;return XO.apply(this,arguments)};
 XMLHttpRequest.prototype.send=function(){var x=this;x.addEventListener('load',function(){try{
  if(x.responseType===''||x.responseType==='text'){var k=sniff(x.responseText);if(k)rep(x.responseURL||String(x.__cvu),k)}}catch(e){}});
  return XS.apply(this,arguments)}}catch(e){}
// 응답 앞부분(4KB)만 읽고 멈춤: 페이지가 받는 글·JSON 응답을 통째로 한 번 더 읽지 않게
function head(r){try{var b=r.clone().body;if(!b||!b.getReader)return;var rd=b.getReader(),dec=new TextDecoder(),t='',end=0;
 function fin(){if(end)return;end=1;try{var c=rd.cancel();if(c&&c.catch)c.catch(function(){})}catch(e){}var k=sniff(t);if(k)rep(r.url,k)}
 (function nx(){rd.read().then(function(x){if(x.done){fin();return}t+=dec.decode(x.value,{stream:true});if(t.length>=4096)fin();else nx()}).catch(function(){})})()}catch(e){}}
try{var F=window.fetch;if(F)window.fetch=function(){var p=F.apply(this,arguments);
 p.then(function(r){try{var ct=(r.headers.get('content-type')||'').toLowerCase(),cl=+(r.headers.get('content-length')||0);
  if(/mpegurl|dash|text|json|xml/.test(ct)||((!ct||/octet/.test(ct))&&cl>0&&cl<1048576))head(r)}catch(e){}}).catch(function(){});
 return p}}catch(e){}
try{var M=navigator.requestMediaKeySystemAccess;if(M)navigator.requestMediaKeySystemAccess=function(){rep('','drm');return M.apply(this,arguments)}}catch(e){}
document.addEventListener('loadstart',function(e){var v=e.target;if(v&&v.tagName=='VIDEO'){v.__cvMan=null;
 if(/^blob:/.test(v.currentSrc||v.src||''))window.__cvLd={v:v,t:Date.now()}}},true);
document.addEventListener('loadedmetadata',function(e){var v=e.target;if(v&&v.tagName=='VIDEO'&&/^https?:/i.test(v.currentSrc||''))rep(v.currentSrc,'file')},true);
var lt=0;document.addEventListener('timeupdate',function(e){var v=e.target,n=Date.now();
 if(v&&v.tagName=='VIDEO'&&!v.paused&&n-lt>1000){lt=n;var b=B();if(b&&b.videoTime)b.videoTime(v.currentTime)}},true);
['click','keydown','touchend'].forEach(function(t){window.addEventListener(t,function(){window.__cvTap=Date.now()},true)});
function all(f){[].forEach.call(document.querySelectorAll('video'),f)}
function bc(d){for(var i=0;i<window.frames.length;i++)try{window.frames[i].postMessage(d,'*')}catch(x){}}
document.addEventListener('play',function(e){var v=e.target;if(!v||v.tagName!='VIDEO')return;
 if(window.__cvHold){v.__cvPaused=1;try{v.pause()}catch(x){}return}
 if(Date.now()-(window.__cvTap||0)<3000){if(!v.__cvId)v.__cvId=Math.random().toString(36).slice(2);
  try{window.top.postMessage({__cv:'solo',id:v.__cvId},'*')}catch(x){}}},true);
window.addEventListener('message',function(e){var d=e.data;if(!d||!d.__cv)return;
 if(d.__cv=='pause'){window.__cvHold=1;all(function(v){if(!v.paused){v.__cvPaused=1;v.pause()}})}
 else if(d.__cv=='resume'){window.__cvHold=0;all(function(v){if(v.__cvPaused){v.__cvPaused=0;window.__cvTap=Date.now();if(d.t>=0){try{v.currentTime=d.t}catch(x){}}
   if(d.play){try{var p=v.play();if(p&&p.catch)p.catch(function(){})}catch(x){}}}})}
 else if(d.__cv=='unhold'){window.__cvHold=0;all(function(v){v.__cvPaused=0})}
 else if(d.__cv=='solo'){all(function(v){if(v.__cvId!==d.id&&!v.paused){try{v.pause()}catch(x){}}})}
 else if(d.__cv=='pos'){var S=window.__cvS,b=B();if(S&&S.v&&document.contains(S.v)&&b&&b.videoPos)b.videoPos(S.v.currentTime||0,isFinite(S.v.duration)?S.v.duration:0)}
 else if(d.__cv=='seek'){var m=null,ms=0;all(function(v){var s=v.clientWidth*v.clientHeight;if(s>ms){ms=s;m=v}});
  if(m){try{m.currentTime=Math.max(0,m.currentTime+d.d)}catch(x){}}}
 bc(d)});
// 영상 꾹 누르기: 손가락 하나로 영상 위를 450ms 움직이지 않고 누르면 그 영상 정보를 앱에 알림(진동).
// - 앱 플레이어 모드: 앱이 이 정보로 바로 전체화면을 연다(사이트 전체화면을 기다리지 않음)
// - 손을 떼는 순간(touchend = 사용자 동작) 그 영상을 사이트 전체화면으로도 연다. 클릭이 아니라서 사이트가 클릭을 막아도 열린다
//   (웹 플레이어 모드는 앱이 450ms에 손 뗌을 대신 보내 누르는 순간 열린다)
//   (웹 플레이어 모드는 이것으로 열고, 앱 플레이어 모드는 앱 플레이어가 실패할 때 웹 영상으로 이어 갈 자리로 뒤에 붙여 둔다)
// 누르는 동안 페이지의 길게 누르기 메뉴·선택은 막음
// 손 떼기(touchend)는 꾹 누르기가 성립했을 때만 막을 수 있게(passive:false) 붙인다. 늘 붙여 두면
// 손 뗄 때마다 페이지가 한가해질 때까지 플링(넘김)이 기다려 로딩 중 손 넘김이 굼뜸
var lp=null;
function blkOn(){window.addEventListener('touchend',lpEnd,{capture:true,passive:false})}
function blkOff(){window.removeEventListener('touchend',lpEnd,{capture:true})}
function vAt(e,x,y){try{var p=e.composedPath();for(var i=0;i<p.length;i++)if(p[i].tagName=='VIDEO')return p[i]}catch(z){}
 try{var els=document.elementsFromPoint(x,y);for(var j=0;j<els.length;j++)if(els[j].tagName=='VIDEO')return els[j]}catch(z){}return null}
// 그 자리를 덮는 영상(손 떼기 전에 플레이어가 영상 태그를 갈아끼운 경우 다시 찾기. 터치를 안 받는 영상도 위치로 찾음)
function vXY(x,y){var v=vAt({composedPath:function(){return[]}},x,y);if(v)return v;
 [].forEach.call(document.querySelectorAll('video'),function(c){var b=c.getBoundingClientRect();
  if(!v&&x>=b.left&&x<=b.right&&y>=b.top&&y<=b.bottom&&b.width>0)v=c});return v}
function inf(v){var M=v.__cvMan;return JSON.stringify({s:v.currentSrc||'',t:v.currentTime||0,m:M?M.u:'',k:M?M.k:'',
 n:document.querySelectorAll('video').length,d:isFinite(v.duration)?v.duration:0})}
function note(c){var b=B();if(b&&b.videoHoldNote)b.videoHoldNote(c)}
function lpOff(){if(lp&&!lp.held){clearTimeout(lp.tm);lp=null}}
window.addEventListener('touchstart',function(e){
 if(lp&&lp.end&&Date.now()-lp.end<1000)return;
 if(lp)clearTimeout(lp.tm);lp=null;
 if(e.touches.length!=1)return;
 var t=e.touches[0],v=vAt(e,t.clientX,t.clientY);if(!v)return;
 var L=lp={v:v,x:t.clientX,y:t.clientY,held:0,end:0};
 L.tm=setTimeout(function(){if(lp!==L)return;L.held=1;L.end=Date.now();
  window.__cvS={v:v};v.__cvPaused=1;blkOn(); // 이 영상이 이번 세션 대상, 앱 플레이어를 닫으면 이어 재생될 대상
  var b=B();if(b&&b.videoHold)b.videoHold(inf(v))},450)},{capture:true,passive:true});
window.addEventListener('touchmove',function(e){if(!lp||lp.held)return;var t=e.touches[0];
 if(e.touches.length!=1||Math.abs(t.clientX-lp.x)>10||Math.abs(t.clientY-lp.y)>10)lpOff()},{capture:true,passive:true});
function lpEnd(e){var L=lp;if(!L||e.touches.length)return;
 if(!L.held){clearTimeout(L.tm);lp=null;return}
 if(L.up)return;L.up=1;L.end=Date.now();blkOff();
 if(e.type!='touchend'||L.done)return; // 취소된 터치는 사용자 동작이 아니라 못 엶(앱이 앱 플레이어로 대신 엶)
 L.done=1;e.preventDefault(); // 이어지는 클릭(사이트의 재생/멈춤 등)이 생기지 않게
 var v=L.v;if(!document.contains(v)){v=vXY(L.x,L.y);note(v?'swap':'gone');if(!v)return}
 window.__cvOpen(v)}
window.addEventListener('touchend',function(e){if(lp&&lp.held&&!lp.up)return;lpEnd(e)},{capture:true,passive:true}); // 성립한 꾹 누르기는 위 blkOn 리스너가 처리
window.addEventListener('touchcancel',lpEnd,{capture:true,passive:true});
window.addEventListener('contextmenu',function(e){if(lp&&lp.held){e.preventDefault();e.stopImmediatePropagation()}},true);
// 영상 세션의 영상이 끝나면 전체화면 닫기
document.addEventListener('ended',function(e){var S=window.__cvS;if(!S||S.v!==e.target)return;
 try{var x=document.exitFullscreen||document.webkitExitFullscreen;if(x&&(document.fullscreenElement||document.webkitFullscreenElement)){var r=x.call(document);if(r&&r.catch)r.catch(function(){})}}catch(z){}},true);
// 사이트 전체화면을 못 열면(틀에 전체화면 허용 없음 등) 앱에 알림 → 앱 플레이어로 대신 연다. 세션은 그대로 둔다
window.__cvOpen=function(v){window.__cvS={v:v};function f(){note('reject')}
 try{var pp=v.play();if(pp&&pp.catch)pp.catch(function(){})}catch(z){}
 try{var q=v.requestFullscreen||v.webkitRequestFullscreen;if(q){var p=q.call(v);if(p&&p.catch)p.catch(f)}
  else if(v.webkitEnterFullscreen)v.webkitEnterFullscreen();else f()}catch(z){f()}};
// 꾹 누른 뒤(손 뗀 뒤 1초까지) 오는 클릭은 삼킴: 페이지가 눌린 것으로 처리하지 않게
window.addEventListener('click',function(e){var L=lp;if(!L||!L.end)return;
 if(Date.now()-L.end>1000){lp=null;return}
 e.stopImmediatePropagation();e.preventDefault()},true);
function most(r){var v=null,bs=0;[].forEach.call(r.querySelectorAll('video'),function(x){var b=x.getBoundingClientRect();
 var s=Math.max(0,Math.min(b.right,innerWidth)-Math.max(b.left,0))*Math.max(0,Math.min(b.bottom,innerHeight)-Math.max(b.top,0))*(x.paused?1:2);
 if(s>bs){bs=s;v=x}});return v}
function fsc(){var r=document.fullscreenElement||document.webkitFullscreenElement;if(!r){window.__cvS=null;return}
 var S=window.__cvS,v=(S&&S.v&&(r===S.v||r.contains(S.v)))?S.v:r.tagName=='VIDEO'?r:most(r);if(!v)return;
 window.__cvS={v:v};var b=B();
 if(b&&b.videoSession)b.videoSession(inf(v))}
document.addEventListener('fullscreenchange',fsc);document.addEventListener('webkitfullscreenchange',fsc);
})()"""

    /** 모든 프레임의 재생 중 영상 일시정지(앱 플레이어로 넘길 때) */
    const val FRAMES_PAUSE = "window.postMessage({__cv:'pause'},'*')"

    /** 탭을 가릴 때: 모든 프레임의 영상·소리를 멈추고 다시 재생되지 않게 잡아 둔다 */
    const val TAB_HIDE = "window.postMessage({__cv:'pause'},'*');[].forEach.call(document.querySelectorAll('audio'),function(m){try{m.pause()}catch(x){}})"

    /** 탭을 다시 보일 때: 잡아 둔 것만 풀고 자동 재생은 하지 않는다 */
    const val TAB_SHOW = "window.postMessage({__cv:'unhold'},'*')"

    /** [FRAMES_PAUSE]로 멈춘 영상만 위치 맞춰 이어 재생 */
    fun framesResume(t: Double, play: Boolean) = "window.postMessage({__cv:'resume',t:$t,play:$play},'*')"

    /** 본문 영상(화면 너비 절반 이상)을 탭 전에 미리 버퍼링. 첫 화면이 나올 때와 다 불러온 뒤에 실행한다(두 번째부터는 찾기만) */
    const val VIDEO_PRELOAD = """(function(){
if(window.__cvPre){window.__cvPre();return}
function run(){[].forEach.call(document.querySelectorAll('video'),function(v){
 if(v.preload!='auto'&&v.clientWidth>=window.innerWidth*0.5)v.preload='auto'})}
window.__cvPre=run;run();setTimeout(run,700);setTimeout(run,2000);setTimeout(run,5000);
})()"""

    /**
     * [웹 영상 제어] 전체화면 대상 영상 v를 고르는 유일한 기준. 모든 영상 스크립트가 이것만 쓴다.
     * 순서: 전체화면 요소가 영상 자체 → 사용자가 탭한 영상(그 안에 있으면) → 화면에 가장 많이 보이는 영상(재생 중 우대).
     * 쇼츠처럼 옆 영상이 같이 들어 있는 목록에서 첫 영상(이전 영상)을 잡던 문제를 막는다.
     * 전체화면 요소가 iframe이면 v=null(그 안 영상은 MEDIA_HOOK이 메시지로 처리), 다른 페이지 영상을 잘못 잡지 않는다.
     */
    private const val FS_V = """var r=document.fullscreenElement||document.webkitFullscreenElement||document,S=window.__cvS;
var v=(S&&S.v&&document.contains(S.v)&&(r===S.v||r.contains(S.v)))?S.v:r.tagName=='VIDEO'?r:r.tagName=='IFRAME'?null:(function(){
 var W=innerWidth,H=innerHeight,best=null,bs=0;
 [].forEach.call(r.querySelectorAll('video'),function(x){var b=x.getBoundingClientRect();
  var s=Math.max(0,Math.min(b.right,W)-Math.max(b.left,0))*Math.max(0,Math.min(b.bottom,H)-Math.max(b.top,0))*(x.paused?1:2);
  if(s>bs){bs=s;best=x}});return best})();"""

    /**
     * 전체화면 안에서 대상 영상만 남김: 다른 영상은 멈추고, 그 영상이 든 칸(옆 슬라이드)을 통째로 가린다.
     * 전체화면이 끝나면 가린 것을 되돌린다.
     */
    private const val FS_SOLO = """if(r!==document&&v){[].forEach.call(r.querySelectorAll('video'),function(x){if(x===v||x.contains(v))return;
 if(!x.paused){try{x.pause()}catch(e){}}
 var a=x;while(a.parentElement&&a.parentElement!==r&&!a.parentElement.contains(v))a=a.parentElement;
 if(a.contains(v))return;if(!a.__cvHid){a.__cvHid=1;a.__cvVis=a.style.visibility;a.style.visibility='hidden'}});
 if(!window.__cvSoloL){window.__cvSoloL=1;var f=function(){if(document.fullscreenElement||document.webkitFullscreenElement)return;
  [].forEach.call(document.querySelectorAll('*'),function(x){if(x.__cvHid){x.__cvHid=0;x.style.visibility=x.__cvVis||''}})};
  document.addEventListener('fullscreenchange',f);document.addEventListener('webkitfullscreenchange',f)}}"""

    /** 전체화면 영상 맞춤: 0=가로 맞춤, 1=세로 맞춤, 2=전체 보이게(contain) */
    fun videoFit(mode: Int) = """(function(){
$FS_V
$FS_SOLO
if(!v||!v.videoWidth)return;
var W=window.innerWidth,H=window.innerHeight,a=W/v.videoWidth,b=H/v.videoHeight,c=Math.min(a,b);
var t=$mode==0?a:($mode==1?b:c);
v.style.objectFit='contain';v.style.transformOrigin='center center';
v.style.transform=t==c?'':'scale('+(t/c)+')';
})()"""

    /** 전체화면 영상의 주소·재생 위치(앱 플레이어로 넘길 때) */
    /** (프레임 알림이 없을 때) 세션 시작: 대상 영상을 세션으로 정하고 주소(s)·위치(t)·목록(m, 종류 k)·영상 수(n)·길이(d) */
    const val VIDEO_INFO = """(function(){
$FS_V
if(!v)return '';window.__cvS={v:v};var M=v.__cvMan;
return JSON.stringify({s:v.currentSrc||'',t:v.currentTime||0,m:M?M.u:'',k:M?M.k:'',n:document.querySelectorAll('video').length,d:isFinite(v.duration)?v.duration:0});
})()"""

    /** 세션 끝: 대상 영상을 잊는다(전체화면을 닫을 때) */
    const val SESSION_END = "window.__cvS=null"

    const val VIDEO_PAUSE = """(function(){
$FS_V
if(v)v.pause();
})()"""

    /** 앱 플레이어에서 돌아올 때 웹 영상 위치 맞추고(t<0이면 멈춘 자리 그대로) 필요하면 이어서 재생 */
    fun videoResume(t: Double, play: Boolean) = """(function(){
$FS_V
if(!v)return;if($t>=0)v.currentTime=$t;window.__cvTap=Date.now();
if($play){try{var p=v.play();if(p&&p.catch)p.catch(function(){})}catch(x){}}
})()"""

    /** 전체화면 영상의 재생 위치·길이를 묻는다. 그 영상이 든 프레임이 __cvBridge.videoPos로 답한다 */
    const val ASK_POS = "window.postMessage({__cv:'pos'},'*')"

    fun videoSeek(sec: Int) = """(function(){
$FS_V
if(!v){if(r.tagName=='IFRAME')window.postMessage({__cv:'seek',d:$sec},'*');return}
var t=v.currentTime+($sec);
if(v.duration&&isFinite(v.duration))t=Math.min(t,v.duration);
v.currentTime=Math.max(0,t);
})()"""
}
