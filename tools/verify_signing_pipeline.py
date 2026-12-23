"""Generate a disposable test identity; delete the key and signed copy after verification."""
import argparse
import hashlib
from pathlib import Path
import subprocess
import tempfile
from verify_apk import build_tool, verify


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--sdk", required=True)
    args = parser.parse_args()
    unsigned = Path("app/build/outputs/apk/release/app-release-unsigned.apk")
    with tempfile.TemporaryDirectory(prefix="ci-signing-test-") as temporary:
        test_key = Path(temporary) / "ci-test-only.p12"
        signed = Path(temporary) / "ci-test-only.apk"
        # This public password protects only an ephemeral CI test key, never a release identity.
        password = "ci-test-only-password"
        subprocess.run(["keytool", "-genkeypair", "-keystore", str(test_key), "-storetype", "PKCS12",
                        "-storepass", password, "-keypass", password, "-alias", "ci-test-only",
                        "-keyalg", "RSA", "-keysize", "2048", "-validity", "2",
                        "-dname", "CN=Disposable CI test only", "-noprompt"], check=True)
        certificate = subprocess.check_output(["keytool", "-exportcert", "-keystore", str(test_key),
                                               "-storepass", password, "-alias", "ci-test-only"])
        expected = hashlib.sha256(certificate).hexdigest()
        subprocess.run([str(build_tool(args.sdk, "apksigner")), "sign", "--ks", str(test_key),
                        "--ks-key-alias", "ci-test-only", "--ks-pass", "pass:" + password,
                        "--key-pass", "pass:" + password, "--out", str(signed), str(unsigned)], check=True)
        verify(signed, args.sdk, "1.0.3-dev", 10300, expected)
        try:
            verify(signed, args.sdk, "1.0.3-dev", 10300, "0" * 64)
        except ValueError:
            print("Incorrect certificate was rejected; temporary signing output will be deleted.")
        else:
            raise SystemExit("Certificate mismatch was not rejected.")


if __name__ == "__main__":
    main()
