/** Framing metadata comes from each uploaded photo; no product-specific frontend overrides. */
export function imagePosition(src:string,focus:Record<string,number>={}):string {
 const y=focus[src];
 return '50% '+(Number.isFinite(y)?Math.max(0,Math.min(100,y)):50)+'%';
}
