"use strict";

const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");
const vm = require("node:vm");

const html = fs.readFileSync(path.join(__dirname, "..", "depviewer.html"), "utf8");
vm.runInThisContext(html.match(/<script>([\s\S]*?)<\/script>/)[1]);
const { parseDepx, buildActivity, filterActivity } = globalThis.DepxViewerParser;

function documentWithActivity() {
  const event = (sequence, execution_order, occurrence, action, snapshots) => ({
    format: "pan-global-trace", version: 1, object: "p", object_file: null,
    template: "definition", template_file: null, location: null,
    sequence, execution_order, occurrence, action, variable: "alpha", ...snapshots,
  });
  return { format: "depx", version: 1, roots: [], dependencies: [], profiles: [{
    name: "p", execution_order_version: 1,
    sites: [{ caller: null, target: { name: "outer", source: null }, location: null },
      { caller: null, target: { name: "child", source: null }, location: null }],
    occurrences: [{ site: 0, parent: null, status: "executed", execution_order: 2 },
      { site: 1, parent: 0, status: "executed", execution_order: 4 },
      { site: 1, parent: 0, status: "executed", execution_order: 6 }],
    global_trace: { version: 1, object_glob: "*", variable_glob: "*", selected: true,
      complete: true, limits: { max_events: 10000, max_bytes: 8388608 }, dropped_events: 0,
      events: [event(1, 1, null, "read", { value: { type: "string", value: "argument" } }),
        event(2, 3, 0, "assign", { conditional: false, final: false, old: { type: "string", value: "before" }, new: { type: "dict", value: [{ key: { type: "string", value: "needle-key" }, value: { type: "list", value: [{ type: "string", value: "nested-value" }] } }] } }),
        event(3, 5, 1, "skip_default", { conditional: true, final: false, existing: { type: "string", value: "retained" } })] },
  }] };
}

test("activity merges entries and variable operations by their shared order", () => {
  const profile = parseDepx(JSON.stringify(documentWithActivity())).profiles.get("p");
  const activity = buildActivity(profile);
  assert.deepEqual(activity.map(row => row.executionOrder), [1, 2, 3, 4, 5, 6]);
  assert.deepEqual(activity.map(row => row.kind), ["variable", "occurrence", "variable", "occurrence", "variable", "occurrence"]);
  assert.equal(activity[0].event.occurrence, null);
  assert.equal(activity[4].event.occurrence, 1);
  assert.equal(activity[5].occurrence.index, 2);
});

test("one search matches includes, variable names and every nested snapshot without inserting ancestors", () => {
  const profile = parseDepx(JSON.stringify(documentWithActivity())).profiles.get("p");
  const activity = buildActivity(profile);
  for (const query of ["alpha", "before", "needle-key", "nested-value", "retained", "argument"]) {
    assert.ok(filterActivity(activity, query).length, query);
  }
  assert.deepEqual(filterActivity(activity, "nested-value").map(row => row.executionOrder), [3]);
  assert.deepEqual(filterActivity(activity, "child").map(row => row.executionOrder), [4, 6]);
});

test("include-only profiles retain chronological entries", () => {
  const input = documentWithActivity(); delete input.profiles[0].global_trace;
  const profile = parseDepx(JSON.stringify(input)).profiles.get("p");
  assert.deepEqual(buildActivity(profile).map(row => row.executionOrder), [2, 4, 6]);
});

test("shared ordering rejects duplicates and invalid orders", () => {
  for (const order of [0, -1, 2, Number.MAX_SAFE_INTEGER + 1]) {
    const input = documentWithActivity(); input.profiles[0].global_trace.events[0].execution_order = order;
    assert.throws(() => parseDepx(JSON.stringify(input)), /execution.order/i);
  }
});
