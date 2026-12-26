const el=id=>document.getElementById(id);
const audio=new EventTarget(),mute=el("mute"),closet=el("closet");
const rooms={den:"小鲸的游戏角",consoles:"掌机收藏室",figures:"手办展示间",retro:"午夜游戏屋",bay:"灯塔海湾",room:"暖灯书房"};
const skins={base:"潮汐手记",sakura:"花见夜",echo:"街机少女"};
const previewOptions=new URLSearchParams(location.search);
// A shared scene can suggest a look without rewriting the player's preferences.
function initial(key,choices,fallback){
  for(const value of [previewOptions.get(key),preference(key)])
    if(Object.hasOwn(choices,value))return value;
  return fallback;
}
function preference(key,value) {
  try {
    if (value) localStorage.setItem("duo."+key,value);
    return localStorage.getItem("duo."+key);
  } catch { return null; }
}
function setRoom(id) {
  el("stage").dataset.room=id;
  document.querySelector(".room").style.backgroundImage='url("'+art(id)+'")';
}
let outfit=initial("outfit",skins,"base");
setRoom(initial("room",rooms,"den"));
const pressed=btn=>btn.getAttribute("aria-pressed")==="true";
function pose(tag) {showPose(outfit,tag)}
const acting=createActing(pose);
el("touch").insertAdjacentHTML("beforeend",`<svg id="thought" aria-hidden="true" viewBox="0 0 110 78">
 <g fill="#fff6e6" stroke="#543d52" stroke-width="2.2" stroke-linejoin="round">
 <circle cx="8" cy="69" r="3"/><circle cx="20" cy="59" r="5"/>
 <path d="M23 43C8 35 13 17 29 18C31 5 51 2 60 11C71 2 88 11 87 22C104 27 98 46 87 46C81 57 66 57 59 51C45 60 28 55 23 43Z"/>
 <path class="glint" fill="#ffd877" d="M89 1Q90 11 100 12Q90 13 89 23Q88 13 78 12Q88 11 89 1Z"/>
 </g><g class="dots" fill="#41648b"><circle cx="39" cy="33" r="3.5"/><circle cx="55" cy="33" r="3.5"/><circle cx="71" cy="33" r="3.5"/></g></svg>`);
let thoughtTimer;
function endThought() {
  clearTimeout(thoughtTimer);
  el("touch").removeAttribute("aria-busy");
}
function think(delay=420,timeout=8000) {
  endThought();
  thoughtTimer=setTimeout(()=>{
    acting.start("","思考");
    el("touch").setAttribute("aria-busy","true");
    thoughtTimer=setTimeout(()=>{endThought();acting.finish()},timeout);
  },delay);
}
function note(line,tag) {
  endThought();
  reader.layout(line);
  acting.start(line,tag);
}
function finishLine() {
  closeMouth();
  acting.finish();
}
function stop(reset=false) {
  endThought();
  acting.cancel(reset);
  audio.pause();
  closeMouth();
}
function openCloset(panel="looks"){
  tab(panel);
  closet.showModal();
}
el("wardrobe").onclick=()=>openCloset();
const filters={clean:"原画",scan:"扫描线",tube:"球面 CRT"};
let lensReady=false;
function lens() {
  if (lensReady) return;
  // One reusable displacement field. UI text and touch targets stay outside the lens.
  const grid=document.createElement("canvas"),w=grid.width=320,h=grid.height=240;
  const ctx=grid.getContext("2d"),pixels=ctx.createImageData(w,h);
  for (let j=0,p=0;j<h;j++) for (let i=0;i<w;i++,p+=4) {
    const x=2*(i+.5)/w-1, y=2*(j+.5)/h-1;
    pixels.data[p]=128+105*x*y*y;
    pixels.data[p+1]=128+105*y*x*x;
    pixels.data[p+3]=255;
  }
  ctx.putImageData(pixels,0,0);
  el("field").setAttribute("href",grid.toDataURL());
  lensReady=true;
}
function applyFilter(id) {
  if (id==="tube") lens();
  el("stage").dataset.fx=id;
}
applyFilter(initial("filter",filters,"clean"));
function tab(id) {
  for (const name of ["looks","rooms","filters"]) {
    el(name).hidden=name!==id;
    document.querySelector('[aria-controls="'+name+'"]').setAttribute("aria-pressed",name===id);
  }
  if (id==="looks" && !el("looks").children.length) {
    for(const [key,title] of Object.entries(skins)){
      const btn=document.createElement("button"),thumb=document.createElement("span");
      btn.dataset.skin=key;
      thumb.style.setProperty("--art",'url("'+art(key)+'")');
      btn.append(thumb,title);
      btn.onclick=()=>{
        outfit=key;
        preference("outfit",key);
        pose(portrait.dataset.pose||"倾听");
        closet.close();
      };
      el("looks").append(btn);
    }
  }
  for(const btn of el("looks").children)btn.setAttribute("aria-pressed",btn.dataset.skin===outfit);
  if (id==="filters") {
    lens();
    el("filters").style.setProperty("--room",'url("'+art(el("stage").dataset.room)+'")');
    el("filters").style.setProperty("--look",'url("'+art(portrait.dataset.skin)+'")');
    el("filters").replaceChildren();
    for (const [key,name] of Object.entries(filters)) {
      const btn=document.createElement("button");
      btn.dataset.filter=key;
      btn.innerHTML='<span class="example '+key+'"><b></b></span>'+name;
      btn.setAttribute("aria-pressed",el("stage").dataset.fx===key);
      btn.onclick=()=>{applyFilter(key);preference("filter",key);closet.close()};
      el("filters").append(btn);
    }
  }
  if (id==="rooms" && !el("rooms").children.length) {
    for (const [id,title] of Object.entries(rooms)) {
      const btn=document.createElement("button"),img=new Image();
      img.alt="";img.src=art(id);
      btn.append(img,title);
      btn.dataset.room=id;
      btn.onclick=()=>{setRoom(id);preference("room",id);closet.close()};
      el("rooms").append(btn);
    }
  }
  for(const btn of el("rooms").children)btn.setAttribute("aria-pressed",btn.dataset.room===el("stage").dataset.room);
}
for (const t of el("tabs").children) t.onclick=()=>tab(t.getAttribute("aria-controls"));
el("close").onclick=()=>closet.close();
closet.onclick=e=>{if(e.target===closet) closet.close()};
for (const name of ["blink","half"]) {
  const src=art(name);
  document.documentElement.style.setProperty(name==="blink"?"--lip-rest":"--half",'url("'+src+'")');
  new Image().src=src;
}
document.onvisibilitychange=()=>el("stage").classList.toggle("paused",document.hidden);
