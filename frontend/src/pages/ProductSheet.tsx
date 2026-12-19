import {useTelegramBack} from '../shared/telegram/useBack';
import {useEffect,useRef,useState,type ReactNode} from 'react';
import {createPortal} from 'react-dom';

export function ProductSheet({children,onClose,name}:{children:(close:()=>void)=>ReactNode;onClose:()=>void;name:string}){
 const [offset,setOffset]=useState(0),[dragging,setDragging]=useState(false),[closing,setClosing]=useState(false);
 const gesture=useRef<{y:number;time:number}|null>(null);
 const timer=useRef<ReturnType<typeof setTimeout>|null>(null);
 const overlay=useRef<HTMLDivElement>(null);
 const sheet=useRef<HTMLDivElement>(null);
 const closeRef=useRef(onClose);closeRef.current=onClose;
 useEffect(()=>()=>{if(timer.current)clearTimeout(timer.current);},[]);
 useEffect(()=>{
  const body=document.body,html=document.documentElement,scrollY=window.scrollY;
  const oldBody=body.style.cssText,oldOverscroll=html.style.overscrollBehavior;
  body.style.position='fixed';body.style.top=`-${scrollY}px`;body.style.left='0';body.style.right='0';body.style.width='100%';body.style.overflow='hidden';html.style.overscrollBehavior='none';
  const app=window.Telegram?.WebApp,viewport=window.visualViewport;
  const resize=()=>{const el=overlay.current;if(!el||document.querySelector('.checkout-backdrop'))return;const height=app?.viewportStableHeight||viewport?.height||window.innerHeight;el.style.height=`${height}px`;el.style.top=`${app?0:viewport?.offsetTop||0}px`;};
  resize();viewport?.addEventListener('resize',resize);viewport?.addEventListener('scroll',resize);window.addEventListener('resize',resize);app?.onEvent?.('viewportChanged',resize);
  const el=overlay.current;let x=0,y=0;
  const start=(e:TouchEvent)=>{if(e.touches.length===1){x=e.touches[0].clientX;y=e.touches[0].clientY;}};
  const move=(e:TouchEvent)=>{if(e.touches.length!==1)return;const dx=e.touches[0].clientX-x,dy=e.touches[0].clientY-y;if(Math.abs(dx)>Math.abs(dy))return;const target=e.target as HTMLElement;const scroll=target.closest('.product-scroll') as HTMLElement|null;if(!scroll||(dy>0&&scroll.scrollTop<=0)||(dy<0&&scroll.scrollTop+scroll.clientHeight>=scroll.scrollHeight-1))e.preventDefault();};
  el?.addEventListener('touchstart',start,{passive:true});el?.addEventListener('touchmove',move,{passive:false});
  return()=>{el?.removeEventListener('touchstart',start);el?.removeEventListener('touchmove',move);viewport?.removeEventListener('resize',resize);viewport?.removeEventListener('scroll',resize);window.removeEventListener('resize',resize);app?.offEvent?.('viewportChanged',resize);body.style.cssText=oldBody;html.style.overscrollBehavior=oldOverscroll;window.scrollTo(0,scrollY);};
 },[]);

 useTelegramBack(true,20,()=>{if(!document.querySelector('.full-gallery'))close();});
 function close(){if(closing)return;setClosing(true);setDragging(false);setOffset((sheet.current?.clientHeight||window.innerHeight)+40);timer.current=setTimeout(()=>closeRef.current(),260);}
 useEffect(()=>{const key=(e:KeyboardEvent)=>{if(e.key==='Escape'&&!document.querySelector('.full-gallery'))close();};window.addEventListener('keydown',key);return()=>window.removeEventListener('keydown',key);});
 return createPortal(<div ref={overlay} className="product-overlay" onClick={close} style={{backgroundColor:`rgba(0,0,0,${Math.max(.06,.47-offset/window.innerHeight*.4)})`}}><div ref={sheet} className={'product-sheet-shell'+(dragging?' sheet-dragging':'')+(closing?' sheet-closing':'')} style={{transform:`translate3d(0,${offset}px,0)`}} onClick={e=>e.stopPropagation()}><button type="button" className="sheet-drag-handle" aria-label={`Закрыть ${name}: потяните вниз или нажмите`} onPointerDown={e=>{if(closing)return;gesture.current={y:e.clientY,time:performance.now()};e.currentTarget.setPointerCapture(e.pointerId);setDragging(true);}} onPointerMove={e=>{if(gesture.current)setOffset(Math.max(0,e.clientY-gesture.current.y));}} onPointerUp={e=>{const g=gesture.current;gesture.current=null;setDragging(false);if(!g)return;const distance=Math.max(0,e.clientY-g.y),speed=distance/Math.max(1,performance.now()-g.time);if(distance>100||(distance>35&&speed>.65))close();else setOffset(0);}} onPointerCancel={()=>{gesture.current=null;setDragging(false);setOffset(0);}} onClick={e=>{if(e.detail===0)close();}}><span/></button>{children(close)}</div></div>,document.body);
}
