import http from 'node:http';
import { readFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { baseUrl, challenge, jsonResponse, random, renewSession, verifyIdToken } from './oidc.js';

export function createDemo(config = {}) {
  const issuer = baseUrl(config.issuer || process.env.IDP_ISSUER || 'http://localhost:8787');
  const upstream = baseUrl(config.backchannel || process.env.IDP_BACKCHANNEL_URL || issuer, true);
  const origin = baseUrl(config.origin || process.env.DEMO_ORIGIN || 'http://localhost:3001');
  const clientId = config.clientId || process.env.OIDC_CLIENT_ID || 'sso-demo';
  const clientSecret = config.clientSecret || process.env.OIDC_CLIENT_SECRET;
  if (!/^[A-Za-z0-9][A-Za-z0-9._-]{2,63}$/.test(clientId)) throw new Error('INVALID_SSO_CONFIG');
  const sessionCookie = `kma_demo_${clientId}`,
    flowCookie = `${sessionCookie}_flow`,
    logoutCookie = `${sessionCookie}_logout`;
  const secure = origin.startsWith('https:');
  const callback = `${origin}/auth/callback`;
  const sessions = new Map(),
    pending = new Map(),
    logoutStates = new Map();
  let metadata,
    jwks,
    keyExpiry = 0;
  const cookie = (name, value, seconds) =>
    `${name}=${value}; Path=/; HttpOnly; SameSite=Lax; Max-Age=${seconds}${secure ? '; Secure' : ''}`;
  const cookies = (req) =>
    Object.fromEntries((req.headers.cookie || '').split(';').map((value) => value.trim().split('=', 2)));
  const local = (endpoint) => {
    const url = new URL(endpoint);
    if (
      url.origin !== issuer ||
      !['/oauth2/token', '/oauth2/jwks', '/oauth2/userinfo', '/.well-known/openid-configuration'].includes(
        url.pathname,
      )
    )
      throw new Error('INVALID_SSO_CONFIG');
    return upstream + url.pathname;
  };
  const remote = async (endpoint, options = {}) =>
    fetch(local(endpoint), { ...options, redirect: 'error', signal: AbortSignal.timeout(10000) });
  async function discovery() {
    if (!metadata) {
      const info = await jsonResponse(await remote(`${issuer}/.well-known/openid-configuration`));
      if (
        info.issuer !== issuer ||
        info.authorization_endpoint !== `${issuer}/oauth2/authorize` ||
        info.end_session_endpoint !== `${issuer}/oauth2/logout`
      )
        throw new Error('INVALID_SSO_CONFIG');
      for (const name of ['token_endpoint', 'jwks_uri', 'userinfo_endpoint']) local(info[name]);
      metadata = info;
    }
    return metadata;
  }
  async function verifyTokens(result, nonce) {
    const info = await discovery();
    let kid;
    try {
      kid = JSON.parse(Buffer.from(result.id_token.split('.')[0], 'base64url')).kid;
    } catch {
      throw new Error('INVALID_ID_TOKEN');
    }
    if (!jwks || Date.now() >= keyExpiry || !jwks.keys.some((key) => key.kid === kid)) {
      const replacement = await jsonResponse(await remote(info.jwks_uri));
      if (!Array.isArray(replacement.keys) || replacement.keys.length > 100)
        throw new Error('IDP_UNAVAILABLE');
      jwks = replacement;
      keyExpiry = Date.now() + 120000;
    }
    if (
      typeof result.access_token !== 'string' ||
      result.token_type !== 'Bearer' ||
      !Number.isInteger(result.expires_in) ||
      result.expires_in < 1 ||
      result.expires_in > 3600
    )
      throw new Error('INVALID_ID_TOKEN');
    return verifyIdToken(result.id_token, {
      issuer,
      clientId,
      nonce,
      accessToken: result.access_token,
      keys: jwks.keys,
    });
  }
  async function token(fields) {
    const info = await discovery();
    const body = new URLSearchParams({ client_id: clientId, ...fields });
    const headers = { 'Content-Type': 'application/x-www-form-urlencoded' };
    if (clientSecret)
      headers.Authorization = `Basic ${Buffer.from(`${encodeURIComponent(clientId)}:${encodeURIComponent(clientSecret)}`).toString('base64')}`;
    return jsonResponse(await remote(info.token_endpoint, { method: 'POST', headers, body }));
  }
  const prune = () => {
    const now = Date.now();
    for (const store of [sessions, pending, logoutStates])
      for (const [key, value] of store) if (value.until <= now) store.delete(key);
  };
  const redirect = (res, to) => {
    res.writeHead(302, { Location: to });
    res.end();
  };
  const json = (res, status, body) => {
    res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8' });
    res.end(JSON.stringify(body));
  };
  const clearSession = (req, res) => {
    sessions.delete(cookies(req)[sessionCookie]);
    res.setHeader('Set-Cookie', cookie(sessionCookie, '', 0));
  };

  const server = http.createServer(async (req, res) => {
    res.setHeader('Cache-Control', 'no-store');
    res.setHeader('Referrer-Policy', 'no-referrer');
    res.setHeader('X-Content-Type-Options', 'nosniff');
    res.setHeader(
      'Content-Security-Policy',
      "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'",
    );
    try {
      prune();
      if (req.headers.host !== new URL(origin).host) return json(res, 403, { error: 'ACCESS_DENIED' });
      const url = new URL(req.url, origin);
      if (req.method === 'GET' && url.pathname === '/workspace') {
        if (!sessions.has(cookies(req)[sessionCookie])) return redirect(res, '/');
        res.setHeader('Content-Type', 'text/html; charset=utf-8');
        return res.end(await readFile(new URL('./public/workspace.html', import.meta.url)));
      }
      if (req.method === 'GET' && ['/', '/app.js', '/style.css'].includes(url.pathname)) {
        const name = url.pathname === '/' ? 'index.html' : url.pathname.slice(1);
        res.setHeader(
          'Content-Type',
          name.endsWith('.js')
            ? 'text/javascript; charset=utf-8'
            : name.endsWith('.css')
              ? 'text/css; charset=utf-8'
              : 'text/html; charset=utf-8',
        );
        return res.end(await readFile(new URL(`./public/${name}`, import.meta.url)));
      }
      if (req.method === 'GET' && url.pathname === '/login') {
        await discovery();
        if (pending.size >= 1000 || sessions.size >= 10000)
          return json(res, 503, { error: 'IDP_UNAVAILABLE' });
        const state = random(),
          verifier = random(),
          nonce = random(),
          binding = random();
        pending.set(state, { verifier, nonce, binding, until: Date.now() + 300000 });
        res.setHeader('Set-Cookie', cookie(`${flowCookie}_${state}`, binding, 300));
        const next = new URL(metadata.authorization_endpoint);
        next.search = new URLSearchParams({
          client_id: clientId,
          redirect_uri: callback,
          response_type: 'code',
          scope: 'openid profile email offline_access',
          state,
          nonce,
          code_challenge: challenge(verifier),
          code_challenge_method: 'S256',
        });
        return redirect(res, next.toString());
      }
      if (req.method === 'GET' && url.pathname === '/auth/callback') {
        const state = url.searchParams.get('state'),
          flow = pending.get(state);
        if (
          url.searchParams.getAll('state').length !== 1 ||
          !flow ||
          flow.binding !== cookies(req)[`${flowCookie}_${state}`]
        )
          return redirect(res, '/?error=LOGIN_INVALID');
        pending.delete(state);
        res.setHeader('Set-Cookie', cookie(`${flowCookie}_${state}`, '', 0));
        if (url.searchParams.has('error')) return redirect(res, '/?error=LOGIN_REJECTED');
        if (url.searchParams.getAll('code').length !== 1) return redirect(res, '/?error=LOGIN_INVALID');
        const result = await token({
          grant_type: 'authorization_code',
          code: url.searchParams.get('code'),
          code_verifier: flow.verifier,
          redirect_uri: callback,
        });
        const claims = await verifyTokens(result, flow.nonce);
        const id = random();
        sessions.delete(cookies(req)[sessionCookie]);
        sessions.set(id, {
          ...result,
          subject: claims.sub,
          csrf: random(),
          expires: Date.now() + result.expires_in * 1000,
          until: Date.now() + 28800000,
        });
        res.setHeader('Set-Cookie', [
          cookie(`${flowCookie}_${state}`, '', 0),
          cookie(sessionCookie, id, 28800),
        ]);
        return redirect(res, '/workspace');
      }
      if (req.method === 'GET' && url.pathname === '/auth/logged-out') {
        const state = url.searchParams.get('state'),
          saved = logoutStates.get(state);
        if (
          url.searchParams.getAll('state').length !== 1 ||
          !saved ||
          saved.binding !== cookies(req)[logoutCookie]
        )
          return redirect(res, '/?error=LOGIN_INVALID');
        logoutStates.delete(state);
        clearSession(req, res);
        res.setHeader('Set-Cookie', [cookie(sessionCookie, '', 0), cookie(logoutCookie, '', 0)]);
        return redirect(res, '/');
      }
      const session = sessions.get(cookies(req)[sessionCookie]);
      if (req.method === 'GET' && url.pathname === '/api/me') {
        if (!session) return json(res, 200, { authenticated: false, clientId, issuer });
        try {
          await renewSession(session, token, verifyTokens);
          const profile = await jsonResponse(
            await remote((await discovery()).userinfo_endpoint, {
              headers: { Authorization: `Bearer ${session.access_token}` },
            }),
          );
          if (profile.sub !== session.subject) throw new Error('INVALID_ID_TOKEN');
          return json(res, 200, { authenticated: true, profile, csrf: session.csrf, clientId, issuer });
        } catch (error) {
          if (['SESSION_ENDED', 'SESSION_UNCERTAIN', 'INVALID_ID_TOKEN'].includes(error.message)) {
            clearSession(req, res);
            return json(res, 200, {
              authenticated: false,
              error: error.message === 'SESSION_UNCERTAIN' ? 'SESSION_UNCERTAIN' : 'SESSION_ENDED',
              clientId,
              issuer,
            });
          }
          throw error;
        }
      }
      if (req.method === 'POST' && ['/logout', '/logout-all'].includes(url.pathname)) {
        if (!session || req.headers.origin !== origin || req.headers['x-csrf-token'] !== session.csrf)
          return json(res, 403, { error: 'ACCESS_DENIED' });
        if (url.pathname === '/logout') {
          clearSession(req, res);
          return json(res, 200, { redirect: '/' });
        }
        const state = random(),
          binding = random();
        logoutStates.set(state, { binding, until: Date.now() + 300000 });
        const next = new URL((await discovery()).end_session_endpoint);
        next.search = new URLSearchParams({
          id_token_hint: session.id_token,
          post_logout_redirect_uri: `${origin}/auth/logged-out`,
          state,
        });
        // Clear the RP session only after the IdP confirms logout through the callback.
        res.setHeader('Set-Cookie', cookie(logoutCookie, binding, 300));
        return json(res, 200, { redirect: next.toString() });
      }
      json(res, 404, { error: 'NOT_FOUND' });
    } catch (error) {
      const code = ['INVALID_SSO_CONFIG', 'INVALID_ID_TOKEN', 'SESSION_ENDED'].includes(error.message)
        ? error.message
        : 'IDP_UNAVAILABLE';
      if (req.url.startsWith('/auth/callback') || req.url === '/login')
        return redirect(res, `/?error=${code}`);
      json(res, 503, { error: code });
    }
  });
  server.requestTimeout = 15000;
  server.headersTimeout = 10000;
  return server;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const port = Number(process.env.DEMO_PORT || 3001);
  const server = createDemo();
  server.listen(port, process.env.DEMO_BIND_ADDRESS || '127.0.0.1', () =>
    console.log(`SmartCard SSO demo: ${process.env.DEMO_ORIGIN || 'http://localhost:3001'}`),
  );
  for (const signal of ['SIGINT', 'SIGTERM']) process.on(signal, () => server.close());
}
