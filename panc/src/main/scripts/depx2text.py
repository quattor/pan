#!/usr/bin/env python3
"""Render chronological include/create and captured global-variable Activity from DEPX JSON."""

from __future__ import annotations

import argparse
import gzip
import json
import math
import re
import sys
import unicodedata
import zlib
from pathlib import Path
from urllib.parse import quote, urlsplit


def _object(value: object, label: str) -> dict:
    if not isinstance(value, dict):
        raise ValueError(f"{label} must be an object")
    return value


def _string(value: object, label: str, *, empty: bool = False) -> str:
    if not isinstance(value, str) or (not empty and not value):
        raise ValueError(f"{label} must be a string")
    return value


def _index(value: object, label: str) -> int:
    if type(value) is not int or not 0 <= value <= 9007199254740991:
        raise ValueError(f"{label} must be a non-negative integer")
    return value


def _array(value: object, label: str) -> list:
    if not isinstance(value, list):
        raise ValueError(f"{label} must be an array")
    return value


def _quoted(value: str | None) -> str:
    if value is None:
        return "null"
    escapes = {"\\": "\\\\", '"': '\\"', "\n": "\\n", "\r": "\\r", "\t": "\\t"}
    parts = ['"']
    for character in value:
        if character in escapes:
            parts.append(escapes[character])
        elif unicodedata.category(character) in ("Cc", "Cf", "Cs", "Zl", "Zp"):
            code = ord(character)
            parts.append(f"\\u{code:04x}" if code <= 0xffff else f"\\U{code:08x}")
        else:
            parts.append(character)
    parts.append('"')
    return "".join(parts)


def _source(value: object, roots: list) -> str | None:
    if value is None:
        return None
    source = _object(value, "source")
    name = _string(source.get("name"), "source name")
    kind = _string(source.get("type"), "source type")
    if "location" not in source:
        raise ValueError("missing source location")
    location = source["location"]
    if location is None:
        return f"{name} ({kind})"
    location = _object(location, "source location")
    if set(location) == {"root", "path"}:
        root = _index(location["root"], "source root")
        if root >= len(roots):
            raise ValueError("source refers to missing root")
        relative = _string(location["path"], "source path", empty=True)
        if "\\" in relative or relative.startswith("/") or any(part in (".", "..") for part in relative.split("/")):
            raise ValueError("source path must be relative without traversal")
        suffix = quote(relative, safe="/:@&=+$,;!~*'()-._")
        path = f"//{root}//{suffix}" if len(roots) != 1 else f"//{suffix}"
    elif set(location) == {"uri"}:
        path = _string(location["uri"], "source URI")
        try:
            uri = urlsplit(path)
        except ValueError as error:
            raise ValueError("invalid file URI") from error
        if uri.scheme.lower() != "file" or not re.match(r"(?i)^file:/", path) or not uri.path.startswith("/") or re.search(r"%(?![0-9a-fA-F]{2})", path):
            raise ValueError("source URI must be an absolute file URI")
    else:
        raise ValueError("source location must contain root and path or URI")
    return f"{name} {kind} {path}"


def _location(value: object) -> str:
    if value is None:
        return "null"
    location = _object(value, "site location")
    numbers = [_index(location.get(key), key) for key in ("begin_line", "begin_column", "end_line", "end_column")]
    begin_line, begin_column, end_line, end_column = numbers
    if begin_line < 1 or end_line < 1 or (end_line, end_column) < (begin_line, begin_column):
        raise ValueError("invalid site location range")
    return f"{begin_line}:{begin_column}-{end_line}:{end_column}"


def _value(value: object) -> None:
    """Validate a compiler typed snapshot without changing its representation."""
    value = _object(value, "typed value")
    kind = value.get("type")
    if kind not in ("absent", "null", "undef", "string", "long", "double", "boolean", "list", "dict", "unsupported"):
        raise ValueError("unknown typed value")
    truncated = "truncated" in value
    reason = value.get("reason")
    if truncated:
        if value["truncated"] is not True or kind not in ("string", "list", "dict") or reason not in ("string", "cycle", "depth", "nodes") or (kind == "string") != (reason == "string"):
            raise ValueError("invalid value truncation")
        _index(value.get("size"), "value size")
    elif "reason" in value or "size" in value:
        raise ValueError("invalid value truncation metadata")
    item = value.get("value")
    if kind == "string":
        _string(item, "string value", empty=True)
    elif kind == "long":
        if type(item) is not int or not -(2**63) <= item < 2**63:
            raise ValueError("invalid long value")
    elif kind == "double":
        try:
            finite = type(item) in (int, float) and math.isfinite(item)
        except OverflowError:
            finite = False
        if not (finite or item in ("NaN", "Infinity", "-Infinity")):
            raise ValueError("invalid double value")
    elif kind == "boolean":
        if type(item) is not bool:
            raise ValueError("invalid boolean value")
    elif kind in ("list", "dict"):
        if "value" not in value and truncated and reason in ("cycle", "depth"):
            return
        if reason in ("cycle", "depth"):
            raise ValueError("invalid collection value")
        for child in _array(item, "collection value"):
            if kind == "dict":
                child = _object(child, "dictionary item")
                key = _object(child.get("key"), "dictionary key")
                if key.get("type") != "string":
                    raise ValueError("invalid dictionary key")
                _value(key)
                _value(child.get("value"))
            else:
                _value(child)
    elif kind == "unsupported":
        _string(value.get("class"), "unsupported class")
        if "value" in value:
            raise ValueError("unexpected value")
    elif "value" in value:
        raise ValueError("unexpected sentinel value")


def _snapshot(value: object) -> str:
    _value(value)
    return json.dumps(value, ensure_ascii=True, separators=(",", ":"), allow_nan=False)


def _capture(value: object, name: str, occurrences: list, orders: set) -> tuple[str, list]:
    trace = _object(value, "global trace")
    if type(trace.get("version")) is not int or trace["version"] != 1:
        raise ValueError("unsupported global trace version")
    object_glob = _string(trace.get("object_glob"), "object glob")
    variable_glob = _string(trace.get("variable_glob"), "variable glob")
    selected, complete = trace.get("selected"), trace.get("complete")
    if type(selected) is not bool or type(complete) is not bool:
        raise ValueError("invalid capture state")
    limits = _object(trace.get("limits"), "capture limits")
    max_events = _index(limits.get("max_events"), "max events")
    max_bytes = _index(limits.get("max_bytes"), "max bytes")
    dropped = _index(trace.get("dropped_events"), "dropped events")
    events = _array(trace.get("events"), "events")
    if len(events) > max_events or complete != (dropped == 0) or (not selected and (not complete or events)):
        raise ValueError("contradictory capture state")
    capture = (f"  capture object-glob={_quoted(object_glob)} variable-glob={_quoted(variable_glob)}"
               f" selected={str(selected).lower()} complete={str(complete).lower()}"
               f" max-events={max_events} max-bytes={max_bytes} dropped-events={dropped} retained-events={len(events)}")
    rows = []
    previous_sequence = previous_order = 0
    for event in events:
        event = _object(event, "event")
        if event.get("format") != "pan-global-trace" or type(event.get("version")) is not int or event["version"] != 1 or event.get("object") != name:
            raise ValueError("invalid event envelope")
        sequence = _index(event.get("sequence"), "event sequence")
        order = _order(event.get("execution_order"), orders)
        if sequence <= previous_sequence or order <= previous_order:
            raise ValueError("event sequence and execution order must increase")
        previous_sequence, previous_order = sequence, order
        if "occurrence" not in event:
            raise ValueError("missing event occurrence")
        occurrence = event["occurrence"]
        if occurrence is not None:
            occurrence = _index(occurrence, "event occurrence")
            if occurrence >= len(occurrences) or occurrences[occurrence]["status"].startswith("skipped") or order <= occurrences[occurrence]["execution_order"]:
                raise ValueError("invalid event occurrence reference or execution order")
        variable = _string(event.get("variable"), "event variable")
        for key in ("object_file", "template", "template_file"):
            if key not in event:
                raise ValueError(f"missing event {key}")
            if event[key] is not None:
                _string(event[key], f"event {key}", empty=True)
        if "location" not in event:
            raise ValueError("missing event location")
        location = _location(event["location"])
        action = event.get("action")
        if action not in ("read", "assign", "overwrite", "skip_default"):
            raise ValueError("invalid event action")
        detail = ""
        if action == "read":
            if "access_path" in event:
                path = _array(event["access_path"], "access path")
                if not path:
                    raise ValueError("empty access path")
                for part in path:
                    _value(part)
                    if part["type"] not in ("string", "long"):
                        raise ValueError("invalid access path component")
                detail += f" access-path={json.dumps(path, ensure_ascii=True, separators=(',', ':'))}"
            detail += f" value={_snapshot(event.get('value'))}"
        else:
            conditional, final = event.get("conditional"), event.get("final")
            if type(conditional) is not bool or type(final) is not bool:
                raise ValueError("invalid assignment flags")
            detail += f" conditional={str(conditional).lower()} final={str(final).lower()}"
            for key in (("existing",) if action == "skip_default" else ("old", "new")):
                detail += f" {key}={_snapshot(event.get(key))}"
        occurrence_text = "null" if occurrence is None else str(occurrence)
        rows.append((order, f"    order={order} {action.replace('_', '-')} occurrence={occurrence_text}"
                     f" sequence={sequence} variable={_quoted(variable)} template={_quoted(event['template'])}"
                     f" template-file={_quoted(event['template_file'])} object-file={_quoted(event['object_file'])}"
                     f" location={location}{detail}"))
    return capture, rows


def _order(value: object, orders: set) -> int:
    order = _index(value, "execution order")
    if order == 0 or order in orders:
        raise ValueError("invalid or duplicate execution order")
    orders.add(order)
    return order


def render_depx(document: object) -> str:
    """Validate schema 1 and return the corresponding version 3 text trace."""
    document = _object(document, "document")
    if document.get("format") != "depx" or type(document.get("version")) is not int or document["version"] != 1:
        raise ValueError("expected depx schema version 1")
    roots = _array(document.get("roots"), "roots")
    for root in roots:
        _string(root, "root")
        if not re.match(r"^(?:/|[A-Za-z]:[\\/])", root):
            raise ValueError("root must be an absolute path")
    profiles = _array(document.get("profiles"), "profiles")
    dependencies = _array(document.get("dependencies"), "dependencies")
    if not profiles:
        raise ValueError("document contains no profiles")
    lines = ["depx 3"] + [f"root {i} {_quoted(root)}" for i, root in enumerate(roots)]
    names = set()
    for profile in profiles:
        profile = _object(profile, "profile")
        name = _string(profile.get("name"), "profile name")
        if name in names:
            raise ValueError("duplicate profile name")
        names.add(name)
        if type(profile.get("execution_order_version")) is not int or profile["execution_order_version"] != 1:
            raise ValueError("expected execution order version 1")
        lines.append(f"profile {_quoted(name)}")
        sites = []
        for index, site in enumerate(_array(profile.get("sites"), "sites")):
            site = _object(site, "site")
            fields = []
            for key in ("caller", "target"):
                if key not in site:
                    raise ValueError(f"missing site {key}")
                template = site[key]
                if template is None:
                    fields.append((None, None))
                else:
                    template = _object(template, key)
                    template_name = _string(template.get("name"), f"{key} name")
                    if "source" not in template:
                        raise ValueError(f"missing {key} source")
                    fields.append((template_name, _source(template["source"], roots)))
            if "location" not in site:
                raise ValueError("missing site location")
            location = _location(site["location"])
            (caller, caller_path), (target, target_path) = fields
            site_names = f" caller={_quoted(caller)} target={_quoted(target)}"
            sites.append((site_names, location))
            lines.append(f"  site {index}{site_names} caller-path={_quoted(caller_path)} target-path={_quoted(target_path)} location={location}")
        rows = []
        orders = set()
        previous_order = 0
        occurrences = _array(profile.get("occurrences"), "occurrences")
        depths = []
        statuses = []
        active = []
        positions = {}
        for index, occurrence in enumerate(occurrences):
            occurrence = _object(occurrence, "occurrence")
            order = _order(occurrence.get("execution_order"), orders)
            if order <= previous_order:
                raise ValueError("occurrence execution order must increase")
            previous_order = order
            site = _index(occurrence.get("site"), "occurrence site")
            if site >= len(sites):
                raise ValueError("occurrence refers to unknown site")
            if "parent" not in occurrence:
                raise ValueError("missing occurrence parent")
            parent = occurrence["parent"]
            if parent is None:
                active.clear()
                positions.clear()
                depth = 0
            else:
                parent = _index(parent, "occurrence parent")
                if parent >= index or parent not in positions:
                    raise ValueError("occurrence parent must be an earlier active ancestor")
                if statuses[parent] in ("skipped_unique", "skipped_declaration"):
                    raise ValueError("skipped occurrence cannot have children")
                while len(active) > positions[parent] + 1:
                    del positions[active.pop()]
                depth = depths[parent] + 1
            status = occurrence.get("status")
            if status not in ("executed", "skipped_unique", "skipped_declaration", "create"):
                raise ValueError("unknown occurrence status")
            depths.append(depth)
            statuses.append(status)
            positions[index] = len(active)
            active.append(index)
            site_names, location = sites[site]
            kind = "create" if status == "create" else "include"
            parent_text = "null" if parent is None else str(parent)
            rows.append((order, f"    order={order} {kind} {index} parent={parent_text} site={site}{site_names} location={location} status={status.replace('_', '-')}"))
        if "global_trace" in profile:
            capture, event_rows = _capture(profile["global_trace"], name, occurrences, orders)
            lines.append(capture)
            rows.extend(event_rows)
        else:
            lines.append("  capture not-captured")
        lines.append("  activity")
        lines.extend(row for _, row in sorted(rows))
    lines.append("dependencies")
    for dependency in dependencies:
        source = _source(dependency, roots)
        if source is None:
            raise ValueError("dependency must be a source")
        lines.append(f"  file {_quoted(source)}")
    return "\n".join(lines) + "\n"


def main() -> int:
    """Read, validate and render before opening an output file."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input", nargs="?", default="-", help="input DEPX file, or - for stdin")
    parser.add_argument("-o", "--output", default="-", help="output file, or - for stdout")
    args = parser.parse_args()
    try:
        if args.input == "-":
            data = sys.stdin.buffer.read()
        else:
            data = Path(args.input).read_bytes()
            if args.input.endswith(".gz"):
                data = gzip.decompress(data)
        document = json.loads(data.decode("utf-8-sig"), parse_constant=lambda value: (_ for _ in ()).throw(ValueError("invalid JSON constant")))
        text = render_depx(document)
        output = text.encode("utf-8")
        if args.output == "-":
            sys.stdout.buffer.write(output)
        elif args.output.endswith(".gz"):
            Path(args.output).write_bytes(gzip.compress(output))
        else:
            Path(args.output).write_bytes(output)
        return 0
    except (ValueError, OSError, EOFError, UnicodeError, RecursionError, zlib.error) as error:
        print(f"depx2text: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
