"""Decode team-provided signing material in a release runner without printing credentials."""
import base64
import os
from pathlib import Path
import re


def main():
    required = ("ANDROID_KEYSTORE_BASE64", "ANDROID_KEYSTORE_PASSWORD",
                "ANDROID_KEY_ALIAS", "ANDROID_KEY_PASSWORD", "ANDROID_RELEASE_CERT_SHA256",
                "RELEASE_VERSION_NAME", "RELEASE_VERSION_CODE")
    if any(not os.environ.get(name) for name in required):
        raise SystemExit("Release environment is missing required signing secrets or version inputs.")
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.-]+)?", os.environ["RELEASE_VERSION_NAME"]):
        raise SystemExit("Invalid release version name.")
    code = os.environ["RELEASE_VERSION_CODE"]
    if not code.isdecimal() or not 1 <= int(code) <= 2_100_000_000:
        raise SystemExit("Invalid Android version code.")
    if not re.fullmatch(r"[0-9a-fA-F]{64}", os.environ["ANDROID_RELEASE_CERT_SHA256"].replace(":", "")):
        raise SystemExit("Release certificate SHA-256 fingerprint is invalid.")
    destination = os.environ.get("ANDROID_KEYSTORE_PATH")
    if not destination:
        if not os.environ.get("RUNNER_TEMP"):
            raise SystemExit("A temporary runner directory or keystore destination is required.")
        destination = str(Path(os.environ["RUNNER_TEMP"]) / "team-release.jks")
    path = Path(destination)
    path.write_bytes(base64.b64decode(os.environ["ANDROID_KEYSTORE_BASE64"], validate=True))
    path.chmod(0o600)
    if os.environ.get("GITHUB_ENV"):
        with open(os.environ["GITHUB_ENV"], "a", encoding="utf-8") as environment_file:
            environment_file.write(f"ANDROID_KEYSTORE_PATH={path}\n")
    print("Release inputs validated; team signing material is available only in the temporary runner directory.")


if __name__ == "__main__":
    main()
