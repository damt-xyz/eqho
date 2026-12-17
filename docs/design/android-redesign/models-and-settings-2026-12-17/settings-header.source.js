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

.status{height:30px;display:flex;justify-content:space-between;align-items:center;padding:0 18px;font-size:12px;color:var(--muted)}
.pin{position:relative;z-index:3;background:var(--canvas);padding:6px 16px 10px;box-shadow:0 10px 14px -6px var(--canvas)}
.tr{display:flex;align-items:center;gap:12px;height:46px}
.bk{width:40px;height:40px;border-radius:50%;border:1px solid var(--border);display:flex;align-items:center;justify-content:center;font-family:Ph;font-size:19px;flex:none}
.tt{font-size:19px;font-weight:600;white-space:nowrap}
.icons{display:flex;justify-content:space-between;margin-top:8px;background:var(--surface);border:1px solid var(--border);border-radius:26px;padding:4px}
.icons>span{flex:1;height:38px;border-radius:20px;display:flex;align-items:center;justify-content:center;font-family:Ph;font-size:19px;color:var(--muted)}
.icons>span.on{background:var(--fill);color:#fff}
.tabs{display:flex;margin-top:6px}.tabs>div{flex:1;display:flex;flex-direction:column;align-items:center;gap:4px;font-size:11px;color:var(--muted);padding:7px 0 6px;border-radius:12px}
.tabs>div b{font-family:Ph;font-weight:400;font-size:20px}.tabs>div.on{background:var(--fill);color:#fff;font-weight:600}
.pill{display:flex;align-items:center;background:var(--surface);border:1px solid var(--border);border-radius:26px;padding:4px;flex:1}
.pill>span{flex:1;height:36px;display:flex;align-items:center;justify-content:center;font-family:Ph;font-size:18px;color:var(--muted)}
.pill>span.on{flex:none;background:var(--fill);color:#fff;border-radius:20px;padding:0 12px;gap:6px;font-family:Inter;font-size:13px;font-weight:600;white-space:nowrap}
.sbody{padding:4px 16px}
.set{display:flex;align-items:center;gap:10px;padding:12px 14px}.set+.set{border-top:1px solid var(--border)}
.set .t{flex:1}.set b{font-size:14px;font-weight:500;display:block}.set small{font-size:12px;color:var(--muted);display:block;line-height:1.4;margin-top:2px}
.sw{width:44px;height:26px;border-radius:13px;background:var(--fill);position:relative;flex:none}.sw:after{content:"";position:absolute;right:3px;top:3px;width:20px;height:20px;border-radius:50%;background:#fff}
.sw.off{background:var(--s2)}.sw.off:after{right:auto;left:3px;background:var(--muted)}
.val{color:var(--line);font-weight:600;font-size:13px}
.trk{height:5px;border-radius:3px;background:var(--s2);margin:14px 0 6px;position:relative}.trk i{position:absolute;left:0;top:0;bottom:0;border-radius:3px;background:linear-gradient(90deg,var(--fill),var(--line))}.trk u{position:absolute;top:-6px;width:17px;height:17px;border-radius:50%;background:#fff}
.ends{display:flex;justify-content:space-between;font-size:11px;color:var(--dim)}

.hb{display:flex;align-items:center;gap:8px;padding:8px 16px;background:var(--canvas);border:1px solid var(--border);border-radius:16px;margin-bottom:10px}
.hb .bk{width:40px;height:40px}
.hb .pill{min-width:0;height:46px}
.hb .pill>span{flex:1 1 0;min-width:0}
.hb .pill>span.on{flex:0 0 auto;padding:0 12px}
`;

const col=(t,s,p)=>`<div class="col"><div class="cap"><b>${t}</b><span>${s}</span></div>${p}</div>`;

const SEC=[['palette','Appearance'],['microphone','Dictation'],['keyboard','Keyboard'],['shield-check','Privacy'],['info','Help']];
const head1=(k,w,size,g=3)=>`<div class="hb" style="width:${w}px;gap:6px;padding:8px 12px"><span class="bk" style="width:38px;height:38px">caret-left</span><div class="pill">${SEC.map((x,i)=>i===k?`<span class="on" style="font-size:${size}px;height:36px;gap:${x[1]==='Keyboard'&&g===3?4.5:g}px;padding:0 12px"><span class="ico" style="font-size:${size+3}px">${x[0]}</span><span class="nm">${x[1]}</span></span>`:`<span>${x[0]}</span>`).join('')}</div></div>`;
const colx=(t,sub,w,size,g)=>`<div style="width:${w}px"><div class="cap"><b style="display:block;color:#F5F6F8;font-size:15px">${t}</b><span style="font-size:12px;color:#A1A1AA">${sub}</span></div><div class="dark" data-case="${t}">${SEC.map((x,k)=>head1(k,w,size,g)).join('')}</div></div>`;
const sets={'settings-header-final':[colx('Final','13 with icon. Keyboard spacing is halfway between the last two.',360,13,3)]};
(async()=>{
 const b=await chromium.launch(); const pg=await b.newPage({deviceScaleFactor:2,viewport:{width:1200,height:900}});
 for(const [name,cols] of Object.entries(sets)){
  await pg.setContent(`<style>${css}</style><div class="board">${cols.join('')}</div>`); await pg.evaluate(()=>document.fonts.ready);
  const el=await pg.$('.board'); await el.screenshot({path:OUT+name+'.png'}); const m=await pg.evaluate(()=>[...document.querySelectorAll('[data-case]')].map(c=>{let over=0,minIcon=999,cut=0;c.querySelectorAll('.hb').forEach(h=>{const p=h.querySelector('.pill');if(p.scrollWidth>p.clientWidth+1||h.scrollWidth>h.clientWidth+1)over++;const n=h.querySelector('.nm');if(n.scrollWidth>n.clientWidth+1&&n.clientWidth>0)cut++;p.querySelectorAll(':scope>span:not(.on)').forEach(i=>minIcon=Math.min(minIcon,Math.round(i.getBoundingClientRect().width)));});return c.dataset.case+': rows overflowing='+over+' names cut='+cut+' narrowest icon button='+minIcon+'px'})); console.log(m.join('\n')); console.log(name);
 }
 await b.close();
})();
