"""Regression fixtures for apksigner's numbered and SDK-range certificate output."""
import subprocess
import unittest
from unittest.mock import patch
from verify_apk import certificate_digest


class SignerOutputTest(unittest.TestCase):
    def parse(self, output, returncode=0):
        result = subprocess.CompletedProcess([], returncode, output, "")
        with patch("verify_apk.build_tool", return_value="apksigner"), patch("verify_apk.subprocess.run", return_value=result):
            return certificate_digest("fixture.apk", "sdk")

    def test_numbered_signer(self):
        self.assertEqual("a" * 64, self.parse("Number of signers: 1\nSigner #1 certificate SHA-256 digest: " + "a" * 64 + "\n"))

    def test_sdk_ranges_with_same_certificate(self):
        lines = ["Number of signers: 1"] + [
            f"Signer (minSdkVersion={minimum}, maxSdkVersion={maximum}) certificate SHA-256 digest: " + "b" * 64
            for minimum, maximum in [(33, 2147483647), (24, 32)]]
        self.assertEqual("b" * 64, self.parse("\n".join(lines)))

    def test_build_tools_37_scheme_label(self):
        self.assertEqual("c" * 64, self.parse("Number of signers: 1\nV2 Signer: certificate SHA-256 digest: " + "c" * 64))

    def test_scheme_labels_with_same_certificate(self):
        lines = ["Number of signers: 1"] + [
            f"{scheme} Signer: certificate SHA-256 digest: " + "d" * 64 for scheme in ["V2", "V3", "V3.2"]]
        self.assertEqual("d" * 64, self.parse("\n".join(lines)))

    def test_different_scheme_certificates_are_rejected(self):
        with self.assertRaises(ValueError):
            self.parse("Number of signers: 1\nV2 Signer: certificate SHA-256 digest: " + "a" * 64 +
                       "\nV3 Signer: certificate SHA-256 digest: " + "b" * 64)

    def test_different_range_certificates_are_rejected(self):
        with self.assertRaises(ValueError):
            self.parse("Number of signers: 1\nSigner (minSdkVersion=33, maxSdkVersion=99) certificate SHA-256 digest: " + "a" * 64 +
                       "\nSigner (minSdkVersion=24, maxSdkVersion=32) certificate SHA-256 digest: " + "b" * 64)

    def test_multiple_signers_are_rejected(self):
        with self.assertRaises(ValueError):
            self.parse("Number of signers: 2\nSigner #1 certificate SHA-256 digest: " + "a" * 64)

    def test_source_stamp_does_not_count_as_apk_signer(self):
        with self.assertRaises(ValueError):
            self.parse("Number of signers: 1\nSource Stamp Signer certificate SHA-256 digest: " + "a" * 64)

    def test_invalid_signature_is_rejected_before_parsing(self):
        with self.assertRaises(ValueError):
            self.parse("Number of signers: 1\nSigner #1 certificate SHA-256 digest: " + "a" * 64, 1)


if __name__ == "__main__":
    unittest.main()
