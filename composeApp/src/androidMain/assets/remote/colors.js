'use strict'
/* What the remote wears: the TV's theme, or one of its own. Each theme is the accent, the text on it,
   the page, the parts raised over it, the cards and, when it has one, the gradient of the accent. */
const THEMES={
  Jade:['#22d37c','#111111','#0b0f0d','#141d18','#1b2c22'],
  Gold:['#e8a91c','#111111','#0f0e0b','#1d1a14','#2a2519'],
  'Rose Gold':['#ec70a9','#111111','#100c0f','#1f161d','#2e1e29'],
  'Arctic Blue':['#3185f5','#ffffff','#0b0e14','#141a24','#1a2433'],
  Graphite:['#aab2be','#111111','#0d0d0d','#1a1a1a','#262626'],
  Crimson:['#e53935','#ffffff','#0d0d0d','#1a1a1a','#241a1a'],
  Ocean:['#1e88e5','#ffffff','#0d0d0f','#1a1a1e','#1a1f24'],
  Violet:['#8e24aa','#ffffff','#0d0d0f','#1a1a1e','#1f1a24'],
  Emerald:['#43a047','#111111','#0d0d0d','#1a1a1a','#1a241a'],
  Amber:['#fb8c00','#111111','#0f0d0d','#1e1a1a','#24201a'],
  Rose:['#d81b60','#ffffff','#0d0d0d','#1a1a1a','#241a1f']
}
const OWN='Your color'
const color=value=>/^#[0-9a-f]{6}$/i.test(value)?value:''
const rgb=h=>[1,3,5].map(i=>parseInt(h.slice(i,i+2),16))
const hex=c=>'#'+c.map(n=>Math.round(n).toString(16).padStart(2,'0')).join('')
const blend=(a,b,p)=>{ const y=rgb(b); return hex(rgb(a).map((n,i)=>n*p+y[i]*(1-p))) }
const lum=h=>{ const [r,g,b]=rgb(h).map(n=>(n/=255)<=.03928?n/12.92:((n+.055)/1.055)**2.4); return .2126*r+.7152*g+.0722*b }
const ratio=(a,b)=>{ const [x,y]=[lum(a),lum(b)].sort((m,n)=>n-m); return (x+.05)/(y+.05) }
/* The accent as text, lightened until it reads on [bg]. */
const readable=(c,bg)=>{ let p=1,o=c; while(ratio(o,bg)<4.6&&p>0) o=blend(c,'#ffffff',p-=.05); return o }
const ofHue=h=>{ const f=n=>{ const k=(n+h/30)%12; return 255*(.62-.34*Math.max(-1,Math.min(k-3,9-k,1))) }; return hex([f(0),f(8),f(4)]) }
/* Made from one color, tinted the way the TV tints its Custom theme. */
const made=c=>[c,lum(c)>.179?'#111111':'#ffffff',blend(c,'#0c0d0f',.025),blend(c,'#17191d',.045),blend(c,'#20242a',.06)]
const themeOf=n=>n===OWN?made(ofHue(options.hue)):THEMES[n]||THEMES.Jade
function tvTheme(){
  const t=state.theme||{}, accent=color(t.accent)
  if(!accent) return phoneColors.length===5&&phoneColors.every(color)?phoneColors.slice():THEMES.Jade
  const base=made(accent), grad=(t.grad||[]).filter(color)
  const out=[accent,color(t.onAccent)||base[1],color(t.bg)||base[2],color(t.raised)||base[3],color(t.card)||base[4]]
  if(grad.length>1) out[5]=`linear-gradient(135deg,${grad.join(',')})`
  return out
}
function backed(t,back){
  const o=t.slice()
  if(back==='Black') o[2]='#000000'
  // Bright colors are mixed in less, so the gray text still reads.
  if(back==='Colored'){
    let p=.38
    do { p-=.02; o[2]=blend(t[0],'#0b0b0d',p*.48); o[3]=blend(t[0],'#101013',p*.72); o[4]=blend(t[0],'#16161a',p) }
    while(p>.02&&ratio(blend('#f5f7f8',o[2],.66),o[4])<4.7)
  }
  return o
}
const look=(own,back)=>backed(own?themeOf(own):tvTheme(),back)
const dots=t=>`--a:${t[5]||t[0]};--b:${t[2]};--k:${t[4]}`
const sample=t=>`<i class="mr" style="${dots(t)}"><u></u></i>`
const colorRow=()=>item('colors','Colors',options.own||'Match the TV',sample(look(options.own,options.back)))
function colorSheet(){
  const {own,back,hue}=options
  return `<div class="sht"><h3>Colors</h3></div><div class="shb"><button class="item mtv" data-a="own:" aria-pressed="${!own}">${sample(look('',back))}<span class="tx"><b>Match the TV</b><small>${own||!state.theme?.name?'Follows the TV’s theme when it changes.':`${esc(nameTV)} is using ${esc(state.theme.name)}.`}</small></span>${own?'':I.check}</button>
    <h4>Only on this ${onWeb?'device':'phone'}</h4><div class="thg">${[...Object.keys(THEMES),OWN].map(n=>`<button class="tht" data-a="own:${n}" aria-pressed="${own===n}">${sample(look(n,back))}<small>${n}</small></button>`).join('')}</div>
    ${own===OWN?`<label class="hue"><span>Color</span><input type="range" min="0" max="359" value="${hue}" data-in="hue"></label>`:''}
    <h4>Background</h4><div class="seg bks">${['Normal','Colored','Black'].map(b=>`<button data-a="back2:${b}" aria-pressed="${back===b}">${b==='Normal'?own?'Dark':'As on the TV':b}</button>`).join('')}</div></div>`
}
document.addEventListener('input',e=>{
  if(e.target.dataset?.in!=='hue') return
  // Only the colors change, so the slider stays under the finger.
  options.hue=+e.target.value
  theme()
  document.querySelector(`[data-a="own:${OWN}"] .mr`).style.cssText=dots(look(OWN,options.back))
})
document.addEventListener('change',e=>{ if(e.target.dataset?.in==='hue') send('options',options) })
