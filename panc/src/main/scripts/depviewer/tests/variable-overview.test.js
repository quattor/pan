"use strict";

const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");
const vm = require("node:vm");

function viewer() {
  const elements = new Map(); let document;
  class Element {
    constructor(tag = "") { this.tag = tag; this.children = []; this.listeners = {}; this.attributes = {}; this.style = {}; this.dataset = {}; this.value = ""; this.hidden = true; this.selectedIndex = -1; this.classList = { toggle() {} }; }
    get options() { return this.children; }
    get lastChild() { return this.children.at(-1); }
    get textContent() { return this.text || this.children.map(child => child.textContent).join(""); }
    set textContent(value) { this.text = String(value); this.children = []; }
    append(...children) { for (const child of children) child.tag === "fragment" ? this.children.push(...child.children) : this.children.push(child); }
    replaceChildren(...children) { this.text = ""; this.children = children; this.selectedIndex = -1; }
    setAttribute(name, value) { this.attributes[name] = value; }
    addEventListener(name, handler) { (this.listeners[name] ||= []).push(handler); }
    focus() { document.activeElement = this; }
    scrollIntoView() {}
    contains(element) { return element === this || this.children.includes(element); }
    fire(name, properties = {}) { return Promise.all((this.listeners[name] || []).map(handler => handler({ target: this, currentTarget: this, preventDefault() {}, stopPropagation() {}, ...properties }))); }
  }
  document = { getElementById(id) { if (!elements.has(id)) elements.set(id, new Element()); return elements.get(id); }, createElement: tag => new Element(tag), createDocumentFragment: () => new Element("fragment"), addEventListener() {} };
  const html = fs.readFileSync(path.join(__dirname, "..", "depviewer.html"), "utf8");
  vm.runInNewContext(html.match(/<script>([\s\S]*?)<\/script>/)[1], { document, window: { location: { protocol: "file:" } }, TextDecoder, Uint8Array, Blob, DecompressionStream, URL });
  const element = id => document.getElementById(id);
  const load = async profiles => { const bytes = Buffer.from(JSON.stringify({ format: "depx", version: 1, roots: [], dependencies: [], profiles })); element("file-input").files = [{ name: "trace.depx", size: bytes.length, arrayBuffer: async () => bytes }]; await element("file-input").fire("change"); };
  return { element, load, document, html };
}

function profile(events = []) {
  events = events.map((item, index) => ({ ...item, execution_order: index + 1 }));
  return { name: "p", execution_order_version: 1, sites: [], occurrences: [], global_trace: { version: 1, object_glob: "*", variable_glob: "*", selected: true, complete: true, limits: { max_events: 10000, max_bytes: 8388608 }, dropped_events: 0, events } };
}
function event(sequence, variable = "<img>") { return { format: "pan-global-trace", version: 1, sequence, object: "p", object_file: null, template: "<source>", template_file: null, location: null, occurrence: null, action: "read", variable, value: { type: "string", value: "<script>" } }; }

test("unified activity displays matching variable events without a separate variables workspace", async () => {
  const { element, load, html } = viewer();
  const p = profile([{ ...event(1), execution_order: 1 }]);
  p.execution_order_version = 1;
  await load([p]);
  assert.doesNotMatch(html, /id="variables-heading"/);
  assert.match(element("tree").textContent, /<img>/);
  element("search-input").value = "<script>";
  await element("search-input").fire("input");
  assert.match(element("tree").textContent, /<img>/);
  assert.doesNotMatch(html, /innerHTML\s*=/);
});

test("activity exposes literal names, root details and safe values", async () => {
  const { element, load, html } = viewer();
  await load([profile([event(1)])]);
  assert.match(element("variable-capture-status").textContent, /Showing recorded/);
  await element("tree").children[0].fire("click");
  assert.match(element("details").textContent, /Profile root/);
  assert.match(element("details").textContent, /<script>/);
  assert.doesNotMatch(html, /innerHTML\s*=/);
});

test("nested typed list and dictionary details preserve parent depth and key value siblings", async () => {
  const { element, load } = viewer();
  const nested = event(1, "nested");
  nested.value = { type: "list", value: [
    { type: "dict", value: [
      { key: { type: "string", value: "first" }, value: { type: "list", value: [
        { type: "string", value: "child" },
        { type: "dict", value: [{ key: { type: "string", value: "inner" }, value: { type: "long", value: 42 } }] },
      ] } },
      { key: { type: "string", value: "second" }, value: { type: "boolean", value: true } },
    ] },
    { type: "null" },
  ] };
  await load([profile([nested])]);
  await element("tree").children[0].fire("click");
  const definitions = element("details").children[1].children;
  const value = definitions[definitions.findIndex(child => child.tag === "dt" && child.textContent === "value") + 1];
  assert.equal(value.textContent, [
    "list",
    "  [0]: dict",
    '    [0] key: string: "first"',
    "    [0] value: list",
    '      [0]: string: "child"',
    "      [1]: dict",
    '        [0] key: string: "inner"',
    "        [0] value: long: 42",
    '    [1] key: string: "second"',
    "    [1] value: boolean: true",
    "  [1]: null",
  ].join("\n"));
});

test("search shows incomplete capture metadata and no matches", async () => {
  const { element, load } = viewer(); const p = profile([event(1)]); p.global_trace.complete = false; p.global_trace.dropped_events = 7;
  await load([p]); element("search-input").value = "missing"; await element("search-input").fire("input");
  assert.match(element("tree").textContent, /No activity matches/);
  assert.match(element("variable-capture-status").textContent, /Capture incomplete: 7/);
  assert.match(element("variable-capture-status").textContent, /8388608/);
});

test("capture states, truncated values and activity pagination remain visible", async () => {
  const { element, load } = viewer();
  const old = profile(); delete old.global_trace; await load([old]); assert.match(element("variable-capture-status").textContent, /not captured/);
  const filtered = profile(); filtered.global_trace.selected = false; await load([filtered]); assert.match(element("variable-capture-status").textContent, /excluded/);
  await load([profile()]); assert.match(element("variable-capture-status").textContent, /No matching variable activity/);
  const events = Array.from({ length: 501 }, (_, i) => event(i + 1, `var${i}`));
  events[0].value = { type: "string", value: "short", truncated: true, reason: "string", size: 100 };
  await load([profile(events)]); assert.equal(element("tree").children.length, 500);
  assert.match(element("details").textContent, /truncated: string, size 100/);
  await element("tree-next-page").fire("click"); assert.equal(element("tree").children.length, 1);
  assert.match(element("tree-page-label").textContent, /Rows 501–501 of 501/);
});

test("profile switch resets activity search and failed replacement preserves it", async () => {
  const { element, load } = viewer(); const first = profile([event(1, "v")]);
  const second = profile([event(1, "v")]); second.name = "second"; second.global_trace.events[0].object = "second";
  await load([first, second]); element("search-input").value = "v"; await element("search-input").fire("input");
  element("file-input").files = [{ name: "bad.depx", size: 1, arrayBuffer: async () => Buffer.from("{") }]; await element("file-input").fire("change");
  assert.equal(element("search-input").value, "v"); assert.match(element("details").textContent, /Profile root/);
  await element("profile-picker-toggle").fire("click"); element("profile-options").selectedIndex = 1; await element("profile-options").fire("click");
  assert.equal(element("profile-current").textContent, "second"); assert.equal(element("search-input").value, ""); assert.match(element("details").textContent, /Profile root/);
});

test("filtered variable event navigates to its exact repeated occurrence and clears search", async () => {
  const { element, load, document } = viewer();
  const p = profile([event(1, "unique-variable")]);
  p.sites = [{ caller: null, target: { name: "repeated", source: null }, location: null }];
  p.occurrences = Array.from({ length: 501 }, (_, i) => ({ site: 0, parent: null, status: "executed", execution_order: i + 1 }));
  p.global_trace.events[0].execution_order = 502; p.global_trace.events[0].occurrence = 500;
  await load([p]);
  element("search-input").value = "unique-variable"; await element("search-input").fire("input");
  await element("tree").children[0].fire("click");
  const button = element("details").children.find(child => child.id === "variable-show-occurrence");
  assert.ok(button, "variable details link to execution occurrence");
  await button.fire("click");
  assert.equal(element("search-input").value, "");
  assert.equal(document.activeElement.dataset.index, "500");
  assert.equal(document.activeElement.attributes["aria-selected"], "true");
  assert.match(element("details").textContent, /Occurrence 500/);
  assert.match(element("tree-page-label").textContent, /Rows 501–502/);
});

test("search selects a matching row and clears details when no activity matches", async () => {
  const { element, load } = viewer();
  const p = profile([event(1, "variable-match")]);
  p.sites = [{ caller: null, target: { name: "include-match", source: null }, location: null }];
  p.occurrences = [{ site: 0, parent: null, status: "executed", execution_order: 1 }];
  p.global_trace.events[0].execution_order = 2; p.global_trace.events[0].occurrence = 0;
  await load([p]);
  element("search-input").value = "variable-match"; await element("search-input").fire("input");
  assert.match(element("details").textContent, /variable-match/);
  assert.equal(element("tree").children[0].attributes["aria-selected"], "true");
  element("search-input").value = "no-such-entry"; await element("search-input").fire("input");
  assert.match(element("details").textContent, /Select an activity/);
  assert.doesNotMatch(element("details").textContent, /variable-match/);
});

test("keyboard navigation crosses a page boundary between mixed activity rows", async () => {
  const { element, load, document } = viewer();
  const p = profile([event(1, "boundary-variable")]);
  p.sites = [{ caller: null, target: { name: "repeat", source: null }, location: null }];
  p.occurrences = Array.from({ length: 500 }, (_, i) => ({ site: 0, parent: null, status: "executed", execution_order: i + 1 }));
  p.global_trace.events[0].execution_order = 501; p.global_trace.events[0].occurrence = 499;
  await load([p]);
  await element("tree").children[0].fire("keydown", { key: "End" });
  assert.equal(document.activeElement.dataset.index, "500");
  assert.match(element("details").textContent, /boundary-variable/);
  await document.activeElement.fire("keydown", { key: "ArrowUp" });
  assert.equal(document.activeElement.dataset.index, "499");
  assert.match(element("details").textContent, /Occurrence 499/);
  await document.activeElement.fire("keydown", { key: "ArrowDown" });
  assert.equal(document.activeElement.dataset.index, "500");
});

test("mixed activity badges preserve labels and distinguish every validated status and action", async () => {
  const { element, load } = viewer();
  const value = { type: "string", value: "value" };
  const actions = ["read", "assign", "overwrite", "skip_default"];
  const events = actions.map((action, i) => ({ ...event(i + 1, action), action, occurrence: i === 0 ? null : 0,
    ...(action === "read" ? {} : action === "skip_default" ? { conditional: true, final: false, existing: value } : { conditional: false, final: false, old: value, new: value }) }));
  const p = profile(events);
  p.sites = [{ caller: null, target: { name: "template", source: null }, location: null }];
  p.occurrences = ["executed", "skipped_unique", "skipped_declaration", "create", "executed", "create"].map((status, i) => ({ site: 0, parent: i > 0 && i < 5 ? 0 : null, status, execution_order: i + 1 }));
  p.global_trace.events.forEach((item, i) => { item.execution_order = i + 7; });
  await load([p]);
  const badges = element("tree").children.map(row => row.children[1].children[1]);
  const expected = [
    ["status-executed", "include · executed · #0"],
    ["status-skipped_unique", "include · skipped unique · #1"],
    ["status-skipped_declaration", "include · skipped declaration · #2"],
    ["status-create", "create · create · #3"],
    ["status-executed", "include · executed · #4"],
    ["status-create", "create · create · #5"],
    ["action-read", "Read"], ["action-assign", "Assigned"],
    ["action-overwrite", "Overwritten"], ["action-skip_default", "Skipped default"],
  ];
  assert.equal(badges.length, expected.length);
  expected.forEach(([className, label], i) => {
    assert.equal(badges[i].className, `badge ${className}`);
    assert.equal(badges[i].textContent, label);
  });
});

test("activity badge palettes use the approved status and action colors", () => {
  const { html } = viewer();
  const palettes = {
    "action-read": ["#e4f4ed", "#a5cdbb", "#174c38"],
    "action-assign": ["#e6f1db", "#b7cda3", "#344d20"],
    "action-overwrite": ["#e2efed", "#a3c8c3", "#15514d"],
    "action-skip_default": ["#fff2df", "#e5c78d", "#74440f"],
    "status-executed": ["#e3f1f6", "#a9cbd8", "#174b60"],
    "status-create": ["#ececf8", "#bfbfe0", "#39396d"],
    "status-skipped_unique": ["#fff2df", "#e5c78d", "#74440f"],
    "status-skipped_declaration": ["#fcebe2", "#dfbbaa", "#743e28"],
  };
  for (const [className, [background, border, color]] of Object.entries(palettes)) {
    const rule = html.match(new RegExp(`\\.badge\\.${className}\\s*\\{([^}]*)\\}`));
    assert.ok(rule, `missing palette for ${className}`);
    for (const [property, expected] of [["background", background], ["border-color", border], ["color", color]]) {
      assert.match(rule[1], new RegExp(`(?:^|;)\\s*${property}:\\s*${expected}\\s*;`), `${className} ${property}`);
    }
  }
});
