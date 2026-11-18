/** A piece of the answer: plain text, or a citation marker that points at a source. */
export type AnswerPart = { kind: 'text'; text: string } | { kind: 'cite'; n: number };

/**
 * Splits the answer into text and `[n]` markers so the template can render each as text or as a link. Only a marker whose
 * number is a real source becomes a link; any other bracket stays as plain text. The result is rendered with
 * interpolation, never innerHTML, so whatever the server sent can only ever be text.
 */
export function splitAnswer(answer: string, sourceNumbers: ReadonlySet<number>): AnswerPart[] {
  const parts: AnswerPart[] = [];
  const marker = /\[(\d{1,6})]/g;
  let last = 0;
  let match: RegExpExecArray | null;
  while ((match = marker.exec(answer)) !== null) {
    const n = Number(match[1]);
    if (!sourceNumbers.has(n)) {
      continue; // left inside the surrounding text
    }
    if (match.index > last) {
      parts.push({ kind: 'text', text: answer.slice(last, match.index) });
    }
    parts.push({ kind: 'cite', n });
    last = match.index + match[0].length;
  }
  if (last < answer.length) {
    parts.push({ kind: 'text', text: answer.slice(last) });
  }
  return parts;
}
