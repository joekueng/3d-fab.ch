import assert from 'node:assert/strict';
import { createServer, get } from 'node:http';
import { once } from 'node:events';
import { test } from 'node:test';

// Exercise the actual production Express/CommonEngine bridge. Interceptor unit
// tests provide REQUEST themselves, which cannot detect a missing server provider.
test('shop SSR reaches the internal API without the E2E routing override', async () => {
  const received = [];
  let failCatalog = false;
  const backend = createServer((req, res) => {
    const url = new URL(req.url, 'http://fixture');
    received.push({ path: url.pathname, lang: url.searchParams.get('lang') });
    res.setHeader('Content-Type', 'application/json');
    if (url.pathname === '/api/shop/categories') {
      res.end(JSON.stringify([
        { id: 'bike', slug: 'bike-accessories', name: 'Bike accessories', productCount: 1, children: [] },
      ]));
    } else if (url.pathname === '/api/shop/products') {
      res.statusCode = failCatalog ? 500 : 200;
      res.end(JSON.stringify({ category: null, categorySlug: null, featuredOnly: null, products: [] }));
    } else {
      res.statusCode = 404;
      res.end('{}');
    }
  });
  const previousOrigin = process.env.SSR_INTERNAL_API_ORIGIN;
  const previousOverride = process.env.SSR_ROUTE_ALL_API_INTERNALLY;
  const previousAllowedHosts = process.env.NG_ALLOWED_HOSTS;
  let frontend;
  try {
    backend.listen(0, '127.0.0.1');
    await once(backend, 'listening');
    process.env.SSR_INTERNAL_API_ORIGIN = `http://127.0.0.1:${backend.address().port}`;
    delete process.env.SSR_ROUTE_ALL_API_INTERNALLY;
    process.env.NG_ALLOWED_HOSTS = 'public-shop.invalid,127.0.0.1';
    const { default: app } = await import('../dist/frontend/server/server.mjs');
    frontend = app.listen(0, '127.0.0.1');
    await once(frontend, 'listening');
    const origin = `http://127.0.0.1:${frontend.address().port}`;
    const bridgeHtml = await new Promise((resolve, reject) => {
      get({ hostname: '127.0.0.1', port: frontend.address().port, path: '/go/flyer?next=</script><script>alert(1)</script>' }, response => {
        assert.equal(response.statusCode, 200);
        let html = '';
        response.setEncoding('utf8');
        response.on('data', chunk => { html += chunk; });
        response.on('end', () => resolve(html));
        response.on('error', reject);
      }).on('error', reject);
    });
    assert.doesNotMatch(bridgeHtml, /<script>alert\(1\)<\/script>/i);
    assert.match(bridgeHtml, /\\u003c\/script>/i);
    // The public host must never be contacted for catalogue discovery. No Basic
    // Auth is supplied: this also models a proxy stripping its credentials.
    const options = { headers: { Host: 'public-shop.invalid' }, signal: AbortSignal.timeout(15000) };
    const languages = ['it', 'fr'];
    await Promise.all(languages.map(async lang => {
      const response = await fetch(`${origin}/${lang}/shop`, options);
      assert.equal(response.status, 200);
      const html = await response.text();
      assert.match(html, /shop-hero/);
      assert.match(html, new RegExp(`<a\\b[^>]+href="/${lang}/shop/bike-accessories"`));
      for (const path of ['/api/shop/categories', '/api/shop/products']) {
        assert.ok(received.some(call => call.path === path && call.lang === lang), `${path} lang=${lang}`);
      }
    }));
    failCatalog = true;
    const unavailable = await fetch(`${origin}/it/shop`, { ...options, signal: AbortSignal.timeout(15000) });
    assert.equal(unavailable.status, 503);
    assert.equal(unavailable.headers.get('retry-after'), '60');
    assert.match(unavailable.headers.get('cache-control'), /no-store/);
    await unavailable.text();
  } finally {
    for (const server of [frontend, backend]) {
      if (server?.listening) {
        server.closeAllConnections();
        await new Promise(resolve => server.close(resolve));
      }
    }
    if (previousOrigin === undefined) delete process.env.SSR_INTERNAL_API_ORIGIN;
    else process.env.SSR_INTERNAL_API_ORIGIN = previousOrigin;
    if (previousOverride === undefined) delete process.env.SSR_ROUTE_ALL_API_INTERNALLY;
    else process.env.SSR_ROUTE_ALL_API_INTERNALLY = previousOverride;
    if (previousAllowedHosts === undefined) delete process.env.NG_ALLOWED_HOSTS;
    else process.env.NG_ALLOWED_HOSTS = previousAllowedHosts;
  }
});
