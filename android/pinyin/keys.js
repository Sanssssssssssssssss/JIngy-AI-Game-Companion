// Built-in keys never inject an Android key event or read the clipboard.
window.whaleKeys=function(field,stage,notify){
  const deck=document.createElement("div");
  deck.id="deck";deck.hidden=true;
  deck.setAttribute("aria-label","小鲸拼音键盘");
  deck.innerHTML='<div id="pick"><b></b><span></span><button class="system" data-key="native">系统键盘</button></div>';
  document.body.appendChild(deck);
  const pick=deck.firstChild,raw=pick.querySelector('b'),choices=pick.querySelector('span');
  const rows=Array.from({length:4},()=>deck.appendChild(document.createElement("div")));
  const labels={backspace:"⌫",left:"‹",right:"›",shift:"⇧",zh:"中",en:"英",space:"空格",done:"收起"};
  function key(parent,k,label,style=""){
    const b=document.createElement("button");
    b.type="button";b.dataset.key=k;b.className=style;b.tabIndex=-1;
    b.textContent=label??labels[k]??k;
    parent.appendChild(b);
  }
  let layout="",system=false;
  function render({raw:text,candidates,mode,shift}){
    raw.textContent=text;raw.hidden=!text;
    choices.replaceChildren();
    if(text){
      candidates.forEach((s,i)=>key(choices,"@"+i,s));
      key(choices,"raw","字母");
    }else for(const c of "，。？！…～")key(choices,c);
    choices.scrollLeft=0;
    if(text)raw.scrollLeft=raw.scrollWidth;
    if(mode+shift===layout)return;
    layout=mode+shift;
    rows.forEach(r=>r.replaceChildren());
    rows[1].className=mode==="123"?"":"middle";
    const letters=mode==="123"?["1234567890","+-=/:@#%*~","()《》、；："]:["qwertyuiop","asdfghjkl","zxcvbnm"];
    for(let i=0;i<3;i++){
      if(i===2)key(rows[i],mode==="123"?"zh":"shift",null,"fn");
      for(const c of letters[i])key(rows[i],c,shift?c.toUpperCase():c);
      if(i===2)key(rows[i],"backspace",null,"fn");
    }
    const bottom=rows[3];
    key(bottom,mode==="123"?"en":"123",mode==="123"?"ABC":"123","fn");
    key(bottom,mode==="zh"?"en":"zh",null,"fn");
    key(bottom,"left",null,"arrow");
    key(bottom,"space",mode==="zh"?"中文拼音":"空格","wide");
    key(bottom,"right",null,"arrow");
    key(bottom,"done",null,"ok");
  }
  const im=window.createWhaleIME(field,render);
  const fail=()=>{
    raw.hidden=false;
    raw.textContent=im.state().raw.length>=96?"请先选词":"字数已满";
    raw.scrollLeft=0;
    return false;
  };
  const commit=()=>im.flush()||fail();
  function close(){
    if(deck.hidden)return;
    // Blur and Android Back must still release the lower half of the screen.
    const saved=im.flush();
    if(!saved)im.clear();
    deck.hidden=true;delete stage.dataset.compose;
    if(!saved)notify("草稿已满，最后一组拼音没放下。");
  }
  // Moving a textarea selection from JS doesn't scroll the caret into view.
  // Only measure wrapped drafts when editing somewhere before the very end.
  function revealCaret(){
    if(deck.hidden||field.scrollHeight<=field.clientHeight)return;
    const pos=field.selectionEnd;
    if(pos===field.value.length){field.scrollTop=field.scrollHeight;return}
    const css=getComputedStyle(field),mirror=document.createElement("div");
    const width=field.clientWidth-parseFloat(css.paddingLeft)-parseFloat(css.paddingRight);
    Object.assign(mirror.style,{position:"fixed",visibility:"hidden",top:0,left:0,
      width:width+"px",font:css.font,lineHeight:css.lineHeight,
      whiteSpace:"pre-wrap",overflowWrap:"break-word",textWrap:css.textWrap});
    mirror.textContent=field.value;
    document.body.appendChild(mirror);
    const char=document.createRange();
    char.setStart(mirror.firstChild,pos);
    char.setEnd(mirror.firstChild,pos+1);
    const y=char.getBoundingClientRect().top-mirror.getBoundingClientRect().top;
    mirror.remove();
    const line=parseFloat(css.lineHeight),top=Math.round(y/line)*line;
    const height=field.clientHeight-parseFloat(css.paddingTop)-parseFloat(css.paddingBottom);
    field.scrollTop=Math.max(top+line-height,Math.min(field.scrollTop,top));
  }
  function resetSystem(){system=false;field.inputMode="none"}
  // The explicit system keyboard request only applies to the next field tap.
  document.addEventListener("pointerdown",e=>{
    if(system&&e.target!==field&&document.activeElement!==field)resetSystem();
  },true);
  document.addEventListener("visibilitychange",()=>{if(document.hidden&&system)resetSystem()});
  field.inputMode="none";
  function open(){
    if(system||field.readOnly||!deck.hidden)return;
    stage.dataset.compose="";deck.hidden=false;
    requestAnimationFrame(revealCaret);
  }
  field.addEventListener("focus",open);
  field.addEventListener("click",open);
  field.addEventListener("blur",()=>{
    if(system){resetSystem();return}
    close();
  });
  deck.addEventListener("mousedown",e=>e.preventDefault());
  deck.addEventListener("click",e=>{
    const k=e.target.closest("button")?.dataset.key;
    if(!k||deck.hidden)return;
    if(k==="done"||k==="native"){
      if(!commit())return;
      field.blur();close();
      if(k==="native"){
        system=true;field.inputMode="text";notify("再点输入框，打开系统键盘。");
      }
      return;
    }
    if(!im.press(k.startsWith("@")&&k.length>1?Number(k.slice(1)):k))return fail();
    if(document.activeElement!==field)field.focus({preventScroll:true});
    revealCaret();
  });
  // Commit the exact words before a send tap takes its snapshot.
  return {
    commit,
    composing:()=>!!im.state().raw,
    back(){if(deck.hidden)return false;field.blur();close();return true}
  };
};
