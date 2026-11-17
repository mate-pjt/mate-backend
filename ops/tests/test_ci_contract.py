"""실제 workflow와 그 안의 산출물 준비 명령을 검사하며 AWS·registry·VM에는 접근하지 않는다."""

import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
import zipfile

import yaml


ROOT = Path(__file__).resolve().parents[2]


def workflow(name):
    # YAML 1.1의 on/yes 자동 boolean 변환을 피하고 GitHub의 키를 그대로 검사한다.
    return yaml.load((ROOT / ".github/workflows" / name).read_text(), Loader=yaml.BaseLoader)


CI = workflow("ci.yml")
VERIFY = CI["jobs"]["verify"]
PREPARE = next(step for step in VERIFY["steps"] if step.get("id") == "runtime-context")
UPLOAD = next(step for step in VERIFY["steps"] if step.get("id") == "runtime-artifact")
PUBLISH = CI["jobs"]["publish"]
DEPLOY = CI["jobs"]["deploy"]
DEPLOY_PROD = CI["jobs"]["deploy-prod"]
VALIDATE = next(step for step in PUBLISH["steps"] if step.get("id") == "validate-context")
EXPORT = next(step for step in PUBLISH["steps"] if step.get("id") == "image-reference")


def trusted_event(condition, *, event="push", ref="refs/heads/dev", repository="mate-pjt/mate-backend",
                  prod_enabled=None, full_qc="true"):
    # 실제 조건에 필요한 equality/AND와 괄호 안 ref OR만 허용하며 임의 표현식은 실행하지 않는다.
    values = {"github.event_name": event, "github.ref": ref, "github.repository": repository,
              "steps.scope.outputs.full-qc": full_qc, "needs.verify.outputs.full-qc": full_qc}
    if prod_enabled is not None:
        values["vars.MATE_PROD_DEPLOY_ENABLED"] = prod_enabled
    expression = condition.removeprefix("${{").removesuffix("}}").strip()

    def equality(clause, *, refs_only=False):
        allowed = r"github\.ref" if refs_only else r"(?:github\.(?:event_name|ref|repository)|vars\.MATE_PROD_DEPLOY_ENABLED|steps\.scope\.outputs\.full-qc|needs\.verify\.outputs\.full-qc)"
        match = re.fullmatch(rf"({allowed}) == '([^']+)'", clause)
        if match is None:
            raise AssertionError("Review the new event condition before extending this evaluator.")
        # GitHub 문자열 equality는 대소문자를 구분하지 않으며 없는 repository variable은 빈 값이다.
        return values.get(match[1], "").casefold() == match[2].casefold()

    checks = []
    for clause in expression.split(" && "):
        if clause.startswith("(") and clause.endswith(")"):
            # 모든 항을 검사하므로 앞의 true가 뒤의 미지원 문법을 숨길 수 없다.
            checks.append(any([equality(item, refs_only=True) for item in clause[1:-1].split(" || ")]))
        else:
            checks.append(equality(clause))
    return all(checks)


class HostedWorkflowTests(unittest.TestCase):
    def test_all_pr_changes_and_main_dev_pushes_are_verified(self):
        self.assertEqual(set(CI["on"]), {"pull_request", "push"})
        self.assertFalse(CI["on"]["pull_request"])
        self.assertEqual(CI["on"]["push"], {"branches": ["main", "dev"]})

    def test_verification_has_only_read_access_on_hosted_runner(self):
        self.assertEqual(CI["permissions"], {})
        self.assertEqual(VERIFY["runs-on"], "ubuntu-24.04")
        self.assertEqual(VERIFY["permissions"], {"contents": "read"})
        self.assertNotIn("environment", VERIFY)
        text = json.dumps(VERIFY)
        for forbidden in ("secrets.", "id-token", "packages", "aws-parameterstore:", "sudo "):
            self.assertNotIn(forbidden, text)
        self.assertEqual(VERIFY["env"]["AWS_CONFIG_FILE"], "/dev/null")
        self.assertEqual(VERIFY["env"]["AWS_SHARED_CREDENTIALS_FILE"], "/dev/null")
        self.assertEqual(VERIFY["env"]["AWS_EC2_METADATA_DISABLED"], "true")

    def test_actions_are_immutable_and_checkout_does_not_store_credentials(self):
        for definition in (CI, workflow("performance-tests.yml")):
            for job in definition["jobs"].values():
                for step in job["steps"]:
                    if "uses" in step:
                        self.assertRegex(step["uses"], r"^[\w/-]+@[0-9a-f]{40}$")
                    if step.get("uses", "").startswith("actions/checkout@"):
                        self.assertEqual(step["with"]["persist-credentials"], "false")

    def test_gradle_uses_shared_linux_gate_and_preserves_full_qc(self):
        for definition in (CI, workflow("performance-tests.yml")):
            for job in definition["jobs"].values():
                calls = [step["run"] for step in job["steps"]
                         if "run" in step and re.search(r"(?:gradlew|gradle-safe)\s", step["run"])]
                if calls:
                    self.assertEqual(job["env"]["MATE_BACKEND_GRADLE_LOCK_DIR"],
                                     "/tmp/mate-backend-gradle-testcontainers.lock")
                    self.assertNotIn("defaults", job)
                for call in calls:
                    self.assertTrue(call.startswith(".agents/bin/gradle-safe "))
                    self.assertNotIn("gradlew", call)
        qc = next(step for step in VERIFY["steps"] if step["name"] == "Full QC")
        self.assertEqual(qc["run"], ".agents/bin/gradle-safe clean build "
                         "jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g")
        self.assertEqual(qc["if"], "${{ steps.scope.outputs.full-qc != 'false' }}")
        self.assertLess(VERIFY["steps"].index(qc), VERIFY["steps"].index(PREPARE))

    def test_harness_skip_preserves_check_and_cannot_publish(self):
        self.assertNotIn("if", VERIFY)  # required check is always produced
        self.assertEqual(VERIFY["outputs"]["full-qc"], "${{ steps.scope.outputs.full-qc }}")
        scope = next(s for s in VERIFY["steps"] if s.get("id") == "scope")
        self.assertEqual(scope["run"], "python3 ops/classify-ci-scope.py")
        checkout = next(s for s in VERIFY["steps"] if s["name"] == "Checkout")
        self.assertEqual(checkout["with"]["fetch-depth"], "0")
        harness = next(s for s in VERIFY["steps"] if s["name"] == "Harness-only verification")
        self.assertEqual(harness["if"], "${{ steps.scope.outputs.full-qc == 'false' }}")
        self.assertIn("pr-evidence-workflow-test.py", harness["run"])
        for name in ("Set up Java", "Set up Gradle", "Full QC", "Check cutover runtime boundary"):
            step = next(s for s in VERIFY["steps"] if s["name"] == name)
            self.assertEqual(step["if"], "${{ steps.scope.outputs.full-qc != 'false' }}")
        for state in ("false", "", "unknown"):
            for step in (PREPARE, UPLOAD, PUBLISH):
                for branch in ("dev", "main"):
                    self.assertFalse(trusted_event(step["if"], ref="refs/heads/"+branch, full_qc=state))
        # Deploy still requires publish success, whose gate requires full QC.
        for job in (DEPLOY, DEPLOY_PROD):
            self.assertEqual(job["needs"], "publish")
            self.assertNotIn("always()", job["if"])

    def test_new_push_cannot_cancel_running_verification_or_deployment(self):
        self.assertEqual(CI["concurrency"]["cancel-in-progress"], "false")
        self.assertIn("github.ref", CI["concurrency"]["group"])
        self.assertNotIn("github.sha", CI["concurrency"]["group"])

    def test_runtime_artifact_and_publication_only_exist_for_trusted_dev_or_main_push(self):
        denied = [
            {"event": "pull_request"}, {"event": "pull_request_target"},
            {"event": "workflow_run"}, {"event": "workflow_dispatch"},
            {"event": "schedule"}, {"ref": "refs/heads/feature"},
            {"ref": "refs/tags/dev"}, {"ref": "refs/tags/main"},
            {"repository": "untrusted/mate-backend"},
        ]
        for step in (PREPARE, UPLOAD, PUBLISH):
            for branch in ("dev", "main"):
                context = {"ref": "refs/heads/" + branch}
                with self.subTest(step=step.get("id", "publish"), branch=branch):
                    self.assertTrue(trusted_event(step["if"], **context))
                for event in denied:
                    with self.subTest(step=step.get("id", "publish"), branch=branch, event=event):
                        self.assertFalse(trusted_event(step["if"], **(context | event)))
            self.assertNotIn("continue-on-error", step)

    def test_vm_jobs_only_accept_their_trusted_branch_and_prod_requires_activation(self):
        denied = [
            {"event": "pull_request"}, {"event": "pull_request_target"},
            {"event": "workflow_run"}, {"event": "workflow_dispatch"}, {"event": "schedule"},
            {"ref": "refs/heads/feature"}, {"ref": "refs/tags/dev"}, {"ref": "refs/tags/main"},
            {"repository": "untrusted/mate-backend"},
        ]
        for name, job, branch, other_branch in (("deploy", DEPLOY, "dev", "main"),
                                               ("deploy-prod", DEPLOY_PROD, "main", "dev")):
            context = {"ref": "refs/heads/" + branch, "prod_enabled": "true"}
            with self.subTest(job=name):
                self.assertTrue(trusted_event(job["if"], **context))
                self.assertFalse(trusted_event(job["if"], **(context | {"ref": "refs/heads/" + other_branch})))
            for event in denied:
                with self.subTest(job=name, event=event):
                    self.assertFalse(trusted_event(job["if"], **(context | event)))
        self.assertFalse(trusted_event(DEPLOY_PROD["if"], ref="refs/heads/main"))
        for value in ("", "false", "1", "yes", " true", "true ", "true\n"):
            with self.subTest(prod_enabled=value):
                self.assertFalse(trusted_event(DEPLOY_PROD["if"], ref="refs/heads/main", prod_enabled=value))
                self.assertTrue(trusted_event(DEPLOY["if"], prod_enabled=value))
        self.assertTrue(trusted_event(DEPLOY["if"]))
        for value in ("true", "TRUE", "True"):
            with self.subTest(prod_enabled=value):
                self.assertTrue(trusted_event(DEPLOY_PROD["if"], ref="refs/heads/main", prod_enabled=value))

    def test_condition_evaluator_rejects_unreviewed_syntax_including_short_circuited_terms(self):
        for condition in (
            "", "true", "github.ref != 'refs/heads/main'", "contains(github.ref, 'main')",
            "github.ref == 'refs/heads/dev' || github.ref == 'refs/heads/main'",
            "(github.ref == 'refs/heads/dev' || true)",
            "github.event_name == 'pull_request' && vars.UNKNOWN == 'true'",
            "(github.ref == 'refs/heads/dev' || github.repository == 'mate-pjt/mate-backend')",
            "github.ref == 'refs/heads/dev' }} || true",
        ):
            with self.subTest(condition=condition), self.assertRaises(AssertionError):
                trusted_event(condition)

    def test_artifact_is_scoped_and_identified_by_immutable_id(self):
        self.assertEqual(UPLOAD["with"]["path"], "${{ runner.temp }}/backend-runtime/")
        self.assertEqual(UPLOAD["with"]["include-hidden-files"], "true")
        self.assertEqual(UPLOAD["with"]["if-no-files-found"], "error")
        self.assertNotIn("overwrite", UPLOAD["with"])
        self.assertEqual(VERIFY["outputs"]["runtime-artifact-id"],
                         "${{ steps.runtime-artifact.outputs.artifact-id }}")


class RuntimeFixture(unittest.TestCase):
    def setUp(self):
        self.sandbox = tempfile.TemporaryDirectory(prefix="mat231-context-")
        self.addCleanup(self.sandbox.cleanup)
        self.root = Path(self.sandbox.name)
        self.libs = self.root / "mate-api/build/libs"
        self.libs.mkdir(parents=True)
        self.temp = self.root / "temp"
        self.temp.mkdir()
        shutil.copytree(ROOT / "ops/runtime", self.root / "ops/runtime")
        self.commit = subprocess.check_output(["git", "-C", str(ROOT), "rev-parse", "HEAD"], text=True).strip()
        git_dir = subprocess.check_output(["git", "-C", str(ROOT), "rev-parse", "--absolute-git-dir"], text=True).strip()
        # 실제 저장소는 HEAD 조회에만 사용한다. fixture 작성 중 commit이나 원격 요청은 없다.
        self.env = {"PATH": str(Path(sys.executable).parent) + os.pathsep + os.defpath,
                    "GIT_DIR": git_dir, "GITHUB_SHA": self.commit, "RUNNER_TEMP": str(self.temp),
                    "GITHUB_RUN_ID": "123", "GITHUB_RUN_ATTEMPT": "2",
                    "GITHUB_OUTPUT": str(self.root / "github-output")}

    def jar(self, name="mate-api.jar", *, boot=True):
        path = self.libs / name
        with zipfile.ZipFile(path, "w") as jar:
            jar.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\r\nMain-Class: "
                         + ("org.springframework.boot.loader.launch.JarLauncher" if boot else "example.Main") + "\r\n")
            if boot:
                jar.writestr("BOOT-INF/classes/example.txt", "synthetic content")
                jar.writestr("META-INF/mate/deployment-policy.json",
                             (self.root / "ops/runtime/deployment-policy.json").read_bytes())
        return path

    def prepare(self):
        return subprocess.run(["bash", "--noprofile", "--norc", "-e", "-o", "pipefail", "-c", PREPARE["run"]],
                              cwd=self.root, env=self.env, capture_output=True, text=True, timeout=10)


class RuntimeContextTests(RuntimeFixture):
    def test_verified_jar_and_exact_inputs_are_copied_with_provenance(self):
        jar = self.jar()
        self.jar("mate-api-plain.jar", boot=False)
        (self.root / "ops/runtime/.env").write_text("SYNTHETIC_MUST_NOT_BE_INCLUDED=yes")
        result = self.prepare()
        self.assertEqual(result.returncode, 0, result.stderr)
        context = self.temp / "backend-runtime"
        self.assertEqual({path.name for path in context.iterdir()},
                         {"app.jar", "Dockerfile", ".dockerignore", "deployment-policy.json", "manifest.json"})
        self.assertEqual((context / "app.jar").read_bytes(), jar.read_bytes())
        manifest = json.loads((context / "manifest.json").read_text())
        self.assertEqual(manifest["source_sha"], self.commit)
        self.assertEqual((manifest["run_id"], manifest["run_attempt"]), ("123", "2"))
        self.assertEqual(set(manifest["sha256"]), {"app.jar", "Dockerfile", ".dockerignore", "deployment-policy.json"})
        for name, checksum in manifest["sha256"].items():
            self.assertEqual(checksum, hashlib.sha256((context / name).read_bytes()).hexdigest())

    def test_missing_jar_is_rejected(self):
        self.assertNotEqual(self.prepare().returncode, 0)

    def test_ambiguous_jars_are_rejected(self):
        self.jar()
        self.jar("second.jar")
        self.assertNotEqual(self.prepare().returncode, 0)

    def test_non_boot_jar_is_rejected(self):
        self.jar(boot=False)
        result = self.prepare()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("not a Spring Boot executable JAR", result.stderr)

    def test_symlinked_jar_is_rejected(self):
        jar = self.jar()
        target = self.root / "outside.jar"
        jar.rename(target)
        jar.symlink_to(target)
        self.assertNotEqual(self.prepare().returncode, 0)

    def test_symlinked_runtime_input_is_rejected(self):
        self.jar()
        dockerfile = self.root / "ops/runtime/Dockerfile"
        target = self.root / "outside-dockerfile"
        dockerfile.rename(target)
        dockerfile.symlink_to(target)
        self.assertNotEqual(self.prepare().returncode, 0)

    def test_different_or_malformed_commit_is_rejected(self):
        self.jar()
        for commit in ("0" * 40, "$(touch should-not-exist)", self.commit + "\n"):
            with self.subTest(commit=commit):
                self.env["GITHUB_SHA"] = commit
                self.assertNotEqual(self.prepare().returncode, 0)
        self.assertFalse((self.root / "should-not-exist").exists())

    def test_existing_context_is_not_reused(self):
        self.jar()
        (self.temp / "backend-runtime").mkdir()
        self.assertNotEqual(self.prepare().returncode, 0)


class PublishWorkflowTests(unittest.TestCase):
    def test_only_successful_verification_can_publish_and_only_publication_can_deploy(self):
        self.assertEqual(set(CI["jobs"]), {"verify", "publish", "deploy", "deploy-prod"})
        self.assertEqual(PUBLISH["needs"], "verify")
        for job in (DEPLOY, DEPLOY_PROD):
            self.assertEqual(job["needs"], "publish")
            self.assertEqual(job["permissions"], {})
        self.assertEqual(PUBLISH["runs-on"], "ubuntu-24.04")
        self.assertEqual(PUBLISH["permissions"], {"packages": "write"})
        for job in CI["jobs"].values():
            self.assertNotIn("continue-on-error", job)
            for step in job["steps"]:
                self.assertNotIn("continue-on-error", step)
                self.assertNotIn("${{", step.get("run", ""))

    def test_publication_uses_only_the_verified_id_in_this_run_without_checkout_or_rebuild(self):
        downloads = [step for step in PUBLISH["steps"]
                     if step.get("uses", "").startswith("actions/download-artifact@")]
        self.assertEqual(len(downloads), 1)
        self.assertEqual(downloads[0]["with"], {
            "artifact-ids": "${{ needs.verify.outputs.runtime-artifact-id }}",
            "path": "${{ runner.temp }}/backend-runtime", "digest-mismatch": "error"})
        self.assertEqual(VERIFY["outputs"]["runtime-run-attempt"], "${{ github.run_attempt }}")
        self.assertEqual(VALIDATE["env"]["VERIFIED_RUN_ATTEMPT"], "${{ needs.verify.outputs.runtime-run-attempt }}")
        for step in PUBLISH["steps"]:
            self.assertFalse(step.get("uses", "").startswith("actions/checkout@"))
            self.assertNotRegex(step.get("run", ""), r"(?:gradle|gradlew|gradle-safe)\s")

    def test_image_is_built_from_validated_context_and_only_action_digest_reaches_vm(self):
        build = next(step for step in PUBLISH["steps"] if step.get("id") == "build-image")
        login = next(step for step in PUBLISH["steps"] if step.get("uses", "").startswith("docker/login-action@"))
        self.assertLess(PUBLISH["steps"].index(VALIDATE), PUBLISH["steps"].index(login))
        self.assertLess(PUBLISH["steps"].index(login), PUBLISH["steps"].index(build))
        self.assertEqual(login["with"]["registry"], "ghcr.io")
        self.assertEqual(login["with"]["password"], "${{ github.token }}")
        self.assertEqual(build["with"]["context"], "${{ runner.temp }}/backend-runtime")
        self.assertEqual(build["with"]["platforms"], "linux/amd64")
        self.assertEqual(build["with"]["push"], "true")
        self.assertEqual(build["with"]["tags"], "ghcr.io/mate-pjt/mate-backend:sha-${{ github.sha }}")
        self.assertIn("org.opencontainers.image.revision=${{ steps.validate-context.outputs.source-sha }}", build["with"]["labels"])
        self.assertEqual(EXPORT["env"]["IMAGE_DIGEST"], "${{ steps.build-image.outputs.digest }}")
        self.assertEqual(PUBLISH["outputs"]["image"], "${{ steps.image-reference.outputs.image }}")

    def test_vm_jobs_have_fixed_environments_and_serialize_on_the_shared_vm_without_cancelling(self):
        for job, environment, runner, command in (
                (DEPLOY, "test", "mate-deploy", "/usr/local/sbin/mate-deploy test"),
                (DEPLOY_PROD, "prod", "mate-deploy-prod", "/usr/local/sbin/mate-deploy-prod")):
            with self.subTest(environment=environment):
                self.assertEqual(job["runs-on"], ["self-hosted", "Linux", "X64", runner])
                self.assertEqual(job["environment"], environment)
                self.assertEqual(job["concurrency"], {"group": "mate-backend-vm-deploy", "cancel-in-progress": "false"})
                self.assertEqual(job["timeout-minutes"], "75" if environment == "prod" else "45")
                self.assertGreater(int(job["timeout-minutes"]) * 60, 180 + 300 + 900)
                self.assertNotIn("env", job)
                self.assertEqual(len(job["steps"]), 1)
                step = job["steps"][0]
                self.assertNotIn("uses", step)
                self.assertNotIn("if", step)
                self.assertEqual(step["shell"], "bash")
                self.assertEqual(step["env"], {"BACKEND_IMAGE": "${{ needs.publish.outputs.image }}"})
                self.assertEqual(step["run"].splitlines()[-1],
                                 f'exec sudo -n {command} "$BACKEND_IMAGE"')
                self.assertNotRegex(step["run"], r"\b(?:curl|wget|docker|git|python3|eval|source)\b")


class ValidateContextTests(RuntimeFixture):
    def setUp(self):
        super().setUp()
        self.jar()
        result = self.prepare()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.context = self.temp / "backend-runtime"
        self.manifest_path = self.context / "manifest.json"
        self.env["VERIFIED_RUN_ATTEMPT"] = "2"

    def validate(self):
        return subprocess.run(["bash", "--noprofile", "--norc", "-e", "-o", "pipefail", "-c", VALIDATE["run"]],
                              cwd=self.root, env=self.env, capture_output=True, text=True, timeout=10)

    def test_original_context_and_retry_of_only_failed_jobs_are_accepted(self):
        self.assertEqual(self.validate().returncode, 0)
        self.env["GITHUB_RUN_ATTEMPT"] = "3"
        self.assertEqual(self.validate().returncode, 0)

    def test_source_run_attempt_and_checksum_changes_are_rejected(self):
        original = self.manifest_path.read_text()
        mutations = [("source_sha", "0" * 40), ("run_id", "other-run"), ("run_attempt", "1"),
                     ("sha256", {}), ("sha256", {"app.jar": "0" * 64}), ("sha256", None)]
        for field, value in mutations:
            with self.subTest(field=field, value=value):
                manifest = json.loads(original)
                manifest[field] = value
                self.manifest_path.write_text(json.dumps(manifest))
                self.assertNotEqual(self.validate().returncode, 0)

    def test_modified_jar_dockerfile_or_ignore_file_is_rejected(self):
        for name in ("app.jar", "Dockerfile", ".dockerignore"):
            with self.subTest(name=name):
                path = self.context / name
                original = path.read_bytes()
                path.write_bytes(original + b"tampered")
                self.assertNotEqual(self.validate().returncode, 0)
                path.write_bytes(original)

    def test_extra_missing_and_symlinked_files_are_rejected(self):
        extra = self.context / ".unexpected"
        extra.write_text("synthetic")
        self.assertNotEqual(self.validate().returncode, 0)
        extra.unlink()
        jar = self.context / "app.jar"
        outside = self.root / "outside.jar"
        jar.rename(outside)
        self.assertNotEqual(self.validate().returncode, 0)
        jar.symlink_to(outside)
        self.assertNotEqual(self.validate().returncode, 0)

    def test_future_or_malformed_verification_attempt_is_rejected(self):
        for attempt in ("", "0", "3", "1,2", "2\n"):
            with self.subTest(attempt=attempt):
                self.env["VERIFIED_RUN_ATTEMPT"] = attempt
                self.assertNotEqual(self.validate().returncode, 0)


class DeploymentPolicyTests(RuntimeFixture):
    def test_valid_modes_and_epoch_boundaries_survive_prepare_and_publish(self):
        for mode, epoch in (("rolling", 0), ("rolling", 65535), ("maintenance", 1)):
            with self.subTest(mode=mode, epoch=epoch):
                policy = {"schema": 1, "mode": mode, "writer_epoch": epoch}
                (self.root / "ops/runtime/deployment-policy.json").write_text(json.dumps(policy))
                self.jar()
                result = self.prepare()
                self.assertEqual(result.returncode, 0, result.stderr)
                self.env["VERIFIED_RUN_ATTEMPT"] = "2"
                result = subprocess.run(
                    ["bash", "--noprofile", "--norc", "-e", "-o", "pipefail", "-c", VALIDATE["run"]],
                    cwd=self.root, env=self.env, capture_output=True, text=True, timeout=10)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual((self.root / "github-output").read_text().splitlines(), [
                    "deploy-schema=1", "deploy-mode=" + mode, "writer-epoch=" + str(epoch),
                    "source-sha=" + self.commit, "run-id=123", "verify-attempt=2"])
                (self.root / "github-output").unlink()
                shutil.rmtree(self.temp / "backend-runtime")

    def test_invalid_source_policy_is_rejected_even_when_jar_matches(self):
        invalid = [b'\xef\xbb\xbf{"schema":1,"mode":"maintenance","writer_epoch":1}',
                   b'{"schema":1,"schema":1,"mode":"maintenance","writer_epoch":1}',
                   b'\xff']
        base = {"schema": 1, "mode": "maintenance", "writer_epoch": 1}
        for key, value in [("schema", True), ("schema", 2), ("schema", 1.0), ("mode", "unknown"),
                           ("writer_epoch", True), ("writer_epoch", -1), ("writer_epoch", 65536),
                           ("writer_epoch", "1"), ("writer_epoch", 1.0), ("extra", 1)]:
            invalid.append(json.dumps(base | {key: value}).encode())
        for value in invalid:
            with self.subTest(value=value):
                (self.root / "ops/runtime/deployment-policy.json").write_bytes(value)
                self.jar()
                self.assertNotEqual(self.prepare().returncode, 0)
                shutil.rmtree(self.temp / "backend-runtime", ignore_errors=True)

    def test_source_jar_difference_and_duplicate_jar_entry_are_rejected(self):
        path = self.jar()
        (self.root / "ops/runtime/deployment-policy.json").write_text(
            '{"schema":1,"mode":"rolling","writer_epoch":1}')
        self.assertNotEqual(self.prepare().returncode, 0)
        path = self.jar()
        with zipfile.ZipFile(path, "a") as jar:
            jar.writestr("META-INF/mate/deployment-policy.json", b'{}')
        self.assertNotEqual(self.prepare().returncode, 0)


class PublishPolicyTests(ValidateContextTests):
    def test_rehashed_duplicate_jar_policy_is_rejected_before_outputs(self):
        path = self.context / "app.jar"
        with zipfile.ZipFile(path, "a") as jar:
            jar.writestr("META-INF/mate/deployment-policy.json",
                         (self.context / "deployment-policy.json").read_bytes())
        manifest = json.loads(self.manifest_path.read_text())
        manifest["sha256"]["app.jar"] = hashlib.sha256(path.read_bytes()).hexdigest()
        self.manifest_path.write_text(json.dumps(manifest))
        self.assertNotEqual(self.validate().returncode, 0)
        self.assertFalse((self.root / "github-output").exists())

    def test_rehashed_malformed_policy_is_rejected_even_when_all_copies_match(self):
        base = {"schema": 1, "mode": "maintenance", "writer_epoch": 1}
        for key, value in (("schema", True), ("mode", None), ("writer_epoch", 65536),
                           ("writer_epoch", 1.0), ("extra", "canary")):
            with self.subTest(key=key, value=value):
                raw = json.dumps(base | {key: value}).encode()
                (self.context / "deployment-policy.json").write_bytes(raw)
                # 각 사본과 hash를 모두 맞춰도 strict policy validator를 우회할 수 없다.
                (self.root / "ops/runtime/deployment-policy.json").write_bytes(raw)
                shutil.copyfile(self.jar(), self.context / "app.jar")
                manifest = json.loads(self.manifest_path.read_text())
                manifest["deployment_policy"] = json.loads(raw)
                for name in ("app.jar", "deployment-policy.json"):
                    manifest["sha256"][name] = hashlib.sha256((self.context / name).read_bytes()).hexdigest()
                self.manifest_path.write_text(json.dumps(manifest))
                self.assertNotEqual(self.validate().returncode, 0)
                self.assertFalse((self.root / "github-output").exists())

    def test_missing_policy_entry_is_rejected_after_jar_hash_is_updated(self):
        path = self.context / "app.jar"
        with zipfile.ZipFile(path, "w") as jar:
            jar.writestr("BOOT-INF/classes/example.txt", "synthetic content")
        manifest = json.loads(self.manifest_path.read_text())
        manifest["sha256"]["app.jar"] = hashlib.sha256(path.read_bytes()).hexdigest()
        self.manifest_path.write_text(json.dumps(manifest))
        self.assertNotEqual(self.validate().returncode, 0)
        self.assertFalse((self.root / "github-output").exists())

    def test_verified_policy_drives_all_labels_and_retry_attempt(self):
        self.env["GITHUB_RUN_ATTEMPT"] = "3"
        result = self.validate()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual((self.root / "github-output").read_text().splitlines(), [
            "deploy-schema=1", "deploy-mode=maintenance", "writer-epoch=1", "source-sha=" + self.commit,
            "run-id=123", "verify-attempt=2"])
        labels = next(s for s in PUBLISH["steps"] if s.get("id") == "build-image")["with"]["labels"]
        for label, output in [("schema", "deploy-schema"), ("mode", "deploy-mode"),
                              ("writer-epoch", "writer-epoch"), ("run-id", "run-id"),
                              ("verify-attempt", "verify-attempt")]:
            self.assertIn("io.mate.deploy." + label + "=${{ steps.validate-context.outputs." + output + " }}", labels)
        smoke = next(s for s in VERIFY["steps"] if s["name"] == "Check cutover runtime boundary")
        self.assertEqual(smoke["if"], "${{ steps.scope.outputs.full-qc != 'false' }}")

    def test_rehashed_context_cannot_change_jar_or_manifest_policy(self):
        policy_path = self.context / "deployment-policy.json"
        policy_path.write_text('{"schema":1,"mode":"rolling","writer_epoch":1}')
        manifest = json.loads(self.manifest_path.read_text())
        manifest["sha256"]["deployment-policy.json"] = hashlib.sha256(policy_path.read_bytes()).hexdigest()
        manifest["deployment_policy"] = json.loads(policy_path.read_text())
        self.manifest_path.write_text(json.dumps(manifest))
        self.assertNotEqual(self.validate().returncode, 0)

    def test_manifest_boolean_is_rejected_before_outputs(self):
        manifest = json.loads(self.manifest_path.read_text())
        manifest["deployment_policy"]["writer_epoch"] = True
        self.manifest_path.write_text(json.dumps(manifest))
        self.assertNotEqual(self.validate().returncode, 0)
        self.assertFalse((self.root / "github-output").exists())

    def test_manifest_duplicate_key_alone_is_rejected_before_outputs(self):
        # 다른 오류가 duplicate-key 검증의 회귀를 가리지 않도록 정상 manifest에서 시작한다.
        raw = self.manifest_path.read_text().replace('"source_sha":', '"source_sha":"duplicate","source_sha":')
        self.manifest_path.write_text(raw)
        self.assertNotEqual(self.validate().returncode, 0)
        self.assertFalse((self.root / "github-output").exists())


class DigestCommandTests(unittest.TestCase):
    def setUp(self):
        self.sandbox = tempfile.TemporaryDirectory(prefix="mat231-digest-")
        self.addCleanup(self.sandbox.cleanup)
        self.root = Path(self.sandbox.name)
        self.output = self.root / "github-output"
        self.called = self.root / "called.json"
        fake_sudo = self.root / "sudo"
        fake_sudo.write_text(f"#!{sys.executable}\n"
                             "import json, os, pathlib, sys\n"
                             "pathlib.Path(os.environ['CALLED']).write_text(json.dumps(sys.argv[1:]))\n"
                             "sys.exit(int(os.environ['EXIT_CODE']))\n")
        fake_sudo.chmod(0o700)
        # PATH에는 이 테스트의 fake sudo만 둔다. 절대 경로의 실제 sudo나 배포 도구는 실행하지 않는다.
        self.env = {"PATH": str(self.root), "GITHUB_OUTPUT": str(self.output),
                    "CALLED": str(self.called), "EXIT_CODE": "0"}
        self.digest = "sha256:" + "a" * 64
        self.image = "ghcr.io/mate-pjt/mate-backend@" + self.digest

    def run_script(self, script, **env):
        return subprocess.run(["/bin/bash", "--noprofile", "--norc", "-e", "-o", "pipefail", "-c", script],
                              cwd=self.root, env=self.env | env, capture_output=True, text=True, timeout=10)

    def test_export_accepts_only_immutable_digest_without_shell_interpolation(self):
        result = self.run_script(EXPORT["run"], IMAGE_DIGEST=self.digest)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(self.output.read_text(), "image=" + self.image + "\n")
        for value in ("", "latest", self.image, self.digest + "\n", "sha256:" + "A" * 64,
                      "sha256:" + "a" * 63, "$(touch injected)", self.digest + "; true"):
            with self.subTest(value=value):
                self.output.unlink(missing_ok=True)
                result = self.run_script(EXPORT["run"], IMAGE_DIGEST=value)
                self.assertNotEqual(result.returncode, 0)
                self.assertFalse(self.output.exists())
        self.assertFalse((self.root / "injected").exists())

    def test_invalid_repository_tags_digest_and_injection_never_call_sudo(self):
        for job in (DEPLOY, DEPLOY_PROD):
            for value in ("", "ghcr.io/mate-pjt/mate-backend:latest", "ghcr.io/other/backend@" + self.digest,
                          self.image + "\n", self.image + " --finish-drain", self.image + "; true",
                          self.image.replace("a" * 64, "A" * 64), self.image[:-1], "$(touch injected)"):
                with self.subTest(environment=job["environment"], value=value):
                    result = self.run_script(job["steps"][0]["run"], BACKEND_IMAGE=value)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertFalse(self.called.exists())
            with self.subTest(environment=job["environment"], missing_image=True):
                result = self.run_script(job["steps"][0]["run"])
                self.assertNotEqual(result.returncode, 0)
                self.assertFalse(self.called.exists())
        self.assertFalse((self.root / "injected").exists())

    def test_fixed_arguments_and_every_exit_status_are_preserved(self):
        for job, environment, command in (
                (DEPLOY, "test", ["/usr/local/sbin/mate-deploy", "test"]),
                (DEPLOY_PROD, "prod", ["/usr/local/sbin/mate-deploy-prod"])):
            for code in (0, 1, 2, 37, 124, 143, 255):
                with self.subTest(environment=environment, code=code):
                    self.called.unlink(missing_ok=True)
                    result = self.run_script(job["steps"][0]["run"], BACKEND_IMAGE=self.image, EXIT_CODE=str(code))
                    self.assertEqual(result.returncode, code, result.stderr)
                    self.assertEqual(json.loads(self.called.read_text()),
                                     ["-n", *command, self.image])

    def test_missing_or_multiple_artifact_ids_are_rejected_before_download(self):
        script = PUBLISH["steps"][0]["run"]
        self.assertEqual(self.run_script(script, ARTIFACT_ID="123").returncode, 0)
        for value in ("", "0", "-1", "123,456", "123\n", "$(touch injected)"):
            with self.subTest(value=value):
                self.assertNotEqual(self.run_script(script, ARTIFACT_ID=value).returncode, 0)


class RuntimeImageTests(unittest.TestCase):
    def test_runtime_matches_identity_and_signal_contract(self):
        dockerfile = (ROOT / "ops/runtime/Dockerfile").read_text()
        self.assertRegex(dockerfile, r"FROM eclipse-temurin:21-jre-jammy@sha256:[0-9a-f]{64} AS runtime-base")
        self.assertIn("USER 10001:10001", dockerfile)
        self.assertIn("COPY --chown=10001:10001 app.jar /app/app.jar", dockerfile)
        entrypoint = next(line for line in dockerfile.splitlines() if line.startswith("ENTRYPOINT "))
        self.assertEqual(json.loads(entrypoint.removeprefix("ENTRYPOINT ")), ["java", "-XX:MaxRAMPercentage=65.0",
                         "-XX:+ExitOnOutOfMemoryError", "-jar", "/app/app.jar"])

    def test_helper_download_has_pinned_version_and_checksums_for_both_architectures(self):
        dockerfile = (ROOT / "ops/runtime/Dockerfile").read_text()
        self.assertIn("releases/1.8.5/$arch/Linux/Amzn2023/aws_signing_helper", dockerfile)
        for checksum in ("beec9ed1c492d93db809890f16713e3556353294b823c2184ad4e891f1b2b54d",
                         "3d131aa888cd56da446f9c6bb460b1f0569f6c7edc74eae6193a2fe3928883ba"):
            self.assertIn(checksum, dockerfile)
        self.assertIn("sha256sum --check --status", dockerfile)
        self.assertIn("*) exit 1", dockerfile)

    def test_build_context_excludes_everything_except_the_executable_and_recipe(self):
        self.assertEqual((ROOT / "ops/runtime/.dockerignore").read_text().splitlines(),
                         ["*", "!app.jar", "!Dockerfile"])


if __name__ == "__main__":
    unittest.main()
