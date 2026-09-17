const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const kotlin = fs.readFileSync(path.join(__dirname, '../../app/src/main/java/com/example/npucourse/domain/importer/NwpuJwxtExtractor.kt'), 'utf8');
const source = kotlin.match(/private const val START_EXTRACTOR_JS = """([\s\S]*?)"""/)[1];

async function extract({ dataId = 1234, semester = '362', storage = null, origin = 'https://jwxt.nwpu.edu.cn' } = {}) {
  const requests = [];
  const select = { tagName: 'SELECT', value: semester, selectedOptions: semester ? [{ value: semester }] : [] };
  const context = {
    location: { origin, pathname: '/student/for-std/course-table' }, dataId,
    localStorage: { getItem: () => storage },
    document: { getElementById: id => id === 'allSemesters' ? select : null,
      querySelector: selector => selector === '#allSemesters' ? select : null,
      querySelectorAll: () => [] },
    URL,
    fetch: async (url, options) => { requests.push({ url, options }); return {
      url: origin + url, ok: true, status: 200, headers: { get: () => null }, text: async () => '{"studentTableVm":{"activities":[]}}'
    }; }
  };
  context.window = context;
  vm.runInNewContext(source, context);
  for (let i = 0; i < 10; i++) await Promise.resolve();
  return { requests, result: JSON.parse(context.__npucourseExtractResult) };
}
test('a fresh official session fetches the selected semester without extension storage', async () => {
  const result = await extract();
  assert.equal(result.requests[0]?.url, '/student/for-std/course-table/semester/362/print-data/1234');
  assert.equal(result.requests[0].options.credentials, 'same-origin');
  assert.equal(result.result.ok, true);
});
test('uses the official current identity even when an old extension stored another student', async () => {
  const result = await extract({ storage: '9999', semester: '371' });
  assert.equal(result.requests[0]?.url, '/student/for-std/course-table/semester/371/print-data/1234');
});
test('missing or invalid official identity or selected semester never guesses', async () => {
  for (const options of [{ dataId: null, storage: '9999' }, { dataId: '../other' }, { semester: '' }, { semester: '362/other' }]) {
    const result = await extract(options);
    assert.equal(result.requests.length, 0);
    assert.equal(result.result.code, 'MISSING_PAGE_CONTEXT');
  }
});
test('rejects an identical-looking form on another origin', async () => {
  const result = await extract({ origin: 'https://jwxt.nwpu.edu.cn.evil.example' });
  assert.equal(result.requests.length, 0);
  assert.equal(result.result.code, 'UNSUPPORTED_PAGE');
});
