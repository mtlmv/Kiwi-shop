export function Icon({name}:{name:'back'|'heart'|'share'|'cart'|'chevron'|'close'|'check'|'bolt'}){
 const paths={bolt:'m13 2-9 12h7l-1 8 10-12h-7l1-8Z',back:'m15 18-6-6 6-6',heart:'M20.8 4.6a5.5 5.5 0 0 0-7.8 0L12 5.7l-1.1-1.1a5.5 5.5 0 0 0-7.8 7.8L12 21l8.8-8.6a5.5 5.5 0 0 0 0-7.8Z',share:'M12 16V3m-4 4 4-4 4 4M5 12v8h14v-8',cart:'M3 3h2l3 12h11l2-9H6M9 21h.01M18 21h.01',chevron:'m6 9 6 6 6-6',close:'m6 6 12 12M6 18 18 6',check:'m5 12 4 4L19 6'};
 return <svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={paths[name]}/></svg>;
}
