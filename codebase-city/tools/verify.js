'use strict';
/**
 * Independent verification that Codebase City metrics correspond to the
 * actual repository. This script does NOT reuse the analyzer's parsing code:
 * it re-derives ground truth directly from git and the filesystem.
 *
 *   node tools/verify.js [--repo <path>] [--samples 12]
 *
 * Exits non-zero if any check fails.
 */
const { execFileSync } = require('child_process');
const fs = require('fs');
const path = require('path');
const { Analyzer } = require('../src/analyzer');

function git(repo, ...args) {
  return execFileSync('git', args, { cwd: repo, encoding: 'utf8', windowsHide: true, maxBuffer: 64 * 1024 * 1024 });
}

function arg(name, def) {
  const i = process.argv.indexOf(name);
  return i !== -1 && process.argv[i + 1] ? process.argv[i + 1] : def;
}

function countMarkersIndependently(text) {
  // different implementation than the analyzer: per-line split + indexOf scan
  const tokens = ['TODO', 'FIXME', 'HACK', 'XXX', 'BUG'];
  let n = 0;
  for (const line of text.split(/\r?\n/)) {
    for (const t of tokens) {
      let idx = 0;
      while ((idx = line.indexOf(t, idx)) !== -1) {
        const before = idx === 0 ? ' ' : line[idx - 1];
        const after = idx + t.length >= line.length ? ' ' : line[idx + t.length];
        if (!/[A-Za-z0-9_]/.test(before) && !/[A-Za-z0-9_]/.test(after)) n++;
        idx += t.length;
      }
    }
  }
  return n;
}

async function main() {
  const repo = path.resolve(arg('--repo', path.join(__dirname, '..', '..')));
  const samples = parseInt(arg('--samples', '12'), 10);
  console.log(`Verifying analyzer output against repository: ${repo}\n`);

  const analysis = await new Analyzer(repo).analyze();
  const head = analysis.frames[analysis.frames.length - 1];
  const fromDisk = head.isWorktree;
  const readHead = (p) => fromDisk
    ? fs.readFileSync(path.join(repo, p), 'utf8')
    : git(repo, 'show', `${head.sha}:${p}`);

  let pass = 0; let fail = 0;
  const check = (name, ok, detail) => {
    if (ok) { pass++; console.log(`  PASS  ${name}${detail ? ` — ${detail}` : ''}`); }
    else { fail++; console.log(`  FAIL  ${name}${detail ? ` — ${detail}` : ''}`); }
  };

  // ---- 1. file set corresponds to the real tree --------------------------
  console.log(`[1] Head frame (${fromDisk ? 'working tree' : head.sha.slice(0, 8)}) vs real file list`);
  const treePaths = new Set(git(repo, 'ls-tree', '-r', '--name-only', head.isWorktree ? 'HEAD' : head.sha)
    .split('\n').filter(Boolean));
  const tracked = new Set(git(repo, 'ls-files').split('\n').filter(Boolean));
  const untracked = new Set(git(repo, 'ls-files', '--others', '--exclude-standard').split('\n').filter(Boolean));
  let missing = 0;
  for (const p of head.paths) {
    const onDisk = fromDisk ? fs.existsSync(path.join(repo, p)) : treePaths.has(p);
    if (!onDisk) missing++;
  }
  check('all analyzed paths exist in the real tree', missing === 0, `${head.paths.length} paths, ${missing} missing`);
  const codeRe = /\.(kt|kts|java|js|jsx|mjs|cjs|ts|tsx|py|go|rs|c|h|cpp|cc|cxx|hpp|cs|rb|php|swift|scala|sh|bash)$/;
  const treeSet = fromDisk ? new Set([...tracked, ...untracked]) : treePaths;
  const expectedCount = [...treeSet].filter((p) => codeRe.test(p)).length;
  check('analyzed file count is plausible vs tree code files', head.paths.length <= expectedCount,
    `analyzed ${head.paths.length} / ${expectedCount} code files in tree (rest filtered as vendored/generated)`);

  // ---- 2. LOC per file ----------------------------------------------------
  console.log('\n[2] LOC (non-blank lines) per file');
  const locPick = head.paths.filter((p) => ['.kt', '.java', '.js', '.ts', '.py'].includes(path.extname(p))).slice(0, samples);
  let locErrs = [];
  for (const p of locPick) {
    const real = readHead(p).split(/\r?\n/).filter((l) => l.trim().length > 0).length;
    const got = head.files[head.paths.indexOf(p)].loc;
    if (real !== got) locErrs.push(`${p}: analyzer=${got} actual=${real}`);
  }
  check(`LOC matches real content for ${locPick.length} sampled files`, locErrs.length === 0, locErrs.join('; ') || 'all equal');

  // ---- 3. TODO/FIXME/HACK/XXX/BUG markers --------------------------------
  console.log('\n[3] TODO / FIXME / HACK / XXX / BUG marker counts');
  let markErrs = [];
  for (const p of locPick) {
    const real = countMarkersIndependently(readHead(p));
    const f = head.files[head.paths.indexOf(p)];
    const got = f.mark.TODO + f.mark.FIXME + f.mark.HACK + f.mark.XXX + f.mark.BUG;
    if (real !== got) markErrs.push(`${p}: analyzer=${got} actual=${real}`);
  }
  check(`marker counts match for ${locPick.length} sampled files`, markErrs.length === 0, markErrs.join('; ') || 'all equal');

  // ---- 4. commit counts per file (traffic metric) -------------------------
  console.log('\n[4] Commit counts per file (git log ground truth)');
  const histPick = Object.keys(analysis.fileCommits).slice(0, samples);
  if (!analysis.fileCommitsExact) {
    console.log('  SKIP  repo exceeds exact-mode file cap; traffic uses single-pass replay approximation');
  } else {
    let histErrs = [];
    for (const p of histPick) {
      const real = git(repo, 'log', '--format=%h', '--', p).split('\n').filter(Boolean).length;
      const got = analysis.fileCommits[p].commits;
      if (real !== got) histErrs.push(`${p}: analyzer=${got} actual=${real}`);
    }
    check(`commit history counts match for ${histPick.length} files`, histErrs.length === 0, histErrs.join('; ') || 'all equal');
  }

  // ---- 5. related tests exist on disk -------------------------------------
  console.log('\n[5] Related-test file existence');
  const withTests = head.paths.filter((p) => head.files[head.paths.indexOf(p)].tests.length > 0).slice(0, samples);
  let testErrs = [];
  for (const p of withTests) {
    for (const ti of head.files[head.paths.indexOf(p)].tests) {
      const tp = head.paths[ti];
      if (!fs.existsSync(path.join(repo, tp))) testErrs.push(`${p} -> missing ${tp}`);
    }
  }
  check(`${withTests.length} files with matched tests resolve to real files`, testErrs.length === 0,
    testErrs.slice(0, 3).join('; ') || 'all exist');

  // ---- 6. dependency edges reference real imports ------------------------
  console.log('\n[6] Dependency edges grounded in real source text');
  const edgePick = head.edges.filter(([, b]) => !head.files[b].isTest).slice(0, samples);
  let edgeErrs = [];
  for (const [a, b] of edgePick) {
    const pa = head.paths[a]; const pb = head.paths[b];
    const textA = readHead(pa);
    const bBase = path.basename(pb, path.extname(pb));
    const bNameNoExt = pb.slice(0, pb.length - path.extname(pb).length);
    // grounded if the source mentions the target file's name, its path, or any
    // symbol the analyzer recorded as declared in it (e.g. imports of a class
    // that lives in a multi-class file)
    const importHit = new RegExp(`import[\\s\\w.*]*${bBase}`).test(textA) || textA.includes(bNameNoExt);
    const typeHit = new RegExp(`\\b${bBase}\\b`).test(textA);
    const symbolHit = (head.files[b].symbols || []).some((s) => s.length >= 4 && textA.includes(s));
    if (!importHit && !typeHit && !symbolHit) edgeErrs.push(`${pa} -> ${pb} not grounded`);
  }
  check(`${edgePick.length} sampled edges are visible in the source`, edgeErrs.length === 0,
    edgeErrs.slice(0, 3).join('; ') || 'all grounded');

  // ---- 7. totals consistency ---------------------------------------------
  console.log('\n[7] Totals consistency');
  const locSum = head.files.reduce((s, f) => s + f.loc, 0);
  check('totals.loc equals sum of file LOC', locSum === head.totals.loc, `${locSum}`);
  const commits = analysis.commits.length;
  check('commit timeline matches git history', commits === git(repo, 'rev-list', '--count', 'HEAD').trim() * 1,
    `${commits} commits`);

  console.log(`\n${fail === 0 ? 'ALL CHECKS PASSED' : 'FAILURES PRESENT'}: ${pass} passed, ${fail} failed`);
  process.exit(fail === 0 ? 0 : 1);
}

main().catch((e) => { console.error('verify failed:', e); process.exit(1); });
