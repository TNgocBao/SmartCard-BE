/** Only a local authorization endpoint may be resumed after login. */
export function authorizationReturn(search, origin) {
  const values = new URLSearchParams(search).getAll('return_to');
  if (values.length !== 1 || !values[0].startsWith('/oauth2/authorize?')) return null;
  try {
    const target = new URL(values[0], origin);
    if (target.origin !== origin || target.pathname !== '/oauth2/authorize' || target.hash) return null;
    return target.pathname + target.search;
  } catch {
    return null;
  }
}
