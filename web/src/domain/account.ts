// Spec 3.19 Sign out (R G07). Signed records that have not synced block an ordinary sign out; other changes that wait
// (queued cloud jobs, writes the account has not taken) only ask first.
export type SignOutAsk = { kind: 'signed' | 'changes' | 'none'; n: number };

export function signOutAsk(c: { signed: number; waiting: number }): SignOutAsk {
  if (c.signed > 0) return { kind: 'signed', n: c.signed };
  if (c.waiting > 0) return { kind: 'changes', n: c.waiting };
  return { kind: 'none', n: 0 };
}
