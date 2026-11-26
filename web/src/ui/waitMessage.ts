export function waitMessageKey(online: boolean, hasUser: boolean) {
  if (!online) return 'wgu.state.signal';
  return hasUser ? 'wgu.state.cloud' : 'wait.sign_in';
}
