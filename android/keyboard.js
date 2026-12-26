// Android keyboards can shrink only the visual viewport. Track its offset
// while editing, without treating a pinch zoom as a keyboard.
(()=>{
  const view=window.visualViewport, stage=el("stage");
  if(!view)return;
  let frame;
  function fit(){
    const field=document.activeElement;
    const editing=field.matches("textarea,input:not([type=checkbox])")||stage.hasAttribute("data-keyboard");
    const keyboard=editing&&view.scale===1&&view.height+72<innerHeight;
    stage.toggleAttribute("data-keyboard",keyboard);
    if(!keyboard)return;
    stage.style.setProperty("--visible",view.height+"px");
    stage.style.setProperty("--pan",view.offsetTop+"px");
    if(field.closest("dialog")&&field.matches("textarea,input"))field.scrollIntoView({block:"nearest"});
  }
  function update(){cancelAnimationFrame(frame);frame=requestAnimationFrame(fit)}
  for(const e of ["resize","scroll"])view.addEventListener(e,update);
  for(const e of ["focusin","focusout"])document.addEventListener(e,update);
})();
