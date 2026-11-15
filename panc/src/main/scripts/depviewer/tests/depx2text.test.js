"use strict";

const assert = require("node:assert/strict");
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const { spawnSync } = require("node:child_process");
const test = require("node:test");
const zlib = require("node:zlib");

const script = path.join(__dirname, "..", "..", "depx2text.py");
const run = (args = [], input) => spawnSync("python3", [script, ...args], { input, encoding: "utf8" });
const fixture = () => ({
  format: "depx", version: 1, roots: ["/root", "/other"],
  profiles: [{ name: 'nested/é"\n', execution_order_version: 1, sites: [
    { caller: null, target: { name: 'root', source: { name: 'root', type: 'PAN', location: { root: 0, path: 'a%?# 雪' } } }, location: null },
    { caller: { name: 'root', source: null }, target: { name: 'leaf', source: { name: 'leaf', type: 'PAN', location: null } }, location: { begin_line: 2, begin_column: 3, end_line: 4, end_column: 5 } }
  ], occurrences: [
    { site: 0, parent: null, status: 'executed', execution_order: 2 },
    { site: 1, parent: 0, status: 'skipped_unique', execution_order: 4 },
    { site: 1, parent: 0, status: 'skipped_declaration', execution_order: 6 },
    { site: 1, parent: 0, status: 'create', execution_order: 8 }
  ] }], dependencies: [
    { name: 'payload', type: 'TEXT', location: { root: 1, path: 'a%?# 雪' } },
    { name: 'missing', type: 'PAN', location: null },
    { name: 'external', type: 'TEXT', location: { uri: 'file:/external/a%25' } }
  ]
});

test("renders escaped names, sources, nested occurrences and every status from stdin", () => {
  const result = run([], JSON.stringify(fixture()));
  assert.equal(result.status, 0, result.stderr);
  assert.equal(result.stdout, 'depx 3\nroot 0 "/root"\nroot 1 "/other"\nprofile "nested/é\\"\\n"\n' +
    '  site 0 caller=null target="root" caller-path=null target-path="root PAN //0//a%25%3F%23%20%E9%9B%AA" location=null\n' +
    '  site 1 caller="root" target="leaf" caller-path=null target-path="leaf (PAN)" location=2:3-4:5\n' +
    '  capture not-captured\n  activity\n    order=2 include 0 parent=null site=0 caller=null target="root" location=null status=executed\n' +
    '    order=4 include 1 parent=0 site=1 caller="root" target="leaf" location=2:3-4:5 status=skipped-unique\n' +
    '    order=6 include 2 parent=0 site=1 caller="root" target="leaf" location=2:3-4:5 status=skipped-declaration\n' +
    '    order=8 create 3 parent=0 site=1 caller="root" target="leaf" location=2:3-4:5 status=create\n' +
    'dependencies\n  file "payload TEXT //1//a%25%3F%23%20%E9%9B%AA"\n  file "missing (PAN)"\n  file "external TEXT file:/external/a%25"\n');
});

test("distinguishes literal backslash sequences from controls in roots and source names", () => {
  const document = {
    format: "depx", version: 1, roots: ['C:\\base\\folder\b\f'],
    profiles: [{ name: 'profile\\b\\f\b\f', execution_order_version: 1, sites: [], occurrences: [] }],
    dependencies: [{ name: 'source\\b\\f\b\f', type: 'PAN', location: null }]
  };
  const result = run([], JSON.stringify(document));
  assert.equal(result.status, 0, result.stderr);
  assert.equal(result.stdout, [
    'depx 3',
    String.raw`root 0 "C:\\base\\folder\u0008\u000c"`,
    String.raw`profile "profile\\b\\f\u0008\u000c"`,
    '  capture not-captured',
    '  activity',
    'dependencies',
    String.raw`  file "source\\b\\f\u0008\u000c (PAN)"`,
    ''
  ].join('\n'));
});

test("reads and writes plain and gzip files and supports in-place conversion", (t) => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'depx2text-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const plain = path.join(dir, 'trace.depx');
  const compressed = `${plain}.gz`;
  const output = path.join(dir, 'output.gz');
  const json = JSON.stringify(fixture());
  fs.writeFileSync(plain, json);
  fs.writeFileSync(compressed, zlib.gzipSync(json));
  const expected = run(['-'], json).stdout;
  assert.equal(run([compressed, '-o', output]).status, 0);
  assert.equal(zlib.gunzipSync(fs.readFileSync(output)).toString(), expected);
  assert.equal(run([plain, '-o', plain]).status, 0);
  assert.equal(fs.readFileSync(plain, 'utf8'), expected);
  assert.equal(run([compressed, '-o', compressed]).status, 0);
  assert.equal(zlib.gunzipSync(fs.readFileSync(compressed)).toString(), expected);
});

test("rejects malformed schema, references and gzip without touching output or input", (t) => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'depx2text-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const input = path.join(dir, 'invalid.depx');
  const output = path.join(dir, 'output');
  const cases = [
    '{', JSON.stringify({ ...fixture(), version: 2 }),
    ...[v => { v.profiles[0].occurrences[0].site = 9; }, v => { v.profiles[0].occurrences[1].parent = 3; },
      v => { v.dependencies[0].location.root = 3; }, v => { v.dependencies[0].location.path = '../escape'; },
      v => { delete v.profiles[0].sites[0].target.source.type; },
      v => { delete v.profiles[0].execution_order_version; },
      v => { v.profiles[0].occurrences[1].execution_order = 2; },
      v => { v.profiles[0].occurrences[0].execution_order = 0; },
      v => { v.profiles[0].global_trace = capture(); v.profiles[0].global_trace.events[0].occurrence = 99; },
      v => { v.profiles[0].global_trace = capture(); v.profiles[0].global_trace.complete = true; },
      v => { v.profiles[0].global_trace = capture(); v.profiles[0].global_trace.events[0].execution_order = 2; },
      v => { v.profiles[0].global_trace = capture(); v.profiles[0].global_trace.events[1].new.value[0].value.type = 'bogus'; },
      v => { v.profiles[0].global_trace = capture(); v.profiles[0].global_trace.events[1].occurrence = 1; },
      v => { v.profiles[0].global_trace = capture(); v.profiles[0].global_trace.events[1].occurrence = 3; },
      v => { v.profiles[0].global_trace = capture(); v.profiles[0].global_trace.events[1].sequence = 1; },
      v => { v.profiles[0].global_trace = capture(); v.profiles[0].global_trace.events[0].access_path[0] = { type: 'boolean', value: true }; },
      v => { v.profiles[0].global_trace = capture(); v.profiles[0].global_trace.selected = false; },
      v => { v.profiles[0].global_trace = capture(); v.profiles[0].global_trace.version = 2; },
      v => { v.profiles[0].global_trace = capture(); v.profiles[0].global_trace.events[0].value = { type: 'double', value: [] }; }
    ].map(change => { const v = fixture(); change(v); return JSON.stringify(v); })
  ];
  for (const invalid of cases) {
    fs.writeFileSync(input, invalid); fs.writeFileSync(output, 'preserved');
    for (const destination of [output, input, path.join(dir, 'new')]) {
      const result = run([input, '-o', destination]);
      assert.notEqual(result.status, 0); assert.doesNotMatch(result.stderr, /Traceback/);
      assert.equal(fs.readFileSync(input, 'utf8'), invalid);
      assert.equal(fs.readFileSync(output, 'utf8'), 'preserved');
      if (destination.endsWith('/new')) assert.equal(fs.existsSync(destination), false);
    }
  }
  const gzip = `${input}.gz`; fs.writeFileSync(gzip, 'not gzip');
  const result = run([gzip, '-o', output]);
  assert.notEqual(result.status, 0); assert.doesNotMatch(result.stderr, /Traceback/);
  assert.equal(fs.readFileSync(output, 'utf8'), 'preserved');
  const badOrder = fixture(); badOrder.profiles[0].occurrences[1].execution_order = 2;
  const invalidGzip = zlib.gzipSync(JSON.stringify(badOrder)); fs.writeFileSync(gzip, invalidGzip);
  assert.notEqual(run([gzip, '-o', gzip]).status, 0);
  assert.deepEqual(fs.readFileSync(gzip), invalidGzip);
});

test('reports an unselected capture separately from a missing capture', () => {
  const value = fixture(); value.profiles[0].global_trace = {
    ...capture(), selected: false, complete: true, dropped_events: 0, events: []
  };
  const result = run([], JSON.stringify(value));
  assert.equal(result.status, 0, result.stderr);
  assert.match(result.stdout, /capture object-glob="\*".*selected=false complete=true.*dropped-events=0 retained-events=0/);
  assert.doesNotMatch(result.stdout, /capture not-captured/);
});

test("converts compiler-generated nested profile traces in plain and gzip form", (t) => {
  const input = process.env.DEPX_NESTED_INTEGRATION_FILE;
  if (!input) return t.skip("set DEPX_NESTED_INTEGRATION_FILE to a compiler-generated nested trace");
  const plain = run([input]);
  const compressed = run([`${input}.gz`]);
  assert.equal(plain.status, 0, plain.stderr);
  assert.equal(compressed.status, 0, compressed.stderr);
  assert.equal(compressed.stdout, plain.stdout);
  assert.match(plain.stdout, /^profile "nested\/trace_context"$/m);
  assert.match(plain.stdout, /^    order=\d+ (include|create) /m);
  assert.match(plain.stdout, /^dependencies$/m);
});

function capture() {
  const event = (sequence, execution_order, occurrence, action, fields) => ({
    format: 'pan-global-trace', version: 1, object: 'nested/é"\n', object_file: null,
    template: 'root', template_file: '/root/trace.pan', location: null,
    sequence, execution_order, occurrence, action, variable: 'v\u009b\n', ...fields
  });
  return { version: 1, object_glob: '*', variable_glob: 'v*', selected: true,
    complete: false, limits: { max_events: 10000, max_bytes: 8388608 }, dropped_events: 3,
    events: [
      event(1, 1, null, 'read', { access_path: [{ type: 'long', value: 1 }, { type: 'string', value: 'k' }], value: { type: 'double', value: 'Infinity' } }),
      event(2, 3, 0, 'assign', { conditional: false, final: false, old: { type: 'absent' }, new: { type: 'dict', value: [{ key: { type: 'string', value: 'key' }, value: { type: 'list', value: [{ type: 'string', value: 'x\u009b\n' }, { type: 'long', value: 123456789 }], truncated: true, reason: 'nodes', size: 5 } }] } }),
      event(3, 5, 0, 'overwrite', { conditional: false, final: true, old: { type: 'null' }, new: { type: 'undef' } }),
      event(4, 7, 0, 'skip_default', { conditional: true, final: false, existing: { type: 'boolean', value: true } }),
      event(5, 9, 0, 'read', { value: { type: 'string', value: 'returned to parent' } })
    ] };
}

test('merges captured variable events with occurrence activity and escapes nested controls', () => {
  const value = fixture(); value.profiles[0].global_trace = capture();
  value.profiles.push({ name: 'other', execution_order_version: 1, sites: [], occurrences: [] });
  const result = run([], JSON.stringify(value).replace('123456789', '9223372036854775807'));
  assert.equal(result.status, 0, result.stderr);
  const rows = result.stdout.split('\n').filter(line => line.startsWith('    order='));
  assert.deepEqual(rows.map(line => Number(line.match(/order=(\d+)/)[1])), [1,2,3,4,5,6,7,8,9]);
  assert.match(rows[0], /read.*occurrence=null.*access-path=/);
  assert.match(rows[2], /assign.*occurrence=0.*old=.*new=/);
  assert.match(rows[4], /overwrite.*occurrence=0/);
  assert.match(rows[6], /skip-default.*existing=/);
  assert.match(rows[8], /read.*occurrence=0.*returned to parent/);
  assert.match(result.stdout, /object-glob="\*".*variable-glob="v\*".*selected=true.*complete=false.*max-events=10000.*max-bytes=8388608.*dropped-events=3/);
  assert.match(result.stdout, /"reason":"nodes"/);
  assert.match(result.stdout, /"type":"double","value":"Infinity"/);
  assert.match(result.stdout, /"type":"long","value":9223372036854775807/);
  assert.match(result.stdout, /\\u009b\\n/);
  assert.doesNotMatch(result.stdout, /\u009b/);
  assert.match(result.stdout, /profile "other"\n  capture not-captured/);
});

test('converts compiler-generated global activity in plain and gzip form', (t) => {
  const input = process.env.DEPX_GLOBAL_INTEGRATION_FILE;
  if (!input) return t.skip('set DEPX_GLOBAL_INTEGRATION_FILE to a compiler-generated trace');
  const plain = run([input]); const compressed = run([`${input}.gz`]);
  assert.equal(plain.status, 0, plain.stderr); assert.equal(compressed.status, 0, compressed.stderr);
  assert.equal(compressed.stdout, plain.stdout);
  const rows = plain.stdout.split('\n').filter(line => line.startsWith('    order='));
  assert.ok(rows.some(line => / (include|create) /.test(line)));
  assert.ok(rows.some(line => / (read|assign|overwrite|skip-default) /.test(line)));
  const document = JSON.parse(fs.readFileSync(input, 'utf8'));
  const sections = plain.stdout.split(/^profile /m).slice(1);
  assert.equal(sections.length, document.profiles.length);
  document.profiles.forEach((profile, index) => {
    const actual = sections[index].split('\n').filter(line => line.startsWith('    order='))
      .map(line => line.match(/^    order=(\d+) (\S+)/).slice(1));
    const expected = [
      ...profile.occurrences.map(item => [item.execution_order, item.status === 'create' ? 'create' : 'include']),
      ...(profile.global_trace?.events ?? []).map(item => [item.execution_order, item.action.replace('_', '-')])
    ].sort((a, b) => a[0] - b[0]).map(([order, kind]) => [String(order), kind]);
    assert.deepEqual(actual, expected);
  });
});
