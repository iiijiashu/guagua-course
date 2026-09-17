'use strict';
/**
 * Codebase City server.
 *   node server.js [--repo <path>] [--port <n>]
 *
 * Serves the frontend from ./public and the analysis from /api/analysis.
 * Zero npm dependencies - Node standard library only.
 */
const http = require('http');
const fs = require('fs');
const path = require('path');
const { Analyzer } = require('./src/analyzer');

const PUBLIC_DIR = path.join(__dirname, 'public');
const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.svg': 'image/svg+xml',
  '.ico': 'image/x-icon',
  '.woff2': 'font/woff2',
};

function parseArgs(argv) {
  const args = { repo: null, port: 8787 };
  for (let i = 2; i < argv.length; i++) {
    if (argv[i] === '--repo' && argv[i + 1]) { args.repo = argv[++i]; }
    else if (argv[i] === '--port' && argv[i + 1]) { args.port = parseInt(argv[++i], 10); }
    else if (argv[i] === '--help' || argv[i] === '-h') {
      console.log('Usage: node server.js [--repo <path>] [--port <n>]');
      process.exit(0);
    }
  }
  return args;
}

function resolveDefaultRepo() {
  // 1. CWD if it is a git repo; 2. walk up from this file; 3. parent dir of the tool.
  const candidates = [process.cwd(), path.dirname(__dirname), path.dirname(path.dirname(__dirname))];
  for (const dir of candidates) {
    if (fs.existsSync(path.join(dir, '.git'))) return dir;
  }
  return process.cwd();
}

const state = {
  repoPath: null,
  analysis: null,
  analyzing: null,
  error: null,
};

async function getAnalysis(repoPath) {
  if (state.analysis && state.repoPath === repoPath) return state.analysis;
  if (state.analyzing && state.repoPath === repoPath) return state.analyzing;
  state.repoPath = repoPath;
  state.error = null;
  const started = Date.now();
  state.analyzing = (async () => {
    const analyzer = new Analyzer(repoPath, {
      onProgress: (step, msg) => console.log(`[analyze:${step}] ${msg}`),
    });
    const result = await analyzer.analyze();
    state.analysis = result;
    state.analyzing = null;
    console.log(`[analyze] done in ${((Date.now() - started) / 1000).toFixed(1)}s: ` +
      `${result.frames.length} frames, ${result.frames[result.frames.length - 1].totals.files} files at HEAD`);
    return result;
  })();
  try {
    return await state.analyzing;
  } catch (e) {
    state.error = e.message;
    state.analyzing = null;
    state.repoPath = null;
    throw e;
  }
}

function send(res, code, body, type = 'application/json; charset=utf-8') {
  res.writeHead(code, { 'Content-Type': type, 'Cache-Control': 'no-store' });
  res.end(body);
}

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, 'http://localhost');
  try {
    if (url.pathname === '/api/analysis') {
      const repoArg = url.searchParams.get('repo');
      const repoPath = path.resolve(repoArg || state.repoPath || parseArgs(process.argv).repo || resolveDefaultRepo());
      const analysis = await getAnalysis(repoPath);
      return send(res, 200, JSON.stringify(analysis));
    }
    if (url.pathname === '/api/health') {
      return send(res, 200, JSON.stringify({ ok: true, repo: state.repoPath }));
    }
    // static files
    let rel = decodeURIComponent(url.pathname);
    if (rel === '/') rel = '/index.html';
    const file = path.normalize(path.join(PUBLIC_DIR, rel));
    if (!file.startsWith(PUBLIC_DIR)) return send(res, 403, 'Forbidden', 'text/plain');
    fs.readFile(file, (err, data) => {
      if (err) return send(res, 404, 'Not found', 'text/plain');
      send(res, 200, data, MIME[path.extname(file).toLowerCase()] || 'application/octet-stream');
    });
  } catch (e) {
    send(res, 500, JSON.stringify({ error: e.message }));
  }
});

function listen(port, attempts = 10) {
  server.once('error', (e) => {
    if (e.code === 'EADDRINUSE' && attempts > 0) {
      console.log(`[server] port ${port} busy, trying ${port + 1}`);
      server.close();
      listen(port + 1, attempts - 1);
    } else {
      console.error('[server] failed:', e.message);
      process.exit(1);
    }
  });
  server.listen(port, () => {
    const args = parseArgs(process.argv);
    const repo = args.repo || resolveDefaultRepo();
    console.log('');
    console.log('  ╔══════════════════════════════════════════════╗');
    console.log('  ║   C I T Y   B L O C K S  ·  Codebase City    ║');
    console.log('  ╚══════════════════════════════════════════════╝');
    console.log(`  Repo : ${repo}`);
    console.log(`  URL  : http://localhost:${port}`);
    console.log(`  API  : http://localhost:${port}/api/analysis?repo=${encodeURIComponent(repo)}`);
    console.log('');
    // Warm the cache so the first page load is instant.
    getAnalysis(repo).catch((e) => console.error('[analyze] failed:', e.message));
  });
}

const args = parseArgs(process.argv);
if (args.repo) state.repoPath = path.resolve(args.repo);
listen(args.port);
