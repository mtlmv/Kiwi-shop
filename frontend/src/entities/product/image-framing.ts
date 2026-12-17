/** Shared square framing for catalog covers, galleries and recommendation thumbnails.
 * Individual corrections are keyed by photo identity, never by product name or screen size.
 */
const corrections: Record<string, string> = {
  '2734e07e-051a-43bf-9049-896da65b6113': '50% 90%',
  '5f579bbc-4a0d-4266-94f3-2ea52ac78dd2': '50% 73%',
};
export function imagePosition(src: string): string {
  for (const [photo, position] of Object.entries(corrections)) {
    if (src.includes(photo)) return position;
  }
  return '50% 50%';
}
