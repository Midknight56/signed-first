/**
 * A model's words as plain text, for any place a screen shows them. Phone and cloud models write markdown ("1. **Circle**"),
 * and a screen drew the marks (Pixel, 25 Nov 2026). The marks go and the words stay: bold, italic, strike and code marks,
 * heading and quote marks at a line's start, link targets, and fence lines; a bullet becomes "•". A mark needs words
 * against it on its inner side, so snake_case, "2 * 3" and "#tag" stay as written. The Android kit's plainAnswer is the
 * same rules. A pair takes as few words as can be, so a pair around one character closes at its own end mark.
 */
export function plainAnswer(text: string): string {
  return text
    .split('\n')
    .filter((line) => !/^\s*```/.test(line))
    .map((line) => line
      .replace(/^\s{0,3}#{1,6}\s+/, '')
      .replace(/^\s*>\s?/, '')
      .replace(/^(\s*)[*+-]\s+/, '$1• ')
      .replace(/\[([^\]]+)\]\([^)\s]+\)/g, '$1')
      .replace(/`([^`]+)`/g, '$1')
      .replace(/(\*\*\*|___)(\S(?:.*?\S)??)\1/g, '$2')
      .replace(/(\*\*|__)(\S(?:.*?\S)??)\1/g, '$2')
      .replace(/~~(\S(?:.*?\S)??)~~/g, '$1')
      .replace(/(^|[^\w*])\*(\S(?:[^*]*?\S)?)\*(?![\w*])/g, '$1$2')
      .replace(/(^|[^\w_])_(\S(?:[^_]*?\S)?)_(?![\w_])/g, '$1$2'))
    .join('\n');
}
