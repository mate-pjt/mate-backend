#!/usr/bin/env python3
"""Exercise approval decisions through the workflow CLI in isolated state."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[2]


class ApprovalTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="mate-approval-test-")
        self.addCleanup(self.temp.cleanup)
        self.folder = Path(self.temp.name)
        self.plan = self.folder / "plan.md"
        self.plan.write_text("linear_issue: MAT-901\nactive_track: MAT-901-test\nstatus: approved\nreadiness: ready\n")
        self.record = self.folder / "record.json"
        self.state = self.folder / "state"
        self.env = dict(os.environ, MATE_IMPLEMENTATION_PLAN_FILE=str(self.plan), MATE_WORKFLOW_STATE_DIR=str(self.state), MATE_WORKFLOW_BRANCH_NAME="codex/MAT-901-test", PYTHONDONTWRITEBYTECODE="1")
        self.env.pop("MATE_WORKFLOW_APPROVAL_RECORD", None)
        self.call("implement")

    def call(self, *args, ok=True):
        result = subprocess.run([str(ROOT / ".agents/bin/workflow"), *args], env=self.env, capture_output=True, text=True)
        self.assertEqual(result.returncode == 0, ok, (args, result.stdout, result.stderr))
        return result

    def evidence(self, requested_target, label="test", authority="delegated-mandu", **changes):
        target = requested_target
        workflow = dict(plan="design", strategy="implement", step="implement", matrix="test", **{"review-fixes": "review", "commit": "inspect"})[target]
        data = dict(authority=authority, actor="mandu", owner_scope_ref="synthetic:owner-scope", scope="isolated fixture", non_goals="real permissions", source_ref="synthetic:decision", reason="test decision", validation="synthetic fixture", track="MAT-901-test", workflow=workflow, target=target, label=label, delegation_ref="synthetic:explicit-delegation", delegated_targets=[target])
        data.update(changes)
        self.record.write_text(json.dumps(data))

    def approve(self, target, label="test", ok=True):
        return self.call("approve", target, label, "--record", str(self.record), ok=ok)

    def test_delegated_steps_continue_and_expire(self):
        self.evidence("strategy"); self.approve("strategy")
        for label in ("first", "second"):
            self.evidence("step", label); self.approve("step", label)
            self.call("guard", "edit", label)
            self.call("complete", "step", label)
            self.call("guard", "edit", label, ok=False)
        rows = [json.loads(x) for x in (self.state / "approval-audit.jsonl").read_text().splitlines()]
        self.assertEqual([x["decision_actor"] for x in rows], ["mandu"] * 3)
        self.assertTrue(all(x["recorded_at"] and x["owner_scope_ref"] for x in rows))

    def test_owner_decision_keeps_executor_distinct(self):
        self.evidence("strategy", authority="owner", decision_actor="forged")
        self.approve("strategy")
        row = json.loads((self.state / "approval-audit.jsonl").read_text())
        self.assertEqual(row["decision_actor"], "owner")
        self.assertEqual(row["actor"], "mandu")

    def test_missing_evidence_does_not_change_approval(self):
        self.call("approve", "strategy", "test", ok=False)
        self.assertEqual((self.state / "approvals.env").read_text(), "")
        self.call("guard", "edit", "test", ok=False)

    def test_rejects_missing_scope_and_mismatched_context(self):
        for changes in ({"owner_scope_ref": ""}, {"scope": ""}, {"track": "another"}, {"workflow": "test"}, {"label": "other"}, {"target": "step"}, {"authority": "unknown"}):
            with self.subTest(changes=changes):
                self.evidence("strategy", **changes); self.approve("strategy", ok=False)
        self.assertFalse((self.state / "approval-audit.jsonl").exists())

    def test_delegation_excludes_external_and_undelegated_decisions(self):
        for changes in ({"delegation_ref": ""}, {"delegated_targets": []}, {"delegated_targets": ["step"]}, {"delegated_targets": ["strategy", "merge"]}, {"delegated_targets": ["strategy", "pr-approve"]}, {"delegated_targets": ["strategy", "platform"]}, {"actor": "owner"}):
            with self.subTest(changes=changes):
                self.evidence("strategy", **changes); self.approve("strategy", ok=False)
        self.call("approve", "merge", "test", "--record", str(self.record), ok=False)

    def test_plan_requires_explicit_delegation(self):
        self.call("design")
        self.evidence("plan", delegated_targets=["strategy"]); self.approve("plan", ok=False)
        self.evidence("plan"); self.approve("plan")
        self.call("implement")

    def test_plan_default_label_with_explicit_record(self):
        self.call("design")
        self.evidence("plan", "MAT-901-test")
        self.call("approve", "plan", "--record", str(self.record))
        self.assertIn("PLAN_LABEL=MAT-901-test", (self.state / "approvals.env").read_text())

    def test_old_records_are_not_upgraded(self):
        historical = "STRATEGY_APPROVED=true\nSTRATEGY_TRACK=MAT-901-test\nSTRATEGY_WORKFLOW=implement\nSTRATEGY_LABEL=test\n"
        (self.state / "approvals.env").write_text(historical)
        self.evidence("step"); self.approve("step", ok=False)
        self.assertEqual((self.state / "approvals.env").read_text(), historical)

    def test_modified_audit_and_changed_track_are_rejected(self):
        self.evidence("strategy"); self.approve("strategy")
        self.evidence("step"); self.approve("step")
        self.call("guard", "edit", "test")
        audit = self.state / "approval-audit.jsonl"
        audit.write_text(audit.read_text().replace("test decision", "different decision"))
        self.call("guard", "edit", "test", ok=False)
        self.plan.write_text(self.plan.read_text().replace("MAT-901-test", "MAT-901-other"))
        self.call("guard", "edit", "test", ok=False)

    def test_same_track_plan_change_expires_provenance(self):
        self.evidence("strategy"); self.approve("strategy")
        self.evidence("step"); self.approve("step")
        self.plan.write_text(self.plan.read_text() + "scope: changed work\n")
        self.call("guard", "edit", "test", ok=False)
        self.evidence("step"); self.approve("step", ok=False)

    def test_transition_preserves_history_but_expires_step(self):
        self.evidence("strategy"); self.approve("strategy")
        self.evidence("step"); self.approve("step")
        before = (self.state / "approval-audit.jsonl").read_bytes()
        self.call("test")
        self.call("guard", "edit", "test", ok=False)
        self.evidence("matrix"); self.approve("matrix")
        self.call("guard", "edit", "test")
        self.call("review")
        self.evidence("review-fixes"); self.approve("review-fixes")
        self.call("guard", "edit", "test")
        self.assertTrue((self.state / "approval-audit.jsonl").read_bytes().startswith(before))


if __name__ == "__main__":
    unittest.main()
