'use strict'
/* The TV's sections on the phone: Movies, Library, Live TV, Sports, OneTube, Music and Curio, with search, typing, the cast and who is watching.
   What each page holds comes from the TV. Loaded before screen.js, which draws everything here. */
Object.assign(I,{
  film:ic('M4 5h16v14H4zM8 5v14M16 5v14M4 9.700h4M4 14.300h4M16 9.700h4M16 14.300h4'), save:ic('M6 4h12v16l-6-4.500L6 20z'),
  ball:ic('M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 8l4 2.900-1.500 4.600h-5L8 10.900zM12 3v5M16 10.900l4.700-1.700M14.500 15.500l2.900 4M9.500 15.500l-2.900 4M8 10.900L3.300 9.200'),
  vid:ic('M4 5h16a1.500 1.500 0 0 1 1.500 1.500v11A1.500 1.500 0 0 1 20 19H4a1.500 1.500 0 0 1-1.500-1.500v-11A1.500 1.500 0 0 1 4 5zM10 9v6l5-3z'),
  note:ic('M9 18V6l10-2v12M9 18a2.500 2.500 0 1 1-5 0 2.500 2.500 0 0 1 5 0zM19 16a2.500 2.500 0 1 1-5 0 2.500 2.500 0 0 1 5 0z'),
  stars:'<svg class="ic" viewBox="0 0 24 24" aria-hidden="true"><path style="fill:currentColor;stroke:none" d="M19 9l1.250-2.750L23 5l-2.750-1.250L19 1l-1.250 2.750L15 5l2.750 1.250L19 9zm-7.500.5L9 4 6.500 9.500 1 12l5.500 2.500L9 20l2.500-5.500L17 12l-5.500-2.500zM19 15l-1.250 2.750L15 19l2.750 1.250L19 23l1.250-2.750L23 19l-2.750-1.250L19 15z"/></svg>',
  dice:ic('M5 4h14a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1zM8.500 8.500v.1M15.500 8.500v.1M12 12v.1M8.500 15.500v.1M15.500 15.500v.1','dc'),
  bell:ic('M6 16V11a6 6 0 0 1 12 0v5l1.500 2h-15zM10 20.500h4'), more:ic('M12 5v.1M12 12v.1M12 19v.1','dt3'), list:ic('M4 7h11M4 12h11M4 17h7M17 14v6M14 17h6'),
  heart:ic('M12 20S4 15.200 4 9.300A4.300 4.300 0 0 1 12 7a4.300 4.300 0 0 1 8 2.300C20 15.200 12 20 12 20z'),
  like:ic('M7 11v9H4v-9zM7 11l4-7a2 2 0 0 1 2 2.300L12.500 10H19a1.500 1.500 0 0 1 1.500 1.800l-1.300 7A1.500 1.500 0 0 1 17.700 20H7'),
  shuf:ic('M3 7h3.500L17 17h4M3 17h3.500L10 13.700M13.500 10.300L17 7h4M18.500 4.500L21 7l-2.500 2.500M18.500 14.500L21 17l-2.500 2.500'), rep:ic('M4 11V9a3 3 0 0 1 3-3h12M16 3l3 3-3 3M20 13v2a3 3 0 0 1-3 3H5M8 21l-3-3 3-3'),
  pin:ic('M9 4h6l-1 6 3.500 4h-11L10 10zM12 14v6'), rec:'<svg class="ic" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 4a8 8 0 1 0 0 16 8 8 0 0 0 0-16z"/><path style="fill:currentColor;stroke:none" d="M12 8.500a3.500 3.500 0 1 0 0 7 3.500 3.500 0 0 0 0-7z"/></svg>',
  who:ic('M12 4a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM4.500 20a7.500 7.500 0 0 1 15 0')
})
I.dis=I.like.replace('class="ic ','class="flip ic ')
const SECTIONS=[['movies','Movies',I.film],['library','Library',I.save],['live','Live TV',I.ch],['sports','Sports',I.ball],['onetube','OneTube',I.vid],['music','Music',I.note],['curio','Curio',I.stars]]
/* Headings the TV leaves to the remote. */
const HEADS={'@resume':'Continue watching','@live':'Live now','@next':'Coming up','@finished':'Finished','@channels':'On your channels','@again':'Listen again','@playlists':'Your playlists','@albums':'Your albums',
  '@alsoin':'Also in','@titles':'Movies and shows','@tv':'Live TV','@games':'Games','@songs':'Songs','@videos':'OneTube'}
const TABS={live:[['favorites','Favorites'],['recent','Recent'],['all','All channels']],sports:[['mine','My Sports'],['all','All Events']],music:[['home','Home'],['playlists','Playlists'],['albums','Albums'],['liked','Liked songs']]}
const EMPTY={
  movies:['Nothing here yet','What you watch and the rows on the TV\'s Home show up here.'], live:['No channels here','Add favorites on the TV, or look under All channels.'],
  sports:['No games right now','Follow teams on the TV to see their games here.'], onetube:['Nothing here yet','Sign in or subscribe to channels in OneTube on the TV.'],
  music:['Nothing here yet','Songs you play or like in Music on the TV show up here.'], curio:['No picks yet','Curio needs a little time on the TV to find some.'], albums:['No albums saved yet','Save an album in Music on the TV and it shows up here.']
}

let tab='remote', stack=[], can={}, about={}, kinds='All', libKind='All', libSort='Last added', query='', askTimer, field={}, fieldShut=false, typed=''
/* Choosing where something plays from: the TV's list of sources, for [srcFor]. */
let srcFor=null, srcQ='All', srcPage=null, srcWait=false
let who='', whoPin='', whoWrong='', whoWait=false, dice={kind:'any',mood:'any',length:'any'}, rolling=false, menu='', npView='', handsOn=0, movedTo=-1, filmAt=0, filmDepth=1, filmOpen=false, filmId=''
const pagesHad=new Map(), chosen={}, items=new Map(), asked=new Set(), scrolls=new Map()

/* ---- what the TV sends ---- */
const has=()=>!!can.sections?.length
const visible=()=>SECTIONS.filter(([id])=>can.sections?.includes(id)&&!(options.hid||[]).includes(id))
const isSection=()=>tab!=='remote'&&tab!=='search'
const keyOf=(id,t='')=>id+'|'+t
function ask(id,t=chosen[id]||''){
  asked.add(keyOf(id,t))
  send('browse',{id,tab:t})
}
function gotPage(p){
  if(p.id==='sources') return gotSources(p)
  // Asked for by a sheet, beside the page that is open.
  const aside=p.id==='music'&&p.tab==='playlists'&&sheet==='addpl'
  const wanted=chosen[p.id]
  // Another tab was picked while this one was on its way.
  if(wanted&&p.tab&&wanted!==p.tab&&p.id!=='dice'&&!aside) return
  if(!wanted&&!aside&&p.tab&&p.id!=='dice') chosen[p.id]=p.tab
  const at=keyOf(p.id,p.id==='dice'?'':p.tab||''), old=pagesHad.get(at)
  if(p.loading&&!p.rows?.length&&old?.rows?.length) return
  asked.delete(keyOf(p.id,'')); asked.delete(keyOf(p.id,p.tab||''))
  pagesHad.set(at,p)
  for(const row of p.rows||[]) for(const it of row.items||[]) items.set(it.id,it)
  if(p.id==='dice') rolling=false
  // A song that was moved is another row now.
  if(p.id==='queue'){ if(movedTo>=0&&sheet==='song') menu=p.rows?.[0]?.items?.[movedTo]?.id||menu; movedTo=-1 }
}
const has4=q=>(srcPage?.rows?.[0]?.items||[]).some(s=>s.title===q)
function gotSources(p){
  // Another phone screen asked for these, or nobody here does any more.
  if(!srcFor) return
  if(p.title==='@starting'||p.title==='@gone'){ if(sheet==='sources') sheet=''; if(p.title==='@starting') say('Starting on '+nameTV); srcFor=srcPage=null; srcWait=false; return }
  srcPage=p; srcWait=false
  if(srcQ!=='All'&&!has4(srcQ)) srcQ='All'
}
function choose(it){
  srcFor=it; srcPage=null; srcQ='All'; srcWait=false; menu=''; sheet='sources'
  send('do',{id:it.id,act:'choose'})
}
/* Closed without choosing: the TV goes back to where it was. */
function dropSources(){ if(srcFor&&!srcWait) send('do',{id:'sources',act:'stop'}); srcFor=srcPage=null; srcWait=false }
const gb=n=>n>=1e9?(n/1e9).toFixed(1)+' GB':n>0?Math.max(1,Math.round(n/1e6))+' MB':''
const pageOf=id=>pagesHad.get(keyOf(id,chosen[id]||''))||pagesHad.get(keyOf(id))
function gotCan(c){
  const back=!has(), other=can.once!==undefined&&(can.who||'')!==(c.who||'')
  can=c
  if(other){ pagesHad.clear(); items.clear(); stack=[]; query='' }
  if(isSection()&&!visible().some(s=>s[0]===tab)&&has()) tab='remote'
  if((other||back)&&isSection()&&has()) ask(tab)
  askAbout()
}
/* The same page is also opened in a browser, from the TV's QR code. What is private is typed on the TV then. */
const onWeb=window.RemoteWeb===true
function gotField(f){
  const was=field
  field=f
  if(!f.on){ fieldShut=false; if(sheet==='type') sheet='' ; typed=''; return }
  if(!was.on||was.live!==f.live||was.hide!==f.hide){ typed=f.text||''; fieldShut=false }
  else if(f.live&&document.activeElement?.dataset?.in!=='type') typed=f.text||''
  if(!(onWeb&&!f.live)&&!fieldShut&&!sheet&&page==='main'&&tab==='remote'&&!was.on) sheet='type'
}
function gotPin(m){
  whoWait=false
  if(onWeb&&!m.ok){ sheet=''; return say('It has a PIN. Choose it on the TV instead') }
  if(m.ok){ if(['whopin','whos','whostop'].includes(sheet)) sheet=''; whoPin=''; return }
  // It has a PIN after all.
  if(!['whopin'].includes(sheet)){ if(!who) return; sheet='whopin'; whoWrong=whoPin=''; return }
  whoPin=''
  whoWrong=m.wait>0?`Too many tries. Try again in ${m.wait} seconds.`:"That PIN isn't right. Try again."
}
function forgetTv(){ srcFor=srcPage=null; srcWait=false; if(sheet==='sources') sheet=''; pagesHad.clear(); items.clear(); asked.clear(); thumbs.clear(); wanted.clear(); can={}; about={}; field={}; stack=[]; for(const k in chosen) delete chosen[k] }

/* ---- pictures: small ones, asked for as they come into view, a few at a time ---- */
const thumbs=new Map(), wanted=new Map()
const small=(id,cls,none='')=>!id?none:`<img alt="" class="${cls}" data-art="${id}" ${thumbs.get(id)?`src="data:image/jpeg;base64,${thumbs.get(id)}"`:''}>`
function gotThumb(m){
  wanted.delete(m.id)
  const ok=/^[A-Za-z0-9+/=\s]{1,84000}$/.test(m.jpeg||'')
  thumbs.set(m.id,ok?m.jpeg:'')
  while(thumbs.size>500) thumbs.delete(thumbs.keys().next().value)
  if(ok) for(const el of document.querySelectorAll(`[data-art="${m.id}"]`)) el.src='data:image/jpeg;base64,'+m.jpeg
  loadSeen()
}
function loadSeen(){
  const now=performance.now()
  for(const [id,at] of wanted) if(now-at>9000) wanted.delete(id)
  if(wanted.size>=6) return
  for(const el of document.querySelectorAll('[data-art]:not([src])')){
    const id=el.dataset.art
    if(thumbs.has(id)||wanted.has(id)) continue
    const r=el.parentElement.getBoundingClientRect()
    if(r.bottom<-200||r.top>innerHeight+400||r.right<-100||r.left>innerWidth+300) continue
    wanted.set(id,now)
    send('art',{id,px:el.closest('.th')?480:240})
    if(wanted.size>=6) return
  }
}
let seenTimer
document.addEventListener('scroll',e=>{
  clearTimeout(seenTimer); seenTimer=setTimeout(loadSeen,90)
  if(e.target.classList?.contains('fs')) swipeTo(e.target)
},true)
document.addEventListener('scrollend',e=>{ if(e.target.classList?.contains('fs')) settle(e.target) },true)
setInterval(()=>{ if(wanted.size) loadSeen() },3000)

/* ---- rows ---- */
const initials=n=>String(n).split(' ').filter(Boolean).map(w=>w[0]).join('').slice(0,2).toUpperCase()
const badge=(cls,name,art,c)=>`<i class="${cls}" style="--c:${color(c)||'var(--cd)'}">${small(art,'',esc(initials(name)))}</i>`
const onTv='<span class="st ok">On the TV</span>'
const bar=it=>it.done>0?`<s><u style="width:${Math.min(100,it.done*100)}%"></u></s>`:''
const kindName=k=>k==='show'?'Show':'Movie'
const tap=(it,cls,left,sub,right='',extra='')=>`<button class="item ${cls} ${it.on?'onn':''}" data-a="it:${it.id}">${left}<span class="tx"><b>${esc(it.title)}</b>${sub?`<small>${sub}</small>`:''}${extra}</span>${right}</button>`
const epLine=it=>`<button class="item lb1" data-a="it:${it.id}"><span class="eth">${small(it.art,'')}</span><span class="tx"><b>${esc(it.title||it.sub)}</b><small>${esc(it.sub)}${it.done>=1?' · Watched':''}</small>${it.done<1?bar(it):''}</span>${I.play}</button>`
function line(it){
  if(it.kind==='episode') return epLine(it)
  if(it.kind==='live') return tap(it,'',it.art?small(it.art,'lgi'):badge('lg',it.title),esc(it.sub||''),it.on?onTv:it.left?`<span class="vl num">${it.left} min</span>`:'',bar(it))
  if(it.kind==='playlist') return tap(it,'',small(it.art,'cv','<span class="cv"></span>'),esc(songs(it.sub)),I.right)
  if(it.kind==='album') return tap(it,'',small(it.art,'cv','<span class="cv"></span>'),esc(it.sub||''),I.right)
  if(it.kind==='clip') return tap(it,'',small(it.art,'cv',`<span class="cv cvi">${I.play}</span>`),esc(it.sub||''),it.art?I.play:'')
  if(it.kind==='play') return `<div class="ev"><span class="num">${esc(it.sub||'')}</span><p>${esc(it.title)}</p></div>`
  if(it.kind==='music') return songRow(it)
  if(it.kind==='video') return card(it)
  if(it.kind==='game') return gameCard(it)
  const parts=[kindName(it.kind),it.sub,it.left?it.left+' min left':''].filter(Boolean).map(esc).join(' · ')
  return tap(it,'lb1',`<span class="po">${small(it.art,'')}</span>`,parts+(it.note?`<br><em>${esc(it.note)}</em>`:''),'',bar(it))
}
const songs=n=>n+(n==='1'?' song':' songs')
const songRow=it=>`<div class="rw ${it.on?'onn':''}">${tap(it,'',small(it.art,'cv','<span class="cv"></span>'),esc(it.sub||''),it.on?onTv:it.note?`<span class="vl num">${esc(it.note)}</span>`:'')}<button class="ib" data-a="opt:${it.id}" aria-label="Options for ${esc(it.title)}">${I.more}</button></div>`
const card=it=>`<div class="vc ${it.on?'onn':''}"><button class="vt" data-a="it:${it.id}"><span class="th">${small(it.art,'')}${it.note?`<em class="num">${esc(it.note)}</em>`:''}${bar(it)}</span><span class="tx"><b>${esc(it.title)}</b><small>${esc(it.sub||'')}</small></span></button>${it.acts?.includes('more')||it.acts?.includes('later')||it.acts?.includes('unlater')?`<button class="ib" data-a="opt:${it.id}" aria-label="Options for ${esc(it.title)}">${I.more}</button>`:''}</div>`
const poster=it=>`<button class="mp" data-a="it:${it.id}"><span class="po">${small(it.art,'')}${bar(it)}</span><b>${esc(it.title)}</b></button>`
const square=it=>`<button class="al" data-a="it:${it.id}">${small(it.art,'','<span class="cv"></span>')}<b>${esc(it.title)}</b><small>${esc(it.kind==='album'?it.sub||'':songs(it.sub))}</small></button>`
function startsAt(ms){
  const d=new Date(ms), t=d.toLocaleTimeString([],{hour:'numeric',minute:'2-digit'}), days=Math.round((new Date(d).setHours(0,0,0,0)-new Date().setHours(0,0,0,0))/864e5)
  return days===0?t:days===1?'Tomorrow '+t:d.toLocaleDateString([],{weekday:'short'})+' '+t
}
function gameCard(it,still=false){
  const state=it.live?'live':it.at?'pre':'post', n=s=>parseFloat(s.score), sides=it.sides||[]
  const lost=(s,i)=>state==='post'&&sides.length===2&&n(s)<n(sides[1-i])
  const inner=`<span class="gt">${esc(it.sub||'')}<em class="${state}">${it.live?'<i class="lv"></i>':''}${esc(it.at?startsAt(it.at):it.note||(it.live?'Live':'Final'))}</em></span>
    ${sides.length?sides.map((s,i)=>`<span class="sd ${lost(s,i)?'lo':''}">${badge('cr',s.name,s.art,s.color)}<b>${esc(s.name)}</b>${s.score?`<strong class="num">${esc(s.score)}</strong>`:''}</span>`).join(''):`<span class="sd"><b>${esc(it.title)}</b></span>`}
    ${it.on?`<span class="gf">${onTv}</span>`:''}`
  return still?`<div class="gm">${inner}</div>`:`<button class="gm ${it.on?'onn':''}" data-a="it:${it.id}">${inner}</button>`
}
function shelf(s){
  const list=s.items||[], name=HEADS[s.title]||s.title
  const head=name?`<h3 class="hd">${esc(name)}</h3>`:''
  if(!list.length) return ''
  if(s.look==='posters') return head+`<div class="rail hp" data-rail="${esc(s.title)}">${list.map(poster).join('')}</div>`
  if(s.look==='squares') return head+`<div class="rail hp" data-rail="${esc(s.title)}">${list.map(square).join('')}</div>`
  return head+list.map(line).join('')
}
const waiting1='<div class="wait"><div class="spin"></div></div>'
const nothing=(id,p)=>{ const [t,d]=EMPTY[id==='music'&&p?.tab==='albums'?'albums':id]||['Nothing here','']; return `<div class="none"><b>${t}</b><p>${d}</p></div>` }
function rowsOf(id,p){
  if(!p) return waiting1
  const html=(p.rows||[]).map(shelf).join('')
  return html+(p.loading?waiting1:html?'':nothing(id,p))
}
const chips=(a,list,on)=>`<div class="rail chips" data-rail="${a}">${list.map(([v,t])=>`<button class="chip" data-a="${a}:${v}" aria-pressed="${v===on}">${esc(t)}</button>`).join('')}</div>`

/* ---- pages ---- */
function sectionBody(){
  const p=pageOf(tab)
  if(tab==='library') return libraryBody(p)
  if(tab==='search') return searchBody()
  const list=TABS[tab]||(p?.tabs||[]).map(t=>[t.id,t.name])
  const lead=tab==='curio'?`<button class="dcard" data-a="dice">${I.dice}<span class="tx"><b>Can't decide?</b><small>Answer three questions and roll the dice.</small></span>${I.right}</button>`:''
  return (list.length>1?chips('at',list,chosen[tab]||p?.tab||list[0][0]):'')+`<div class="body ${tab==='sports'?'spb':''}">${lead}${rowsOf(tab,p)}</div>`
}
const plainName=n=>n.replace(/^(the|a|an) /i,'')
function libraryBody(p){
  const all=p?.rows?.[0]?.items||[], list=all.filter(it=>libKind==='All'||(it.kind==='show')===(libKind==='Shows'))
  if(libSort==='A to Z') list.sort((a,b)=>plainName(a.title).localeCompare(plainName(b.title)))
  const none=`<div class="none"><b>${libKind==='All'?'Your Library is empty':`No ${libKind.toLowerCase()} saved yet`}</b><p>Add a movie or show to your Library on the TV and it shows up in this list.</p></div>`
  return `<div class="lbar">${chips('lk',[['All','All'],['Movies','Movies'],['Shows','Shows']],libKind)}<button class="chip srt" data-a="lsort" aria-label="Order: ${libSort}">${I.swap}${libSort}</button></div><div class="body">${!p||p.loading&&!all.length?waiting1:list.map(line).join('')||none}</div>`
}
const FOUND={'Movies & shows':['@titles'],'Live TV':['@tv','@games'],OneTube:['@videos'],Music:['@songs']}
function searchBody(){
  const q=query.trim(), p=q.length>1?pagesHad.get(keyOf('search:'+q)):null
  const field=`<div class="find"><label class="search">${I.find}<span class="sr">Search</span><input data-in="q" value="${esc(query)}" placeholder="Search to play on the TV" autocomplete="off" enterkeyhint="search">${query?`<button class="ib" data-a="clearq" aria-label="Clear">${I.x}</button>`:''}</label></div>`
  if(q.length<2){
    const resume=pagesHad.get(keyOf('movies'))?.rows?.find(r=>r.title==='@resume')
    return field+`<div class="body">${resume?`<h3 class="hd">Continue watching</h3>${resume.items.slice(0,8).map(line).join('')}`:''}</div>`
  }
  const rows=(p?.rows||[]).filter(r=>kinds==='All'||FOUND[kinds].includes(r.title))
  return field+chips('kind',[['All','All'],...Object.keys(FOUND).map(k=>[k,k])],kinds)+`<div class="body">${rows.map(shelf).join('')}${!p||p.loading?waiting1:rows.length?'':'<div class="none"><b>Nothing found</b><p>Check the spelling, or try fewer words.</p></div>'}</div>`
}
function showPage(id,it){
  const p=pageOf(id), next=p?.rows?.find(r=>r.title==='@upnext')?.items?.[0], eps=p?.rows?.find(r=>r.title!=='@upnext'), a=it.acts||[]
  const first=next||(a.includes('play')?it:null)
  return `<div class="bar sub"><button class="ib" data-a="back" aria-label="Back">${I.arrow}</button><h2>${esc(it.title)}</h2></div><div class="body"><div class="shb shw">${replaces()}
    <div class="col2">${first?`<button class="btn pri" data-a="it:${first.id}">${I.play}${first.done>0&&first.done<1?'Resume':'Play'} ${esc(first.sub)} on TV</button>`:''}${first?.acts?.includes('start')?button('from:'+first.id,'Play from the start'):''}${button('opens:'+id,'Open its page on the TV')}</div>
    ${a.some(x=>/love/.test(x))?rateButtons(a):''}</div>
    ${p?.tabs?.length>1?chips('se',p.tabs.map(t=>[t.id,t.name]),chosen[id]||p.tab):''}${!p||p.loading?waiting1:eps?eps.items.map(line).join(''):'<div class="none"><b>No episodes found</b><p>Open its page on the TV instead.</p></div>'}</div>`
}
function subPage(){
  const id=stack[stack.length-1], p=pagesHad.get(keyOf(id)), it=items.get(id)
  if(it?.kind==='show'&&it.acts?.includes('episodes')) return showPage(id,it)
  const list=p?.rows?.flatMap(r=>r.items||[])||[], music=list[0]?.kind==='music'
  return `<div class="bar sub"><button class="ib" data-a="back" aria-label="Back">${I.arrow}</button><h2>${esc(p?.title||it?.title||'')}</h2></div><div class="body">${music?`<div class="lb"><button class="btn pri" data-a="it:${list[0].id}">${I.play}Play on TV</button><button class="btn" data-a="mix">${I.shuf}Shuffle</button></div>`:''}${rowsOf('',p)}</div>`
}
const person=()=>(can.profiles||[]).find(p=>p.id===can.who)
const face=(p,cls='')=>p?badge('av '+cls,p.name,p.art,p.color):`<i class="av ${cls}" style="--c:var(--cd)">${I.who}</i>`
function topBar(){
  return `<div class="bar r lead"><button class="tvn" data-a="tvs">${I.tv}<span>${esc(nameTV)}</span>${I.down}</button>${has()?`<button class="ib ${tab==='search'?'lit':''}" data-a="tab:search" aria-label="Search">${I.find}</button>`:''}<button class="ib" data-a="options" aria-label="Remote options">${I.tune}</button>${can.profiles?.length>1?`<button class="ib" data-a="whos" aria-label="Who's watching: ${esc(person()?.name||'nobody yet')}">${face(person())}</button>`:''}</div>`
}
const tabButton=([id,name,icon])=>`<button role="tab" aria-selected="${tab===id}" data-a="tab:${id}">${icon}${name}</button>`
const sectionBar=()=>has()?`<div class="tabb" role="tablist">${tabButton(['remote','Remote',I.remote])}<div class="tsc" role="presentation" data-rail="bar">${visible().map(tabButton).join('')}</div></div>`:''
function miniBar(){
  const p=playing
  if(!p) return ''
  return `<div class="onb"><button data-a="np">${picture(p)}<span class="tx"><b>${esc(p.title)}</b><small>${esc(p.loading?'Starting on the TV':'On '+nameTV)}</small></span></button>${key('pp',p.paused?'Play':'Pause',p.paused?I.play:I.pause,'ib')}${p.kind==='music'?key('song:1','Next song',I.next,'ib'):''}</div>`
}
/* A section, with what's on under it. */
const sectionPage=()=>stack.length?subPage()+miniBar():topBar()+sectionBody()+miniBar()+sectionBar()
const sideRail=()=>has()?`<nav class="rl2" role="tablist">${[['remote','On TV',I.tv],...visible()].map(tabButton).join('')}</nav>`:''

/* ---- now playing: the cast, and what music and OneTube have besides the picture ---- */
function films(p){
  const d=about[p.id]
  const cast=(d?.cast||[]).length?`<h3>Cast</h3><div class="rail fcs" data-rail="cast">${d.cast.map(c=>`<button data-a="who1:${c.id}">${badge('fc',c.title,c.art)}<b>${esc(c.title)}</b><small>${esc(c.sub||'')}</small></button>`).join('')}</div>`:''
  const names={year:'Released',length:'Length',rated:'Rated',score:'Score'}
  const facts=(d?.facts||[]).length?`<dl>${d.facts.map(f=>`<div><dt>${names[f.name]||esc(f.name)}</dt><dd>${esc(f.value)}</dd></div>`).join('')}</dl>`:''
  const a=p.acts||[]
  const rows=[
    a.includes('save')||a.includes('unsave')?item('me:'+(p.saved?'unsave':'save'),p.saved?'In your Library':'Add to Library','',I.save,p.saved?`<span class="ac">${I.check}</span>`:''):'',
    a.some(x=>/love/.test(x))?item('rateit','Rate it',rated(a),I.like):''
  ].join('')
  return `<div class="mo">${cast}<h3>About ${p.kind==='show'?'this show':'the movie'}</h3><div class="inf">${d?.story?`<p>${esc(d.story)}</p>`:'<p class="mut">The story shows here when the TV has it.</p>'}${d?.genres?.length?`<p class="mut">${d.genres.map(esc).join(' · ')}</p>`:''}${facts}</div>${rows?group(rows):''}</div>`
}
const rated=a=>a.includes('unlove')?'Love it':a.includes('unlike')?'Like it':a.includes('undislike')?'Not for me':''
function askAbout(){
  if(!has()||!['movie','show'].includes(playing?.kind)||playing.loading||asked.has('about'+playing.id)) return
  const id=playing.id
  asked.add('about'+id); send('about')
  // The TV may still be looking for it when the movie has just started.
  setTimeout(()=>{ if(playing?.id===id&&!about[id]?.cast?.length) send('about') },8000)
}
const VIEWS={music:['Song','Lyrics','Queue'],video:['Video','Up next','Comments']}
const segs=l=>`<div class="seg nvs">${l.map(x=>`<button data-a="nv:${x}" aria-pressed="${npView===x}">${x}</button>`).join('')}</div>`
const tool=(a,label,icon,c='',on)=>`<button class="${c}" data-a="${a}" aria-label="${label}" ${on===undefined?'':`aria-pressed="${!!on}"`}>${icon}</button>`
const labelled=(a,icon,t,on)=>`<button class="kb ${on?'set':''}" data-a="${a}" ${on===undefined?'':`aria-pressed="${!!on}"`}>${icon}<span>${t}</span></button>`
/* Asked for once; the TV may need a moment to find it. */
function wantPage(id){ if(!pagesHad.has(keyOf(id))&&!asked.has(keyOf(id))) ask(id,''); return pagesHad.get(keyOf(id)) }
const viewPage={Lyrics:p=>'lyrics:'+p.id, Queue:()=>'queue', 'Up next':p=>'related:'+p.id, Comments:p=>'comments:'+p.id}
function songOrVideo(p,art,scrub){
  const music=p.kind==='music', a=p.acts||[], views=VIEWS[p.kind]
  if(!views.includes(npView)) npView=views[0]
  const skip=a.includes('skip')?button('me:skip','Skip this part','pri skb'):''
  const controls=music?`<div class="tp">${tool('me:shuffle','Shuffle',I.shuf,p.shuffle?'lit':'',p.shuffle)}${step(-1)}${pause('m')}${step(1)}${tool('me:repeat',['Repeat off','Repeat the queue','Repeat this song'][p.repeat||0],I.rep+(p.repeat===2?'<b class="one">1</b>':''),p.repeat?'lit':'')}</div>`
    :`<div class="tp">${a.includes('previous')?tool('me:previous','Previous video',I.prev):gapKey}${jump(-1)}${pause('m')}${jump(1)}${a.includes('following')?tool('me:following','Next video',I.next):gapKey}</div>`
  const head=heading('On '+nameTV)+segs(views)
  if(npView===views[0]){
    const pictured=`<div class="art ${music?'sq':'wd'} ${art.startsWith('<i')?'lgo':''}" style="--c:${color(p.color)||'var(--el)'}">${art}</div>`
    if(music) return head+pictured+`<div class="np"><div class="tr1"><div><h1>${esc(p.title)}</h1><p>${esc(subtitle(p))}</p></div>${tool('me:'+(p.saved?'unlike':'like'),p.saved?'Liked':'Like',I.heart,'ib '+(p.saved?'lit fil':''),p.saved)}${tool('optnow','More for this song',I.more,'ib')}</div>${scrub}${controls}<div class="ex">${a.includes('video')?labelled('me:video',I.vid,'Music video'):''}${wide()?'':labelled('main',I.remote,'Remote')}</div></div>`
    const sub=a.includes('unsubscribe'), has1=x=>a.includes(x)||a.includes('un'+x)
    return head+pictured+`<div class="np"><h1>${esc(p.title)}</h1><div class="tr1 chn"><p>${esc(subtitle(p))}</p>${has1('subscribe')?button('me:'+(sub?'unsubscribe':'subscribe'),sub?'Subscribed':'Subscribe',sub?'':'pri'):''}</div>${skip}${scrub}${controls}<div class="ex ${has1('like')?'x4':''}">${has1('like')?labelled('me:'+(a.includes('unlike')?'unlike':'like'),I.like,'Like',a.includes('unlike'))+labelled('me:'+(a.includes('undislike')?'undislike':'dislike'),I.dis,'Dislike',a.includes('undislike')):''}${has1('later')?labelled('me:'+(a.includes('unlater')?'unlater':'later'),I.save,a.includes('unlater')?'Saved':'Save',a.includes('unlater')):''}${labelled('yopt',I.tune,'Options')}</div></div>`
  }
  const slim=lead=>`<div class="np slim">${lead}${skip}${scrub}${controls}</div>`
  const page=wantPage(viewPage[npView](p)), list=page?.rows?.[0]?.items||[]
  if(npView==='Lyrics'){
    const timed=page?.rows?.[0]?.look==='lyrics'
    const none='<div class="none"><b>No lyrics found for this song</b><p>The TV looks for them each time a song plays.</p></div>'
    return head+`<div class="body lyb ${timed?'timed':''}">${!page?waiting1:list.map((l,i)=>timed?`<button data-a="ln:${i}">${esc(l.title)}</button>`:`<p>${esc(l.title)}</p>`).join('')||none}</div>`+slim(`<div class="tr1"><div><b>${esc(p.title)}</b><small>${esc(subtitle(p))}</small></div></div>`)
  }
  if(npView==='Queue') return head+`<div class="body">${!page?waiting1:`${list.slice(0,1).map(songRow).join('')}<div class="qh"><h3>Up next</h3>${list.length>1?'<button data-a="me:clear">Clear</button>':''}</div>${list.slice(1).map(songRow).join('')||'<div class="none"><b>Nothing up next</b><p>Start a radio from this song, or add songs from Music.</p></div>'}`}</div>`+slim('')
  if(npView==='Up next') return head+`<div class="body">${!page?waiting1:list.map(card).join('')||'<div class="none"><b>Nothing to suggest</b><p>YouTube has no related videos for this one.</p></div>'}</div>`+slim('')
  const count=(n,word)=>!n?'':/[a-z]{3}/i.test(n)?n:n+' '+word+(n==='1'?'':'s')
  return head+`<div class="body">${!page?waiting1:list.length?`<p class="note top">Read along without covering the TV.</p>${list.map(c=>`<div class="cm"><i>${esc((c.title||'').replace(/^@/,'').slice(0,1).toUpperCase())}</i><div><b>${esc(c.title)}</b><p>${esc(c.note||'')}</p><small>${[count(c.likes,'like'),count(c.replies,'repl').replace(/repls$/,'replies').replace(/repl$/,'reply')].filter(Boolean).map(esc).join(' · ')}</small></div></div>`).join('')}${page.tabs?.length?`<div class="lb">${button('morecom',asked.has(keyOf('comments:'+p.id,'more'))?'Loading...':'Show more')}</div>`:''}`:'<div class="none"><b>No comments</b><p>They may be turned off for this video.</p></div>'}</div>`+slim('')
}
const gapKey='<button disabled aria-hidden="true" style="visibility:hidden"></button>'
/* The line being sung. It stays in view unless a finger has just moved the words. */
function followLyrics(pos){
  const box=$('.lyb.timed')
  if(!box) return
  const lines=pagesHad.get(keyOf('lyrics:'+playing.id))?.rows?.[0]?.items||[], now=pos+(playing.shift||0)+150
  let at=-1
  while(at+1<lines.length&&(lines[at+1].at||0)<=now) at++
  const first=box.dataset.at===undefined
  if(box.dataset.at===String(at)) return
  box.dataset.at=at
  ;[...box.children].forEach((b,i)=>{ b.classList.toggle('on',i===at); b.classList.toggle('old',i<at) })
  if(at>=0&&performance.now()-handsOn>4000) box.scrollTo({top:box.children[at].offsetTop-box.clientHeight*.36,behavior:first?'auto':calm()})
}
for(const kind of ['touchmove','wheel']) document.addEventListener(kind,e=>{ if(e.target.closest?.('.lyb')) handsOn=performance.now() },{passive:true})
setInterval(()=>{ if($('.lyb.timed')) tick() },160)
/* How far the swipe has gone, 0 to 1, drives every size and fade in the stylesheet. */
function swipeTo(f){
  if(side()) return
  filmAt=f.scrollTop
  const w=f.parentNode, share=Math.min(1,Math.max(0,filmAt/filmDepth))
  w.style.setProperty('--p',share); w.style.setProperty('--s',Math.min(filmAt,filmDepth)+'px'); w.classList.toggle('open',share>.5)
}
const calm=()=>matchMedia('(prefers-reduced-motion:reduce)').matches?'auto':'smooth'
function settle(f){
  if(!side()&&f.scrollTop>0&&f.scrollTop<filmDepth-1) f.scrollTo({top:f.scrollTop>filmDepth*(filmOpen?.75:.25)?filmDepth:0,behavior:calm()})
  if(f.scrollTop<=0) filmOpen=false; else if(f.scrollTop>=filmDepth-1) filmOpen=true
}
function placeFilm(gap,top){
  const f=$('.fs')
  filmDepth=Math.max(1,gap-top)
  if(filmId!==playing?.id){ filmId=playing?.id; filmAt=0; filmOpen=false }
  f.scrollTop=filmAt; swipeTo(f)
}

/* ---- sheets ---- */
const top2=(it,sub)=>`<div class="shtop">${it.kind==='video'||it.kind==='clip'?small(it.art,'w169'):it.kind==='music'?small(it.art,'cv'):it.kind==='live'?small(it.art,'lgi'):`<span class="po">${small(it.art,'')}</span>`}<div><h3>${esc(it.title)}</h3><p>${sub}</p></div></div>`
const replaces=()=>playing&&['movie','show','live','video'].includes(playing.kind)?`<p class="mut">This replaces ${esc(playing.title)} on the TV.</p>`:''
const rateButtons=a=>`<div class="rt3">${[['love','Love it',I.heart],['like','Like it',I.like],['dislike','Not for me',I.dis]].map(([v,t,i])=>`<button class="kb ${a.includes('un'+v)?'set':''}" data-a="rate:${a.includes('un'+v)?'un':''}${v}">${i}<span>${t}</span></button>`).join('')}</div>`
const sw=(a,t,sub,icon,on)=>item(a,t,sub,icon,`<span class="sw ${on?'on':''}"></span>`)
const SHEETS={
  sources(){
    const it=srcFor, all=srcPage?.rows?.[0]?.items||[], list=all.filter(s=>srcQ==='All'||s.title===srcQ), kinds=['All',...new Set(all.map(s=>s.title).filter(Boolean))]
    if(!it) return ''
    const sub=it.kind==='episode'?it.sub+' · '+it.title:it.sub||''
    const body=srcWait?`<div class="look"><div class="spin"></div>Starting on ${esc(nameTV)}</div>`:!srcPage||srcPage.loading&&!all.length?`<div class="look"><div class="spin"></div>${esc(nameTV)} is looking for sources</div>`:
      !all.length?'<p class="mut">No sources found. Check the add-ons on the TV.</p>':
      list.map(s=>`<button class="item src" data-a="src:${s.id}">${s.title?`<span class="ql">${esc(s.title)}</span>`:''}<span class="tx"><b>${esc(s.sub)}</b><small>${esc(s.note||'')}</small></span><span class="vl num">${gb(s.at)}</span></button>`).join('')+(srcPage.loading?waiting1:'')
    return `<div class="sht"><h3>${esc(it.show||it.title)}</h3><p>${esc(sub)}</p>${srcPage?.title==='@failed'&&!srcWait?'<p class="err" role="status">That one didn\'t play. Choose another.</p>':''}</div>${!srcWait&&kinds.length>2?chips('sq',kinds.map(k=>[k,k]),srcQ):''}<div class="shb">${body}</div><div class="shf">${button('close','Cancel')}${srcWait?'':button('src:best','Let the TV pick','pri')}</div>`
  },
  pick(){
    const it=items.get(menu), a=it?.acts||[]
    if(!it) return ''
    const sub=[it.kind==='video'||it.kind==='music'?'':kindName(it.kind),it.sub,it.left?it.left+' min left':''].filter(Boolean).map(esc).join(' · ')+(it.note&&it.kind!=='video'&&it.kind!=='music'?`<br>${esc(it.note)}`:'')
    const title=it.kind==='movie'||it.kind==='show'
    return top2(it,sub)+`<div class="shb">${replaces()}<div class="col2">${!title||a.includes('play')?button('do:play',it.done>0&&title?'Resume on TV':'Play on TV','pri'):button('do:open','Open on TV','pri')}${a.includes('start')?button('do:start','Play from the start'):''}${title&&a.includes('play')?button('do:open',it.kind==='show'?'Pick another episode on the TV':'Open its page on the TV'):''}${it.rolled?button('roll','Roll again')+button('dice','Change my answers'):''}</div>${a.some(x=>/love/.test(x))?rateButtons(a):''}</div>`
  },
  song(){
    const it=menu==='now'?songNow():items.get(menu), a=it?.acts||[], busy=playing?.kind==='music'||menu==='now'
    if(!it) return ''
    return top2(it,esc(it.sub||''))+`<div class="shb">${group([
      !busy&&a.includes('play')?item('do:play','Play on TV','',I.play,''):'',
      busy&&a.includes('next')?item('do:next','Play next','',I.next,''):'', busy&&a.includes('queue')?item('do:queue','Add to the queue','',I.list,''):'',
      a.includes('up')?item('do:up','Move up','',I.up,''):'', a.includes('down')?item('do:down','Move down','',I.down,''):'',
      a.includes('remove')?item('do:remove','Remove from the queue','',I.x,''):'',
      a.includes('radio')?item('do:radio','Start radio','Songs like this one.',I.note,''):'',
      item(a.includes('unlike')?'do:unlike':'do:like',a.includes('unlike')?'Remove from liked songs':'Like','',I.heart,''),
      item('addpl','Add to a playlist','',I.list),
      menu==='now'||it.on&&playing?.kind==='music'?item('stopnow','Stop playing','',I.stop,''):''
    ].join(''))}</div>`
  },
  addpl(){
    const p=pagesHad.get(keyOf('music','playlists')), list=p?.rows?.flatMap(r=>r.items||[])||[]
    return `<div class="sht"><h3>Add to a playlist</h3></div><div class="shb">${!p?waiting1:list.length?group(list.map(l=>item('put:'+l.id,l.title,songs(l.sub),'','')).join('')):'<p class="mut">There are no playlists yet. Make one in Music on the TV.</p>'}</div>`
  },
  vid(){
    const it=items.get(menu), a=it?.acts||[], known=a.some(x=>/later|subscribe/.test(x))||pagesHad.has(keyOf(menu))
    if(!it) return ''
    const channel=known&&it.sub&&!it.sub.includes(' · ')?it.sub:'this channel'
    return top2(it,esc(it.sub||''))+`<div class="shb">${replaces()}${group([
      item('do:play',it.done>0?'Resume on TV':'Play on TV','',I.play,''),
      a.includes('later')||a.includes('unlater')?item(a.includes('unlater')?'do:unlater':'do:later',a.includes('unlater')?'Remove from Watch Later':'Save to Watch Later','',I.save,''):'',
      a.includes('subscribe')||a.includes('unsubscribe')?item(a.includes('unsubscribe')?'do:unsubscribe':'do:subscribe',(a.includes('unsubscribe')?'Unsubscribe from ':'Subscribe to ')+channel,'',I.check,''):'',
      a.includes('hide')?item('do:hide','Not interested','',I.x,''):''
    ].join(''))}${known?'':'<div class="wait few"><div class="spin"></div></div>'}</div>`
  },
  yopt(){
    const p=playing||{}, on=l=>(l||[]).find(c=>c.on)?.name||''
    return `<div class="sht"><h3>Video options</h3><p>These change the video on the TV.</p></div><div class="shb">${group([
      (p.acts||[]).includes('speed')?item('speed','Speed',speedName(p.speed??1)):'', p.quality?.length?item('quality','Quality',on(p.quality)):'',
      p.subtitles?.length?item('subtitles','Subtitles',on(p.subtitles)):'', p.audio?.length>1?item('audio','Audio',on(p.audio)):''
    ].join(''))}${group((wide()?'':item('main','Open the remote'))+item('stopnow','Stop playing','','','','bad'))}</div>`
  },
  speed:()=>`<div class="sht"><h3>Speed</h3></div><div class="shb">${group([.5,.75,1,1.25,1.5,1.75,2].map(n=>item('spd:'+n,speedName(n),'','',Math.abs((playing?.speed??1)-n)<.01?`<span class="ac">${I.check}</span>`:'')).join(''))}</div>`,
  game(){
    const it=itemOf(menu), a=it?.acts||[], page=pagesHad.get(keyOf(menu)), of=t=>page?.rows?.find(r=>r.title===t)?.items||[], more=of('@channels'), clips=of('@highlights'), scoring=of('@scoring')
    if(!it) return ''
    const over=!it.live&&!it.at, best=clips.find(c=>/^(Highlights|Recap)/.test(c.sub||''))
    const choice=(k,t,sub,icon)=>a.includes(k)||a.includes('un'+k)?sw(a.includes('un'+k)?'do:un'+k:'do:'+k,t,sub,icon,a.includes('un'+k)):''
    const toggles=(a.includes('remind')||a.includes('unremind')?sw(a.includes('unremind')?'do:unremind':'do:remind','Remind me','The TV tells you before it starts.',I.bell,a.includes('unremind')):'')+
      choice('switch','Switch to it','The TV changes to the game a minute before.',I.tv)+choice('pin','Pin the score','Stays in a corner while you watch something else.',I.pin)+
      (a.includes('alert')||a.includes('unalert')?sw(a.includes('unalert')?'do:unalert':'do:alert','Score alerts','Scores and the final result.',I.bell,a.includes('unalert')):'')+
      choice('record','Record','From your own channels, for as long as the game usually takes.',I.rec)
    return `<div class="sht"><h3>${esc(it.sub||it.title)}</h3></div><div class="shb">${gameCard(it,true).replace('class="gm"','class="gm" style="margin:0;width:100%;background:var(--cd)"')}
      ${it.on?'':a.includes('play')?replaces()+`<div class="col2">${button('do:play','Watch on TV','pri')}</div>`:''}
      ${more.length?`<h4>${it.live?'On your channels':'Will be on'}</h4><div class="also">${it.live?more.map(line).join(''):more.map(c=>`<div class="item">${c.art?small(c.art,'lgi'):badge('lg',c.title)}<span class="tx"><b>${esc(c.title)}</b></span></div>`).join('')}</div>`:it.at&&page&&!page.loading?'<p class="mut">No channel found for this game yet.</p>':''}
      ${over&&best?`<div class="col2">${button('it:'+best.id,'Play highlights on TV','pri')}</div>`:''}
      ${over&&clips.length?`<h4>Highlights and replays</h4><div class="also">${clips.map(line).join('')}</div>`:''}
      ${over&&!clips.length?!page||page.loading?'<p class="mut" role="status">Looking for highlights...</p>':'<p class="mut">No highlights found for this game.</p>':''}
      ${toggles?group(toggles):''}
      ${scoring.length?`<h4>Latest scoring</h4>${scoring.map(line).join('')}`:''}</div>`
  },
  actor(){
    const c=(about[playing?.id]?.cast||[]).find(x=>x.id===menu), p=pagesHad.get(keyOf(menu))
    if(!c) return ''
    return `<div class="shtop">${badge('fc bigf',c.title,c.art)}<div><h3>${esc(c.title)}</h3><p>${c.sub?esc(c.sub)+' in '+esc(playing.title):''}</p></div></div><div class="shb">${!c.page?'<p class="mut">Nothing else is known about them.</p>':!p||p.loading?waiting1:p.rows?.[0]?.items?.length?`<h4>Also in</h4><div class="also">${p.rows[0].items.map(line).join('')}</div>`:'<p class="mut">Nothing else is known about them.</p>'}</div>`
  },
  rate:()=>`<div class="sht"><h3>How was ${esc(playing?.title||'')}?</h3><p>Curio uses this for your next picks.</p></div><div class="shb">${rateButtons(playing?.acts||[])}</div>`,
  colors:()=>colorSheet(),
  secs:()=>`<div class="sht"><h3>Sections</h3><p>Remote always stays. Hidden sections are still in Search.</p></div><div class="shb">${group(SECTIONS.filter(([id])=>can.sections?.includes(id)).map(([id,t,i])=>sw('hide:'+id,t,'',i,!(options.hid||[]).includes(id))).join(''))}</div>`,
  dice(){
    const moods=(pagesHad.get(keyOf('curio',chosen.curio||''))?.tabs||[]).filter(t=>t.id!=='ForYou').slice(0,8).map(t=>[t.id,t.name])
    const asks=[['kind','Movie or series?',[['Movie','Movie'],['Series','Series'],['any','Either']]],['mood','What are you in the mood for?',[...moods,['any','Any']]],['length','How long have you got?',[['Under90','Under 90 min'],['From90To120','About 2 hours'],['Over120','Longer'],['any','Any']]]]
    return `<div class="sht"><h3>Roll the dice</h3></div><div class="shb">${asks.map(([k,q,l])=>`<div class="dq"><h4>${q}</h4><div>${l.map(([v,t])=>`<button class="chip" data-a="dq:${k}:${v}" aria-pressed="${dice[k]===v}">${esc(t)}</button>`).join('')}</div></div>`).join('')}</div><div class="shf"><button class="btn pri" data-a="roll">${I.dice}Roll</button></div>`
  },
  rolled(){
    if(rolling) return `<div class="rolling">${I.dice}<p>Rolling...</p></div>`
    const it=pagesHad.get(keyOf('dice'))?.rows?.[0]?.items?.[0]
    if(!it) return `<div class="sht"><h3>Nothing matches these answers</h3><p>Change one and roll again.</p></div><div class="shb"><div class="col2">${button('dice','Change my answers','pri')}</div></div>`
    menu=it.id; it.rolled=true
    return SHEETS.pick()
  },
  type(){
    if(onWeb&&!field.live) return `<div class="sht"><h3>Type this on the TV</h3><p>Passwords and addresses are typed with the TV's own remote. A web page can't keep them private.</p></div><div class="shf">${button('close','OK','pri')}</div>`
    const name=field.hide?'Password':field.live?'Search on the TV':'Type on the TV'
    return `<div class="sht"><h3>${name}</h3>${field.live?'':'<p>It goes to the TV when you tap Done, and only your TV can read it.</p>'}</div><div class="shb"><label class="fl"><span class="sr">${name}</span><input data-in="type" type="${field.hide?'password':'text'}" value="${esc(typed)}" autocomplete="off" autocapitalize="${field.live?'sentences':'off'}" spellcheck="false" enterkeyhint="done"></label></div><div class="shf">${button('close','Cancel')}${button('typed','Done','pri')}</div>`
  },
  whos:()=>`<div class="sht"><h3>Who's watching?</h3><p>On ${esc(nameTV)}.${onWeb?'':" This phone's own profile stays the same."}</p></div><div class="shb"><div class="whg">${(can.profiles||[]).map(p=>`<button data-a="${p.id===can.who?'close':'whoto:'+p.id}" ${p.id===can.who?'aria-current="true"':''}>${face(p,'xl')}<b>${esc(p.name)}</b><small>${p.id===can.who?'Watching now':p.pin?I.lock+'PIN':''}</small></button>`).join('')}</div></div>`,
  whostop(){
    const p=can.profiles.find(x=>x.id===who)
    return `<div class="sht"><h3>Switch to ${esc(p?.name||'')}?</h3><p>${esc(playing?.title||'')} stops on the TV.${['movie','show'].includes(playing?.kind)&&person()?` ${esc(person().name)} can pick it up again from Continue Watching.`:''}</p></div><div class="shf">${button('whos','Cancel')}${button('whogo','Switch','pri')}</div>`
  },
  whopin(){
    const p=can.profiles.find(x=>x.id===who)
    return `<div class="sht"><h3>${esc(p?.name||'')}'s PIN</h3><p role="status">${whoWrong?`<span class="err">${whoWrong}</span>`:whoWait?'Checking...':`To watch as ${esc(p?.name||'')} on ${esc(nameTV)}.`}</p></div><div class="shb"><div class="pin ${whoWrong?'bad':''}">${[0,1,2,3].map(i=>`<i class="${i===whoPin.length&&!whoWrong&&!whoWait?'c':''}">${whoPin[i]||whoWait?'•':''}</i>`).join('')}</div><div class="nump num">${[1,2,3,4,5,6,7,8,9,'',0,'x'].map(n=>n===''?'<span></span>':`<button data-a="whod:${n}" ${n==='x'?'aria-label="Delete"':''}>${n==='x'?I.bksp:n}</button>`).join('')}</div></div>`
  }
}

/* ---- taps. True when it was one of these. ---- */
function play(it,act='play'){
  if(act==='play'&&(it.acts||[]).includes('choose')) return choose(it)
  send('do',{id:it.id,act})
  sheet=''; menu=''
  say(act==='open'?'Opening on '+nameTV:'Starting on '+nameTV)
  if(act==='open'){ tab='remote'; page='main'; stack=[] }
}
const itemOf=id=>pagesHad.get(keyOf(id))?.rows?.[0]?.items?.find(x=>x.id===id&&x.kind==='game')||items.get(id)
const songNow=()=>playing&&{id:'',kind:'music',title:playing.title,sub:playing.sub,art:playing.art,acts:['radio',playing.saved?'unlike':'like']}
const speedName=n=>Math.abs(n-1)<.01?'Normal':n+'×'
const flips={remind:'unremind',unremind:'remind',alert:'unalert',unalert:'alert',like:'unlike',unlike:'like',love:'unlove',unlove:'love',dislike:'undislike',undislike:'dislike'}
for(const a of ['subscribe','later','pin','switch','record']){ flips[a]='un'+a; flips['un'+a]=a }
/* Shown at once; the TV's own answer follows. */
function flip(list,act){
  const rating=['love','like','dislike'], base=act.replace(/^un/,''), many=list.some(a=>/love|dislike/.test(a))
  return list.map(a=>a===act?flips[act]:many&&rating.includes(base)&&!act.startsWith('un')&&/^un(love|like|dislike)$/.test(a)?a.slice(2):a)
}
function sectionAct(a,v,rest){
  const it=(a==='do'||a==='put')&&menu==='now'?songNow():itemOf(a==='it'||a==='opt'?v:menu)
  switch(a){
    case 'tab':
      if(tab===v&&!stack.length&&page==='main'){ $('.view .body')?.scrollTo({top:0,behavior:calm()}); if(v!=='remote'&&v!=='search') ask(v); return true }
      tab=v; stack=[]; page='main'; sheet=''
      if(v==='search'){ if(!pagesHad.has(keyOf('movies'))) ask('movies'); setTimeout(()=>$('[data-in=q]')?.focus()) } else if(v!=='remote') ask(v)
      break
    case 'at': chosen[tab]=v; scrolls.delete(place()); ask(tab,v); break
    case 'lk': libKind=v; break
    case 'lsort': libSort=libSort==='A to Z'?'Last added':'A to Z'; break
    case 'kind': kinds=v; break
    case 'clearq': query=''; setTimeout(()=>$('[data-in=q]')?.focus()); break
    case 'nv': npView=v; handsOn=0; if(v==='Queue') ask('queue',''); else if(viewPage[v]){ const id=viewPage[v](playing); if(!pagesHad.has(keyOf(id))) ask(id,'') } break
    case 'ln': {
      const l=pagesHad.get(keyOf('lyrics:'+playing.id))?.rows?.[0]?.items?.[v]
      if(!l) return true
      send('do',{id:'',act:'line:'+(l.at||0)})
      playing.pos=Math.max(0,(l.at||0)-(playing.shift||0)); received=performance.now(); handsOn=0
      break
    }
    case 'morecom': ask('comments:'+playing.id,'more'); break
    case 'mix': send('do',{id:stack[stack.length-1],act:'shuffle'}); say('Starting on '+nameTV); break
    case 'optnow': menu='now'; sheet='song'; break
    case 'addpl': sheet='addpl'; ask('music','playlists'); break
    case 'put': {
      const l=items.get(v)
      if(!it||!l) return true
      send('do',{id:it.id,act:'to:'+v}); sheet=''; say('Added to '+l.title); break
    }
    case 'stopnow': send('stop'); sheet=''; break
    case 'yopt': case 'speed': case 'quality': sheet=a; break
    case 'spd': send('do',{id:'',act:'speed:'+v}); playing.speed=+v; sheet=''; break
    case 'src':
      srcWait=true
      send('do',v==='best'?{id:'sources',act:'best'}:{id:v,act:'play'})
      break
    case 'sq': srcQ=v; break
    case 'se': chosen[stack[stack.length-1]]=v; scrolls.delete(place()); ask(stack[stack.length-1],v); break
    case 'from': if(items.get(v)) play(items.get(v),'start'); break
    case 'opens': if(items.get(v)) play(items.get(v),'open'); break
    case 'it':
      if(!it) return true
      if(it.kind==='episode'){ play({...it,show:items.get(stack[stack.length-1])?.title}); break }
      if(it.kind==='show'&&it.acts?.includes('episodes')&&!(it.on&&playing)){ menu=v; stack.push(v); sheet=''; ask(v,chosen[v]||''); break }
      if(it.kind==='game'){ menu=v; sheet='game'; ask(v); break }
      if(it.page){ stack.push(v); ask(v); break }
      if(it.on&&playing){ showPlaying(); sheet=''; break }
      menu=v
      if(it.kind==='live'||['music','video','clip'].includes(it.kind)&&!['movie','show'].includes(playing?.kind)) play(it)
      else sheet='pick'
      break
    case 'opt': menu=v; if(it?.kind==='video'){ sheet='vid'; ask(v,'') } else sheet='song'; break
    case 'do':
      if(!it) return true
      if(['play','start','open'].includes(v)){ play(it,v); break }
      send('do',{id:it.id,act:v})
      if(menu==='now'){ if(/like$/.test(v)) playing.saved=v==='like' } else it.acts=flip(it.acts||[],v)
      if(it.kind==='game'){ const id=menu; setTimeout(()=>{ ask('sports'); ask(id,'') },600); break }
      if(it.kind==='video'){ sheet=''; if(v==='hide'){ say("You'll see less like this"); if(tab==='onetube') setTimeout(()=>ask('onetube'),1500) } break }
      if(v==='up'||v==='down'){
        const l=pagesHad.get(keyOf('queue'))?.rows?.[0]?.items||[], from=l.indexOf(it), to=from+(v==='up'?-1:1)
        if(from>0&&to>0&&to<l.length){ l.splice(to,0,l.splice(from,1)[0]); movedTo=to }
        setTimeout(()=>ask('queue',''),500)
        break
      }
      sheet=''
      say({next:'Plays next',queue:'Added to the queue',remove:'Removed from the queue',radio:'Starting radio',like:'Added to liked songs',unlike:'Removed from liked songs'}[v]||'')
      if(v==='remove') setTimeout(()=>ask('queue'),400)
      break
    case 'rate':
      if(sheet==='rate'){ send('do',{id:'',act:v}); playing.acts=flip(playing.acts||[],v); sheet='' }
      else if(it){ send('do',{id:it.id,act:v}); it.acts=flip(it.acts||[],v) }
      say(v.startsWith('un')?'Rating cleared':'Rated: '+{love:'Love it',like:'Like it',dislike:'Not for me'}[v])
      break
    case 'me':
      send('do',{id:'',act:v})
      if(['skip','previous','following'].includes(v)){ if(v==='skip') playing.acts=playing.acts.filter(x=>x!=='skip'); break }
      if(v==='video'){ say('Opening the music video on '+nameTV); break }
      if(v==='clear'){ const l=pagesHad.get(keyOf('queue'))?.rows?.[0]?.items; if(l) l.length=Math.min(1,l.length); say('Queue cleared'); break }
      // The TV says how these went.
      if(playing.kind==='video'){ playing.acts=flip(playing.acts||[],v); break }
      if(v==='shuffle') playing.shuffle=!playing.shuffle
      else if(v==='repeat') playing.repeat=((playing.repeat||0)+1)%3
      else { playing.saved=!v.startsWith('un'); say({save:'Added to Library',unsave:'Removed from Library',like:'Added to liked songs',unlike:'Removed from liked songs'}[v]) }
      break
    case 'rateit': sheet='rate'; break
    case 'golive': send('golive'); say('Back to live'); break
    case 'who1': menu=v; sheet='actor'; if(about[playing?.id]?.cast?.find(c=>c.id===v)?.page) ask(v); break
    case 'info': $('.fs')?.scrollTo({top:filmDepth,behavior:calm()}); return true
    case 'secs': case 'dice': sheet=a; break
    case 'dq': dice[v]=rest; break
    case 'roll': rolling=true; sheet='rolled'; if(options.vib) send('buzz'); send('browse',{id:'dice',tab:[dice.kind,dice.mood,dice.length].join(':')}); break
    case 'hide': { const h=options.hid||[]; options.hid=h.includes(v)?h.filter(x=>x!==v):[...h,v]; send('options',options); if(tab===v){tab='remote';stack=[]} break }
    case 'type': if(field.on){ sheet='type'; fieldShut=false } else say('Open a search or a text box on the TV first'); break
    case 'typed': send('type',{text:typed,done:true}); sheet=''; fieldShut=true; break
    case 'whos': sheet='whos'; whoPin=whoWrong=''; whoWait=false; break
    case 'whoto': who=v; if(playing&&!playing.loading){ sheet='whostop'; break } switchTo(); break
    case 'whogo': switchTo(); break
    case 'whod':
      if(whoWait) return true
      whoWrong=''; whoPin=v==='x'?whoPin.slice(0,-1):(whoPin+v).slice(0,4)
      if(whoPin.length===4){ whoWait=true; send('watchas',{id:who,pin:whoPin}) }
      break
    default: return false
  }
  return true
}
function switchTo(){
  const p=can.profiles?.find(x=>x.id===who)
  if(!p) return
  if(p.pin&&onWeb){ sheet=''; say(p.name+' has a PIN. Choose it on the TV instead') }
  else if(p.pin){ whoPin=whoWrong=''; whoWait=false; sheet='whopin' } else { send('watchas',{id:who}); sheet=''; say('Switching to '+p.name) }
}
function sectionBack(){
  if(stack.length){ const id=stack.pop(); scrolls.delete(id); return true }
  if(page==='main'&&tab!=='remote'){ tab='remote'; return true }
  return false
}
const closed=()=>{ if(sheet==='type') fieldShut=true; if(sheet==='sources') dropSources() }

/* ---- typing here ---- */
document.addEventListener('input',e=>{
  const n=e.target.dataset?.in, v=e.target.value
  if(n==='q'){
    const had=!!query; query=v
    clearTimeout(askTimer)
    const q=v.trim()
    if(q.length>1&&!pagesHad.has(keyOf('search:'+q))) askTimer=setTimeout(()=>{ if(query.trim()===q) ask('search:'+q,'') },420)
    if(had!==!!v||q.length<3||pagesHad.has(keyOf('search:'+q))) draw()
  } else if(n==='type'){ typed=v; if(field.live) send('type',{text:v,done:false}) }
  else if(n==='seek'){ e.target.style.setProperty('--v',v/10+'%'); const at=playing.length*v/1000; $('#elapsed').textContent=clock(at); $('#left').textContent='−'+clock(playing.length-at) }
})
document.addEventListener('change',e=>{
  if(e.target.dataset?.in!=='seek'||!playing) return
  const ms=Math.round(playing.length*e.target.value/1000)
  playing.pos=ms; received=performance.now()
  send('seek',{ms})
})
document.addEventListener('keydown',e=>{
  if(e.key!=='Enter') return
  const n=e.target.dataset?.in
  if(n==='type') act('typed')
  if(n==='q') e.target.blur()
})

/* ---- keeping the place through a redraw ---- */
const joinedTo=()=>['main','np'].includes(page)&&has()
function showPlaying(){ if(wide()){ tab='remote'; stack=[]; page='main' } else page='np' }
/* The search box stays where it is while it is typed in, so the keyboard does too. Only what is around it is drawn again. */
function aroundSearch(layout){
  const input=document.activeElement, box=input?.dataset?.in==='q'?input.closest('.find'):null
  if(!box) return false
  const fresh=document.createElement('template')
  fresh.innerHTML=layout
  const now=fresh.content.querySelector('.find')
  if(!now) return false
  const list=now.parentNode===fresh.content?[...fresh.content.children]:[...now.parentNode.children], at=list.indexOf(now)
  for(const old of [...box.parentNode.children]) if(old!==box) old.remove()
  box.before(...list.slice(0,at)); box.after(...list.slice(at+1))
  $('.rem')?.replaceWith(fresh.content.querySelector('.rem')||'')
  input.nextElementSibling?.remove()
  if(now.querySelector('.ib')) input.after(now.querySelector('.ib'))
  if(input.value!==query) input.value=query
  return true
}
const place=()=>(page==='np'||tab==='remote'?'np'+(playing?.id||'')+npView:page)+(stack[stack.length-1]||(tab==='search'?'search':keyOf(tab,chosen[tab]||'')))
let drawn=''
function keepPlace(){
  const b=$('.view .body')
  if(b) scrolls.set(drawn,b.scrollTop)
  for(const r of view.querySelectorAll('[data-rail]')) scrolls.set((r.dataset.rail==='bar'?'':drawn)+'#'+r.dataset.rail,r.scrollLeft)
  const f=document.activeElement, n=f?.dataset?.in
  return n&&n!=='seek'?{n,a:f.selectionStart,b:f.selectionEnd}:null
}
function putBack(focus){
  drawn=place()
  const b=$('.view .body')
  if(b) b.scrollTop=scrolls.get(drawn)||0
  for(const r of view.querySelectorAll('[data-rail]')) r.scrollLeft=scrolls.get((r.dataset.rail==='bar'?'':drawn)+'#'+r.dataset.rail)||0
  const s=$('.tsc [aria-selected=true]')
  if(s){ const box=s.parentNode; if(s.offsetLeft<box.scrollLeft||s.offsetLeft+s.offsetWidth>box.scrollLeft+box.clientWidth) box.scrollLeft=s.offsetLeft-(box.clientWidth-s.offsetWidth)/2 }
  if(focus&&!document.activeElement?.dataset?.in){ const f=$(`[data-in="${focus.n}"]`); if(f){ f.focus({preventScroll:true}); try{ f.setSelectionRange(focus.a,focus.b) }catch{} } }
  loadSeen()
}
