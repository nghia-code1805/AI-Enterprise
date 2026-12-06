// Máy chủ tĩnh cho e2e: phục vụ bản build production (dist/mep-web/browser) ở cổng 4300 như một máy chủ thật sẽ làm
// (SPA fallback, /config.json theo môi trường, CSP chặt). Không có phụ thuộc ngoài Node.
//
// Chạy do Playwright (webServer) hoặc tay: node e2e/serve-dist.mjs   (cần MEP_E2E_API_URL và MEP_E2E_OIDC_AUTHORITY, hoặc cổng gốc mặc định 19000)

import { createReadStream, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize, resolve, sep } from 'node:path';
import { fileURLToPath } from 'node:url';
import { API_URL, OIDC_AUTHORITY, WEB_PORT } from './stack-env.mjs';

const DIST = resolve(fileURLToPath(new URL('../dist/mep-web/browser', import.meta.url)));

const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.ico': 'image/x-icon',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.woff': 'font/woff',
  '.woff2': 'font/woff2',
  '.ttf': 'font/ttf',
  '.map': 'application/json; charset=utf-8',
};

const apiOrigin = new URL(API_URL).origin;
const keycloakOrigin = new URL(OIDC_AUTHORITY).origin;

// CSP của bản production (ADR 0018): chỉ mã cùng origin, kết nối chỉ tới lõi và Keycloak. `style-src 'unsafe-inline'` vì PrimeNG
// chèn thẻ style lúc chạy; không có `script-src 'unsafe-inline'`.
const CSP = [
  "default-src 'self'",
  "script-src 'self'",
  "style-src 'self' 'unsafe-inline'",
  `connect-src 'self' ${apiOrigin} ${keycloakOrigin}`,
  "img-src 'self' data:",
  "font-src 'self' data:",
  "frame-ancestors 'none'",
  "base-uri 'self'",
  `form-action 'self' ${keycloakOrigin}`,
].join('; ');

/** /config.json sinh từ môi trường, không có trường nào của PrimeUI trừ khi người chạy đặt khóa riêng (không bao giờ có mặc định, không log). */
function buildConfig() {
  const config = {
    apiBaseUrl: apiOrigin,
    oidc: { authority: OIDC_AUTHORITY, clientId: 'mep-web', scope: 'openid profile email' },
  };
  const licenseKey = process.env.MEP_E2E_PRIME_LICENSE_KEY;
  if (licenseKey !== undefined && licenseKey.trim() !== '') {
    config.primeLicenseKey = licenseKey.trim();
  }
  return JSON.stringify(config);
}

function send(res, status, headers, body) {
  res.writeHead(status, { 'Content-Security-Policy': CSP, 'X-Content-Type-Options': 'nosniff', ...headers });
  res.end(body);
}

function regularFile(path) {
  try {
    return statSync(path).isFile();
  } catch {
    return false;
  }
}

const server = createServer((req, res) => {
  if (req.method !== 'GET' && req.method !== 'HEAD') {
    send(res, 405, { Allow: 'GET, HEAD' }, '');
    return;
  }
  let pathname;
  try {
    pathname = decodeURIComponent(new URL(req.url ?? '/', 'http://localhost').pathname);
  } catch {
    send(res, 400, {}, 'Bad request');
    return;
  }

  if (pathname === '/config.json') {
    send(
      res,
      200,
      { 'Content-Type': MIME['.json'], 'Cache-Control': 'no-store' },
      req.method === 'HEAD' ? '' : buildConfig(),
    );
    return;
  }

  const target = normalize(join(DIST, pathname));
  if (target !== DIST && !target.startsWith(DIST + sep)) {
    send(res, 403, {}, 'Forbidden');
    return;
  }

  let file = target;
  if (!regularFile(file)) {
    // Đường có đuôi file mà không có thật (ví dụ /config.local.json, vốn không nằm trong bản production) là 404; đường
    // của SPA (không đuôi) rơi về index.html để router của Angular xử lý.
    if (extname(pathname) !== '') {
      send(res, 404, { 'Content-Type': 'text/plain; charset=utf-8' }, 'Not found');
      return;
    }
    file = join(DIST, 'index.html');
  }

  const isIndex = file === join(DIST, 'index.html');
  res.writeHead(200, {
    'Content-Security-Policy': CSP,
    'X-Content-Type-Options': 'nosniff',
    'Content-Type': MIME[extname(file)] ?? 'application/octet-stream',
    'Cache-Control': isIndex ? 'no-store' : 'public, max-age=0',
  });
  if (req.method === 'HEAD') {
    res.end();
    return;
  }
  const stream = createReadStream(file);
  // File biến mất hoặc không đọc được giữa lúc phục vụ: kết thúc response thay vì làm sập máy chủ.
  stream.on('error', () => res.destroy());
  stream.pipe(res);
});

server.on('error', (error) => {
  console.error(`Không mở được cổng ${WEB_PORT}: ${error.message}`);
  process.exit(1);
});

server.listen(WEB_PORT, '127.0.0.1', () => {
  console.log(`serve-dist: ${DIST} tại http://localhost:${WEB_PORT} (lõi ${apiOrigin}, Keycloak ${keycloakOrigin})`);
});

for (const signal of ['SIGINT', 'SIGTERM']) {
  process.on(signal, () => server.close(() => process.exit(0)));
}
