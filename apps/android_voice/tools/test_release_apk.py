"""Parser regressions; actual APK signing/manifest verification also runs in Android CI."""

import unittest
from verify_release_apk import (
    certificate_digest,
    validate_badging,
    validate_signature,
    validate_manifest_flags,
)

DIGEST = "ab" * 32
SIGNATURE = f"Verifies\nSigner #1 certificate DN: CN=Artemis Voice Release\nSigner #1 certificate SHA-256 digest: {DIGEST}\n"
BADGING = "package: name='dev.artemis.voice' versionCode='2' versionName='0.1.1' platformBuildVersionName='15'\nsdkVersion:'31'\ntargetSdkVersion:'35'\n"


class ReleaseApkChecks(unittest.TestCase):
    def test_owner_fingerprint_is_required_and_normalized(self):
        self.assertEqual(certificate_digest(":".join(["AB"] * 32)), DIGEST)
        for invalid in ("", "abcd", "zz" * 32, DIGEST + "\ninjected"):
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                certificate_digest(invalid)

    def test_expected_owner_signed_metadata_is_accepted(self):
        self.assertEqual(validate_signature(SIGNATURE, DIGEST), DIGEST)
        validate_badging(BADGING, 2, "0.1.1")

    def test_unsigned_debug_wrong_or_multiple_signers_are_rejected(self):
        for output in (
            "DOES NOT VERIFY",
            SIGNATURE.replace(DIGEST, "cd" * 32),
            SIGNATURE.replace("Artemis Voice Release", "Android Debug"),
            SIGNATURE + f"Signer #2 certificate SHA-256 digest: {DIGEST}\n",
        ):
            with self.subTest(output=output), self.assertRaises(ValueError):
                validate_signature(output, DIGEST)

    def test_debug_and_test_only_flags_are_rejected(self):
        for flag in ("application-debuggable", "application-testOnly"):
            with self.subTest(flag=flag), self.assertRaises(ValueError):
                validate_badging(BADGING + flag, 2, "0.1.1")

    def test_compiled_manifest_flags_fail_closed(self):
        manifest = "  E: application (line=12)\n"
        validate_manifest_flags(manifest)
        validate_manifest_flags(manifest + "    A: android:debuggable(0x0101000f)=(type 0x12)0x0\n")
        for name in ("debuggable", "testOnly"):
            for value in ("(type 0x12)0xffffffff", '"true"', "unknown"):
                with self.subTest(name=name, value=value), self.assertRaises(ValueError):
                    validate_manifest_flags(
                        manifest + f"    A: android:{name}(0x0101000f)={value}\n"
                    )
        with self.assertRaises(ValueError):
            validate_manifest_flags("")

    def test_wrong_application_version_or_sdk_are_rejected(self):
        for badging in (
            BADGING.replace("dev.artemis.voice", "other.app"),
            BADGING.replace("versionCode='2'", "versionCode='1'"),
            BADGING.replace("versionName='0.1.1'", "versionName='other'"),
            BADGING.replace("sdkVersion:'31'", "sdkVersion:'26'"),
            BADGING.replace("targetSdkVersion:'35'", "targetSdkVersion:'31'"),
            "",
        ):
            with self.subTest(badging=badging), self.assertRaises(ValueError):
                validate_badging(badging, 2, "0.1.1")


if __name__ == "__main__":
    unittest.main()
