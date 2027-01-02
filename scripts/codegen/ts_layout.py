#!/usr/bin/env python3
"""Formatter-stable layout helpers for generated TypeScript contracts.

The checked-in .generated.ts contracts are also enforced by `bun fmt --check`
and the `bun lint` "bun/format" rule (see frontend/webui/bunfig.toml). To keep
the byte-for-byte codegen checks and the formatter rules agreeing on one
canonical byte sequence, the generators emit output that already is the
formatter's canonical form: single-preferred quotes, no statement semicolons,
and unions that either fit inline, move to a packed continuation line, or
split into leading-pipe members. Keep LINE_WIDTH in sync with the formatter
(bun default: 80). If a future schema shape outgrows this emulation, the
webui CI leg (.github/workflows/webui-ci.yml, the replacement for the
retired GitLab webui:check job) fails loudly and the generator must be
extended.
"""

from __future__ import annotations

import json

LINE_WIDTH = 80


def ts_string_literal(value: object) -> str:
    raw = json.dumps(value, ensure_ascii=False)
    inner = raw[1:-1]
    if "'" not in inner:
        return "'" + inner.replace('\\"', '"') + "'"
    return raw


def _union_members(type_text: str) -> list[str] | None:
    if " | " not in type_text:
        return None
    members = type_text.split(" | ")
    if any((" | " in member) or ("{" in member) for member in members):
        return None
    return members


def render_assignment(prefix: str, type_text: str) -> str:
    members = _union_members(type_text)
    if members is None:
        return f"{prefix} {type_text}"
    inline = f"{prefix} {' | '.join(members)}"
    if len(inline) <= LINE_WIDTH:
        return inline
    packed = "  " + " | ".join(members)
    if len(packed) <= LINE_WIDTH:
        return f"{prefix}\n{packed}"
    return prefix + "".join(f"\n  | {member}" for member in members)


def render_property(prefix: str, type_text: str, indent: int = 2) -> list[str]:
    inline = f"{prefix} {type_text}"
    members = _union_members(type_text)
    if members is None or len(inline) <= LINE_WIDTH:
        return [inline]
    cont = " " * (indent + 2)
    packed = cont + " | ".join(members)
    if len(packed) <= LINE_WIDTH:
        return [prefix, packed]
    return [prefix] + [f"{cont}| {member}" for member in members]
