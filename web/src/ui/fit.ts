// A heading keeps every word whole: when its longest word is wider than its box (320 px with the largest text), its size
// goes down until the word fits. Words still wrap at spaces.

/** Fits [el] now and on every change of its size; returns the call that stops watching. */
export function fitWord(el: HTMLElement): () => void {
  const ctx = document.createElement('canvas').getContext('2d');
  const fit = () => {
    if (!ctx) return;
    const cs = getComputedStyle(el);
    const size = parseFloat(cs.fontSize);
    ctx.font = `${cs.fontWeight} ${size}px ${cs.fontFamily}`;
    // Letter spacing reads "normal" when none is set: that is 0, not a number that spoils the sum.
    const spacing = parseFloat(cs.letterSpacing) || 0;
    const shown = cs.textTransform === 'uppercase' ? (el.textContent ?? '').toUpperCase() : (el.textContent ?? '');
    const word = Math.max(0, ...shown.split(/\s+/).map((w) => ctx.measureText(w).width + spacing * w.length));
    const room = el.clientWidth - parseFloat(cs.paddingLeft) - parseFloat(cs.paddingRight);
    if (word > room && room > 0) el.style.setProperty('font-size', `${Math.floor(size * room / word * 0.98)}px`, 'important');
  };
  // A larger text size changes the box's height, which is what the observer sees.
  const ro = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver(fit);
  ro?.observe(el);
  window.addEventListener('resize', fit);
  fit();
  return () => { ro?.disconnect(); window.removeEventListener('resize', fit); };
}
