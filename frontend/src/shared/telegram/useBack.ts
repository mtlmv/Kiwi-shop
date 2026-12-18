import {useEffect,useRef} from 'react';
const handlers:{priority:number;close:()=>void}[]=[];
function dispatch(){handlers.slice().sort((a,b)=>b.priority-a.priority)[0]?.close();}
export function useTelegramBack(active:boolean,priority:number,close:()=>void){
 const latest=useRef(close);latest.current=close;
 useEffect(()=>{
  if(!active)return;
  const entry={priority,close:()=>latest.current()};handlers.push(entry);
  const back=window.Telegram?.WebApp?.BackButton;
  if(handlers.length===1){back?.onClick(dispatch);back?.show();}
  return()=>{const i=handlers.indexOf(entry);if(i>=0)handlers.splice(i,1);if(!handlers.length){back?.offClick(dispatch);back?.hide();}};
 },[active,priority]);
}
