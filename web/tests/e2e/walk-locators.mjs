// What the judge walk waits for, shared with an e2e test that runs it on the real card markup.
/** The price card's Total. The card draws "Total" and the signed amount as two spans with no space between them
 *  (web/src/ui/screens/draft.tsx), so a text match needs no space. */
export const priceTotal = (page) => page.getByText(/Total\s*[+-]\$/);
