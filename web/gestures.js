// Touch: hold then drag to reorder, or release the hold to open settings.
// Moving before the hold scrolls the library instead. Mouse dragging is immediate.
function bindAppGesture(button, launch, settings, reorder = {}) {
  let timer=null, pointer=null, held=false, dragging=false, scrolling=false, suppressClick=false;
  function clearTimer(){clearTimeout(timer);timer=null;}
  function reset(){clearTimer();button.classList?.remove('held');pointer=null;held=false;dragging=false;scrolling=false;}
  button.addEventListener('pointerdown',event=>{
    if(!event.isPrimary || event.button!==0)return;
    reset();suppressClick=false;
    pointer={id:event.pointerId,x:event.clientX,y:event.clientY,lastY:event.clientY,type:event.pointerType};
    button.setPointerCapture?.(event.pointerId);
    timer=setTimeout(()=>{timer=null;if(pointer && !scrolling){held=true;button.classList?.add('held');}},500);
  });
  button.addEventListener('pointermove',event=>{
    if(!pointer || event.pointerId!==pointer.id)return;
    const distance=Math.hypot(event.clientX-pointer.x,event.clientY-pointer.y);
    if(!dragging && !scrolling && distance>10){
      clearTimer();suppressClick=true;
      if(reorder.begin && (held || pointer.type==='mouse')){
        dragging=reorder.begin(button,pointer)!==false;button.classList?.remove('held');if(!dragging)scrolling=true;
      }else scrolling=true;
    }
    if(dragging){event.preventDefault();reorder.move(event.clientX,event.clientY);}
    else if(scrolling){reorder.scroll?.(pointer.lastY-event.clientY);}
    pointer.lastY=event.clientY;
  });
  button.addEventListener('pointerup',event=>{
    if(!pointer || event.pointerId!==pointer.id)return;
    const showSettings=held && !dragging && !scrolling;
    if(dragging){reorder.end(false);suppressClick=true;}
    if(showSettings){suppressClick=true;settings();}
    reset();
  });
  function cancel(){if(dragging)reorder.end(true);suppressClick=true;reset();}
  button.addEventListener('pointercancel',cancel);
  button.addEventListener('lostpointercapture',event=>{if(pointer && !button.hasPointerCapture?.(event.pointerId))cancel();});
  button.addEventListener('click',event=>{
    if(suppressClick){event.preventDefault();suppressClick=false;return;}
    launch();
  });
  button.addEventListener('contextmenu',event=>{
    event.preventDefault();
    if(pointer)return; // Native touch context menus must not interrupt a held drag.
    suppressClick=true;settings();
  });
  button.addEventListener('keydown',event=>{
    if(event.key==='ContextMenu' || (event.shiftKey && event.key==='F10')){
      event.preventDefault();clearTimer();settings();
    }
  });
}

function bindLogoHold(logo,action){
  let timer=null,start=null;
  const cancel=()=>{clearTimeout(timer);timer=null;start=null;};
  logo.addEventListener('pointerdown',event=>{if(!event.isPrimary||event.button!==0)return;cancel();start={x:event.clientX,y:event.clientY};timer=setTimeout(()=>{cancel();action();},700);});
  logo.addEventListener('pointermove',event=>{if(start && Math.hypot(event.clientX-start.x,event.clientY-start.y)>10)cancel();});
  for(const name of ['pointerup','pointercancel','pointerleave'])logo.addEventListener(name,cancel);
  logo.addEventListener('contextmenu',event=>event.preventDefault());
}
