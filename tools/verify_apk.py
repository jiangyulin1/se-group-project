"""Validate a built APK; signed verification additionally pins the expected certificate."""
import argparse
from pathlib import Path
import re
import subprocess
import zipfile


def build_tool(sdk, name):
    directories = sorted((Path(sdk) / "build-tools").glob("*"),
                         key=lambda p: tuple(int(n) for n in re.findall(r"\d+", p.name)))
    for directory in reversed(directories):
        for suffix in ("", ".bat", ".exe"):
            candidate = directory / (name + suffix)
            if candidate.is_file():
                return candidate
    raise ValueError(f"Android build tool is unavailable: {name}")


def certificate_digest(apk, sdk):
    checked = subprocess.run([str(build_tool(sdk, "apksigner")), "verify", "--verbose", "--print-certs", str(apk)],
                             capture_output=True, text=True)
    if checked.returncode != 0:
        raise ValueError("APK signature verification failed.")
    # v3.1 reports SDK-range signers instead of numbered signers. Pin every
    # reported range to the same certificate; key rotation needs a separate policy.
    digests = re.findall(r"^Signer (?:#\d+(?: \(current signer\))?|\(minSdkVersion=[^\r\n]+\)) certificate SHA-256 digest:[ \t]*([0-9a-fA-F:]+)[ \t]*$",
                         checked.stdout, re.MULTILINE)
    normalized = {digest.replace(":", "").lower() for digest in digests}
    if not re.search(r"^Number of signers: 1\s*$", checked.stdout, re.MULTILINE) or len(normalized) != 1:
        metadata = "\n".join(line for line in checked.stdout.splitlines()
                             if line.startswith(("Signer ", "Number of signers:")))
        raise ValueError("Exactly one expected APK signer is required. Public signer metadata:\n" + metadata)
    digest = normalized.pop()
    if not re.fullmatch(r"[0-9a-f]{64}", digest):
        raise ValueError("APK certificate fingerprint is invalid.")
    return digest


def verify(apk, sdk, version_name, version_code, expected_certificate=None):
    apk = Path(apk)
    if not apk.is_file() or apk.stat().st_size > 25_000_000:
        raise ValueError("APK is missing or exceeds the 25 MB release limit.")
    with zipfile.ZipFile(apk) as package:
        if "AndroidManifest.xml" not in package.namelist() or package.testzip() is not None:
            raise ValueError("APK archive is incomplete.")
    info = subprocess.check_output([str(build_tool(sdk, "aapt")), "dump", "badging", str(apk)], text=True)
    package = re.search(r"package: name='([^']+)' versionCode='([^']+)' versionName='([^']+)'", info)
    if not package or package.groups() != ("io.github.jiangyulin1.dsonandr", str(version_code), version_name):
        raise ValueError("APK package name or version does not match the requested release.")
    if "application-debuggable" in info:
        raise ValueError("Release APK must not be debuggable.")
    if expected_certificate is not None:
        expected = expected_certificate.replace(":", "").strip().lower()
        if not re.fullmatch(r"[0-9a-f]{64}", expected) or certificate_digest(apk, sdk) != expected:
            raise ValueError("APK certificate does not match the configured release identity.")
    print(f"Verified {apk.name}: {version_name} ({version_code}), {apk.stat().st_size} bytes; "
          + ("certificate matched." if expected_certificate else "package checks only; no release identity verified."))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", required=True)
    parser.add_argument("--sdk", required=True)
    parser.add_argument("--version-name", required=True)
    parser.add_argument("--version-code", type=int, required=True)
    parser.add_argument("--expected-certificate")
    args = parser.parse_args()
    try:
        verify(args.apk, args.sdk, args.version_name, args.version_code, args.expected_certificate)
    except (ValueError, subprocess.CalledProcessError, zipfile.BadZipFile) as error:
        raise SystemExit(str(error)) from None


if __name__ == "__main__":
    main()
