"""Use the standard Debug key only for a temporary signing test; never upload its output."""
import argparse
from pathlib import Path
import subprocess
import tempfile
from verify_apk import build_tool, certificate_digest, verify


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--sdk", required=True)
    args = parser.parse_args()
    unsigned = Path("app/build/outputs/apk/release/app-release-unsigned.apk")
    debug = Path("app/build/outputs/apk/debug/app-debug.apk")
    debug_key = Path.home() / ".android/debug.keystore"
    expected = certificate_digest(debug, args.sdk)
    with tempfile.TemporaryDirectory(prefix="ci-signing-test-") as temporary:
        signed = Path(temporary) / "ci-test-only.apk"
        subprocess.run([str(build_tool(args.sdk, "apksigner")), "sign", "--ks", str(debug_key),
                        "--ks-key-alias", "androiddebugkey", "--ks-pass", "pass:android", "--key-pass", "pass:android",
                        "--out", str(signed), str(unsigned)], check=True, capture_output=True)
        verify(signed, args.sdk, "1.0.3-dev", 10300, expected)
        try:
            verify(signed, args.sdk, "1.0.3-dev", 10300, "0" * 64)
        except ValueError:
            print("Incorrect certificate was rejected; temporary signing output will be deleted.")
        else:
            raise SystemExit("Certificate mismatch was not rejected.")


if __name__ == "__main__":
    main()
