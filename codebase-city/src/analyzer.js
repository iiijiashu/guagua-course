'use strict';
/**
 * Codebase City analyzer.
 *
 * Everything in the produced analysis is derived from the REAL repository via
 * the git CLI and the filesystem. No metric is invented. Where a metric is a
 * static-analysis heuristic (complexity, dead code, test matching) it is
 * labeled as such in the UI and README.
 *
 * Pipeline:
 *  1. git log --numstat       -> commit list + per-file commit/traffic history
 *  2. timeline frames         -> sampled commits (always includes HEAD) + working tree
 *  3. git ls-tree + one streaming `git cat-file --batch` -> real snapshot content
 *     per frame -> LOC, complexity, markers, imports, symbols
 *  4. import resolution -> dependency graph per frame -> cycles, dead code
 *  5. filename convention matching -> related tests (vegetation)
 *  6. optional lcov/jacoco reports in the working tree -> real coverage ratios
 */
const fs = require('fs');
const path = require('path');
const { run, parseLogNumstat, parseLsTree, catFileBatch } = require('./git');
const { LANGUAGES, EXT_TO_LANG, LANG_LABEL } = require('./languages');

const DEFAULT_IGNORES = [
  /(^|\/)(node_modules|vendor|dist|build|out|target|\.gradle|\.git|\.idea|\.vscode|\.next|coverage|__pycache__|venv|\.venv|sample-repos)(\/|$)/,
  /(^|\/)(package-lock\.json|yarn\.lock|pnpm-lock\.yaml|poetry\.lock)$/,
  /\.(min|bundle)\.[cm]?js$/i,
];
const MAX_BLOB_BYTES = 1024 * 1024;
const HISTORY_CAP = 50;
const MAX_FRAMES = 160;

const MARKER_RE = /\b(TODO|FIXME|HACK|XXX|BUG)\b/;
const CYCLE_CAPABLE_LANGS = new Set(['kotlin', 'java', 'javascript', 'typescript', 'python', 'go', 'rust', 'cpp', 'csharp', 'ruby', 'php', 'swift', 'scala']);

function isTestFile(p) {
  if (/(^|\/)(tests?|specs?|__tests?__|androidTest|instrumentalTest|unitTest)(\/|$)/i.test(p)) return true;
  const base = p.slice(p.lastIndexOf('/') + 1);
  const stem = base.slice(0, base.lastIndexOf('.') === -1 ? base.length : base.lastIndexOf('.'));
  if (/^test_.+\.py$/.test(base)) return true;
  if (/^(test[_-].+|.*[._-]tests?|.*[._-]spec|Test.+|.+Tests?|.+Spec)$/.test(stem)) return true;
  return false;
}

function entryPointLike(p) {
  const base = p.slice(p.lastIndexOf('/') + 1);
  const stem = base.slice(0, base.lastIndexOf('.') === -1 ? base.length : base.lastIndexOf('.'));
  if (/^(main|index|app|server|cli|__init__|mod|wsgi|manage|program|startup)$/i.test(stem)) return true;
  if (/(Activity|Application|AppDelegate|SceneDelegate)\.\w+$/.test(base)) return true;
  if (/\.(gradle|gradle\.kts)$/.test(base)) return true; // build scripts are repo entry points
  return false;
}

function stripCommentSyntax(s) {
  return s.replace(/\/\*+|\*+\/|^\s*\*+|^\s*\/\/+|^\s*#+/g, '').trim();
}

/** Infer a file's purpose from its header comment / docstring. Returns null when none. */
function extractPurpose(text) {
  const lines = text.split(/\r?\n/);
  let i = 0;
  while (i < lines.length && (lines[i].trim() === '' || /^#!/.test(lines[i]) || /^-\*-/.test(lines[i]))) i++;
  for (let attempt = 0; attempt < 3 && i < lines.length; attempt++) {
    let block = null;
    if (/^\s*\/\*/.test(lines[i])) {
      const buf = [];
      while (i < lines.length) {
        buf.push(lines[i]);
        if (/\*\/\s*$/.test(lines[i])) { i++; break; }
        i++;
      }
      block = buf.map(stripCommentSyntax).join(' ');
    } else if (/^\s*(\/\/|#)/.test(lines[i])) {
      const buf = [];
      while (i < lines.length && /^\s*(\/\/|#)/.test(lines[i])) { buf.push(lines[i]); i++; }
      block = buf.map(stripCommentSyntax).join(' ');
    } else if (/^\s*(?:[rbru]*)?("""|''')/.test(lines[i])) {
      const q = lines[i].match(/("""|''')/)[1];
      const buf = [lines[i].replace(/^\s*[rbru]*("""|''')/, '')];
      if (!buf[0].includes(q)) {
        i++;
        while (i < lines.length && !lines[i].includes(q)) { buf.push(lines[i]); i++; }
        if (i < lines.length) buf.push(lines[i].split(q)[0]);
        i++;
      }
      block = buf.join(' ');
    } else {
      return null;
    }
    block = (block || '').replace(/\s+/g, ' ').trim();
    if (block && !/copyright|licensed under|license|all rights reserved/i.test(block)) {
      if (block.length > 260) {
        const cut = block.slice(0, 260);
        const sp = cut.lastIndexOf(' ');
        block = cut.slice(0, sp > 140 ? sp : 260) + '…';
      }
      return block;
    }
    while (i < lines.length && lines[i].trim() === '') i++;
  }
  return null;
}

/** Compute metrics for one file from its real content. */
function computeFileMetrics(relPath, content) {
  const ext = path.posix.extname(relPath).toLowerCase();
  const langKey = EXT_TO_LANG[ext];
  if (!langKey) return null;
  const def = LANGUAGES[langKey];
  const text = content.toString('utf8');
  const lines = text.split(/\r?\n/);

  let loc = 0;
  const markers = { TODO: [], FIXME: [], HACK: [], XXX: [], BUG: [] };
  for (let i = 0; i < lines.length; i++) {
    if (lines[i].trim().length > 0) loc++;
    const m = lines[i].match(MARKER_RE);
    if (m && markers[m[1]].length < 25) markers[m[1]].push(i + 1);
  }

  const bm = text.match(def.branchRe);
  const complexity = Math.min(1 + (bm ? bm.length : 0), 800);

  const imports = [];
  const res = Array.isArray(def.importsRe) ? def.importsRe : [def.importsRe];
  for (const re of res) {
    re.lastIndex = 0;
    let m; let count = 0;
    while ((m = re.exec(text)) && count < 400) { imports.push(m[1]); count++; }
  }

  const symbols = new Set();
  for (const sre of def.symbolRes) {
    sre.lastIndex = 0;
    let m; let count = 0;
    while ((m = sre.exec(text)) && count < 200) { symbols.add(m[1]); count++; }
  }
  if (langKey === 'javascript' || langKey === 'typescript') {
    const ere = /export\s+(?:default\s+)?(?:async\s+)?(?:function|class|const|let|var|interface|type|enum)\s+(\w+)/g;
    let m;
    while ((m = ere.exec(text)) && symbols.size < 300) symbols.add(m[1]);
  }

  const pkg = def.packageRe ? (text.match(def.packageRe) || [])[1] || null : null;

  return {
    lang: langKey, loc, complexity, markers, imports, package: pkg,
    symbols: [...symbols],
  };
}

function normalizeStem(p) {
  const base = p.slice(p.lastIndexOf('/') + 1);
  const stem = base.slice(0, base.lastIndexOf('.') === -1 ? base.length : base.lastIndexOf('.'));
  return stem.toLowerCase().replace(/[^a-z0-9]/g, '');
}

/** Find test files related to a source file by naming conventions (heuristic). */
function matchTests(relPath, testIndex) {
  const n = normalizeStem(relPath);
  if (!n) return [];
  const nStripped = n.replace(/(test|tests|spec)/g, '');
  const out = [];
  for (const t of testIndex) {
    if (t.path === relPath) continue;
    const tn = t.norm;
    if (tn === n || tn === n + 'test' || tn === 'test' + n || tn === n + 'tests' || tn === n + 'spec') { out.push(t.path); continue; }
    const tStripped = tn.replace(/(test|tests|spec)/g, '');
    if (nStripped && tStripped && nStripped === tStripped && n.length > 2) out.push(t.path);
  }
  return out;
}

/** Iterative Tarjan SCC. adj: array of iterable<int>. Returns SCCs of size>1 or with self-loop. */
function findCycles(nodeCount, adj) {
  const index = new Array(nodeCount).fill(-1);
  const low = new Array(nodeCount).fill(0);
  const onStack = new Array(nodeCount).fill(false);
  const stack = [];
  const sccs = [];
  let idx = 0;
  for (let start = 0; start < nodeCount; start++) {
    if (index[start] !== -1) continue;
    const callStack = [[start, 0]];
    while (callStack.length) {
      const frame = callStack[callStack.length - 1];
      const node = frame[0];
      if (frame[1] === 0) {
        index[node] = idx; low[node] = idx; idx++;
        stack.push(node); onStack[node] = true;
      }
      let advanced = false;
      const targets = [...adj[node]];
      for (let i = frame[1]; i < targets.length; i++) {
        const w = targets[i];
        if (index[w] === -1) {
          frame[1] = i + 1;
          callStack.push([w, 0]);
          advanced = true;
          break;
        } else if (onStack[w]) {
          low[node] = Math.min(low[node], index[w]);
        }
      }
      if (advanced) continue;
      callStack.pop();
      if (callStack.length) {
        const parent = callStack[callStack.length - 1][0];
        low[parent] = Math.min(low[parent], low[node]);
      }
      if (low[node] === index[node]) {
        const comp = [];
        for (;;) {
          const w = stack.pop();
          onStack[w] = false;
          comp.push(w);
          if (w === node) break;
        }
        if (comp.length > 1 || adj[node].has(node)) sccs.push(comp);
      }
    }
  }
  return sccs;
}

class Analyzer {
  constructor(repoPath, opts = {}) {
    this.repoPath = repoPath;
    this.maxFrames = opts.maxFrames || MAX_FRAMES;
    this.onProgress = opts.onProgress || (() => {});
    this.ignoreRes = [...DEFAULT_IGNORES, ...(opts.extraIgnores || [])];
  }

  ignore(relPath) {
    if (this.ignoreRes.some((re) => re.test(relPath))) return true;
    const base = relPath.slice(relPath.lastIndexOf('/') + 1);
    return base === '.DS_Store' || base === 'Thumbs.db';
  }

  async analyze() {
    const rp = this.repoPath;
    let toplevel;
    try {
      toplevel = (await run(['rev-parse', '--show-toplevel'], rp)).trim();
    } catch {
      throw new Error(`Not a git repository: ${rp}`);
    }
    this.toplevel = toplevel.replace(/\\/g, '/');
    const branch = (await run(['rev-parse', '--abbrev-ref', 'HEAD'], rp)).trim() || 'HEAD';
    const headSha = (await run(['rev-parse', 'HEAD'], rp)).trim();

    this.onProgress('history', 'Reading commit history (git log --numstat)');
    const rawLog = await run(
      ['log', '--reverse', '--no-renames', '--date=iso-strict',
        '--pretty=format:%x01%H%x02%ad%x02%an%x02%s', '--numstat'],
      rp, 300000
    );
    const commits = parseLogNumstat(rawLog);
    if (commits.length === 0) throw new Error('Repository has no commits yet.');

    // history replay per path: commit count (traffic), last modification, commit list
    const history = new Map();
    for (const c of commits) {
      for (const st of c.stats) {
        let h = history.get(st.path);
        if (!h) {
          h = { commits: 0, lastDate: c.date, lastSha: c.sha, lastSubject: c.subject, lastAuthor: c.author, list: [] };
          history.set(st.path, h);
        }
        h.commits++;
        h.lastDate = c.date; h.lastSha = c.sha; h.lastSubject = c.subject; h.lastAuthor = c.author;
        if (h.list.length < HISTORY_CAP) h.list.push({ sha: c.sha.slice(0, 8), date: c.date, subject: c.subject, author: c.author });
      }
    }

    // ---- choose timeline frames -------------------------------------------
    let frameIdxs;
    const total = commits.length;
    if (total <= this.maxFrames) {
      frameIdxs = commits.map((_, i) => i);
    } else {
      frameIdxs = [];
      for (let i = 0; i < this.maxFrames; i++) frameIdxs.push(Math.round((i * (total - 1)) / (this.maxFrames - 1)));
      frameIdxs = [...new Set(frameIdxs)];
    }

    const statusOut = (await run(['status', '--porcelain'], rp, 60000)).trim();
    const hasWorktree = statusOut.length > 0;

    const frames = [];
    for (const ci of frameIdxs) {
      const c = commits[ci];
      const tree = parseLsTree(await run(['ls-tree', '-r', c.sha], rp, 120000));
      frames.push({
        sha: c.sha, date: c.date, author: c.author, subject: c.subject,
        isWorktree: false, isHead: c.sha === headSha,
        blobs: tree.filter((t) => EXT_TO_LANG[path.posix.extname(t.path).toLowerCase()] && !this.ignore(t.path)),
      });
    }
    if (hasWorktree) {
      const tracked = (await run(['ls-files'], rp, 60000)).split('\n').map((s) => s.trim()).filter(Boolean);
      const untracked = (await run(['ls-files', '--others', '--exclude-standard'], rp, 60000)).split('\n').map((s) => s.trim()).filter(Boolean);
      const wtFiles = [];
      for (const p of [...new Set([...tracked, ...untracked])]) {
        if (!EXT_TO_LANG[path.posix.extname(p).toLowerCase()] || this.ignore(p)) continue;
        try {
          const st = await fs.promises.stat(path.join(rp, p));
          if (st.size > MAX_BLOB_BYTES) continue;
          wtFiles.push({ path: p.replace(/\\/g, '/'), sha: null });
        } catch { /* deleted from disk */ }
      }
      frames.push({
        sha: 'WORKTREE', date: new Date().toISOString(), author: '(working tree)',
        subject: `Uncommitted working tree (${statusOut.split('\n').length} pending changes)`,
        isWorktree: true, isHead: false, blobs: wtFiles,
      });
    }

    // ---- shared blob requests ----------------------------------------------
    const metricsBySha = new Map();      // sha -> metrics|null
    const framesText = new Map();        // frameIdx -> Map(path -> text) for same-package languages
    const wtMetrics = new Map();         // `${fi}\u0000${path}` -> metrics
    const purposes = {};

    // per-frame unique sha sets for completion tracking
    const perFrameShas = frames.map((f) => {
      const s = new Set();
      if (!f.isWorktree) for (const b of f.blobs) s.add(b.sha);
      return s;
    });
    const pending = perFrameShas.map((s) => s.size);
    const arrived = perFrameShas.map(() => new Set());
    const readyToBuild = frames.map((f) => f.isWorktree); // worktree filled below
    const shaUsers = new Map(); // sha -> Set(frameIdx) for refcounted release

    // worktree frames: read real files from disk
    for (let fi = 0; fi < frames.length; fi++) {
      const f = frames[fi];
      if (!f.isWorktree) continue;
      for (const b of f.blobs) {
        try {
          const content = await fs.promises.readFile(path.join(rp, b.path));
          const m = computeFileMetrics(b.path, content);
          wtMetrics.set(`${fi}\u0000${b.path}`, m);
          if (m) {
            purposes[b.path] = extractPurpose(content.toString('utf8'));
            if (m.package && (m.lang === 'kotlin' || m.lang === 'java')) {
              if (!framesText.has(fi)) framesText.set(fi, new Map());
              framesText.get(fi).set(b.path, content.toString('utf8'));
            }
          }
        } catch { /* unreadable */ }
      }
      f.blobs = f.blobs.filter((b) => wtMetrics.has(`${fi}\u0000${b.path}`));
    }

    const handleContent = (sha, content) => {
      const users = shaUsers.get(sha);
      if (!users) return;
      let primary = null;
      for (const fi of users) { primary = fi; break; }
      const f = frames[primary];
      const req = f.blobs.find((b) => b.sha === sha);
      const m = content && content.length <= MAX_BLOB_BYTES ? computeFileMetrics(req ? req.path : '', content) : null;
      metricsBySha.set(sha, m);
      if (m) {
        for (const fi of users) {
          const fr = frames[fi];
          const b = fr.blobs.find((x) => x.sha === sha);
          if (b) {
            purposes[b.path] = extractPurpose(content.toString('utf8'));
            if (m.package && (m.lang === 'kotlin' || m.lang === 'java')) {
              if (!framesText.has(fi)) framesText.set(fi, new Map());
              framesText.get(fi).set(b.path, content.toString('utf8'));
            }
          }
        }
      }
      for (const fi of users) {
        if (!arrived[fi].has(sha)) {
          arrived[fi].add(sha);
          pending[fi]--;
          if (pending[fi] === 0) readyToBuild[fi] = true;
        }
      }
    };

    // build sha -> frames index
    frames.forEach((f, fi) => {
      if (f.isWorktree) return;
      for (const b of f.blobs) {
        if (!shaUsers.has(b.sha)) shaUsers.set(b.sha, new Set());
        shaUsers.get(b.sha).add(fi);
      }
    });

    // ---- build each frame's graph when its blobs are all present -----------
    const builtFrames = new Array(frames.length).fill(null);
    const buildFrame = (fi) => {
      const commitCount = frameIdxs[fi] !== undefined ? frameIdxs[fi] : commits.length;
      builtFrames[fi] = this.buildFrameGraph(frames[fi], fi, metricsBySha, wtMetrics, framesText.get(fi), history, commitCount);
      // release memory
      if (framesText.has(fi)) framesText.delete(fi);
      for (const b of frames[fi].blobs) {
        if (b.sha === null) continue;
        const users = shaUsers.get(b.sha);
        if (users) {
          users.delete(fi);
          if (users.size === 0) { metricsBySha.delete(b.sha); shaUsers.delete(b.sha); }
        }
      }
    };

    // frames whose blobs are all shared/already-present edge case: none initially
    if (shaUsers.size > 0) {
      this.onProgress('blobs', `Reading ${shaUsers.size} file versions from git objects`);
      await catFileBatch(rp, [...shaUsers.keys()], handleContent);
    }
    // force-build anything left (missing blobs etc.)
    for (let fi = 0; fi < frames.length; fi++) {
      if (!builtFrames[fi]) buildFrame(fi);
    }

    // ---- coverage reports (real lcov/jacoco in working tree) ----------------
    const { mode, coverage } = await this.findCoverage();
    const outFrames = builtFrames;
    if (coverage.size) {
      for (const fr of outFrames) {
        fr.paths.forEach((p, i) => {
          const cov = coverage.get(path.posix.basename(p));
          if (cov !== undefined) fr.files[i].coverage = cov;
        });
      }
    }

    const headFrame = outFrames[outFrames.length - 1];
    const languages = {};
    if (headFrame) {
      for (const f2 of headFrame.files) {
        const label = LANG_LABEL[f2.lang] || f2.lang;
        languages[label] = (languages[label] || 0) + 1;
      }
    }
    const fileCommits = {};
    let fileCommitsExact = false;
    if (headFrame) {
      const MAX_EXACT = 400;
      if (headFrame.paths.length <= MAX_EXACT) {
        // exact per-file history via `git log -- <path>` (matches what a user
        // sees with default history simplification, including merge edits)
        fileCommitsExact = true;
        const exact = await this.exactFileHistory(headFrame.paths);
        for (const [p, eh] of exact) {
          fileCommits[p] = {
            commits: eh.commits,
            lastSubject: eh.last ? eh.last.subject : null,
            lastAuthor: eh.last ? eh.last.author : null,
            list: eh.list,
          };
          const i = headFrame.paths.indexOf(p);
          if (i >= 0) {
            headFrame.files[i].commits = eh.commits;
            if (eh.last) headFrame.files[i].lastMod = eh.last.date;
          }
        }
      } else {
        // very large repo: fall back to the single-pass replay approximation
        for (const p of headFrame.paths) {
          const h = history.get(p);
          if (h) fileCommits[p] = { commits: h.commits, lastSubject: h.lastSubject, lastAuthor: h.lastAuthor, list: h.list };
        }
      }
    }

    return {
      repo: { path: this.toplevel, name: path.basename(this.toplevel), branch, head: headSha, analyzedAt: new Date().toISOString() },
      coverageMode: mode,
      fileCommitsExact,
      purposes,
      fileCommits,
      commits: commits.map((c) => ({ sha: c.sha.slice(0, 8), date: c.date, author: c.author, subject: c.subject })),
      frames: outFrames,
    };
  }

  /** Resolve a frame's dependency graph, tests, cycles, dead code from its real metrics. */
  buildFrameGraph(frame, fi, metricsBySha, wtMetrics, textMap, history, commitCount) {
    const paths = [];
    const files = [];
    const metricsArr = [];
    const pathIdx = new Map();
    for (const b of frame.blobs) {
      const m = frame.isWorktree ? wtMetrics.get(`${fi}\u0000${b.path}`) : metricsBySha.get(b.sha);
      if (!m) continue;
      pathIdx.set(b.path, paths.length);
      paths.push(b.path);
      const h = history.get(b.path) || { commits: 0, lastDate: null };
      files.push({
        loc: m.loc, lang: m.lang, cx: m.complexity,
        mark: {
          TODO: m.markers.TODO.length, FIXME: m.markers.FIXME.length, HACK: m.markers.HACK.length,
          XXX: m.markers.XXX.length, BUG: m.markers.BUG.length,
        },
        commits: h.commits,
        lastMod: h.lastDate || frame.date,
        symbols: m.symbols.slice(0, 24),
      });
      metricsArr.push(m);
    }

    // indexes for path resolution
    const exactIndex = new Map();  // path-without-ext -> idx
    const baseIndex = new Map();   // basename-without-ext -> [idx]
    for (const [p, i] of pathIdx) {
      const noExt = p.slice(0, p.length - path.posix.extname(p).length);
      exactIndex.set(noExt, i);
      const base = noExt.slice(noExt.lastIndexOf('/') + 1);
      if (!baseIndex.has(base)) baseIndex.set(base, []);
      baseIndex.get(base).push(i);
    }
    const findPathCandidates = (specPath) => {
      const out = [];
      const exact = exactIndex.get(specPath);
      if (exact !== undefined) return [exact];
      if (specPath.length <= 3) return out;
      const base = specPath.slice(specPath.lastIndexOf('/') + 1);
      for (const i of baseIndex.get(base) || []) {
        const noExt = paths[i].slice(0, paths[i].length - path.posix.extname(paths[i]).length);
        if (noExt.endsWith('/' + specPath)) out.push(i);
      }
      return out.slice(0, 3);
    };

    // package groups (kotlin/java) using FULL symbol sets
    const byPackage = new Map(); // "lang:pkg" -> [{idx, symbols:Set}]
    files.forEach((file, i) => {
      if (file.lang === 'kotlin' || file.lang === 'java') {
        const def = LANGUAGES[file.lang];
        const text = textMap ? textMap.get(paths[i]) : null;
        const pkg = def.packageRe && text ? (text.match(def.packageRe) || [])[1] : null;
        if (pkg) {
          const key = `${file.lang}:${pkg}`;
          if (!byPackage.has(key)) byPackage.set(key, []);
          byPackage.get(key).push({ idx: i, symbols: new Set(metricsArr[i].symbols) });
        }
      }
    });

    const resolveJsSpec = (importerPath, spec) => {
      if (!spec || /^(https?:)?\/\//.test(spec) || spec.startsWith('node:')) return [];
      let targets;
      if (spec.startsWith('.')) {
        const dir = importerPath.slice(0, importerPath.lastIndexOf('/') + 1);
        targets = [path.posix.normalize(dir + spec).replace(/^\//, '')];
      } else if (spec.startsWith('@/')) {
        const rest = spec.slice(2);
        targets = ['src/' + rest, 'app/' + rest, 'public/' + rest, rest];
      } else {
        return []; // bare specifier = external package
      }
      const exts = ['', '.ts', '.tsx', '.js', '.jsx', '.mjs', '.cjs', '/index.ts', '/index.tsx', '/index.js', '/index.jsx', '/index.mjs'];
      for (const t of targets) {
        for (const e of exts) {
          const i = pathIdx.get(t + e);
          if (i !== undefined) return [i];
        }
      }
      for (const t of targets) {
        const r = findPathCandidates(t);
        if (r.length) return r.slice(0, 2);
      }
      return [];
    };

    const resolvePython = (importerPath, spec) => {
      let root = '';
      let mod = spec;
      if (spec.startsWith('.')) {
        const segs = importerPath.split('/');
        let up = spec.length - spec.replace(/^\.+/, '').length;
        up = Math.max(up, 1);
        root = segs.slice(0, Math.max(0, segs.length - up)).join('/');
        mod = spec.replace(/^\.+/, '');
      }
      const base = mod.replace(/\./g, '/');
      const cands = root ? [`${root}/${base}.py`, `${root}/${base}/__init__.py`] : [`${base}.py`, `${base}/__init__.py`];
      for (const c of cands) { const i = pathIdx.get(c); if (i !== undefined) return [i]; }
      return mod.length > 2 ? findPathCandidates(base).slice(0, 1) : [];
    };

    const adj = files.map(() => new Set());
    for (let i = 0; i < files.length; i++) {
      const file = files[i];
      const m = metricsArr[i];
      const importerPath = paths[i];
      const targets = new Set();
      for (const imp of m.imports) {
        let res = [];
        if (file.lang === 'javascript' || file.lang === 'typescript') res = resolveJsSpec(importerPath, imp);
        else if (file.lang === 'python') res = resolvePython(importerPath, imp);
        else if (file.lang === 'c' || file.lang === 'cpp') {
          const dir = importerPath.slice(0, importerPath.lastIndexOf('/') + 1);
          let i2 = pathIdx.get(path.posix.normalize(dir + imp).replace(/^\//, ''));
          if (i2 === undefined) [i2] = findPathCandidates(imp.replace(/^\//, ''));
          if (i2 !== undefined) res = [i2];
        } else if (file.lang === 'rust') {
          const mod = imp.replace(/^crate::/, '').replace(/::\*$/, '').replace(/::\{[^}]*\}$/, '').replace(/::\w+$/, '');
          const base = mod.replace(/::/g, '/');
          const i2 = pathIdx.get(`src/${base}.rs`) ?? pathIdx.get(`src/${base}/mod.rs`) ?? pathIdx.get(`${base}.rs`);
          if (i2 !== undefined) res = [i2];
        } else if (file.lang === 'ruby') {
          const r = findPathCandidates(imp.replace(/\.(rb|ru)$/, ''));
          if (r.length) res = r.slice(0, 2);
        } else if (file.lang === 'go') {
          const base = imp.replace(/^.*\//, '');
          const r = findPathCandidates(base);
          if (r.length <= 4) res = r;
        } else {
          // dotted package languages: kotlin, java, scala, csharp, php
          if (/\*$/.test(imp)) continue; // wildcard imports: documented limitation
          const clean = imp.replace(/\\$/g, '').replace(/;\*$/, '').replace(/\.\*$/, '').replace(/\\/, '.');
          const parts = clean.split('.');
          if (parts.length < 2) continue;
          const symbol = parts[parts.length - 1];
          const pkg = parts.slice(0, -1).join('.');
          const group = byPackage.get(`${file.lang}:${pkg}`);
          if (group) for (const g of group) if (g.symbols.has(symbol)) res.push(g.idx);
          if (!res.length) res = findPathCandidates(parts.join('/')).slice(0, 2);
        }
        for (const t of res) if (t !== i) targets.add(t);
      }
      // same-package unimported references (kotlin/java)
      if ((file.lang === 'kotlin' || file.lang === 'java') && textMap) {
        const text = textMap.get(importerPath);
        const defL = LANGUAGES[file.lang];
        const pkg = defL.packageRe && text ? (text.match(defL.packageRe) || [])[1] : null;
        if (pkg && text) {
          for (const g of byPackage.get(`${file.lang}:${pkg}`) || []) {
            if (g.idx === i) continue;
            for (const sym of g.symbols) {
              if (sym.length >= 4 && new RegExp(`\\b${sym}\\b`).test(text)) { targets.add(g.idx); break; }
            }
          }
        }
      }
      for (const t of targets) adj[i].add(t);
    }

    // edges
    const edges = [];
    for (let a = 0; a < files.length; a++) for (const b of adj[a]) edges.push([a, b]);

    // cycles (Tarjan)
    const sccs = findCycles(files.length, adj);
    const circularNodes = new Set();
    for (const comp of sccs) comp.forEach((n) => circularNodes.add(n));
    const circularEdges = new Set();
    for (const comp of sccs) {
      const cs = new Set(comp);
      for (const a of comp) for (const b of adj[a]) if (cs.has(b)) circularEdges.add(`${a}>${b}`);
    }

    // tests
    const testIndex = [];
    files.forEach((file, i) => { if (isTestFile(paths[i])) testIndex.push({ path: paths[i], norm: normalizeStem(paths[i]) }); });
    files.forEach((file, i) => {
      file.isTest = isTestFile(paths[i]);
      file.tests = file.isTest ? [] : matchTests(paths[i], testIndex).map((p) => pathIdx.get(p)).filter((x) => x !== undefined);
    });

    // dead code heuristic + degree + circular flag
    const inDeg = new Array(files.length).fill(0);
    for (const [a, b] of edges) inDeg[b]++;
    files.forEach((file, i) => {
      file.inDeg = inDeg[i];
      file.outDeg = adj[i].size;
      file.dead = !file.isTest && !entryPointLike(paths[i]) && inDeg[i] === 0 && CYCLE_CAPABLE_LANGS.has(file.lang);
      file.circular = circularNodes.has(i);
    });

    // god files / skyscrapers
    const locs = files.map((f) => f.loc).sort((a, b) => a - b);
    const median = locs.length ? locs[Math.floor(locs.length / 2)] : 0;
    const godThreshold = Math.max(400, median * 4);
    files.forEach((file) => { file.skyscraper = file.loc >= godThreshold; });

    const totals = {
      files: files.length,
      loc: files.reduce((a, f) => a + f.loc, 0),
      complexity: files.length ? +(files.reduce((a, f) => a + f.cx, 0) / files.length).toFixed(1) : 0,
      commits: commitCount + 1,
      cycles: circularNodes.size,
      dead: files.filter((f) => f.dead).length,
      construction: files.filter((f) => f.mark.TODO + f.mark.FIXME + f.mark.HACK + f.mark.XXX + f.mark.BUG > 0).length,
      tests: testIndex.length,
    };

    return {
      sha: frame.sha, date: frame.date, author: frame.author, subject: frame.subject,
      isWorktree: frame.isWorktree, isHead: frame.isHead,
      paths, files,
      edges: edges.map(([a, b]) => [a, b, circularEdges.has(`${a}>${b}`) ? 1 : 0]),
      cycles: sccs.map((c) => c.map((i) => paths[i])),
      totals,
    };
  }

  /**
   * Exact per-file commit history via one `git log -- <path>` call per file.
   * Matches `git log` semantics exactly (default history simplification,
   * merge resolutions included).
   */
  async exactFileHistory(paths) {
    const out = new Map();
    const BATCH = 8;
    for (let i = 0; i < paths.length; i += BATCH) {
      const chunk = paths.slice(i, i + BATCH);
      await Promise.all(chunk.map(async (p) => {
        try {
          const raw = await run(
            ['log', '--date=iso-strict',
              '--pretty=format:%x02%H%x02%ad%x02%an%x02%s', '--', p],
            this.repoPath, 120000
          );
          const list = [];
          let count = 0;
          let last = null;
          for (const line of raw.split('\n')) {
            if (!line.trim()) continue;
            const [sha, date, author, subject] = line.replace(/^\u0002/, '').split('\u0002');
            count++;
            const entry = { sha: (sha || '').slice(0, 8), date, author, subject };
            if (!last) last = entry;
            if (list.length < HISTORY_CAP) list.push(entry);
          }
          out.set(p, { commits: count, last, list });
        } catch {
          // path with no history (e.g. untracked in working tree frame)
          out.set(p, { commits: 0, last: null, list: [] });
        }
      }));
    }
    return out;
  }

  /** Look for real coverage reports (lcov / jacoco) in the working tree. */
  async findCoverage() {
    const found = { mode: 'heuristic', coverage: new Map() };
    const skip = /(^|\/)(node_modules|\.git|build|dist|vendor|target|\.gradle|sample-repos)(\/|$)/;
    const lcovFiles = [];
    const jacocoFiles = [];
    const walk = async (dir, depth) => {
      if (depth > 6) return;
      let entries;
      try { entries = await fs.promises.readdir(dir, { withFileTypes: true }); } catch { return; }
      for (const e of entries) {
        const full = path.join(dir, e.name);
        const rel = path.relative(this.repoPath, full).replace(/\\/g, '/');
        if (e.isDirectory()) { if (!skip.test(rel + '/') && !e.name.startsWith('.')) await walk(full, depth + 1); continue; }
        if (/^lcov\.info$|\.lcov$/i.test(e.name)) lcovFiles.push(full);
        if (/^jacoco.*\.xml$/i.test(e.name)) jacocoFiles.push(full);
      }
    };
    try { await walk(this.repoPath, 0); } catch { /* ignore */ }

    if (lcovFiles.length) {
      for (const f of lcovFiles.slice(0, 5)) {
        try {
          const txt = await fs.promises.readFile(f, 'utf8');
          let sfBase = null; let lf = 0; let lh = 0;
          for (const line of txt.split('\n')) {
            if (line.startsWith('SF:')) { sfBase = path.basename(line.slice(3).trim()); lf = 0; lh = 0; }
            else if (line.startsWith('LF:')) lf = parseInt(line.slice(3), 10) || 0;
            else if (line.startsWith('LH:')) lh = parseInt(line.slice(3), 10) || 0;
            else if (line.startsWith('end_of_record')) {
              if (sfBase && lf > 0) found.coverage.set(sfBase, Math.round((100 * lh) / lf));
              sfBase = null;
            }
          }
        } catch { /* ignore malformed */ }
      }
      if (found.coverage.size) found.mode = 'lcov';
    } else if (jacocoFiles.length) {
      for (const f of jacocoFiles.slice(0, 5)) {
        try {
          const txt = await fs.promises.readFile(f, 'utf8');
          const re = /<sourcefile\s+name="([^"]+)"[\s\S]{0,2000}?<counter[^>]*type="LINE"[^>]*missed="(\d+)"[^>]*covered="(\d+)"[^>]*\/>/g;
          let m;
          while ((m = re.exec(txt))) {
            const covered = parseInt(m[3], 10);
            const missed = parseInt(m[2], 10);
            found.coverage.set(m[1], Math.round((100 * covered) / Math.max(covered + missed, 1)));
          }
        } catch { /* ignore */ }
      }
      if (found.coverage.size) found.mode = 'jacoco';
    }
    return found;
  }
}

module.exports = { Analyzer, isTestFile, entryPointLike, extractPurpose, computeFileMetrics, matchTests, findCycles };
