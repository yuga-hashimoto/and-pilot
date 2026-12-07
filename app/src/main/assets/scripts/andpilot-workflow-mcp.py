#!/usr/bin/env python3
"""
Minimal stdio JSON-RPC 2.0 MCP server for AndPilot workflow validation and schedule suggestions.
Exposes tools:
  - validate_workflow: validates AutomationWorkflow JSON structure and flags risky/blocked steps.
  - suggest_schedule: converts natural cadence hints into a WorkflowTrigger JSON object.
"""

import json
import sys
from typing import Any, Dict, List

VALID_ACTIONS = {
    "OPEN_APP",
    "TAP_NODE",
    "TAP_COORDINATES",
    "INPUT_TEXT",
    "SCROLL",
    "WAIT",
    "PRESS_BACK",
    "PRESS_HOME",
    "OPEN_URL",
}

SENSITIVE_PACKAGE_KEYWORDS = (
    "bank",
    "pay",
    "wallet",
    "crypto",
    "1password",
    "bitwarden",
    "keepass",
    "authenticator",
    "authy",
)


def validate_workflow(workflow_json: str) -> Dict[str, Any]:
    errors: List[str] = []
    warnings: List[str] = []

    try:
        data = json.loads(workflow_json)
    except Exception as exc:
        return {"valid": False, "errors": [f"Invalid JSON: {exc}"], "warnings": []}

    if not isinstance(data, dict):
        return {"valid": False, "errors": ["Root must be a JSON object"], "warnings": []}

    for required in ("id", "name", "steps"):
        if not data.get(required):
            errors.append(f"Missing required field: {required}")

    steps = data.get("steps")
    if not isinstance(steps, list) or len(steps) == 0:
        errors.append("steps must be a non-empty list")
        steps = []

    for idx, step in enumerate(steps):
        if not isinstance(step, dict):
            errors.append(f"step[{idx}] must be an object")
            continue
        action = step.get("action")
        if action not in VALID_ACTIONS:
            errors.append(f"step[{idx}] has invalid action: {action}")
        pkg = (step.get("packageName") or "").lower()
        if pkg and any(k in pkg for k in SENSITIVE_PACKAGE_KEYWORDS):
            errors.append(f"step[{idx}] targets a sensitive/financial package: {pkg}")
        if action == "OPEN_APP" and not pkg:
            errors.append(f"step[{idx}] OPEN_APP requires packageName")
        if action == "OPEN_URL" and not step.get("inputText"):
            errors.append(f"step[{idx}] OPEN_URL requires inputText URL")
        if action == "INPUT_TEXT" and not step.get("inputText"):
            warnings.append(f"step[{idx}] INPUT_TEXT has empty inputText")
        risk = step.get("risk", "LOW")
        if risk in ("SEND", "DELETE", "SECURITY", "MONEY"):
            warnings.append(f"step[{idx}] has elevated risk ({risk}); explicit user approval required")

    return {
        "valid": len(errors) == 0,
        "stepCount": len(steps),
        "errors": errors,
        "warnings": warnings,
    }


def suggest_schedule(
    cadence: str = "manual",
    hour_of_day: int = 9,
    minute: int = 0,
    interval_minutes: int = 60,
    days_of_week: List[int] = None,
) -> Dict[str, Any]:
    normalized = (cadence or "manual").strip().lower()
    if normalized == "daily":
        return {
            "type": "DAILY",
            "hourOfDay": max(0, min(23, int(hour_of_day))),
            "minute": max(0, min(59, int(minute))),
            "intervalMinutes": None,
            "daysOfWeek": days_of_week or [],
        }
    if normalized == "interval":
        return {
            "type": "INTERVAL",
            "intervalMinutes": max(15, int(interval_minutes)),
            "hourOfDay": None,
            "minute": None,
            "daysOfWeek": [],
        }
    return {
        "type": "MANUAL",
        "intervalMinutes": None,
        "hourOfDay": None,
        "minute": None,
        "daysOfWeek": [],
    }


TOOLS = [
    {
        "name": "validate_workflow",
        "description": "Validate an AndPilot AutomationWorkflow JSON string for schema correctness and sensitive-app safety.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "workflow_json": {"type": "string", "description": "Raw JSON string of the workflow"}
            },
            "required": ["workflow_json"],
        },
    },
    {
        "name": "suggest_schedule",
        "description": "Generate a valid AndPilot WorkflowTrigger JSON object from cadence parameters.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "cadence": {"type": "string", "enum": ["manual", "daily", "interval"]},
                "hour_of_day": {"type": "integer"},
                "minute": {"type": "integer"},
                "interval_minutes": {"type": "integer"},
                "days_of_week": {"type": "array", "items": {"type": "integer"}},
            },
            "required": ["cadence"],
        },
    },
]


def handle_request(req: Dict[str, Any]) -> Dict[str, Any]:
    req_id = req.get("id")
    method = req.get("method")
    params = req.get("params") or {}

    if method == "initialize":
        return {
            "jsonrpc": "2.0",
            "id": req_id,
            "result": {
                "protocolVersion": "2024-11-05",
                "capabilities": {"tools": {}},
                "serverInfo": {"name": "andpilot-workflow", "version": "1.0.0"},
            },
        }
    if method == "tools/list":
        return {"jsonrpc": "2.0", "id": req_id, "result": {"tools": TOOLS}}
    if method == "tools/call":
        name = params.get("name")
        args = params.get("arguments") or {}
        if name == "validate_workflow":
            res = validate_workflow(args.get("workflow_json", ""))
        elif name == "suggest_schedule":
            res = suggest_schedule(
                cadence=args.get("cadence", "manual"),
                hour_of_day=args.get("hour_of_day", 9),
                minute=args.get("minute", 0),
                interval_minutes=args.get("interval_minutes", 60),
                days_of_week=args.get("days_of_week"),
            )
        else:
            return {
                "jsonrpc": "2.0",
                "id": req_id,
                "error": {"code": -32601, "message": f"Unknown tool: {name}"},
            }
        return {
            "jsonrpc": "2.0",
            "id": req_id,
            "result": {
                "content": [{"type": "text", "text": json.dumps(res, ensure_ascii=False, indent=2)}]
            },
        }

    return {"jsonrpc": "2.0", "id": req_id, "result": {}}


def main() -> None:
    for line in sys.stdin:
        line = line.strip()
        if not line:
            continue
        try:
            req = json.loads(line)
        except Exception:
            continue
        if "id" not in req:
            continue
        resp = handle_request(req)
        sys.stdout.write(json.dumps(resp, ensure_ascii=False) + "\n")
        sys.stdout.flush()


if __name__ == "__main__":
    main()
