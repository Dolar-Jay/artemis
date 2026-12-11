#!/usr/bin/env python3
"""Inventory guard only. Does NOT validate Android behavior or performance."""

from __future__ import annotations

import argparse
import ast
from collections import Counter
import json
from pathlib import Path

APP = Path(__file__).resolve().parents[1]
ROOT = APP.parents[1]
CATEGORIES = {
    "REQUIRED_ACTIONS",
    "OPTIONAL_ACTIONS",
    "INTERNAL_ACTIONS",
    "BACKEND_INDEPENDENT_TOOLS",
}
STATUSES = {"missing", "partial", "blocked", "verified"}


def source_inventory(root: Path = ROOT) -> tuple[dict[str, str], set[str]]:
    """Read literal declarations; never import SDKs or initialize a device/model."""
    source = ast.parse((root / "artemis/mcp/action_manifest.py").read_text())
    tools = {}
    found = set()
    for node in source.body:
        if not isinstance(node, ast.AnnAssign) or not isinstance(node.target, ast.Name):
            continue
        if node.target.id not in CATEGORIES:
            continue
        found.add(node.target.id)
        if not isinstance(node.value, ast.Call) or len(node.value.args) != 1:
            raise ValueError(f"Review changed manifest declaration: {node.target.id}")
        for name in ast.literal_eval(node.value.args[0]):
            if name in tools:
                raise ValueError(f"Duplicate canonical tool: {name}")
            tools[name] = node.target.id
    if found != CATEGORIES:
        raise ValueError("Manifest categories changed: review the inventory guard.")
    agents = {
        path.name
        for path in (root / "artemis/agents").iterdir()
        if path.is_dir() and not path.name.startswith((".", "__"))
    }
    return tools, agents


def validate(data: dict, root: Path = ROOT, app: Path = APP) -> list[str]:
    errors = []
    tools, agents = source_inventory(root)
    for group, expected in (("canonical_tools", set(tools)), ("agents", agents)):
        actual = set(data.get(group, {}))
        if actual != expected:
            errors.append(
                f"{group}: missing={sorted(expected - actual)}, stale={sorted(actual - expected)}"
            )
    for name, item in data.get("canonical_tools", {}).items():
        if name in tools and item.get("category") != tools[name]:
            errors.append(f"{name}: source classification changed")
    for group in ("canonical_tools", "agents", "recommendations"):
        if not data.get(group):
            errors.append(f"{group}: empty inventory")
        for name, item in data.get(group, {}).items():
            label = f"{group}.{name}"
            status = item.get("status")
            if status not in STATUSES:
                errors.append(f"{label}: invalid status")
            if not item.get("note", "").strip():
                errors.append(f"{label}: explain coverage/gap")
            if status in {"partial", "verified"} and not item.get("implementation"):
                errors.append(f"{label}: implementation source required")
            if status == "verified" and not item.get("evidence"):
                errors.append(f"{label}: verification evidence required")
            for field in ("implementation", "evidence"):
                for relative in item.get(field, []):
                    path = (app / relative).resolve()
                    if not path.is_relative_to(root.resolve()) or not path.is_file():
                        errors.append(
                            f"{label}: missing or out-of-repository {field} file {relative}"
                        )
    if data.get("claim") != "not_parity":
        errors.append(
            "Parity claims need a separately reviewed behavioral/performance release gate."
        )
    return errors


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--require-parity", action="store_true", help="Fail on every unverified inventory entry."
    )
    args = parser.parse_args()
    data = json.loads((APP / "parity.json").read_text())
    errors = validate(data)
    counts = Counter()
    for group in ("canonical_tools", "agents", "recommendations"):
        for name, item in data[group].items():
            counts[item["status"]] += 1
            if args.require_parity and item["status"] != "verified":
                errors.append(f"Unverified: {group}.{name} ({item['status']})")
    for error in errors:
        print(f"ERROR: {error}")
    print(f"Inventory status: {dict(sorted(counts.items()))}")
    print(
        "Inventory coverage is not Android build, behavioral, security, or performance verification."
    )
    return 1 if errors else 0


if __name__ == "__main__":
    raise SystemExit(main())
