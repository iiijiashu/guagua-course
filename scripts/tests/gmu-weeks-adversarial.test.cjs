// Red-team adversarial tests for GmuTimetableGrid's embedded JS `weeks()` (defect 4).
//
// weeks() normalizes with `.replace(/周$/, '')` — it strips ONE trailing 周 and nothing else —
// and its segment regex `/^(\d{1,2})(?:-(\d{1,2}))?(?:[（(](单|双)[）)])?$/` therefore has zero
// tolerance for:
//   * a 周 suffix on EVERY segment ("1-3(单)周,7-8周") — only the last segment's 周 is stripped;
//   * an en-dash range ("1–3(单),7-8周") — the JVM WeekRuleParser normalizes – to -, the JS does not.
// Both make weeks() return null, and null makes the extractor reject the ENTIRE page with
// GMU_GRID_FORMAT instead of importing the other meetings.
//
// Tests asserting the desired behaviour are expected to FAIL (red) today; `[actual]` console
// lines record the current behaviour for the fix phase. No production code is modified.
'use strict';
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const { test } = require('node:test');
const assert = require('node:assert/strict');

const readerPath = path.join(__dirname, '../../app/src/main/java/com/example/npucourse/domain/importer/GmuTimetableGrid.kt');
const extractorPath = path.join(__dirname, '../../app/src/main/java/com/example/npucourse/domain/importer/SchoolWebTableExtractor.kt');
const grid = fs.readFileSync(readerPath, 'utf8').match(/internal const val SCRIPT = """([\s\S]*?)"""/)[1];

function extractFunction(source, name) {
  const start = source.indexOf(`function ${name}(`);
  if (start < 0) throw new Error(`function ${name} not found`);
  let depth = 0, end = -1;
  for (let i = source.indexOf('{', start); i < source.length; i++) {
    if (source[i] === '{') depth++;
    else if (source[i] === '}') {
      depth--;
      if (depth === 0) { end = i; break; }
    }
  }
  if (end < 0) throw new Error(`unbalanced braces in ${name}`);
  return source.slice(start, end + 1);
}

const weeks = vm.runInNewContext('(' + extractFunction(grid, 'weeks') + ')');

// ---- direct weeks() probes -------------------------------------------------
test('control: fixture-style expression (parity then single trailing 周) parses', () => {
  assert.equal(weeks('1-3(单),7-8周'), '1,3,7,8');
});
test('adversarial: 周 suffix on EVERY segment must still parse (currently null)', () => {
  const actual = weeks('1-3(单)周,7-8周');
  console.log('[actual] weeks("1-3(单)周,7-8周") =', JSON.stringify(actual));
  assert.equal(actual, '1,3,7,8');
});
test('adversarial: en-dash range must still parse like the JVM WeekRuleParser (currently null)', () => {
  const actual = weeks('1–3(单),7-8周');
  console.log('[actual] weeks("1–3(单),7-8周") =', JSON.stringify(actual));
  assert.equal(actual, '1,3,7,8');
});
test('adversarial: plain 周 suffix on every segment without parity (currently null)', () => {
  const actual = weeks('1-3周,7-8周');
  console.log('[actual] weeks("1-3周,7-8周") =', JSON.stringify(actual));
  // No parity marker → the full ranges apply: 1-3 → weeks 1,2,3 (not odd-only).
  assert.equal(actual, '1,2,3,7,8');
});

// ---- end-to-end through the extractor + grid script ------------------------
const visible = () => [1];
const cell = (text, rs = 1, cs = 1) => ({ innerText: text, rowSpan: rs, colSpan: cs, getClientRects: visible });
const block = (name, week) => `测试校区\n${name}（实验）\n测试教师 ${week}\n测试教室\n考试`;
function fixture(weekText) {
  const a = cell(block('课程甲', weekText) + '\n\n' + block('课程乙', '2,11,15-16周'), 2);
  const rows = [['', '节次', ...'一二三四五六日'].map((s, i) => cell(i > 1 ? '星期' + s : s)),
    [cell('上午', 2), cell('1'), a, ...Array.from({ length: 6 }, () => cell(''))],
    [cell('2'), ...Array.from({ length: 6 }, () => cell(''))],
    [cell('备注'), cell('理论课程：在线课程；授课教师；周；课程教学班；100人；', 1, 8)]];
  const table = { rows: rows.map(cells => ({ cells, getClientRects: visible })), getClientRects: visible, querySelector: () => null };
  const location = { protocol: 'https:', port: '', hostname: 'gmu.jw.chaoxing.com', pathname: '/admin//xsd/pkgl/xskb/queryKbForXsd' };
  const fields = { '02': table, xnxq1: { value: '2026-2027-1' }, zxzc: { value: '' }, zdzc: { value: '' } };
  const document = { location, getElementById: id => fields[id] || null, querySelectorAll: s => s === 'table' ? [table] : [] };
  return { document, location };
}
function runGrid(weekText) {
  const extractor = fs.readFileSync(extractorPath, 'utf8')
    .match(/internal const val SCRIPT = """([\s\S]*?)"""/)[1]
    .replace('__ALLOWED_HOSTS__', '["gmu.jw.chaoxing.com"]')
    .replace('__GMU_GRID_READER__', grid);
  return JSON.parse(vm.runInNewContext(extractor, fixture(weekText)));
}
test('control: same-shaped page with the fixture week expression imports both meetings', () => {
  const r = runGrid('1-3(单),7-8周');
  assert.equal(r.ok, true);
  assert.equal(r.rowCount, 3);
});
test('adversarial: per-segment 周 suffix rejects the ENTIRE page with GMU_GRID_FORMAT', () => {
  const r = runGrid('1-3(单)周,7-8周');
  console.log('[actual] end-to-end weeks="1-3(单)周,7-8周" ->', JSON.stringify(r));
  assert.equal(r.ok, true); // desired: import instead of whole-page rejection
});
