export interface TelegramSession { token: string; userId: number; firstName: string; expiresAt: string }
let currentSession: TelegramSession | null = null;

export async function connectTelegram(): Promise<TelegramSession | null> {
  const initData = window.Telegram?.WebApp?.initData;
  if (!initData) return null;
  const response = await fetch('/api/v1/auth/telegram', {
    signal: AbortSignal.timeout(8000),
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ initData }),
  });
  if (!response.ok) throw new Error('Не удалось подтвердить вход через Telegram');
  currentSession = await response.json() as TelegramSession;
  window.dispatchEvent(new Event('kiwi-session'));
  return currentSession;
}

export function authenticatedFetch(input: RequestInfo | URL, init: RequestInit = {}) {
  const headers = new Headers(init.headers);
  if (currentSession) headers.set('Authorization', `Bearer ${currentSession.token}`);
  return fetch(input, { ...init, headers });
}

export function hasSession(){return currentSession!==null;}
