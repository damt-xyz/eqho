const {chromium}=require('/mnt/d/Vibe Coding/glitch-lab/node_modules/playwright');
const fs=require('fs');
const F='/home/devmvt39/eqho-privacy-wt/mobile/android/app/src/main/res/font/';
const font=(n,w)=>`@font-face{font-family:Inter;font-weight:${w};src:url(data:font/otf;base64,${fs.readFileSync(F+n).toString('base64')})}`;
const ph=`@font-face{font-family:Ph;src:url(data:font/ttf;base64,${fs.readFileSync(F+'phosphor.ttf').toString('base64')})}`;
const OUT='/mnt/d/Vibe Coding/_vm/eqho/previews/android/design/models-active/';
const css=`${font('inter_regular.otf',400)}${font('inter_medium.otf',500)}${font('inter_semibold.otf',600)}${ph}
*{box-sizing:border-box;margin:0;padding:0}
body{font-family:Inter;background:#0b0b0d;color:#F5F6F8;-webkit-font-smoothing:antialiased}
.dark{--canvas:#121215;--surface:#17171B;--s2:#202026;--border:#303039;--fill:#1A489B;--line:#58A6FF;--text:#F5F6F8;--muted:#A1A1AA;--dim:#85858F}
.light{--canvas:#F6F7F9;--surface:#FFFFFF;--s2:#EEF0F4;--border:#DADDE4;--fill:#1A489B;--line:#1F6FD6;--text:#16181D;--muted:#55596A;--dim:#6E7282}
.board{display:flex;gap:28px;padding:28px;align-items:flex-start;width:max-content}
.col{width:360px}
.cap{margin-bottom:10px;min-height:44px}.cap b{font-weight:600;font-size:15px;display:block;color:#F5F6F8}.cap span{font-size:12px;color:#A1A1AA;line-height:1.45;display:block;text-wrap:balance}
.ph{width:360px;height:800px;background:var(--canvas);color:var(--text);border-radius:26px;border:1px solid var(--border);position:relative;overflow:hidden}
.hdr{display:flex;align-items:center;padding:26px 16px 10px}
.logo{font-size:30px;font-weight:400;color:var(--line);letter-spacing:-.01em}
.dot{width:10px;height:10px;border-radius:50%;background:var(--line);margin-left:8px;margin-top:6px}
.cbtn{width:40px;height:40px;border-radius:50%;border:1px solid var(--border);display:flex;align-items:center;justify-content:center;margin-left:8px;font-family:Ph;font-size:19px;color:var(--muted)}
.gline{height:2px;background:linear-gradient(90deg,var(--fill),var(--line))}
.body{padding:14px 16px}
.lbl{font-size:11px;font-weight:600;letter-spacing:.07em;text-transform:uppercase;color:var(--muted);margin:0 2px 8px}
.card{background:var(--surface);border:1px solid var(--border);border-radius:12px}
.card+.lbl{margin-top:16px}
.ico{font-family:Ph;font-weight:400;font-style:normal;line-height:1;text-transform:none;letter-spacing:0}
.name{font-size:15px;font-weight:600;display:flex;flex-wrap:wrap;align-items:center;gap:6px}
.tag{font-size:10px;font-weight:600;color:var(--muted);background:var(--s2);border-radius:5px;padding:2px 6px}
.desc{font-size:12.5px;color:var(--muted);line-height:1.45;margin-top:3px;text-wrap:balance}
.foot{display:flex;align-items:center;gap:6px;margin-top:8px}
.meta{font-size:11.5px;color:var(--dim);flex:1;line-height:1.4}
.i{width:34px;height:34px;display:flex;align-items:center;justify-content:center;font-family:Ph;font-size:19px;color:var(--muted)}
.i.on{color:var(--line)}
.btn{height:34px;padding:0 14px;border-radius:10px;background:var(--s2);border:1px solid var(--border);font-size:13px;font-weight:600;display:flex;align-items:center}
.row{padding:11px 14px}.row+.row{border-top:1px solid var(--border)}
.use{border-color:color-mix(in srgb,var(--line) 55%,transparent)}
.use .pad{padding:14px}
.inuse{display:flex;align-items:center;gap:6px;font-size:11px;font-weight:600;color:var(--line);letter-spacing:.07em;text-transform:uppercase;margin-bottom:8px}
.big{font-size:19px;font-weight:600;letter-spacing:-.01em;display:flex;flex-wrap:wrap;gap:8px;align-items:center}
.meters{display:grid;grid-template-columns:70px 1fr auto;gap:8px 10px;align-items:center;margin-top:12px;font-size:12px}
.meters .k{color:var(--muted)}.meters .v{font-weight:500;text-align:right}
.seg{display:flex;gap:3px}.seg i{height:5px;flex:1;border-radius:3px;background:var(--s2)}.seg i.f{background:linear-gradient(90deg,var(--fill),var(--line))}
.facts{display:grid;grid-template-columns:repeat(3,1fr);margin-top:12px;border-top:1px solid var(--border)}
.facts div{padding:10px 6px 0;text-align:center}.facts div+div{border-left:1px solid var(--border)}
.facts b{display:block;font-size:15px;font-weight:600}.facts span{font-size:11px;color:var(--muted)}
.det{margin-top:12px;border-top:1px solid var(--border);padding-top:10px;display:grid;grid-template-columns:70px 1fr;gap:7px 10px;font-size:12px;line-height:1.4}
.det .k{color:var(--muted)}
.hf{grid-column:1/3;color:var(--line);font-weight:600;padding-top:4px;display:flex;gap:5px;align-items:center}

.mini{margin-top:8px;border-top:1px solid var(--border);padding-top:9px;font-size:12px;line-height:1.5}
.mini .m{font-weight:500}
.mini .l{display:flex;justify-content:space-between;align-items:center;margin-top:3px}
.mini .l .s{color:var(--muted)}
.mini .h{color:var(--line);font-weight:600;display:flex;gap:5px;align-items:center}
.rel{position:relative}
.pop{position:absolute;right:0;width:236px;background:var(--s2);border:1px solid var(--border);border-radius:12px;padding:11px 13px;font-size:12px;line-height:1.5;box-shadow:0 10px 28px rgba(0,0,0,.45);z-index:5}
.pop:after{content:"";position:absolute;width:9px;height:9px;background:var(--s2);border-left:1px solid var(--border);border-top:1px solid var(--border);transform:rotate(45deg);top:-6px;right:var(--ax,13px)}
.pop .m{font-weight:600}.pop .s{color:var(--muted)}.pop .h{color:var(--line);font-weight:600;display:flex;gap:5px;align-items:center;margin-top:5px}

.seg i.f:nth-child(1){background:#1A489B}.seg i.f:nth-child(2){background:#2A60B4}.seg i.f:nth-child(3){background:#3977CD}.seg i.f:nth-child(4){background:#498FE6}.seg i.f:nth-child(5){background:#58A6FF}
.th{display:flex;align-items:flex-start;gap:8px}.th .name,.th .big,.th .inuse{flex:1}
.th .i{width:30px;height:24px;justify-content:flex-end;margin-top:-2px}
.act{display:flex;align-items:center;justify-content:flex-end;gap:8px;margin-top:8px}
.act .left{flex:1;font-size:11.5px;color:var(--dim)}
.rm{font-size:12.5px;color:var(--muted);padding:0 8px}
.btn.use2{background:var(--fill);border-color:var(--fill);color:#fff}
.nav{position:absolute;left:12px;right:12px;bottom:14px;height:58px;border-radius:30px;background:var(--surface);border:1px solid var(--border);display:flex;align-items:center;justify-content:space-between;padding:0 6px;box-shadow:0 8px 24px rgba(0,0,0,.35)}
.nav>span{font-size:13px;color:var(--muted);padding:0 12px;height:44px;display:flex;align-items:center;gap:7px;border-radius:22px}
.nav>span.on{background:var(--fill);color:#fff;font-weight:600}

.mini{border-top:0;padding-top:0;margin-top:10px}
.mini .m{color:var(--muted);font-weight:400}
.mini .l{margin-top:1px}
.mini .l .s{color:var(--dim)}
.mini .h{color:color-mix(in srgb,var(--line) 78%,var(--muted));font-weight:500}
`;
const hdr=`<div class="hdr"><span class="logo">eqho</span><span class="dot"></span><span style="flex:1"></span><span class="cbtn">sun</span><span class="cbtn">gear-six</span></div><div class="gline"></div>`;
const nav=`<div class="nav"><span>Dictate</span><span class="on"><span class="ico" style="font-size:18px">stack</span>Models</span><span>Audio</span><span>History</span></div>`;
const meters=(s,sw,a,aw)=>`<div class="meters"><span class="k">Speed</span><span class="seg">${[1,2,3,4,5].map(n=>`<i class="${n<=s?'f':''}"></i>`).join('')}</span><span class="v">${sw}</span><span class="k">Accuracy</span><span class="seg">${[1,2,3,4,5].map(n=>`<i class="${n<=a?'f':''}"></i>`).join('')}</span><span class="v">${aw}</span></div>`;
const details=`<div class="det"><span class="k">Model</span><span>NVIDIA Parakeet TDT 110M</span><span class="k">Size</span><span>130 MB</span><span class="k">Format</span><span>ONNX int8, offline</span><span class="k">Licence</span><span>CC-BY-4.0 (NVIDIA)</span><span class="hf">View on Hugging Face <span class="ico">arrow-up-right</span></span></div>`;
const row=(n,tag,d,m,act)=>`<div class="row"><div class="name">${n}${tag?`<span class="tag">${tag}</span>`:''}</div><div class="desc">${d}</div><div class="foot"><span class="meta">${m}</span><span class="i">info</span><span class="btn">${act||'Download'}</span></div></div>`;
const others=`<div class="lbl">Other English models</div><div class="card">${row('English Light','EN','Light and snappy English.','135 MB')}${row('English Turbo','EN','Top English accuracy.','631 MB')}${row('English Mini','EN','Fast, great everyday accuracy.','181 MB')}</div>`;
const top=(inner)=>`<div class="card use"><div class="pad">${inner}</div></div>`;
const head=`<div class="inuse"><span class="ico" style="font-size:14px">check-circle</span>In use</div><div class="big">English Flash<span class="tag">EN</span></div><div class="desc">Very fast English with punctuation.</div>`;
const A=top(`${head}${meters(5,'Very fast',4,'High')}<div class="foot" style="margin-top:12px"><span class="meta">130 MB · English only</span><span class="i">info</span></div>`);
const Aopen=top(`${head}${meters(5,'Very fast',4,'High')}<div class="foot" style="margin-top:12px"><span class="meta">130 MB · English only</span><span class="i on">info</span></div>${details}`);
const B=top(`${head}<div class="facts"><div><b>Very fast</b><span>Speed</span></div><div><b>High</b><span>Accuracy</span></div><div><b>130 MB</b><span>Size</span></div></div><div class="foot"><span class="meta">English only</span><span class="i">info</span></div>`);
const C=`<div class="card use"><div class="row"><div class="inuse" style="margin-bottom:6px"><span class="ico" style="font-size:14px">check-circle</span>In use</div><div class="name">English Flash<span class="tag">EN</span></div><div class="desc">Very fast and accurate English.</div><div class="foot"><span class="meta">130 MB · English only</span><span class="i">info</span></div></div></div>`;
const phone=(top,theme='dark')=>`<div class="ph ${theme}">${hdr}<div class="body">${top}<div style="height:16px"></div>${others}</div>${nav}</div>`;
const col=(t,s,p)=>`<div class="col"><div class="cap"><b>${t}</b><span>${s}</span></div>${p}</div>`;

const MORE=`<span class="h">More details <span class="ico">arrow-up-right</span></span>`;
const speedBars=meters(5,'Very fast',4,'High');
const panel=(n,size)=>`<div class="mini"><div class="m">${n}</div><div class="l"><span class="s">${size}</span>${MORE}</div></div>`;
const inuse=(open)=>top(`<div class="th"><div class="inuse" style="margin-bottom:8px"><span class="ico" style="font-size:14px">check-circle</span>In use</div><span class="i ${open?'on':''}">info</span></div><div class="big">English Flash<span class="tag">EN</span></div><div class="desc">Very fast English with punctuation.</div>${speedBars}${open?'<div style="margin-top:4px">'+panel('NVIDIA Parakeet TDT 110M','130 MB')+'</div>':''}`);
const r=(n,d,o={})=>`<div class="row"><div class="th"><div class="name">${n}<span class="tag">EN</span></div><span class="i ${o.open?'on':''}">info</span></div><div class="desc">${d}</div>${o.open?panel(o.open[0],o.open[1]):''}<div class="act">${o.installed?'<span class="left">Installed</span><span class="rm">Remove</span><span class="btn use2">Use</span>':'<span class="left"></span><span class="btn">Download</span>'}</div></div>`;
const list=(openTurbo)=>`<div class="lbl">Other English models</div><div class="card">${r('English Mini','Fast, great everyday accuracy.',{installed:true})}${r('English Turbo','Top English accuracy.',openTurbo?{open:['NVIDIA Parakeet TDT 0.6B v2','631 MB']}:{})}${r('English Light','Light and snappy English.')}</div>`;
const ph3=(a,l,theme='dark')=>`<div class="ph ${theme}">${hdr}<div class="body">${a}<div style="height:16px"></div>${l}</div>${nav}</div>`;
const sets={
 'models-v4':[col('(i) on the model in use','No extra line. The details are quieter than the model itself.',ph3(inuse(true),list(false))),col('(i) on another model','Same quiet style inside the row.',ph3(inuse(false),list(true))),col('Light theme','Same quiet style in light colours.',ph3(inuse(true),list(false),'light'))]
};
(async()=>{
 const b=await chromium.launch(); const pg=await b.newPage({deviceScaleFactor:2,viewport:{width:1200,height:900}});
 for(const [name,cols] of Object.entries(sets)){
  await pg.setContent(`<style>${css}</style><div class="board">${cols.join('')}</div>`); await pg.evaluate(()=>document.fonts.ready);
  const el=await pg.$('.board'); await el.screenshot({path:OUT+name+'.png'}); console.log(name);
 }
 await b.close();
})();
