'use strict';
/**
 * Thin, dependency-free wrappers around the real `git` CLI.
 * All repository data comes from these commands - nothing is synthesized.
 */
const { spawn } = require('child_process');

function run(args, cwd, timeoutMs = 120000) {
  return new Promise((resolve, reject) => {
    const child = spawn('git', args, { cwd, windowsHide: true });
    let stdout = '';
    let stderr = '';
    let done = false;
    const timer = setTimeout(() => {
      if (!done) { done = true; child.kill(); reject(new Error(`git ${args[0]} timed out`)); }
    }, timeoutMs);
    child.stdout.on('data', (d) => { stdout += d; });
    child.stderr.on('data', (d) => { stderr += d; });
    child.on('error', (e) => { if (!done) { done = true; clearTimeout(timer); reject(e); } });
    child.on('close', (code) => {
      if (done) return;
      done = true; clearTimeout(timer);
      if (code === 0) resolve(stdout);
      else reject(new Error(`git ${args.join(' ')} exited ${code}: ${stderr.slice(0, 400)}`));
    });
  });
}

/**
 * Parse `git log --numstat --pretty=format:<record-sep>...` output.
 * Returns commits in chronological order:
 * [{sha, date, author, subject, stats: [{adds, dels, path}]}]
 */
function parseLogNumstat(raw) {
  const commits = [];
  const records = raw.split('\u0001');
  for (const rec of records) {
    if (!rec.trim()) continue;
    const nl = rec.indexOf('\n');
    const header = nl === -1 ? rec : rec.slice(0, nl);
    const body = nl === -1 ? '' : rec.slice(nl + 1);
    const [sha, date, author, ...subjectParts] = header.split('\u0002');
    const stats = [];
    for (const line of body.split('\n')) {
      if (!line.trim()) continue;
      const m = line.match(/^(-|\d+)\t(-|\d+)\t(.+)$/);
      if (m) stats.push({ adds: m[1] === '-' ? 0 : parseInt(m[1], 10), dels: m[2] === '-' ? 0 : parseInt(m[2], 10), path: m[3], binary: m[1] === '-' });
    }
    commits.push({ sha, date, author, subject: subjectParts.join('\u0002'), stats });
  }
  return commits; // oldest first
}

/** `git ls-tree -r <sha>` -> [{sha, path}] for blobs */
function parseLsTree(raw) {
  const out = [];
  for (const line of raw.split('\n')) {
    if (!line.trim()) continue;
    const tab = line.indexOf('\t');
    const meta = line.slice(0, tab).split(' ');
    const path = line.slice(tab + 1);
    if (meta[1] === 'blob') out.push({ sha: meta[2], path });
  }
  return out;
}

/**
 * Stream `git cat-file --batch` for a set of blob shas.
 * onContent(sha, buffer) is invoked for each (dedup not required but recommended).
 */
function catFileBatch(repoPath, shas, onContent) {
  return new Promise((resolve, reject) => {
    const child = spawn('git', ['cat-file', '--batch'], { cwd: repoPath, windowsHide: true });
    let failed = false;
    const fail = (e) => { if (!failed) { failed = true; child.kill(); reject(e); } };

    let buf = Buffer.alloc(0);
    let state = 'header';       // header -> body
    let need = null;            // expected body size in header state target
    let curSha = null;

    child.stdout.on('data', (chunk) => {
      buf = buf.length ? Buffer.concat([buf, chunk]) : chunk;
      try {
        let progressed = true;
        while (progressed) {
          progressed = false;
          if (state === 'header') {
            const nl = buf.indexOf('\n');
            if (nl === -1) break;
            const line = buf.slice(0, nl).toString('utf8').trim();
            buf = buf.slice(nl + 1);
            if (line.endsWith('missing')) {
              // e.g. "<sha> missing"
              const missSha = line.split(' ')[0];
              onContent(missSha, null);
              progressed = true;
              continue;
            }
            const parts = line.split(' ');
            // "<sha> blob <size>"
            curSha = parts[0];
            need = parseInt(parts[2], 10);
            state = 'body';
            progressed = true;
          } else {
            if (buf.length < need + 1) break;
            const content = buf.slice(0, need);
            buf = buf.slice(need + 1); // trailing LF
            onContent(curSha, content);
            state = 'header';
            progressed = true;
          }
        }
      } catch (e) { fail(e); }
    });

    child.stdin.on('error', () => {});
    child.on('error', fail);
    child.on('close', (code) => {
      if (failed) return;
      if (code !== 0) return reject(new Error(`cat-file --batch exited ${code}`));
      resolve();
    });

    // Feed requests in chunks to avoid giant single writes.
    const CHUNK = 500;
    let i = 0;
    function writeMore() {
      while (i < shas.length) {
        const s = shas[i] + '\n';
        i += 1;
        if (!child.stdin.write(s)) { child.stdin.once('drain', writeMore); return; }
      }
      child.stdin.end();
    }
    writeMore();
  });
}

module.exports = { run, parseLogNumstat, parseLsTree, catFileBatch };
