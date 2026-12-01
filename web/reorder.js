function createGridReorder(container, scroller, saveOrder) {
  let source=null,ghost=null,original=[],frame=null,x=0,y=0,offsetX=0,offsetY=0,pointerId=null,saving=false;
  function place(){
    if(!source)return;
    ghost.style.transform=`translate(${x-offsetX}px,${y-offsetY}px)`;
    const own=source.getBoundingClientRect();
    if(x>=own.left && x<=own.right && y>=own.top && y<=own.bottom)return;
    const items=[...container.children];
    let target=null,distance=Infinity;
    for(const item of items){
      if(item===source)continue;
      const rect=item.getBoundingClientRect();
      const next=Math.hypot(x-(rect.left+rect.width/2),y-(rect.top+rect.height/2));
      if(next<distance){distance=next;target=item;}
    }
    if(!target)return;
    if(items.indexOf(source)<items.indexOf(target))container.insertBefore(source,target.nextSibling);
    else container.insertBefore(source,target);
    source.setPointerCapture?.(pointerId);
  }
  function scrollFrame(){
    if(!source)return;
    const rect=scroller.getBoundingClientRect(),edge=64;
    const speed=y<rect.top+edge?-Math.min(12,(rect.top+edge-y)/4):y>rect.bottom-edge?Math.min(12,(y-rect.bottom+edge)/4):0;
    if(speed){const before=scroller.scrollTop;scroller.scrollTop+=speed;if(before!==scroller.scrollTop)place();}
    frame=requestAnimationFrame(scrollFrame);
  }
  return {
    begin(button,point){
      if(saving)return false;
      pointerId=point.id;
      source=button;original=[...container.children];
      const rect=button.getBoundingClientRect();
      x=point.x;y=point.y;offsetX=x-rect.left;offsetY=y-rect.top;
      ghost=button.cloneNode(true);ghost.removeAttribute('id');ghost.setAttribute('aria-hidden','true');ghost.classList.add('drag-ghost');
      ghost.style.width=rect.width+'px';ghost.style.height=rect.height+'px';
      document.body.append(ghost);source.classList.add('drag-source');
      place();frame=requestAnimationFrame(scrollFrame);
    },
    move(nextX,nextY){x=nextX;y=nextY;place();},
    end(cancelled){
      if(!source)return;
      cancelAnimationFrame(frame);ghost.remove();source.classList.remove('drag-source');
      if(cancelled)original.forEach(item=>container.append(item));
      const ordered=[...container.children];
      const changed=ordered.some((item,index)=>item!==original[index]);
      source=null;ghost=null;frame=null;
      if(!cancelled && changed){
        saving=true;
        Promise.resolve().then(()=>saveOrder(ordered.map(item=>item.dataset.appId))).catch(()=>{}).finally(()=>saving=false);
      }
    },
    scroll(delta){scroller.scrollTop+=delta;}
  };
}
