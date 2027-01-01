'use strict'
const $ = selector => document.querySelector(selector)
const view = $('.view'), over = $('.over')
const send = (t, fields = {}) => Phone.action(JSON.stringify({...fields,t}))
const options = {vib:true, awake:false, swipe:false, own:'', back:'Colored', hue:285}
const tvs = new Map()
const swatch = document.createElement('canvas').getContext('2d')
let tvOff=false
let page='find', sheet='', wiz='', noDev=false, undo=false, googleTv=null, digits='', nameTV='', pin='', wrong=false, waiting=false
let scanning=''
let state={}, playing, received=0, phoneColors=[], pictures=new Map(), press, toastTimer, touching=false, stale=false, painted=''
const side = () => document.body.classList.contains('side')
const wide = () => document.body.classList.contains('twd')
function theme(){
  const worn=look(options.own,options.back)
  ;['--ac','--on','--bg','--el','--cd'].forEach((v,n)=>document.documentElement.style.setProperty(v,worn[n]))
  document.documentElement.style.setProperty('--acg',worn[5]||worn[0])
  document.documentElement.style.setProperty('--hi',readable(worn[0],worn[4]))
  // Android colors the strips behind its own bars, so it gets the finished color, mixed ones too.
  swatch.fillStyle=getComputedStyle(document.body).backgroundColor
  swatch.fillRect(0,0,1,1)
  const shade='#'+[...swatch.getImageData(0,0,1,1).data].slice(0,3).map(n=>n.toString(16).padStart(2,'0')).join('')
  if(shade!==painted) send('paint',{color:painted=shade})
}

function say(text){
  if(!text) return
  $('.toast').textContent=text
  $('.toast').classList.add('on')
  clearTimeout(toastTimer)
  toastTimer=setTimeout(()=>$('.toast').classList.remove('on'),2500)
}
function update(type,data={}){
  switch(type){
    case 'init':
      Object.assign(options,data.options)
      phoneColors=data.colors
      document.documentElement.style.setProperty('--t',data.scale)
      break
    case 'clear': tvs.clear(); break
    case 'scan': scanning=data.step; break
    case 'setup': if(wiz) { wiz=data.step; digits='' } break
    case 'tvKind': googleTv=!data.fire; break
    case 'found': tvs.set(data.host,data); break
    case 'message':
      if(data.t==='notice'){
        say(data.text)
        // It couldn't check a PIN.
        if(whoWait){ whoWait=false; whoPin='' }
      } else if(data.t==='can') gotCan(data)
      else if(data.t==='page') gotPage(data)
      else if(data.t==='field') gotField(data)
      else if(data.t==='details') about[data.id]=data
      else if(data.t==='pinned') gotPin(data)
      else if(data.t==='picture' && data.px!==960){
        // Only its own place in the page changes, so there is nothing to draw again.
        gotThumb(data)
        return
      } else if(data.t==='picture' && pictures.has(data.id)){
        pictures.set(data.id,/^[A-Za-z0-9+/=\s]{1,84000}$/.test(data.jpeg || '') ? data.jpeg : '')
      }
      break
    case 'state':
      if(!['main','np'].includes(page)) { sheet=''; page='main' }
      if(playing?.id!==data.play?.id){
        pictures.clear()
        if(['audio','subtitles','quality','speed','yopt','actor','rate'].includes(sheet)||sheet&&menu==='now') sheet=''
        if(data.play?.kind==='video') npView='Video'
        if(npView==='Queue'&&data.play?.kind==='music') setTimeout(()=>ask('queue',''),300)
        if(isSection()&&has()) ask(tab)
      }
      state=data
      nameTV=data.name || nameTV
      playing=data.play
      received=performance.now()
      if(!playing) page='main'
      askAbout()
      break
    default:
      nameTV=data.name || nameTV
      tvOff=data.off===true
      page=type; sheet=''; pin=''; wrong=data.wrong; waiting=false
      state={}; playing=null; pictures.clear()
      if(type==='connecting') forgetTv()
      cancelPress()
  }
  // Redrawing under a finger would lose the tap.
  if(press||touching) stale=true
  else draw()
}

const button=(a,t,c='')=>`<button class="btn ${c}" data-a="${a}">${t}</button>`
const item=(a,t,sub='',left='',right=I.right,c='')=>`<button class="item ${c}" data-a="${a}">${left}<span class="tx"><b>${esc(t)}</b>${sub?`<small>${esc(sub)}</small>`:''}</span>${right}</button>`
const heading=t=>`<div class="bar"><button class="ib" data-a="back" aria-label="Back">${I.arrow}</button><h2>${esc(t)}</h2></div>`
const group=html=>`<div class="group">${html}</div>`
const address=()=>item('address',"Enter the TV's address","If your TV isn't in the list.")
const scanner=()=>item('scan','Scan the network',({
    on:'Looking for TVs...',
    done:tvs.size===1?'1 TV found':tvs.size?tvs.size+' TVs found':'No TV found. Open Nuvio One on it and scan again.',
    wifi:'Connect this device to your Wi-Fi first.'
  })[scanning]||'Look for TVs on this Wi-Fi.',I.find,scanning==='on'?'<span class="spin"></span>':'')
function televisions(){
  return [...tvs.values()].map(tv=>item('tv:'+tv.host,tv.name,
    tv.current?'Connected':sheet==='tvs'?'Not connected yet':'Tap to connect',I.tv,
    tv.current?`<span class="ac">${I.check}</span>`:I.right)).join('')
}
function connection(){
  if(page==='hello') return `<div class="big1"><img class="mark" src="icon.png" alt=""><h1>Control ${esc(nameTV||'your TV')} from here</h1><p>Nothing to install and no sign-in. The TV shows a code, and you type it here.</p><div class="col2">${button('retry','Connect','pri')}</div></div>`
  if(page==='find') return heading('TV remote')+`<div class="body"><p class="note top">TVs on this Wi-Fi with Nuvio One open.</p>${tvs.size?group(televisions()):''}${group(scanner()+address())}<p class="note">Can't see your TV? Open Nuvio One on it and turn on Phone and watch remotes in Settings, Remote. This device has to be on the same Wi-Fi.</p></div>`
  if(page==='connecting') return heading('Connect to '+nameTV)+`<div class="big1">${I.tv}<p>Connecting...</p></div>`
  if(page==='code') return heading('Connect to '+nameTV)+`<div class="big1" style="padding-top:8px"><p role="status">${wrong?"<span class='err'>That code didn't match. Check the TV and try again.</span>":"Type the code that's on the TV. You only do this once."}</p>
    <div class="pin num ${wrong?'bad':''}">${[0,1,2,3].map(i=>`<i class="${i===pin.length&&!wrong?'c':''}">${pin[i]||''}</i>`).join('')}</div></div>
    <div class="nump num">${[1,2,3,4,5,6,7,8,9,'',0,'x'].map(n=>n===''?'<span></span>':`<button data-a="pin:${n}" ${n==='x'?'aria-label="Delete"':''}>${n==='x'?I.bksp:n}</button>`).join('')}</div>`
  const lost=page==='lost'
  const [title,detail]={
    lost:tvOff?[nameTV+" isn't ready for a remote","Open Nuvio One on the TV, then go to <b>Settings</b>, <b>Remote</b>, <b>Phone and watch remotes</b> and make sure it's turned on."]:[nameTV+" isn't answering","Nuvio One may be closed, or this device left the Wi-Fi. The remote can't open Nuvio One, so open it with the TV's remote."],
    removed:['This device was removed','Connect again with a new code from the TV.'],
    expired:['That QR code no longer works','Open it again on the TV and scan the new one, or connect with a code.'],
    exhausted:["That code didn't match",'Connect again with a new code from the TV.'],
    denied:["Can't connect right now","Check that Phone and watch remotes is on in the TV's settings, or try again in 5 minutes."]
  }[page]
  return `<div class="big1">${lost?I.tv:I.lock}<h1>${esc(title)}</h1><p>${detail}</p><div class="col2">${button('retry',lost?'Try again':'Connect again','pri')}${lost&&!onWeb?button('tvs','Use another TV'):''}</div></div>`
}

// Making the TV's Home button open Nuvio One. It stays up while the TV is in its own settings, where Nuvio One can't answer.
const steps=(...list)=>`<ol>${list.map((t,i)=>`<li><b class="n">${i+1}</b><span>${t}</span></li>`).join('')}</ol>`
const spin='<div class="spin"></div>', top1=(icon,c='')=>icon.replace('class="ic','class="top '+c+' ic')
const info=t=>`<div class="info"><span>${t}</span></div>`
const launcherSetting='<b>Settings</b>, <b>Launcher</b>'
function wizard(){
  // The TV does it by itself when a browser asked.
  const own=onWeb, tv=esc(nameTV), again=button('setup','Try again','pri'), later=button('wizclose','Not now'), cancel=button('wizclose','Cancel')
  const google=googleTv===true, home=google?"the TV's own Home":"the Fire TV's own Home", dbg=google?'debugging':'ADB Debugging', allowed=google?'Debugging is still on':'ADB Debugging is still on'
  const off=info(`Turn <b>${dbg}</b> off again in Developer ${google?'options':'Options'}. ${undo?'':'The Home button keeps working without it.'}`)
  const code=bad=>[2,`<h1>Type the code from the TV</h1>${bad?"<p class='err'>That didn't work. Open a new code on the TV and type it here.</p>":''}${steps('On the TV, open <b>Settings</b>, <b>System</b>, <b>Developer options</b>','Open <b>Wireless debugging</b>, then <b>Pair device with pairing code</b>','Keep the code on the TV, and type it here')}
    <div class="pin num six ${bad&&!digits?'bad':''}">${[0,1,2,3,4,5].map(i=>`<i class="${i===digits.length?'c':''}">${digits[i]||''}</i>`).join('')}</div>
    <div class="nump num">${[1,2,3,4,5,6,7,8,9,'',0,'x'].map(n=>n===''?'<span></span>':`<button data-a="digit:${n}" ${n==='x'?'aria-label="Delete"':''}>${n==='x'?I.bksp:n}</button>`).join('')}</div>`,cancel]
  const [n,body,foot]={
    code:()=>code(false), wrong:()=>code(true),
    ask:()=>google?[1,`<h1>Turn on debugging on the TV</h1><p>${undo?"This gives the Home button back to the TV's own Home.":'This makes the Home button open Nuvio One. You only do it once.'} Use the TV's remote for this part.</p>${steps('Open <b>Settings</b>, then <b>System</b>','Open <b>Developer options</b>','Turn on <b>USB debugging</b>. If there is <b>Wireless debugging</b>, turn that on too','Open <b>Nuvio One</b> on the TV again')}${noDev?info('In <b>System</b>, open <b>About</b>, highlight <b>Android TV OS build</b> and press OK seven times. Then go back and Developer options will be there.'):`<button class="lk" data-a="nodev">I don't see Developer options</button>`}${own?'':`<button class="lk" data-a="tvkind">My TV is a Fire TV</button>`}${undo?'':`<button class="lk" data-a="undo">Go back to the TV's own Home</button>`}`,button('setup',"It's on",'pri')]:[1,`<h1>Turn on ADB Debugging on the TV</h1><p>${undo?`This gives the Home button back to the Fire TV's own Home.`:`This is for Fire TV. It makes the Home button open Nuvio One, without the TV's usual 5 second wait.`} Use the TV's remote for this part.</p>${steps('Open <b>Settings</b>, then <b>My Fire TV</b>','Open <b>Developer Options</b>','Turn on <b>ADB Debugging</b>',...(own?['Open <b>Nuvio One</b> on the TV again']:[]))}${noDev?info("Open <b>About</b>, highlight your Fire TV's name and press OK seven times. Then go back and Developer Options will be there."):`<button class="lk" data-a="nodev">I don't see Developer Options</button>`}${own?'':`<button class="lk" data-a="tvkind">My TV is a Google TV</button>`}${undo?'':`<button class="lk" data-a="undo">Go back to the Fire TV's own Home</button>`}`,button('setup',"It's on",'pri')],
    wait:()=>[2,`${spin}<h1>Looking for ${tv}</h1><p>${own?'Keep Nuvio One open on the TV.':'Keep this phone on the same Wi-Fi as the TV.'}</p>`,cancel],
    allow:()=>[2,`${top1(I.tv)}<h1>Choose Allow on the TV</h1><p>${own?'The TV is asking if debugging may be used.':'The TV is asking if this phone may connect.'} Nuvio One uses the connection only for the Home button.</p>`,cancel],
    work:()=>[3,`${spin}<h1>${undo?'Putting the Home button back':'Setting up the Home button'}</h1><p>Any other accessibility apps on the TV stay on.</p>`,cancel],
    done:()=>[0,`${top1(I.check)}<h1>Nuvio One is your TV's Home</h1><p>Press Home on the TV's remote to try it.</p>${off}`,button('wizclose','Done','pri')],
    slower:()=>[0,`${top1(I.check)}<h1>Nuvio One is your TV's Home</h1><p>This TV keeps its own short wait, so Nuvio One takes a few seconds to open.</p>${info('Turn <b>ADB Debugging</b> off again in Developer Options. The Home button keeps working without it.')}`,button('wizclose','Done','pri')],
    undone:()=>[0,`${top1(I.check)}<h1>${home[0].toUpperCase()+home.slice(1)} is back</h1><p>In Nuvio One on the TV, open ${launcherSetting} and turn off <b>Use Nuvio One as my Home screen</b> too.</p>${off}`,button('wizclose','Done','pri')],
    away:()=>[0,`${top1(I.warn,'w')}<h1>Open Nuvio One on the TV</h1><p>The TV can only do this while Nuvio One is open. Open it with the TV's remote, then try again.</p>`,later+again],
    fail:()=>own?[0,`${top1(I.warn,'w')}<h1>The TV didn't allow it</h1><p>Nothing was changed. Check these, then try again.</p>${steps(allowed,'You chose Allow when the TV asked')}${google?'':info("Some Fire TVs don't let an app do this on its own. Use the Nuvio One phone app then: open its TV remote, then the options.")}`,later+again]:[0,`${top1(I.warn,'w')}<h1>The TV didn't connect</h1><p>Check these, then try again.</p>${steps(allowed,'This phone and the TV are on the same Wi-Fi','You chose Allow when the TV asked')}${google?info('Some Google TVs only offer Wireless debugging. In Nuvio One on the TV, open '+launcherSetting+', <b>Home button</b>, and scan the QR code there with this phone.'):''}`,later+again],
    busy:()=>[0,`${top1(I.warn,'w')}<h1>Something else is connected to the TV</h1><p>Nothing was changed on the TV. This TV takes one ADB connection at a time. Do one of these, then try again.</p>${steps('Disconnect the computer or app that uses ADB with this TV','Or turn <b>'+dbg+'</b> off and on again on the TV')}`,later+again],
    off:()=>[0,`${top1(I.warn,'w')}<h1>Choose it on the TV first</h1><p>Nothing was changed on the TV. In Nuvio One on the TV, open ${launcherSetting} and turn on <b>Use Nuvio One as my Home screen</b>. Then try again.</p>`,later+again],
    old:()=>[0,`${top1(I.warn,'w')}<h1>Update Nuvio One on the TV</h1><p>Nothing was changed on the TV. The Nuvio One on it is too old to be its Home screen.</p>`,button('wizclose','Close','pri')],
    kept:()=>[0,`${top1(I.warn,'w')}<h1>The TV didn't keep the change</h1><p>${undo?'In Nuvio One on the TV, open '+launcherSetting+' and turn off <b>Use Nuvio One as my Home screen</b> instead.':"This TV doesn't let another app use its Home button."}</p>`,later+again]
  }[wiz]()
  return `<div class="bar"><button class="ib" data-a="wizclose" aria-label="Close">${I.x}</button><h2>${tv}</h2></div>${n?`<div class="dots1">${[1,2,3].map(i=>`<i class="${i<=n?'on':''}"></i>`).join('')}</div>`:''}<div class="body"><div class="wz" role="status">${body}</div></div><div class="ft">${foot}</div>`
}

const sound=()=>state.sound || {}
const appVolume=()=>sound().mode==='app'
const controllable=()=>['app','tv'].includes(sound().mode)
const amount=()=>sound().muted?'Off':appVolume()?Math.round(100*(sound().level||0)/(sound().max??100))+'%':'Level '+(sound().level||0)
const volumeTitle=()=>appVolume()?'App volume':'Volume'
const muteTitle=()=>sound().muted?'Turn the sound back on':'Mute'
function warning(floating){
  if(!playing || sheet || !state.low) return ''
  return `<div class="lowp ${floating?'fl':''}" role="status">${I.warn}<span>App volume is ${sound().muted?'off':'low: '+amount()}</span><button data-a="full">Set to 100%</button></div>`
}
function picture(p){
  for(const id of [p.art,p.logo]){
    if(!id) continue
    if(!pictures.has(id)){
      pictures.set(id,null)
      send('art',{id,px:960})
    }
    const jpeg=pictures.get(id)
    if(jpeg) return `<img alt="" src="data:image/jpeg;base64,${jpeg}">`
    if(jpeg===null) break
  }
  return `<i class="lg" style="--c:${color(p.color)||'var(--cd)'}">${esc((p.channel||p.title).split(' ').map(w=>w[0]).join('').slice(0,2))}</i>`
}
const subtitle=p=>p.loading?'Starting on the TV':p.kind==='live'?p.channel+' · Live':p.sub||''
const key=(k,label,icon,c='',disabled=false,text='')=>`<button class="${c}" data-key="${k}" aria-label="${label}" ${disabled?'disabled':''}>${icon}${text?`<span>${text}</span>`:''}</button>`
const pause=c=>key('pp',playing?.paused?'Play':'Pause',playing?.paused?I.play:I.pause,c,!playing)
const jump=d=>key(d<0?'rew':'ff',d<0?'Back 10 seconds':'Forward 10 seconds',d<0?I.rew:I.ff,'',!playing)
function step(d){
  if(playing?.kind==='live') return key('channel:'+d,d<0?'Channel down':'Channel up',d<0?I.down:I.up)
  if(playing?.kind==='music') return key('song:'+d,d<0?'Previous song':'Next song',d<0?I.prev:I.next)
  return jump(d)
}
const volumeKeys=(label=true)=>`<div class="duoB">${key('volm','Volume down',I.volm)}${key('volp','Volume up',I.volp)}${label&&appVolume()?'<span class="avl">App volume</span>':''}</div>`
function remote(){
  const p=playing
  return `${topBar()}
    ${p?`<div class="nowb"><button data-a="np">${picture(p)}<span class="tx"><b>${esc(p.title)}</b><small>${esc(subtitle(p))}</small></span>${I.right}</button><s><u></u></s>${warning(false)}</div>`:'<div class="nowb idle">Nothing is playing on the TV.</div>'}
    <div class="padw">${options.swipe?'<div class="swp" role="button" tabindex="0" aria-label="OK"><p>Swipe to move<br>Tap for OK, hold for more options</p></div>':`<div class="wheel">${['up','down','left','right'].map(k=>key(k,k,I[k])).join('')}${key('ok','OK. Hold for more options','OK','okb')}</div>`}</div>
    <div class="kr ${has()?'four':''}">${['Back','Home','Guide'].map((label,i)=>key(label.toLowerCase(),label,[I.arrow,I.homei,I.guide][i],'kb',false,label)).join('')}${has()?`<button class="kb ${field.on?'set':''}" data-a="type">${I.keys}<span>Keyboard</span></button>`:''}</div>
    <div class="kr b">${controllable()?volumeKeys():`<p class="novol">Volume is on the TV's own remote</p>`}${pause('kb pri')}<div class="duoB">${step(-1)}${step(1)}</div></div>${wide()?'':sectionBar()}`
}
function nowPlaying(){
  const p=playing, live=p.kind==='live', music=p.kind==='music'
  const scrub=`<div class="scr">${live?'':`<input type="range" max="1000" data-in="seek" aria-label="Position" ${p.seek?'':'disabled'}>`}<div class="num"><span id="elapsed"></span><span id="left"></span></div></div>`
  const controls=`<div class="tp">${live||music?step(-1):key('stop','Stop',I.stop)}${music?'':jump(-1)}${pause('m')}${music?'':jump(1)}${live||music?step(1):p.next?key('next','Next episode',I.next):'<button disabled aria-hidden=true style=visibility:hidden></button>'}</div>`
  const extra=`<div class="ex">${['audio','subtitles','main'].map((a,i)=>a==='main'&&!wide()||p[a]?.length?`<button class="kb" data-a="${a}">${[I.aud,I.sub,I.remote][i]}<span>${['Audio','Subtitles','Remote'][i]}</span></button>`:'').join('')}</div>`
  const name=`<h1>${esc(p.title)}</h1><p>${esc(subtitle(p))}</p>`
  const late=live&&p.behind?`<button class="btn" data-a="golive">${I.next}Go to live</button>`:''
  const details=name+scrub+controls+late
  const art=picture(p)
  if(has()&&(music||p.kind==='video')) return songOrVideo(p,art,scrub)+warning(true)
  if(['movie','show'].includes(p.kind)) return `<div class="film"><div class="hero2">${art}</div><div class="fs" tabindex="-1"><div class="sp1"></div><div class="pl"><div class="cp2">${art}</div>${details}</div>${has()?films(p):''}</div><div class="fb">${has()?`<button class="hint2" data-a="info">${I.up}Cast and info</button>`:''}${extra}</div>${heading('On '+nameTV).replace('class="bar"','class="bar over2"')}${warning(true)}</div>`
  return heading('On '+nameTV)+`<div class="art ${music?'sq':''} ${art.startsWith('<i')?'lgo':''}" style="--c:${color(p.color)||'var(--el)'}">${art}</div><div class="np">${details}${extra}</div>${warning(true)}`
}
function panel(){
  if(SHEETS[sheet]) return `<div class="scrim" data-a="close"></div><section class="sheet ${sheet==='type'?'kbs':''}" role="dialog" aria-modal="true"><div class="grab" data-a="close"></div>${SHEETS[sheet]()}</section>`
  const toggle=(k,label)=>item(k,label,'','',`<span class="sw ${options[k]?'on':''}"></span>`)
  const titles={address:"Enter the TV's address",tvs:'Choose a TV',options:'Remote options',volume:volumeTitle(),audio:'Audio',subtitles:'Subtitles',quality:'Quality'}
  let content='',foot='',hint=''
  if(sheet==='keep') return keepSheet()
  switch(sheet){
    case 'address':
      hint='On the TV, open Settings, Remote, Phone and watch remotes. The address is shown there, and in the Launcher settings.'
      content='<label class="fl"><span class="sr">Address</span><input class="num" type="text" inputmode="decimal" autocomplete="off" placeholder="192.168.1.20"></label><p class="err" hidden>Enter a local address, like 192.168.1.20.</p>'
      foot=button('close','Cancel')+button('connect','Connect','pri')
      break
    case 'tvs': content=(tvs.size?group(televisions()):'')+group(scanner()+address()); break
    case 'options':
      content=`<div class="seg" style="justify-self:start"><button data-a="arrows" aria-pressed="${!options.swipe}">Arrows</button><button data-a="swipe" aria-pressed="${options.swipe}">Swipe</button></div>`+
        group(colorRow()+toggle('vib','Vibrate on press')+(onWeb?'':toggle('awake','Keep the screen on')))+
        group(item('hold','More options',"For what's highlighted on the TV. Same as holding OK.")+
          item('volume',volumeTitle(),controllable()?amount():"On the TV's own remote")+
          (controllable()?item('mute',sound().muted?muteTitle():'Mute the TV','','',sound().muted?I.volp:I.mute):''))+
        (has()?group(item('secs','Sections','What shows in the bar at the bottom',I.list)):'')+
        group(item('wizard',"Make Nuvio One the TV's Home",'The Home button opens Nuvio One',I.tv))+
        (onWeb?group(item('keep','Keep it on your home screen','Opens with one tap next time')):'')+
        group(item('disconnect','Disconnect from '+nameTV,'','','','bad'))
      break
    case 'volume':
      content=controllable()?`<div class="scr vls"><div class="num">${amount()}</div>${volumeKeys(false)}</div>${appVolume()?"<p class='mut'>This TV doesn't let apps change its volume, so this turns down Nuvio One only. It can't go louder than the TV is set.</p>":''}<div class="col2">${button('mute',muteTitle())}${appVolume()?button('full','Set to 100%','pri'):''}</div>`:
        "<p class='mut'>The sound goes straight to your receiver or soundbar, so only its own remote can change it.</p>"
      break
    default:
      content=group((playing?.[sheet]||[]).map((choice,i)=>item('track:'+i,choice.name,'','',choice.on?I.check:'')).join(''))
  }
  return `<div class="scrim" data-a="close"></div><section class="sheet" role="dialog" aria-modal="true"><div class="grab" data-a="close"></div><div class="sht"><h3>${titles[sheet]}</h3>${hint?`<p>${hint}</p>`:''}</div><div class="shb">${content}</div>${foot?`<div class="shf">${foot}</div>`:''}</section>`
}

function draw(){
  stale=false
  theme()
  const tablet=Math.min(innerWidth,innerHeight)>=600
  document.body.classList.toggle('tab',tablet)
  document.body.classList.toggle('twd',tablet && innerWidth>=840 && innerWidth>innerHeight)
  document.body.classList.toggle('side',!tablet && innerWidth>innerHeight)
  document.body.classList.toggle('tsh',wide() && innerHeight<700)
  const joined=['main','np'].includes(page)
  const layout=wiz?wizard():!joined?connection():wide()?`<div class="tw">${sideRail()}<div class="page mid ${tab!=='remote'&&has()?'secs':''}">${tab!=='remote'&&has()?(stack.length?subPage():sectionBody())+miniBar():playing?nowPlaying():'<div class="none">Nothing is playing on the TV.</div>'}</div><aside class="page rem">${remote()}</aside></div>`:page==='np'?nowPlaying():tab!=='remote'&&has()?sectionPage():remote()
  const focus=keepPlace()
  if(!aroundSearch(layout)) view.innerHTML=`<div class="page">${layout}</div>`
  view.inert=!!sheet
  // A box somebody is typing in stays as it is.
  const kind=sheet==='type'?`type${field.live}${field.hide}`:sheet, same=over.dataset.sheet===kind
  if(!same||!['address','type'].includes(sheet)||!over.querySelector('input')){
    const pos=same?$('.shb')?.scrollTop:0
    over.dataset.sheet=kind
    over.innerHTML=sheet?panel():''
    if(pos && $('.shb')) $('.shb').scrollTop=pos
    if(sheet==='type'){ over.querySelector('input').focus(); send('keyboard') }
  }
  const film=$('.film')
  if(film){
    film.style.setProperty('--p',side()?1:0)
    const top=side()?0:$('.over2').offsetHeight
    const gap=side()?0:Math.max(top+1,$('.fs').clientHeight-$('.pl').offsetHeight-$('.fb').offsetHeight)
    film.style.setProperty('--top',top+'px')
    film.style.setProperty('--sp',gap+'px')
    film.style.setProperty('--hh',gap+$('.pl .scr').offsetTop+8+'px')
    placeFilm(gap,top)
  }
  putBack(focus)
  tick()
}
function clock(ms){
  const s=Math.floor(ms/1000), h=Math.floor(s/3600)
  return (h?h+':':'')+String(Math.floor(s/60)%60).padStart(h?2:1,'0')+':'+String(s%60).padStart(2,'0')
}
function tick(){
  if(!playing) return
  // The finger has hold of the bar.
  if(touching && document.activeElement?.dataset?.in==='seek') return
  const len=playing.length||0
  const pos=Math.min(len,(playing.pos||0)+(playing.paused||playing.loading?0:(performance.now()-received)*(playing.speed??1)))
  const share=len?pos/len*100:0
  if($('.nowb u')) $('.nowb u').style.width=share+'%'
  if(!$('#elapsed')) return
  const live=playing.kind==='live'
  $('#elapsed').textContent=live?Math.floor(pos/60000)+' min in':clock(pos)
  $('#left').textContent=live?Math.ceil((len-pos)/60000)+' min left':'−'+clock(len-pos)
  const bar=$('.scr input')
  if(bar){bar.value=share*10; bar.style.setProperty('--v',share+'%')}
  followLyrics(pos)
}
function back(){
  if(sheet){ closed(); sheet='' }
  else if(wiz) return act('wizclose')
  else if(page==='np'&&!wide()) page='main'
  else if(joinedTo()&&sectionBack()){}
  else if(['main','find','np','hello'].includes(page)) send('exit')
  else send('find')
  draw()
}
function act(action){
  const [a,v,rest]=action.split(':')
  if(sectionAct(a,v,rest)) return draw()
  switch(a){
    case 'back': return back()
    case 'close': closed(); sheet=''; break
    case 'tv':
      if(!tvs.get(v)?.current) send('connect',{host:v})
      sheet=''; break
    case 'connect': {
      const host=$('.fl input').value.trim().replace(/:8230$/,'')
      if(!/^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.)/.test(host)||host.split('.').length!==4||
          host.split('.').some(n=>! /^(0|[1-9]\d{0,2})$/.test(n)||+n>255)){
        $('.shb .err').hidden=false; return
      }
      sheet=''; send('connect',{host}); break
    }
    case 'pin':
      if(waiting) return
      wrong=false
      pin=v==='x'?pin.slice(0,-1):pin+v
      if(pin.length===4){ waiting=true; send('pin',{value:pin}); pin='' }
      break
    case 'wizard': wiz='ask'; noDev=undo=false; sheet=''; break
    case 'nodev': noDev=true; break
    case 'undo': undo=true; break
    case 'tvkind': googleTv=!googleTv; noDev=false; break
    case 'digit':
      digits=v==='x'?digits.slice(0,-1):digits+v
      if(digits.length===6){ send('setupCode',{code:digits}); digits=''; wiz='work' }
      break
    case 'setup': wiz='wait'; send(a,{undo}); break
    case 'wizclose':
      wiz=''; send('setupStop')
      // The TV was in its own settings, so the remote has most likely lost it.
      if(page==='lost') send('retry')
      break
    case 'retry': case 'disconnect': send(a); break
    case 'np': showPlaying(); break
    case 'main': tab='remote'; page=a; break
    case 'tvs': send('scan'); sheet=a; break
    case 'scan': scanning='on'; send(a); break
    case 'keep': case 'address': case 'options': case 'volume': case 'audio': case 'subtitles': sheet=a; break
    case 'swipe': case 'arrows': options.swipe=a==='swipe'; send('options',options); break
    case 'colors': sheet=a; break
    case 'own': options.own=v; send('options',options); break
    case 'back2': options.back=v; send('options',options); break
    case 'awake': case 'vib': options[a]=!options[a]; send('options',options); break
    case 'hold': transmit('ok',true); sheet=''; break
    case 'mute': case 'full': send('volume',{[a]:true}); break
    case 'track': send('track',{kind:sheet,id:playing[sheet][v].id}); sheet=''; break
  }
  draw()
}
function transmit(key,hold=false){
  if(options.vib) send('buzz')
  const [k,step]=key.split(':')
  if(k==='volm'||k==='volp') send('volume',{step:k==='volp'?1:-1})
  else if(step) send(k,{step:Number(step)})
  else if(k==='stop'||k==='next') send(k)
  else send('key',{k,hold})
}
function cancelPress(){
  if(!press) return
  clearTimeout(press.timer)
  clearInterval(press.repeat)
  press.el.classList.remove('dn')
  press=null
}
document.addEventListener('pointerdown',e=>{
  touching=true
  const el=e.target.closest('[data-key],.swp')
  if(!el || el.disabled || press || !e.isPrimary) return
  const k=el.dataset.key||'ok'
  el.setPointerCapture(e.pointerId)
  el.classList.add('dn')
  const p=press={el,k,id:e.pointerId,x:e.clientX,y:e.clientY}
  if(k==='ok') p.timer=setTimeout(()=>{p.used=true;transmit(k,true)},550)
  else if(['up','down','left','right','volp','volm'].includes(k)){
    transmit(k); p.used=true
    p.timer=setTimeout(()=>{p.repeat=setInterval(()=>transmit(k),110)},320)
  }
})
document.addEventListener('pointermove',e=>{
  const p=press
  if(!p || p.id!==e.pointerId || !p.el.matches('.swp')) return
  const x=e.clientX-p.x,y=e.clientY-p.y
  if(Math.max(Math.abs(x),Math.abs(y))<32) return
  clearTimeout(p.timer)
  p.used=true; p.x=e.clientX; p.y=e.clientY
  transmit(Math.abs(x)>Math.abs(y)?(x>0?'right':'left'):(y>0?'down':'up'))
})
document.addEventListener('pointerup',e=>{
  if(!press || press.id!==e.pointerId) return
  if(!press.used) transmit(press.k)
  cancelPress(); draw()
})
// The click comes after the finger lifts.
for(const up of ['pointerup','pointercancel']) document.addEventListener(up,()=>setTimeout(()=>{touching=false; if(stale&&!press) draw()},60))
document.addEventListener('pointercancel',cancelPress)
document.addEventListener('visibilitychange',cancelPress)
window.addEventListener('blur',cancelPress)
document.addEventListener('click',e=>{
  const node=e.target.closest('[data-a],[data-key]')
  if(node?.dataset.a) act(node.dataset.a)
  else if(node?.dataset.key && e.detail===0) transmit(node.dataset.key)
})
document.addEventListener('keydown',e=>{
  if(e.target.matches('.swp') && e.key==='Enter') transmit('ok')
  if(e.key==='Escape') back()
  if(e.key==='Enter' && sheet==='address') act('connect')
})
window.addEventListener('resize',()=>{cancelPress(); draw()})
document.fonts.ready.then(draw)
setInterval(tick,500)

