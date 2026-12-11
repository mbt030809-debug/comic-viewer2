package com.example.comicviewer.domain

/** 웹뷰에 주입하는 JavaScript 모음 (두쪽 보기, 이미지 위치 수집, 다음화 탐색, 광고 제거 박스) */
object WebScripts {
    /** 사용자가 탭한 <video>를 기억하고 앱에 알린다. __cvWantFs=1이면 클릭 제스처 안에서 바로 전체화면 요청 */
    const val VIDEO_PICK = """(function(){
if(window.__cvPick)return;window.__cvPick=1;
function openFs(){
 var vs=[].slice.call(document.querySelectorAll('video'));
 vs.sort(function(a,b){return b.clientWidth*b.clientHeight-a.clientWidth*a.clientHeight});
 var v=(window.__cvVideo&&document.contains(window.__cvVideo))?window.__cvVideo:vs[0];
 if(!v){__cvBridge.videoResult(false);return;}
 try{var pp=v.play();if(pp&&pp.catch)pp.catch(function(){})}catch(x){}
 try{
  var f=v.requestFullscreen||v.webkitRequestFullscreen;
  if(f){var p=f.call(v);if(p&&p.catch)p.catch(function(){__cvBridge.videoResult(false)});}
  else if(v.webkitEnterFullscreen){v.webkitEnterFullscreen();}
  else __cvBridge.videoResult(false);
 }catch(x){__cvBridge.videoResult(false)}
}
document.addEventListener('click',function(e){
 if(window.__cvWantFs){
  window.__cvWantFs=0;e.stopImmediatePropagation();e.preventDefault();openFs();return;
 }
 var v=null;
 try{var els=document.elementsFromPoint(e.clientX,e.clientY);
  for(var i=0;i<els.length;i++){if(els[i].tagName=='VIDEO'){v=els[i];break}}}catch(x){}
 if(!v&&e.target&&e.target.tagName=='VIDEO')v=e.target;
 if(v){window.__cvVideo=v;__cvBridge.videoPicked(true)}
 else{window.__cvVideo=null;__cvBridge.videoPicked(false)}
},true);
var IS_INT='a,button,input,textarea,select,label,summary,video,audio,[role=button],[role=link],[role=tab],[role=menuitem],[role=checkbox],[role=switch],[onclick],[contenteditable],.cv-keep';
document.addEventListener('click',function(e){
 if(e.defaultPrevented||!e.target||!e.target.closest)return;
 if(e.target.closest(IS_INT))return;
 var el=e.target;
 for(var i=0;i<4&&el&&el!==document.body;i++,el=el.parentElement){
  if(el.onclick||getComputedStyle(el).cursor==='pointer')return;
 }
 if(window.__cvBridge&&__cvBridge.toggleMenu)__cvBridge.toggleMenu();
},false);
})()"""

    /**
     * 첫 화면 이미지 먼저: 화면 안 이미지(최대 4장)를 높은 우선순위로 즉시 받고,
     * 그게 다 뜨면(또는 2.5초 뒤) 아래 5화면 안의 지연 로딩 이미지를 순서대로 낮은 우선순위로 미리 받는다.
     */
    const val IMG_FAST = """(function(){
if(window.__cvFast)return;window.__cvFast=1;
var N=['data-src','data-original','data-lazy-src','data-lazy','data-url','data-origin','data-echo','lazy-src','data-actualsrc'];
function lazySrc(i){for(var k=0;k<N.length;k++){var v=i.getAttribute(N[k]);if(v&&/^(https?:)?\/\/|^\/|\.(jpe?g|png|webp|gif)/i.test(v))return v}return null}
function load(i,pri){if(i.__cvf)return;i.__cvf=1;
 try{i.fetchPriority=pri}catch(e){}
 if(i.loading=='lazy')i.loading='eager';
 var d=lazySrc(i);
 if(d&&(!i.getAttribute('src')||i.src.indexOf('data:')==0||i.naturalWidth<2))i.src=d;}
function inRange(i,a,b){var r=i.getBoundingClientRect();return r.bottom>a&&r.top<b}
var stage=0,first=[],pend=0;
function tick(){if(document.fullscreenElement||document.webkitFullscreenElement)return;
 var H=window.innerHeight,imgs=document.images;
 if(stage==0){
  for(var k=0;k<imgs.length&&first.length<4;k++)if(inRange(imgs[k],0,H*1.2))first.push(imgs[k]);
  if(!first.length)return;
  first.forEach(function(i){load(i,'high')});stage=1;var t1=Date.now();
  var w=setInterval(function(){if(Date.now()-t1>2500||first.every(function(i){return i.complete})){clearInterval(w);stage=2;tick()}},150);
  return}
 if(stage<2)return;
 for(var k=0,n=0;k<imgs.length&&n<12;k++){var i=imgs[k];if(!i.__cvf&&inRange(i,-H,H*5)){load(i,'low');n++}}}
function soon(ms){if(pend)return;pend=1;setTimeout(function(){pend=0;tick()},ms)}
window.addEventListener('scroll',function(){soon(200)},{passive:true});
try{new MutationObserver(function(){soon(400)}).observe(document.documentElement,{childList:true,subtree:true})}catch(e){}
tick();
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
 if(seen[k+u])return;seen[k+u]=1;var b=B();if(b&&b.mediaFound)b.mediaFound(u,k,location.href)}catch(e){}}
function sniff(t){if(typeof t!='string')return '';var s=t.slice(0,1024).replace(/^\uFEFF/,'').replace(/^\s+/,'');
 if(s.indexOf('#EXTM3U')==0)return 'hls';if(/<MPD[\s>]/.test(t.slice(0,4096)))return 'dash';return ''}
try{var XO=XMLHttpRequest.prototype.open,XS=XMLHttpRequest.prototype.send;
 XMLHttpRequest.prototype.open=function(m,u){this.__cvu=u;return XO.apply(this,arguments)};
 XMLHttpRequest.prototype.send=function(){var x=this;x.addEventListener('load',function(){try{
  if(x.responseType===''||x.responseType==='text'){var k=sniff(x.responseText);if(k)rep(x.responseURL||String(x.__cvu),k)}}catch(e){}});
  return XS.apply(this,arguments)}}catch(e){}
try{var F=window.fetch;if(F)window.fetch=function(){var p=F.apply(this,arguments);
 p.then(function(r){try{var ct=(r.headers.get('content-type')||'').toLowerCase(),cl=+(r.headers.get('content-length')||0);
  if(/mpegurl|dash|text|json|xml/.test(ct)||((!ct||/octet/.test(ct))&&cl>0&&cl<1048576))
   r.clone().text().then(function(t){var k=sniff(t);if(k)rep(r.url,k)}).catch(function(){})}catch(e){}}).catch(function(){});
 return p}}catch(e){}
try{var M=navigator.requestMediaKeySystemAccess;if(M)navigator.requestMediaKeySystemAccess=function(){rep('','drm');return M.apply(this,arguments)}}catch(e){}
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
 else if(d.__cv=='resume'){window.__cvHold=0;all(function(v){if(v.__cvPaused){v.__cvPaused=0;window.__cvTap=Date.now();try{v.currentTime=d.t}catch(x){}
   if(d.play){try{var p=v.play();if(p&&p.catch)p.catch(function(){})}catch(x){}}}})}
 else if(d.__cv=='solo'){all(function(v){if(v.__cvId!==d.id&&!v.paused){try{v.pause()}catch(x){}}})}
 else if(d.__cv=='seek'){var m=null,ms=0;all(function(v){var s=v.clientWidth*v.clientHeight;if(s>ms){ms=s;m=v}});
  if(m){try{m.currentTime=Math.max(0,m.currentTime+d.d)}catch(x){}}}
 bc(d)});
})()"""

    /** 모든 프레임의 재생 중 영상 일시정지(앱 플레이어로 넘길 때) */
    const val FRAMES_PAUSE = "window.postMessage({__cv:'pause'},'*')"

    /** [FRAMES_PAUSE]로 멈춘 영상만 위치 맞춰 이어 재생 */
    fun framesResume(t: Double, play: Boolean) = "window.postMessage({__cv:'resume',t:$t,play:$play},'*')"

    /** 본문 영상(화면 너비 절반 이상)을 탭 전에 미리 버퍼링. 페이지 로드가 끝난 뒤 실행해 첫 화면 이미지와 다투지 않게 한다 */
    const val VIDEO_PRELOAD = """(function(){
if(window.__cvPre)return;window.__cvPre=1;
function run(){[].forEach.call(document.querySelectorAll('video'),function(v){
 if(v.preload!='auto'&&v.clientWidth>=window.innerWidth*0.5)v.preload='auto'})}
run();setTimeout(run,2000);setTimeout(run,5000);
})()"""

    /**
     * [웹 영상 제어] 전체화면 대상 영상 v를 고르는 유일한 기준. 모든 영상 스크립트가 이것만 쓴다.
     * 순서: 전체화면 요소가 영상 자체 → 사용자가 탭한 영상(그 안에 있으면) → 화면에 가장 많이 보이는 영상(재생 중 우대).
     * 쇼츠처럼 옆 영상이 같이 들어 있는 목록에서 첫 영상(이전 영상)을 잡던 문제를 막는다.
     * 전체화면 요소가 iframe이면 v=null(그 안 영상은 MEDIA_HOOK이 메시지로 처리), 다른 페이지 영상을 잘못 잡지 않는다.
     */
    private const val FS_V = """var r=document.fullscreenElement||document.webkitFullscreenElement||document;
var v=r.tagName=='VIDEO'?r:r.tagName=='IFRAME'?null:(window.__cvVideo&&r.contains(window.__cvVideo))?window.__cvVideo:(function(){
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

    /** 전체화면 전환 직후 일시정지됐으면 재생 유지 */
    const val VIDEO_PLAY = """(function(){
window.__cvTap=Date.now();
$FS_V
$FS_SOLO
if(v&&v.paused){try{var p=v.play();if(p&&p.catch)p.catch(function(){})}catch(x){}}
})()"""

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
    const val VIDEO_INFO = """(function(){
$FS_V
return v?JSON.stringify({s:v.currentSrc||'',t:v.currentTime||0}):'';
})()"""

    const val VIDEO_PAUSE = """(function(){
$FS_V
if(v)v.pause();
})()"""

    /** 앱 플레이어에서 돌아올 때 웹 영상 위치 맞추고 필요하면 이어서 재생 */
    fun videoResume(t: Double, play: Boolean) = """(function(){
$FS_V
if(!v)return;v.currentTime=$t;window.__cvTap=Date.now();
if($play){try{var p=v.play();if(p&&p.catch)p.catch(function(){})}catch(x){}}
})()"""

    fun videoSeek(sec: Int) = """(function(){
$FS_V
if(!v){if(r.tagName=='IFRAME')window.postMessage({__cv:'seek',d:$sec},'*');return}
var t=v.currentTime+($sec);
if(v.duration&&isFinite(v.duration))t=Math.min(t,v.duration);
v.currentTime=Math.max(0,t);
})()"""

    fun buildMainScript(two: Boolean, rtl: Boolean, gap: Int): String =
        SCRIPT.replace("__TWO__", "$two").replace("__RTL__", "$rtl").replace("__GAP__", "$gap")

    /** 이 사이트에 저장된 광고 제거 규칙(이미지 주소·위치·요소)이 하나라도 있는지 */
    const val HAS_AD_RULES = """(function(){try{var r=JSON.parse(localStorage.getItem('cv_ex')||'{}');
return !!((r.urls&&r.urls.length)||(r.idx&&r.idx.length)||(r.sels&&r.sels.length))}catch(e){return false}})()"""

    /** 페이지가 그려지기 시작하는 시점에 즉시 실행: CSS 선택자 선제 숨김 + 차단 URL 동기화 */
    const val EARLY_AD_SCRIPT = """(function(){
try{
 var r=JSON.parse(localStorage.getItem('cv_ex')||'{}');
 var sels=r.sels||[],urls=r.urls||[];
 if(window.__cvBridge&&window.__cvBridge.syncUrls)window.__cvBridge.syncUrls(location.host||'',JSON.stringify(urls));
 if(sels.length){
  var st=document.getElementById('cv-ad-css');
  if(!st){st=document.createElement('style');st.id='cv-ad-css';(document.head||document.documentElement).appendChild(st);}
  var css=sels.map(function(s){return s+'{display:none!important}'}).join('');
  if(st.textContent!==css)st.textContent=css;
 }
}catch(e){}
})()"""

    private const val SCRIPT = """(function(){
var o=window.__cvOpts=window.__cvOpts||{};o.two=__TWO__;o.rtl=__RTL__;o.gap=__GAP__;
if(window.__cvTimer){window.__cvTick();return}
var bx=null,anchor=null,anchorTaken=0,anchorDone=0,anchorTries=0,cnt=0,root=null,strips=[],spacer=null,bar=null;
function key(u){return (u||'').split('?')[0]}
function rules(){try{var r=JSON.parse(localStorage.getItem('cv_ex')||'{}');r.urls=r.urls||[];r.idx=r.idx||[];r.sels=r.sels||[];return r}catch(e){return {urls:[],idx:[],sels:[]}}}
function applyCss(r){try{
 var sels=(r&&r.sels)||[],st=document.getElementById('cv-ad-css');
 if(!sels.length){if(st)st.remove();return}
 if(!st){st=document.createElement('style');st.id='cv-ad-css';(document.head||document.documentElement).appendChild(st);}
 var css=sels.map(function(s){return s+'{display:none!important}'}).join('');
 if(st.textContent!==css)st.textContent=css;
}catch(e){}}
function syncUrls(r){try{if(window.__cvBridge&&window.__cvBridge.syncUrls)window.__cvBridge.syncUrls(location.host||'',JSON.stringify((r&&r.urls)||[]))}catch(e){}}
function saveRules(r){try{localStorage.setItem('cv_ex',JSON.stringify(r))}catch(e){}applyCss(r);syncUrls(r)}
function big(i){var src=i.currentSrc||i.src;
 if(i.__cvb!==undefined&&i.__cvbs===src)return i.__cvb;
 var w=i.naturalWidth,h=i.naturalHeight;
 if(!w||!h)return false;
 i.__cvbs=src;
 if(w<350||h<100||w/h>8)return(i.__cvb=false);
 var r=i.getBoundingClientRect();
 if(r.width==0){i.__cvbs=null;return true}
 return(i.__cvb=(r.width>=window.innerWidth*0.6));}
function takeAnchor(bigs){anchorTaken=1;
 for(var n=0;n<bigs.length;n++){var r=bigs[n].getBoundingClientRect();
  if(r.bottom>1&&r.height>0){anchor={cvi:bigs[n].__cvi,frac:r.top<0?(-r.top/r.height):0};return}}
 var h=document.documentElement.scrollHeight;if(h>0)anchor={ratio:window.scrollY/h}}
function restoreAnchor(){
 if(!anchor||anchorDone){window.__cvReady=1;return}
 anchorTries++;var y=null;
 if(anchor.cvi!==undefined){var cl=null,ready=true,k=strips[0].children;
  for(var n=0;n<k.length;n++){if(!k[n].complete||!k[n].naturalHeight)ready=false;if(k[n].__cvi===anchor.cvi){cl=k[n];break}}
  if(cl&&ready)y=cl.offsetTop+anchor.frac*cl.offsetHeight;}
 else if(strips[0].offsetHeight>window.innerHeight)y=anchor.ratio*strips[0].offsetHeight;
 if(userTouched){anchorDone=1;window.__cvReady=1;return}
 if(y!==null||anchorTries>40){if(y!==null){window.scrollTo(0,y);upd()}anchorDone=1;window.__cvReady=1}}
function lazySrc(i){var n=['data-src','data-original','data-lazy-src','data-lazy','data-url','data-origin','data-echo','lazy-src','data-actualsrc'];
 for(var k=0;k<n.length;k++){var v=i.getAttribute(n[k]);if(v&&/^(https?:)?\/\/|^\/|\.(jpe?g|png|webp|gif)/i.test(v))return v}
 return null}
var swept=0,userTouched=0;
try{window.addEventListener('touchstart',function(){userTouched=1},{passive:true,capture:true})}catch(e){}
function needSweep(imgs){return imgs.some(function(i){return !i.naturalWidth&&!lazySrc(i)&&i.loading!='lazy'&&(!i.getAttribute('src')||i.getBoundingClientRect().height>=100)})}
function sweep(){swept=1;var st=box('cv-diag','bottom:12px');st.textContent='두쪽 보기: 이미지 불러오는 중...';
 var y=0,n=0;(function step(){if(userTouched){st.remove();swept=2;tick();return}var H=window.innerHeight;window.scrollTo(0,y);y+=H*0.8;n++;
  if(y<document.documentElement.scrollHeight&&n<30)setTimeout(step,120);
  else setTimeout(function(){if(!userTouched)window.scrollTo(0,0);st.remove();swept=2;tick()},500)})();}
function collapse(e){e.style.display='none';var hs=[e];e.__cvhs=hs;var p=e.parentElement;
 while(p&&p!==document.body&&p!==document.documentElement&&!p.closest('.cv-keep')){
  var vis=[].some.call(p.children,function(c){if(c===e||c.style.display==='none'||getComputedStyle(c).display==='none')return false;
   return c.offsetHeight>0||/^(IMG|IFRAME|CANVAS|VIDEO)$/.test(c.tagName)||!!c.querySelector('img,iframe,canvas,video')});
  var txt=[].some.call(p.childNodes,function(n){return n.nodeType==3&&n.textContent.trim()});
  if(vis||txt)break;p.style.display='none';hs.push(p);p=p.parentElement}}
function mk(t,id,c){var d=document.createElement(t);if(id)d.id=id;if(c)d.className=c;return d}
function build(){
 var st=mk('style','cv-style');
 st.textContent='body>*:not(#cv-root):not(#cv-spacer):not(.cv-keep){display:none!important}html,body{margin:0!important;padding:0!important;background:#000!important;overflow:visible!important;height:auto!important;position:static!important;transform:none!important}#cv-root{position:fixed;top:0;height:100vh;z-index:2147483000;display:flex;background:#000;overflow:hidden}.cv-pane{flex:1;min-width:0;height:100%;overflow:hidden;position:relative}.cv-strip{width:100%;will-change:transform}.cv-strip img{width:100%;height:auto;display:block;max-width:none;margin:0}';
 document.head.appendChild(st);
 root=mk('div','cv-root');root.style.pointerEvents='none';
 for(var k=0;k<2;k++){var p=mk('div',null,'cv-pane'),s=mk('div',null,'cv-strip');p.appendChild(s);root.appendChild(p);strips.push(s);}
 spacer=mk('div','cv-spacer');
 document.body.appendChild(root);document.body.appendChild(spacer);
}
function add(i){var src=i.currentSrc||i.src;
 strips.forEach(function(s){var a=new Image();a.src=src;a.__cvi=i.__cvi;a.__cvsrc=src;
  var ref=null,k=s.children;for(var n=0;n<k.length;n++){if(k[n].__cvi>a.__cvi){ref=k[n];break}}
  s.insertBefore(a,ref);});}
function upd(full){if(!root)return;
 var H=window.innerHeight,y=window.scrollY;
 root.style.flexDirection=o.rtl?'row-reverse':'row';root.style.gap=o.gap+'px';
 root.style.width='100%';root.style.left='0';
 strips[0].style.transform='translate3d(0,'+(-y)+'px,0)';
 strips[1].style.transform='translate3d(0,'+(-(y+H))+'px,0)';
 if(full!==false)spacer.style.height=Math.max(strips[0].offsetHeight,H)+'px';}
function rebuild(){strips.forEach(function(s){s.innerHTML=''});
 [].forEach.call(document.images,function(i){i.__cva=0});tick();}
var lastScroll=0,lastTick=0,t0=Date.now();
function fs(){return document.fullscreenElement||document.webkitFullscreenElement}
function tick(){if(fs())return;var nw=Date.now();if(root&&nw-lastScroll<300&&nw-lastTick<1500)return;
 lastTick=nw;
 try{tick0()}catch(e){window.__cvErr=String(e&&e.message||e);if(!window.__cvErrShown){window.__cvErrShown=1;var d=box('cv-err','bottom:12px;border-color:#FF7A87');d.textContent='두쪽 보기 오류: '+window.__cvErr;setTimeout(function(){d.remove()},8000)}}}
function tick0(){
 var imgs=[].slice.call(document.images).filter(function(i){return !i.closest('#cv-root')});
 imgs.forEach(function(i){
  if(i.__cvi===undefined)i.__cvi=cnt++;
  var d=lazySrc(i);
  if(d&&Date.now()-t0>(o.two?1200:4000)&&!i.__cvl&&(!i.src||i.src.indexOf('data:')==0||i.naturalWidth<2)&&
   (o.two||i.getBoundingClientRect().top<window.innerHeight*2)){
   i.__cvl=1;i.loading='eager';i.src=d;}
  else if(o.two&&i.loading=='lazy')i.loading='eager';
 });
 var r=rules();applyCss(r);
 if(!o.two){imgs.forEach(function(i){if(r.urls.indexOf(key(i.currentSrc||i.src))>=0&&!i.__cvhid){collapse(i);i.__cvhid=1}});
  r.sels.forEach(function(sl){try{[].forEach.call(document.querySelectorAll(sl),function(e){if(e.style.display!=='none')collapse(e)})}catch(x){}})}
 var bigs=imgs.filter(big).sort(function(a,b){return a.__cvi-b.__cvi});
 bigs.forEach(function(i,k){i.__cvk=k;
  var ex=r.urls.indexOf(key(i.currentSrc||i.src))>=0||r.idx.indexOf(k)>=0;i.__cvx=ex;
  if(o.two)return;
  if(ex){if(!i.__cvhid){collapse(i);i.__cvhid=1}return}
  if(i.__cvhid){(i.__cvhs||[i]).forEach(function(el){el.style.display=''});i.__cvhid=0}
 });
 if(!o.two)return;
 if(root){var live={};imgs.forEach(function(i){live[i.__cvi]=1});strips.forEach(function(s){[].slice.call(s.children).forEach(function(c){if(!live[c.__cvi])c.remove()})})}
 if(!anchorTaken)takeAnchor(bigs);
 if(!root){if(swept==0&&needSweep(imgs)){sweep();return}if(swept==1)return;if(!bigs.length)return;build()}
 bigs.forEach(function(i){if(i.__cva||i.__cvx)return;i.__cva=1;add(i);});
 upd();restoreAnchor();
}
window.__cvImgs=function(){var out=[],y=window.scrollY;
 if(root){var k=strips[0].children;for(var n=0;n<k.length;n++)out.push({s:k[n].__cvsrc||k[n].src,t:k[n].offsetTop,h:k[n].offsetHeight})}
 else{[].slice.call(document.images).filter(function(i){return !i.closest('#cv-root')&&big(i)}).forEach(function(i){var q=i.getBoundingClientRect();if(q.height>0)out.push({s:i.currentSrc||i.src,t:q.top+y,h:q.height})})
  out.sort(function(a,b){return a.t-b.t})}
 var blk=[];if(!root){[].slice.call(document.querySelectorAll('img,iframe,canvas,video')).forEach(function(e){if(e.closest('#cv-root')||e.closest('.cv-keep')||(e.tagName=='IMG'&&big(e)))return;var q=e.getBoundingClientRect();if(q.height>=10&&q.width>0)blk.push({t:q.top+y,h:q.height})})}
 return JSON.stringify({imgs:out,blk:blk})};
window.__cvTick=tick;
window.__cvNext=function(click){
 var c=document.querySelector('a[rel=next][href]');
 if(!c){var re=/다음\s*(화|회|편|话|話)|next\s*(ep|episode|chapter)|^\s*(다음|next)\s*${'$'}/i;
  var as=[].slice.call(document.querySelectorAll('a,button'));
  for(var n=0;n<as.length;n++){var a=as[n];if(a.closest('.cv-keep'))continue;
   var t=(a.innerText||a.title||a.getAttribute('aria-label')||'').trim();
   if(t.length>0&&t.length<=14&&re.test(t)){c=a;break}}}
 if(!c)return '';
 if(click)c.click();return c.href||'1';};
function btn(t,f,p){var b=mk('button');b.textContent=t;b.style.cssText='margin:4px;padding:0 18px;height:40px;border:0;border-radius:20px;font:600 14px Roboto,sans-serif;'+(p?'background:#A67B5B;color:#FFFFFF':'background:#342F2B;color:#F4F2F0');b.onclick=function(ev){ev.stopPropagation();f()};return b}
function box(id,css){var d=mk('div',id,'cv-keep');d.style.cssText='position:fixed;left:10px;right:10px;z-index:2147483647;color:#ECEDF4;font:500 14px/1.45 Roboto,sans-serif;text-align:center;padding:12px;border-radius:20px;background:rgba(27,28,36,.96);border:1px solid rgba(255,255,255,.09);box-shadow:0 6px 22px rgba(0,0,0,.5);'+css;document.body.appendChild(d);return d}
function ovl(a,b){var w=Math.min(a.right,b.right)-Math.max(a.left,b.left),h=Math.min(a.bottom,b.bottom)-Math.max(a.top,b.top);return(w>0&&h>0)?w*h:0}
function setRect(l,t,w,h){var W=window.innerWidth,H=window.innerHeight;w=Math.max(40,Math.min(w,W));h=Math.max(40,Math.min(h,H));
 l=Math.max(0,Math.min(l,W-w));t=Math.max(0,Math.min(t,H-h));
 bx.style.left=l+'px';bx.style.top=t+'px';bx.style.width=w+'px';bx.style.height=h+'px';}
function drag(el,fn){el.addEventListener('pointerdown',function(e){e.stopPropagation();e.preventDefault();el.setPointerCapture(e.pointerId);
 var sx=e.clientX,sy=e.clientY,r=bx.getBoundingClientRect();
 function mv(ev){fn(ev.clientX-sx,ev.clientY-sy,r)}
 function up(){el.removeEventListener('pointermove',mv);el.removeEventListener('pointerup',up);el.removeEventListener('pointercancel',up)}
 el.addEventListener('pointermove',mv);el.addEventListener('pointerup',up);el.addEventListener('pointercancel',up)})}
function mkBox(){var W=window.innerWidth,H=window.innerHeight;
 bx=mk('div','cv-box','cv-keep');
 bx.style.cssText='position:fixed;z-index:2147483646;left:'+(W*0.1)+'px;top:'+(H*0.3)+'px;width:'+(W*0.8)+'px;height:'+(H*0.25)+'px;border:2px solid #A67B5B;background:rgba(166,123,91,.16);border-radius:6px;touch-action:none;box-sizing:border-box';
 document.body.appendChild(bx);
 drag(bx,function(dx,dy,r){setRect(r.left+dx,r.top+dy,r.width,r.height)});
 [['nw',0,0],['ne',1,0],['sw',0,1],['se',1,1]].forEach(function(c){
  var h=mk('div',null,'cv-keep');
  h.style.cssText='position:absolute;width:44px;height:44px;border-radius:50%;background:radial-gradient(circle,#fff 0,#fff 8px,#A67B5B 8px,#A67B5B 11px,transparent 11.5px);touch-action:none;'+(c[1]?'right':'left')+':-18px;'+(c[2]?'bottom':'top')+':-18px';
  bx.appendChild(h);
  drag(h,function(dx,dy,r){var l=r.left,t=r.top,w=r.width,hh=r.height;
   if(c[1])w=r.width+dx;else{l=r.left+dx;w=r.width-dx}
   if(c[2])hh=r.height+dy;else{t=r.top+dy;hh=r.height-dy}
   if(w<40){if(!c[1])l=r.right-40;w=40}if(hh<40){if(!c[2])t=r.bottom-40;hh=40}
   setRect(l,t,w,hh)})});}
function selOf(e){var s=e.id?'#'+CSS.escape(e.id):e.tagName.toLowerCase()+(e.classList.length?'.'+[].map.call(e.classList,CSS.escape).join('.'):'');return s}
function applyBox(mode){var b=bx.getBoundingClientRect(),r=rules(),hits=[];
 [].slice.call(document.images).forEach(function(i){var o2=i;
  if(i.closest('#cv-root')){o2=null;[].forEach.call(document.images,function(x){if(x.__cvi===i.__cvi&&!x.closest('#cv-root'))o2=x});if(o2)o2.__cvsrc=i.__cvsrc}
  if(!o2||o2.closest('.cv-keep'))return;
  var q=i.getBoundingClientRect(),a=q.width*q.height;if(a<=0)return;
  if(ovl(b,q)/a>=0.6&&hits.indexOf(o2)<0)hits.push(o2)});
 var n=0;
 hits.forEach(function(o2){var src=key(o2.__cvsrc||o2.currentSrc||o2.src);
  if(mode=='pos'&&o2.__cvk!==undefined){if(r.idx.indexOf(o2.__cvk)<0)r.idx.push(o2.__cvk)}
  else if(r.urls.indexOf(src)<0)r.urls.push(src);n++});
 if(!n){var cx=b.left+b.width/2,cy=b.top+b.height/2,pst=document.createElement('style'),els,e=null;pst.textContent='*{pointer-events:auto!important}';document.head.appendChild(pst);els=document.elementsFromPoint(cx,cy);pst.remove();
  for(var k=0;k<els.length;k++){var x=els[k];if(x===document.documentElement||x===document.body||x.closest('.cv-keep')||x.closest('#cv-root'))continue;e=x;break}
  if(e){while(e.parentElement&&e.parentElement!==document.body){var pr=e.parentElement.getBoundingClientRect();
    if(pr.left>=b.left-12&&pr.right<=b.right+12&&pr.top>=b.top-12&&pr.bottom<=b.bottom+12)e=e.parentElement;else break}
   var sl=selOf(e);if(document.querySelectorAll(sl).length<=5){r.sels=r.sels||[];if(r.sels.indexOf(sl)<0)r.sels.push(sl);collapse(e);n=1}}}
 saveRules(r);rebuild();return n}
window.__cvEx=function(on){if(bar){bar.remove();bar=null}if(bx){bx.remove();bx=null}
 try{if(window.__cvBridge&&window.__cvBridge.setAdMode)window.__cvBridge.setAdMode(!!on)}catch(e){}
 if(on){mkBox();bar=box('cv-ui','top:36px');
  var msg=document.createElement('div');msg.textContent='광고에 박스를 맞추기';msg.style.cssText='color:#A3A5B8;margin:0 0 6px';bar.appendChild(msg);
  var res=document.createElement('div');res.style.cssText='color:#A67B5B;margin-top:4px';
  bar.appendChild(btn('이 화',function(){res.textContent=applyBox('url')+'개 제거'},1));
  bar.appendChild(btn('모든 화',function(){res.textContent=applyBox('pos')+'개 제거'},1));
  bar.appendChild(btn('종료',function(){window.__cvEx(false)}));
  bar.appendChild(btn('초기화',function(){saveRules({urls:[],idx:[],sels:[]});location.reload()}));
  bar.appendChild(res);}};
window.addEventListener('scroll',function(){lastScroll=Date.now();upd(false)},{passive:true});window.addEventListener('resize',function(){upd()});
var moPending=0;
try{
 var r0=rules();applyCss(r0);syncUrls(r0);
 new MutationObserver(function(){
  if(moPending)return;
  moPending=1;
  setTimeout(function(){moPending=0;if(!fs())tick0()},250);
 }).observe(document.documentElement,{childList:true,subtree:true});
}catch(e){}
window.__cvTimer=setInterval(tick,800);tick();
})()"""
}
