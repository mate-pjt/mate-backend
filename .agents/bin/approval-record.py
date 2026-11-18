#!/usr/bin/env python3
"""Validate local decision provenance; this does not authenticate user permission."""
import argparse
import datetime
import hashlib
import json
from pathlib import Path
import sys


TARGETS = {"plan", "strategy", "step", "matrix", "review-fixes", "commit"}


def validate(record, track, workflow, target, label):
    if not isinstance(record, dict):
        raise ValueError("approval record must be an object")
    for key in ("actor", "owner_scope_ref", "scope", "non_goals", "source_ref", "reason", "validation"):
        if not isinstance(record.get(key), str) or not record[key].strip():
            raise ValueError("approval record requires " + key)
    for key, expected in dict(track=track, workflow=workflow, target=target, label=label).items():
        if not expected or record.get(key) != expected:
            raise ValueError("approval record does not match current " + key)
    if target not in TARGETS:
        raise ValueError("only internal workflow decisions can be recorded")
    authority = record.get("authority")
    if authority not in ("owner", "delegated-mandu"):
        raise ValueError("authority must be owner or delegated-mandu")
    if authority == "delegated-mandu":
        if record["actor"] != "mandu":
            raise ValueError("delegated decision actor must be mandu")
        if not isinstance(record.get("delegation_ref"), str) or not record["delegation_ref"].strip():
            raise ValueError("delegation_ref is required")
        targets = record.get("delegated_targets")
        if not isinstance(targets, list) or not targets or any(not isinstance(x, str) or x not in TARGETS for x in targets):
            raise ValueError("delegated_targets must contain only internal workflow targets")
        if target not in targets:
            raise ValueError("this internal decision is not explicitly delegated")
    return record


def encoded(record):
    return json.dumps(record, sort_keys=True, ensure_ascii=False, separators=(",", ":")).encode()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("record", "verify"))
    parser.add_argument("--file")
    parser.add_argument("--audit", required=True)
    parser.add_argument("--sha")
    parser.add_argument("--plan", required=True)
    for key in ("track", "workflow", "target", "label"):
        parser.add_argument("--" + key, required=True)
    args = parser.parse_args()
    context = (args.track, args.workflow, args.target, args.label)
    audit = Path(args.audit)
    plan_sha256 = hashlib.sha256(Path(args.plan).read_bytes()).hexdigest()
    if args.command == "record":
        if not args.file:
            raise ValueError("provide --record JSON evidence; no approval is inferred")
        record = validate(json.loads(Path(args.file).read_text()), *context)
        record["plan_sha256"] = plan_sha256
        record["decision_actor"] = "owner" if record["authority"] == "owner" else "mandu"
        record["recorded_at"] = datetime.datetime.now(datetime.timezone.utc).isoformat()
        raw = encoded(record)
        digest = hashlib.sha256(raw).hexdigest()
        with audit.open("ab") as stream:
            stream.write(raw + b"\n")
        print(digest)
    else:
        if not args.sha or len(args.sha) != 64:
            raise ValueError("approval has no recorded provenance; do not rewrite historical approvals")
        for line in audit.read_bytes().splitlines():
            if hashlib.sha256(line).hexdigest() == args.sha:
                record = validate(json.loads(line), *context)
                if record.get("plan_sha256") != plan_sha256:
                    raise ValueError("plan changed; record a new scoped decision before continuing")
                expected = "owner" if record["authority"] == "owner" else "mandu"
                if record.get("decision_actor") != expected or not record.get("recorded_at"):
                    raise ValueError("invalid decision attribution")
                return
        raise ValueError("approval provenance is missing or changed")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, TypeError) as exc:
        print("ERROR: " + str(exc), file=sys.stderr)
        sys.exit(1)
