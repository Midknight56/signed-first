// Fills a string from shared/strings: plural forms first, then plain names.
// {name|one|many} takes "one" only when the value is exactly 1 (0 and 2 take "many"). A missing value leaves the text as is.
export function fill(template: string, vars: Record<string, string | number>): string {
  return template
    .replace(/\{(\w+)\|([^|{}]*)\|([^|{}]*)\}/g, (m, k: string, one: string, many: string) => (k in vars ? (Number(vars[k]) === 1 ? one : many) : m))
    .replace(/\{(\w+)\}/g, (m, k: string) => (k in vars ? String(vars[k]) : m));
}
