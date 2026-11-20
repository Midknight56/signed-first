/**
 * Where the first run screens send the app (spec 3.1 to 3.4). Tour, then Setup, then the rest. Once a business is saved,
 * Tour and Setup are closed: Back, an old link or a second tab goes home, so Setup can never run twice (20 Nov: the
 * Highwater preview ran its setup again over a saved list). A cache that could not be read waits on Home or the Price
 * book. Returns the path to go to, or null to stay.
 */
export function firstRunRoute(o: { loadError: boolean; tourDone: boolean; hasBusiness: boolean; route: string | undefined }): string | null {
  if (o.loadError) return o.route === 'home' || o.route === 'book' ? null : '/home';
  if (o.hasBusiness) return o.route === 'tour' || o.route === 'setup' ? '/home' : null;
  if (!o.tourDone) return o.route === 'tour' ? null : '/tour';
  return o.route === 'setup' || o.route === 'tour' ? null : '/setup';
}
