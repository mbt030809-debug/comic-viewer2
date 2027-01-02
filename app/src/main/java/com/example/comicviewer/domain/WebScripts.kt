package com.example.comicviewer.domain

/** 웹뷰에 주입하는 JavaScript 모음 (두쪽 보기, 이미지 위치 수집, 광고 제거 박스). 영상 스크립트는 video.VideoScripts */
object WebScripts {
    /**
     * 첫 화면 이미지 먼저: 화면 안 이미지(최대 4장)를 높은 우선순위로 즉시 받고,
     * 그게 다 뜨면(또는 2.5초 뒤) 아래 5화면 안의 지연 로딩 이미지를 순서대로 낮은 우선순위로 미리 받는다.
     */
    const val IMG_FAST = """(function(){
if(window.__cvFast)return;window.__cvFast=1;
var N=['data-src','data-original','data-lazy-src','data-lazy','data-url','data-origin','data-echo','lazy-src','data-actualsrc'];
function lazySrc(i){for(var k=0;k<N.length;k++){var v=i.getAttribute(N[k]);if(v&&/^(https?:)?\/\/|^\/|\.(jpe?g|png|webp|gif)/i.test(v))return v}return null}
function load(i,pri){if(i.__cvf)return;i.__cvf=Date.now();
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
  var w=setInterval(function(){if(Date.now()-t1>700||first.every(function(i){return i.complete})){clearInterval(w);stage=2;tick()}},60);
  return}
 if(stage<2)return;
 // 한꺼번에 받는 수는 16장까지(8초 넘게 안 오는 것은 세지 않음). 한 장 끝날 때마다 아래의 load 이벤트가 이어서 부른다
 var n=0,now=Date.now();for(var k=0;k<imgs.length;k++){var f=imgs[k].__cvf;if(f&&now-f<8000&&!imgs[k].complete)n++}
 for(var k=0;k<imgs.length&&n<16;k++){var i=imgs[k];if(!i.__cvf&&inRange(i,-H,H*10)){load(i,'low');n++}}}
function soon(ms){if(pend)return;pend=1;setTimeout(function(){pend=0;tick()},ms)}
window.addEventListener('scroll',function(){soon(100)},{passive:true});
['load','error'].forEach(function(t){document.addEventListener(t,function(e){if(e.target&&e.target.tagName=='IMG')soon(100)},true)});
try{new MutationObserver(function(){soon(stage?300:60)}).observe(document.documentElement,{childList:true,subtree:true})}catch(e){}
tick();
})()"""

    /** 뒤로·앞으로 가서 메모리에서 되살아난 페이지를 앱에 알린다(최상위 프레임만) */
    const val RESTORED = """(function(){if(window.top!==window)return;
window.addEventListener('pageshow',function(e){if(e.persisted&&window.__cvBridge&&window.__cvBridge.pageRestored)window.__cvBridge.pageRestored(location.href)})})()"""

    /**
     * 다음 화 미리 받기: 웹툰 페이지(큰 그림 3장 이상)를 절반 넘게 읽으면 같은 사이트의 '다음 화' 페이지를 한 번 읽어
     * 앞쪽 그림 6장을 받아 둔다. 다음 화를 열면 그 그림이 캐시에서 바로 나온다. 데이터 절약 모드에서는 하지 않는다.
     * 결제·로그인 등 열기만 해도 일이 생길 수 있는 주소는 건드리지 않는다.
     * 다른 서버로 가는 링크는 손을 대는 순간 미리 연결만 해 둔다.
     */
    const val NEXT_PREP = """(function(){
if(window.__cvNext||window.top!==window)return;window.__cvNext=1;
var con={};
document.addEventListener('touchstart',function(e){try{var a=e.target&&e.target.closest&&e.target.closest('a[href]');
 if(!a||!/^https?:/.test(a.href)||a.origin==location.origin||con[a.origin])return;con[a.origin]=1;
 var l=document.createElement('link');l.rel='preconnect';l.href=a.origin;(document.head||document.documentElement).appendChild(l)}catch(x){}},{passive:true,capture:true});
var N=['data-src','data-original','data-lazy-src','data-lazy','data-url','data-origin','data-echo','lazy-src','data-actualsrc'];
var BAD=/log-?(in|out)|sign-?(in|up|out)|purchase|payment|\b(buy|pay|order|cart|coins?|tickets?|rent)\b|delete|remove|download|구매|결제|대여|소장|이용권|충전|삭제|로그/i;
var TXT=/^[\s<\[(]*(다음\s*(화|편|회|회차|글|에피소드)?(\s*보기)?|next(\s*(ep(isode)?|chapter))?)[\s>›»→\])]*$/i;
function ok(a){try{return a&&/^https?:/.test(a.href)&&a.origin==location.origin&&(a.pathname+a.search)!=(location.pathname+location.search)&&
 !a.hasAttribute('download')&&!BAD.test(decodeURIComponent(a.pathname+a.search)+' '+a.textContent+' '+a.className+' '+a.id)}catch(e){return false}}
function next(){var r=document.querySelector('a[rel~="next"][href]');if(ok(r))return r.href;
 var as=document.querySelectorAll('a[href]');
 for(var k=0;k<as.length;k++){var a=as[k],im=a.querySelector('img[alt]');
  if([a.textContent,a.title,a.getAttribute('aria-label'),im&&im.alt].some(function(s){return s&&TXT.test(s.trim())})&&ok(a))return a.href}
 return null}
function bigs(){return [].filter.call(document.images,function(i){return i.naturalWidth>=350&&i.naturalHeight>=500})}
var done=0,keep=[];window.__cvNextKeep=keep;
function go(){if(done)return;
 var d=document.scrollingElement||document.documentElement;if(window.scrollY+window.innerHeight<d.scrollHeight*0.5)return;
 if(navigator.connection&&navigator.connection.saveData){done=1;return}
 var b=bigs();if(b.length<3)return;var u=next();if(!u)return;done=1;
 var hosts={},cur={};b.forEach(function(i){try{hosts[new URL(i.currentSrc||i.src).host]=1}catch(e){}});
 [].forEach.call(document.images,function(i){cur[i.currentSrc||i.src]=1});
 fetch(u,{credentials:'include',priority:'low'}).then(function(r){
  if(!r.ok||new URL(r.url).origin!=location.origin||!/html/i.test(r.headers.get('content-type')||''))return '';return r.text()}).then(function(t){
  if(!t)return;var doc=new DOMParser().parseFromString(t,'text/html'),n=0;
  [].some.call(doc.querySelectorAll('img'),function(i){var s=null;
   for(var k=0;k<N.length&&!s;k++){var v=i.getAttribute(N[k]);if(v&&/^(https?:)?\/\/|^\/|\.(jpe?g|png|webp|gif)/i.test(v))s=v}
   s=s||i.getAttribute('src');if(!s||/^data:/i.test(s))return false;
   try{s=new URL(s.trim(),u).href;if(cur[s]||!hosts[new URL(s).host])return false}catch(e){return false}
   cur[s]=1;var g=new Image();try{g.fetchPriority='low'}catch(e){}g.src=s;keep.push(g);return ++n>=6})}).catch(function(){})}
var p=0;window.addEventListener('scroll',function(){if(p||done)return;p=1;setTimeout(function(){p=0;go()},500)},{passive:true});
})()"""

    /** 우회를 막 배운 서버([domain]과 하위 도메인)의 못 받은 그림만 다시 요청(페이지 전체를 다시 불러오지 않음) */
    fun retryImages(domain: String): String = """(function(D){[].forEach.call(document.images,function(i){try{
var s=i.currentSrc||i.src;if(!s||(i.complete&&i.naturalWidth))return;var h=new URL(s,location.href).hostname;
if(h!==D&&h.slice(-D.length-1)!=='.'+D)return;var o=i.getAttribute('src');if(o==null)return;i.setAttribute('src','');i.setAttribute('src',o)}catch(e){}})})(""" +
        org.json.JSONObject.quote(domain) + ")"

    /**
     * 그림 위치 목록 읽기(경계 멈춤·자동넘김). 두쪽 보기·광고 규칙 스크립트가 들어가 있으면 그 __cvImgs를 쓰고,
     * 없으면(한쪽 보기 + 이 사이트 광고 규칙 없음) 같은 기준으로 여기서 바로 잰다. 주입 여부와 상관없이 항상 결과가 나온다.
     */
    const val IMGS_QUERY = """(function(){if(window.__cvImgs)return window.__cvImgs();
var y=window.scrollY,W=window.innerWidth*0.6,out=[],blk=[];
[].forEach.call(document.querySelectorAll('img,iframe,canvas,video'),function(e){if(e.closest('.cv-keep'))return;var q=e.getBoundingClientRect();
 if(e.tagName=='IMG'){var w=e.naturalWidth,h=e.naturalHeight;
  if(w>=350&&h>=100&&w/h<=8&&q.width>=W){if(q.height>0)out.push({s:e.currentSrc||e.src,t:q.top+y,h:q.height});return}}
 if(q.height>=10&&q.width>0)blk.push({t:q.top+y,h:q.height})});
out.sort(function(a,b){return a.t-b.t});return JSON.stringify({imgs:out,blk:blk})})()"""

    fun buildMainScript(two: Boolean, rtl: Boolean, gap: Int): String =
        SCRIPT.replace("__TWO__", "$two").replace("__RTL__", "$rtl").replace("__GAP__", "$gap")

    /** 이 사이트에 저장된 광고 제거 규칙(이미지 주소·위치·요소)이 하나라도 있는지 */
    const val HAS_AD_RULES = """(function(){try{var r=JSON.parse(localStorage.getItem('cv_ex')||'{}');
return !!((r.urls&&r.urls.length)||(r.idx&&r.idx.length)||(r.sels&&r.sels.length))}catch(e){return false}})()"""

    /** 사이트 규칙(r)을 CSS로: 요소 선택자 + 막은 광고 이미지 주소(절대·프로토콜 생략·같은 사이트 경로 세 가지 표기).
     *  물음표가 있는 주소는 전체가 같을 때만 숨긴다(앞부분만 보면 id=1 규칙이 id=12 그림까지 숨김) */
    private const val AD_CSS_FN = """function cvAdCss(r){var c='',h=location.protocol+'//'+location.host;
 function q(x){var v=x.replace(/["\\]/g,'\\$&');
  return (x.indexOf('?')<0?'img[src^="'+v+'"]':'img[src="'+v+'"],img[src^="'+v+'#"]')+'{display:none!important}'}
 (r.sels||[]).forEach(function(s){c+=s+'{display:none!important}'});
 (r.urls||[]).concat(r.au||[]).forEach(function(u){if(!u||u.indexOf('http')!=0)return;
  c+=q(u)+q(u.replace(/^https?:/,''));if(u.indexOf(h+'/')==0)c+=q(u.substring(h.length))});
 return c}"""

    /**
     * 문서 시작 스크립트(사이트 스크립트·첫 그리기보다 먼저): 내장 광고 서버 자리 숨김(모든 프레임),
     * 이 사이트 규칙의 숨김 CSS·막을 주소 동기화(최상위 프레임), 위치 규칙·막은 이미지가 있으면 규칙 스크립트도 바로 시작.
     */
    fun adStartScript(genericCss: String): String = AD_START
        .replace("__GEN__", org.json.JSONObject.quote(genericCss))
        .replace("__MAIN__", buildMainScript(false, false, 0))

    private const val AD_START = """(function(){if(window.__cvAdStart)return;window.__cvAdStart=1;
$AD_CSS_FN
function put(id,css){var d=document.documentElement;if(!css||!d||document.getElementById(id))return;
 var st=document.createElement('style');st.id=id;st.textContent=css;(document.head||d).appendChild(st)}
try{put('cv-ad-gen',__GEN__);
 if(window.top!==window)return;
 var r=JSON.parse(localStorage.getItem('cv_ex')||'{}');if(r.av!==2)r.au=[];var all=(r.urls||[]).concat(r.au||[]);
 if(window.__cvBridge&&window.__cvBridge.syncUrls)window.__cvBridge.syncUrls(location.host||'',JSON.stringify(all));
 put('cv-ad-css',cvAdCss(r));
 if(r.idx&&r.idx.length){__MAIN__} // 위치 규칙만 그림 크기를 봐야 함. 주소·요소 규칙은 위 CSS·요청 차단으로 충분
}catch(e){}})()"""

    private const val SCRIPT = """(function(){
var o=window.__cvOpts=window.__cvOpts||{};o.two=__TWO__;o.rtl=__RTL__;o.gap=__GAP__;
if(window.__cvTimer){window.__cvTick();return}
var bx=null,anchor=null,anchorTaken=0,anchorDone=0,anchorTries=0,cnt=0,root=null,strips=[],spacer=null,bar=null;
// 저장할 주소: 물음표가 있으면 전체 주소(# 뒤는 뺌). AdBlockStore.key 와 같은 규칙
function key(u){u=u||'';return u.indexOf('?')<0?u:u.split('#')[0]}
// 전체 주소가 같거나, 물음표 없는 규칙이 물음표 앞부분과 같으면 해당
function has(s,u){return !!u&&(s.has(key(u))||s.has(u.split('?')[0]))}
$AD_CSS_FN
// 저장된 글자(raw)가 그대로면 앞서 푼 규칙(r)·CSS·찾기용 Set(u=urls, a=au)을 다시 쓴다.
// r을 직접 고치는 곳은 raw를 비우고(저장 전에 오류가 나면 다시 읽게) 같은 Set도 고친 뒤 saveRules를 부른다
var rc={raw:null,r:null,css:null,u:null,a:null};
function hold(raw,r){rc.u=new Set(r.urls);rc.a=new Set(r.au);rc.css=null;rc.r=r;rc.raw=raw;return r}
function rules(){try{var s=localStorage.getItem('cv_ex')||'{}';if(s===rc.raw)return rc.r;
 var r=JSON.parse(s);r.urls=r.urls||[];r.idx=r.idx||[];r.sels=r.sels||[];if(r.av!==2){r.au=[];r.av=2}r.au=r.au||[];return hold(s,r)}catch(e){return hold(null,{urls:[],idx:[],sels:[],au:[],av:2})}}
function learn(r,src){rc.raw=null;r.au.push(src);if(r.au.length>100)r.au.shift();rc.a=new Set(r.au)}
function applyCss(r){try{
 var css=rc.css===null?(rc.css=cvAdCss(r)):rc.css,st=document.getElementById('cv-ad-css');
 if(!css){if(st)st.remove();return}
 if(!st){st=document.createElement('style');st.id='cv-ad-css';(document.head||document.documentElement).appendChild(st);}
 if(st.textContent!==css)st.textContent=css;
}catch(e){}}
function syncUrls(r){try{if(window.__cvBridge&&window.__cvBridge.syncUrls)window.__cvBridge.syncUrls(location.host||'',JSON.stringify(((r&&r.urls)||[]).concat((r&&r.au)||[])))}catch(e){}}
function before(imgs,i){return imgs.every(function(x){return x.__cvi>=i.__cvi||(x.complete&&!(lazySrc(x)&&x.naturalWidth<2))})}
function settled(imgs,i){return document.readyState==='complete'&&before(imgs,i)}
function blk(i){var u=i.currentSrc||i.src;return has(rc.u,u)||has(rc.a,u)}
function saveRules(r){var s=null;try{var t=JSON.stringify(r);localStorage.setItem('cv_ex',t);s=t}catch(e){}hold(s,r);applyCss(r);syncUrls(r)}
function big(i){var src=i.currentSrc||i.src;
 if(i.__cvb!==undefined&&i.__cvbs===src)return i.__cvb;
 var w=i.naturalWidth,h=i.naturalHeight;
 if(!w||!h)return false;
 i.__cvbs=src;
 if(w<350||h<100||w/h>8)return(i.__cvb=false);
 var r=i.getBoundingClientRect();
 if(r.width==0){if(i.__cvhid)return(i.__cvb=true);i.__cvbs=null;return true} // 우리가 숨긴 광고 그림은 결과 기억(매번 위치 재기 안 함)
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
// 요소는 바로 숨기고, 빈 부모 접기는 문서를 다 읽은 뒤에만(읽는 중엔 뒤 형제가 아직 없어 본문 전체를 접을 수 있음)
var upLater=[];
function collapse(e){e.style.display='none';e.__cvhs=[e];
 if(document.readyState==='loading'){upLater.push(e);return}
 up(e)}
try{document.addEventListener('DOMContentLoaded',function(){var l=upLater;upLater=[];l.forEach(function(e){if(e.style.display==='none')up(e)})})}catch(x){}
function up(e){var hs=e.__cvhs,p=e.parentElement;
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
// 가려진 탭·앱에선 검사하지 않음(다시 보이면 visibilitychange에서 바로 한 번). 스크롤 중엔 0.8초 검사를 건너뜀(최대 1.5초에 한 번). 새로 뜬 그림은 load·MutationObserver 검사가 바로 처리
function tick(){if(document.hidden||fs()||document.readyState==='loading')return;var nw=Date.now();if((root||!o.two)&&nw-lastScroll<300&&nw-lastTick<1500)return;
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
 if(!o.two){imgs.forEach(function(i){if(blk(i)&&!i.__cvhid){collapse(i);i.__cvhid=1}});
  r.sels.forEach(function(sl){try{[].forEach.call(document.querySelectorAll(sl),function(e){if(e.style.display!=='none')collapse(e)})}catch(x){}})}
 // 위치 규칙으로 지운 광고 이미지(r.au)는 받지 않아 크기를 모르지만, 그 자리를 그대로 차지하는 큰 그림으로 센다(순번 유지)
 var bigs=imgs.filter(function(i){return has(rc.a,i.currentSrc||i.src)||big(i)}).sort(function(a,b){return a.__cvi-b.__cvi});
 var learned=0;
 bigs.forEach(function(i,k){i.__cvk=k;
  var src=key(i.currentSrc||i.src);
  // 위치 규칙에 걸린 광고 이미지 주소를 기억 → 다음부터 요청 자체를 막고 처음부터 숨김(최근 100개).
  // 물음표 붙은 주소는 안 배움(열 때마다 값이 바뀌는 주소가 많아 최근 100개만 채우고 다시 맞지 않음)
  if(r.idx.indexOf(k)>=0&&i.naturalWidth&&settled(imgs,i)&&src.indexOf('http')==0&&(i.currentSrc||i.src).indexOf('?')<0&&!blk(i)){learn(r,src);learned=1}
  var ex=blk(i)||r.idx.indexOf(k)>=0;i.__cvx=ex;
  if(o.two)return;
  if(ex){if(!i.__cvhid){collapse(i);i.__cvhid=1}return}
  if(i.__cvhid){(i.__cvhs||[i]).forEach(function(el){el.style.display=''});i.__cvhid=0;i.__cvbs=null}
 });
 if(learned)saveRules(r);
 // 위치 규칙 자리까지 그림이 다 자리 잡으면 그림 뜰 때마다 하던 검사를 멈춤
 if(r.idx.length){var m=Math.max.apply(null,r.idx);idxDone=bigs.length>m&&before(imgs,bigs[m])}else idxDone=1;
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
function applyBox(mode){var b=bx.getBoundingClientRect(),r=rules(),hits=[];rc.raw=null;
 [].slice.call(document.images).forEach(function(i){var o2=i;
  if(i.closest('#cv-root')){o2=null;[].forEach.call(document.images,function(x){if(x.__cvi===i.__cvi&&!x.closest('#cv-root'))o2=x});if(o2)o2.__cvsrc=i.__cvsrc}
  if(!o2||o2.closest('.cv-keep'))return;
  var q=i.getBoundingClientRect(),a=q.width*q.height;if(a<=0)return;
  if(ovl(b,q)/a>=0.6&&hits.indexOf(o2)<0)hits.push(o2)});
 var n=0;
 hits.forEach(function(o2){var src=o2.__cvsrc||o2.currentSrc||o2.src;
  if(mode=='pos'&&o2.__cvk!==undefined){if(r.idx.indexOf(o2.__cvk)<0)r.idx.push(o2.__cvk)}
  else if(!has(rc.u,src)){r.urls.push(key(src));rc.u.add(key(src))}n++});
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
  bar.appendChild(btn('초기화',function(){saveRules({urls:[],idx:[],sels:[],au:[],av:2});location.reload()}));
  bar.appendChild(res);}};
window.addEventListener('scroll',function(){lastScroll=Date.now();upd(false)},{passive:true});window.addEventListener('resize',function(){upd()});
// 그림이 뜨는 즉시(그리기 전 프레임) 위치 규칙 적용: 규칙 자리까지만, 한 페이지 최대 30번(그 뒤엔 0.8초 검사만)
var rafPending=0,idxDone=0,loadTicks=0;
try{document.addEventListener('load',function(e){var t=e.target;
 if(o.two||idxDone||rafPending||loadTicks>=30||!t||t.tagName!=='IMG'||t.naturalWidth<350||t.closest('#cv-root'))return;
 rafPending=1;loadTicks++;requestAnimationFrame(function(){rafPending=0;if(!fs())try{tick0()}catch(x){}})},true)}catch(e){}
var moPending=0;
try{
 var r0=rules();applyCss(r0);syncUrls(r0);
 new MutationObserver(function(){
  if(moPending||document.readyState==='loading')return; // 페이지 읽는 중엔 검사 안 함(첫 화면 늦춤)
  moPending=1;
  setTimeout(function(){moPending=0;if(!document.hidden&&!fs())tick0()},250);
 }).observe(document.documentElement,{childList:true,subtree:true});
}catch(e){}
try{document.addEventListener('DOMContentLoaded',function(){tick()})}catch(e){}
try{document.addEventListener('visibilitychange',function(){if(!document.hidden){lastTick=0;tick()}})}catch(e){}
window.__cvTimer=setInterval(tick,800);tick();
})()"""
}
