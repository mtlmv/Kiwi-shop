import { useEffect, useState } from 'react';
export function Quantity({value, max, onChange}: {value:number;max:number;onChange:(n:number)=>void}) {
 const [draft,setDraft]=useState(String(value));
 useEffect(()=>setDraft(String(value)),[value,max]);
 function commit(){const parsed=Number(draft);const next=Number.isInteger(parsed)&&parsed>=0?Math.min(parsed,max):value;setDraft(String(next));if(next!==value)onChange(next);}
 return <div className="qty-control"><button aria-label="Уменьшить количество" onClick={()=>onChange(value-1)}>−</button><input aria-label="Количество" inputMode="numeric" pattern="[0-9]*" value={draft} onChange={e=>{const raw=e.target.value;if(raw===''){setDraft('');return;}if(!/^\d+$/.test(raw))return;setDraft(String(Math.min(Number(raw),max)));}} onBlur={commit} onKeyDown={e=>{if(e.key==='Enter')e.currentTarget.blur();}}/><button aria-label="Увеличить количество" disabled={value>=max} onClick={()=>onChange(value+1)}>+</button></div>;
}
