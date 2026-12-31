import http from 'node:http';
import https from 'node:https';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const distDir = path.join(__dirname, 'dist');
const indexHtmlPath = path.join(distDir, 'index.html');
const firebaseConfigPath = path.join(__dirname, 'firebase-applet-config.json');

let firebaseAuthUpstreamHost = 'studied-surge-x4flp.firebaseapp.com';
try {
  const cfg = JSON.parse(fs.readFileSync(firebaseConfigPath, 'utf8'));
  if (typeof cfg.authDomain === 'string' && cfg.authDomain.trim()) {
    firebaseAuthUpstreamHost = cfg.authDomain.trim();
  }
} catch {
  // Keep default project firebaseapp.com upstream
}

const MIME_TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.webp': 'image/webp',
  '.ico': 'image/x-icon',
  '.woff2': 'font/woff2',
  '.woff': 'font/woff',
  '.txt': 'text/plain; charset=utf-8',
};

const HOP_BY_HOP_HEADERS = new Set([
  'connection',
  'keep-alive',
  'proxy-authenticate',
  'proxy-authorization',
  'te',
  'trailer',
  'transfer-encoding',
  'upgrade',
  'host',
]);

const PORT = Number(process.env.PORT) || 8080;
const HOST = process.env.K_SERVICE ? '0.0.0.0' : '127.0.0.1';

function sendFile(res, filePath, contentType, cacheControl) {
  fs.readFile(filePath, (err, data) => {
    if (err) {
      res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
      res.end('Not found');
      return;
    }
    res.writeHead(200, {
      'Content-Type': contentType,
      'Cache-Control': cacheControl,
      'X-Content-Type-Options': 'nosniff',
    });
    res.end(data);
  });
}

function proxyFirebaseAuthHelper(req, res) {
  const forwardHeaders = { host: firebaseAuthUpstreamHost };
  for (const [key, value] of Object.entries(req.headers)) {
    const lower = key.toLowerCase();
    if (!HOP_BY_HOP_HEADERS.has(lower) && value !== undefined) {
      forwardHeaders[key] = value;
    }
  }

  const upstreamReq = https.request(
    {
      hostname: firebaseAuthUpstreamHost,
      port: 443,
      path: req.url,
      method: req.method,
      headers: forwardHeaders,
    },
    (upstreamRes) => {
      const responseHeaders = {};
      for (const [key, value] of Object.entries(upstreamRes.headers)) {
        const lower = key.toLowerCase();
        if (!HOP_BY_HOP_HEADERS.has(lower) && value !== undefined) {
          responseHeaders[key] = value;
        }
      }
      res.writeHead(upstreamRes.statusCode || 502, responseHeaders);
      upstreamRes.pipe(res);
    },
  );

  upstreamReq.on('error', () => {
    if (!res.headersSent) {
      res.writeHead(502, { 'Content-Type': 'text/plain; charset=utf-8' });
    }
    res.end('Bad gateway');
  });

  req.pipe(upstreamReq);
}

const server = http.createServer((req, res) => {
  let pathname = '/';
  try {
    const url = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`);
    pathname = decodeURIComponent(url.pathname);
  } catch {
    res.writeHead(400, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('Bad request');
    return;
  }

  // Reverse-proxy Firebase Auth helper routes so first-party Cloud Run authDomain works cleanly
  if (pathname.startsWith('/__/auth/') || pathname.startsWith('/__/firebase/')) {
    if (
      req.method === 'GET' ||
      req.method === 'HEAD' ||
      req.method === 'POST' ||
      req.method === 'OPTIONS'
    ) {
      proxyFirebaseAuthHelper(req, res);
      return;
    }
    res.writeHead(405, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('Method not allowed');
    return;
  }

  if (req.method !== 'GET' && req.method !== 'HEAD') {
    res.writeHead(405, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('Method not allowed');
    return;
  }

  if (pathname === '/api/health') {
    res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
    res.end(JSON.stringify({ status: 'ok' }));
    return;
  }

  const relativePath = pathname === '/' ? 'index.html' : pathname.replace(/^\/+/, '');
  const resolvedPath = path.resolve(distDir, relativePath);

  if (!resolvedPath.startsWith(distDir + path.sep) && resolvedPath !== indexHtmlPath) {
    res.writeHead(403, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('Forbidden');
    return;
  }

  fs.stat(resolvedPath, (err, stats) => {
    if (!err && stats.isFile()) {
      const ext = path.extname(resolvedPath).toLowerCase();
      const mime = MIME_TYPES[ext] || 'application/octet-stream';
      const cache =
        relativePath.startsWith('assets/') ? 'public, max-age=31536000, immutable' : 'no-cache';
      sendFile(res, resolvedPath, mime, cache);
      return;
    }

    sendFile(res, indexHtmlPath, 'text/html; charset=utf-8', 'no-cache');
  });
});

server.listen(PORT, HOST, () => {
  console.log(`MoodFlow listening on http://localhost:${PORT}`);
});
