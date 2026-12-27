import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import vm from 'node:vm';

const source = await readFile(new URL('../public/app.js', import.meta.url), 'utf8');
const profile = {
  sub: 'test-member',
  preferred_username: 'member',
  name: 'Test Member',
  email: 'member@example.invalid',
};
const signedIn = { authenticated: true, profile, csrf: 'fixture-csrf', issuer: 'http://localhost:8787' };

// Executes the actual page controller against the IDs declared in each HTML file.
// No browser session, credentials or network connections are used.
async function page(name, data, ok = true) {
  const html = await readFile(
    new URL(`../public/${name === 'workspace' ? 'workspace' : 'index'}.html`, import.meta.url),
    'utf8',
  );
  const elements = new Map();
  for (const match of html.matchAll(/<[a-z][^>]*\bid="([^"]+)"[^>]*>/gi)) {
    const events = new Map();
    elements.set(match[1], {
      hidden: /\bhidden\b/.test(match[0]),
      textContent: '',
      disabled: false,
      events,
      addEventListener(type, handler) {
        events.set(type, handler);
      },
    });
  }
  const locations = [],
    calls = [],
    intervals = [];
  const state = { data, ok };
  const context = {
    document: {
      body: { dataset: { page: name } },
      hidden: false,
      getElementById(id) {
        assert.ok(elements.has(id), `Missing ${id} on ${name} page`);
        return elements.get(id);
      },
    },
    window: {
      location: {
        search: '',
        replace(value) {
          locations.push(['replace', value]);
        },
        assign(value) {
          locations.push(['assign', value]);
        },
      },
    },
    history: { replaceState() {} },
    URLSearchParams,
    setInterval(handler) {
      intervals.push(handler);
    },
    async fetch(path, options) {
      calls.push({ path, options });
      return {
        ok: state.ok,
        async json() {
          return structuredClone(state.data);
        },
      };
    },
  };
  vm.runInNewContext(source, context);
  const flush = async () => {
    await new Promise(setImmediate);
  };
  await flush();
  return { elements, locations, calls, intervals, state, flush };
}

test('guest sees a login page without a member panel or an invalid-session warning', async () => {
  const p = await page('login', { authenticated: false, issuer: 'http://localhost:8787' });
  assert.equal(p.elements.get('guest').hidden, false);
  assert.equal(p.elements.has('member'), false);
  assert.equal(p.elements.get('alert').hidden, true);
  assert.deepEqual(p.locations, []);
});
test('an existing RP login replaces the login page with the separate workspace', async () => {
  const p = await page('login', signedIn);
  assert.deepEqual(p.locations, [['replace', '/workspace']]);
  assert.equal(p.elements.get('guest').hidden, true);
});
test('workspace displays the authenticated profile only after UserInfo succeeds', async () => {
  const p = await page('workspace', {
    ...signedIn,
    profile: { ...profile, name: '<script>untrusted</script>' },
  });
  assert.equal(p.elements.get('member').hidden, false);
  assert.equal(p.elements.get('username').textContent, 'member');
  assert.equal(p.elements.get('welcome').textContent, 'Xin chào, <script>untrusted</script>');
  assert.equal(p.elements.has('guest'), false);
});
test('an unauthenticated workspace returns to login without an invalid error', async () => {
  const p = await page('workspace', { authenticated: false });
  assert.deepEqual(p.locations, [['replace', '/']]);
  assert.equal(p.elements.get('member').hidden, true);
});
test('a revoked workspace session returns to login with a meaningful session error', async () => {
  const p = await page('workspace', { authenticated: false, error: 'SESSION_ENDED' });
  assert.deepEqual(p.locations, [['replace', '/?error=SESSION_ENDED']]);
});
test('unavailable UserInfo hides workspace content and permits retry', async () => {
  const p = await page('workspace', { error: 'IDP_UNAVAILABLE' }, false);
  assert.equal(p.elements.get('member').hidden, true);
  assert.equal(p.elements.get('retry').hidden, false);
  assert.match(p.elements.get('alert').textContent, /Chưa kết nối được SmartCard/);
});
test('workspace logout sends its CSRF token and navigates to the login landing page', async () => {
  const p = await page('workspace', signedIn);
  p.state.data = { redirect: '/' };
  await p.elements.get('logout').events.get('click')();
  const sent = p.calls.at(-1);
  assert.equal(sent.path, '/logout');
  assert.equal(sent.options.headers['X-CSRF-Token'], 'fixture-csrf');
  assert.deepEqual(p.locations.at(-1), ['assign', '/']);
});
test('workspace polling notices central revocation', async () => {
  const p = await page('workspace', signedIn);
  p.state.data = { authenticated: false, error: 'SESSION_ENDED' };
  p.intervals[0]();
  await p.flush();
  assert.deepEqual(p.locations, [['replace', '/?error=SESSION_ENDED']]);
});
