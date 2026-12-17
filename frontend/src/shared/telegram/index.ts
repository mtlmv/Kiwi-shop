type TelegramApp = { ready(): void; expand(): void; initData: string; viewportStableHeight?:number; onEvent?(name:string,handler:()=>void):void; offEvent?(name:string,handler:()=>void):void; openTelegramLink?(url:string):void; BackButton?: {show():void;hide():void;onClick(fn:()=>void):void;offClick(fn:()=>void):void} };
declare global { interface Window { Telegram?: { WebApp?: TelegramApp } } }
export function initializeTelegram() { window.Telegram?.WebApp?.ready(); window.Telegram?.WebApp?.expand(); }
