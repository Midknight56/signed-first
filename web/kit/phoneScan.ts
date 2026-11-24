const RECORD_TOKEN = /[\p{L}\p{Nd}-]+/gu;
const RECORD_ID = /^(?:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}|[0-9A-HJKMNP-TV-Z]{26})$/;
const PHONE = /\+?\d(?:[\s.()-]*\d){9,}/;

export function hasPhone(text: string): boolean {
  // Leave a separator the phone pattern cannot cross.
  return PHONE.test(text.replace(RECORD_TOKEN, (token) => RECORD_ID.test(token) ? '\0' : token));
}
