"""Signing setup tests: synthetic secrets, mock GitHub writes, disposable local key only."""

import base64
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import setup_release_signing as setup


class ReleaseSigningSetupChecks(unittest.TestCase):
    def test_explicit_destination_and_private_path_are_required(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "owner.p12"
            self.assertEqual(
                setup.validate_inputs("owner/repo", "release-key", path), path.resolve()
            )
            for repo in ("", "owner", "owner/repo;other", "https://github.com/o/r"):
                with self.subTest(repo=repo), self.assertRaises(setup.SetupError):
                    setup.validate_inputs(repo, "release-key", path)
        with self.assertRaises(setup.SetupError):
            setup.validate_inputs("owner/repo", "release-key", setup.REPOSITORY_ROOT / "key.p12")

    def test_existing_identity_cannot_silently_rotate_or_be_overwritten_without_pin(self):
        digest = "ab" * 32
        variables = [{"name": setup.CERT_VARIABLE, "value": digest}]
        setup.validate_existing_identity(variables, set(setup.SECRET_NAMES), digest)
        setup.validate_existing_identity([], set(), digest)
        with self.assertRaises(setup.SetupError):
            setup.validate_existing_identity(variables, set(), "cd" * 32)
        with self.assertRaises(setup.SetupError):
            setup.validate_existing_identity([], set(setup.SECRET_NAMES), digest)

    def test_all_four_secrets_use_stdin_and_certificate_pin_is_written_first(self):
        with patch.object(setup, "run_tool", return_value=b"") as run:
            setup.upload_configuration(
                "owner/repo",
                b"fake-keystore",
                "alias-value",
                "store-secret",
                "key-secret",
                "ab" * 32,
            )
        self.assertEqual(len(run.call_args_list), 5)
        self.assertEqual(
            run.call_args_list[0].args[0][:4], ["gh", "variable", "set", setup.CERT_VARIABLE]
        )
        for call in run.call_args_list:
            command = call.args[0]
            self.assertIn("android-release", command)
            for secret in (
                "store-secret",
                "key-secret",
                "alias-value",
                base64.b64encode(b"fake-keystore").decode(),
            ):
                self.assertNotIn(secret, command)
        values = {call.args[0][3]: call.kwargs["data"] for call in run.call_args_list[1:]}
        self.assertEqual(base64.b64decode(values[setup.SECRET_NAMES[0]]), b"fake-keystore")
        self.assertEqual(values[setup.SECRET_NAMES[1]], b"store-secret")
        self.assertEqual(values[setup.SECRET_NAMES[2]], b"alias-value")
        self.assertEqual(values[setup.SECRET_NAMES[3]], b"key-secret")

    def test_command_failure_does_not_expose_raw_output(self):
        result = subprocess.CompletedProcess(
            ["gh"], 1, stdout=b"secret-body", stderr=b"private-password"
        )
        with patch.object(setup.subprocess, "run", return_value=result):
            with self.assertRaises(setup.SetupError) as caught:
                setup.run_tool(["gh", "secret", "set", "NAME"], data=b"private-password")
        self.assertNotIn("private-password", str(caught.exception))
        self.assertNotIn("secret-body", str(caught.exception))

    def test_existing_keystore_is_never_regenerated(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "existing.p12"
            path.write_bytes(b"existing-identity")
            with patch.object(setup, "run_tool") as run:
                with self.assertRaises(setup.SetupError):
                    setup.create_keystore(path, "alias", {})
                run.assert_not_called()
            self.assertEqual(path.read_bytes(), b"existing-identity")

    def test_debug_identity_and_oversized_secret_are_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "key.p12"
            path.write_bytes(b"test")
            with patch.object(setup, "run_tool", return_value=b"Owner: CN=Android Debug"):
                with self.assertRaises(setup.SetupError):
                    setup.inspect_keystore(path, "alias", {})
            path.write_bytes(b"x" * 40000)
            with patch.object(setup, "run_tool", return_value=b"public-certificate"):
                with self.assertRaises(setup.SetupError):
                    setup.inspect_keystore(path, "alias", {})

    @unittest.skipUnless(
        shutil.which("keytool"), "JDK keytool required for disposable signer integration"
    )
    def test_real_keytool_creates_and_reuses_one_disposable_identity(self):
        # No GitHub call, owner key or retained artifact; this temporary test identity is deleted.
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "ci-only.p12"
            env = setup.keytool_environment("disposable-test-password", "disposable-test-password")
            setup.create_keystore(path, "test-only", env)
            data, digest = setup.inspect_keystore(path, "test-only", env)
            self.assertEqual(data, path.read_bytes())
            self.assertEqual(len(digest), 64)
            self.assertEqual(setup.inspect_keystore(path, "test-only", env)[1], digest)
            with self.assertRaises(setup.SetupError):
                setup.create_keystore(path, "test-only", env)
            wrong = setup.keytool_environment("wrong-test-password", "wrong-test-password")
            with self.assertRaises(setup.SetupError):
                setup.inspect_keystore(path, "test-only", wrong)
