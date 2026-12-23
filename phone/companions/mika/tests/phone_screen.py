"""Run with --device SERIAL on an unlocked API 36 device with Mika installed.

Exercise the real app_process entry point. Instrumentation supplies its own
main Looper and cannot reproduce a missing one in the shell process.
"""
import argparse
import json
import subprocess
import sys

from test_mika_cli import SCRIPT


def run(device, package):
    # Never print the window tree or include its contents in an assertion.
    result = subprocess.run(
        [sys.executable, str(SCRIPT), "screen", "--device", device, "--package", package, "--json"],
        capture_output=True, timeout=40,
    )
    if result.returncode:
        raise AssertionError("mika screen exited with code %d" % result.returncode)
    screen = json.loads(result.stdout)
    if screen.get("status") != "ok" or screen.get("accessibility_services_suppressed") is not False:
        raise AssertionError("Expected non-suppressing screen inspection")
    if not screen["windows"] or not screen["node_count"]:
        raise AssertionError("No accessible windows or nodes on the unlocked device")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--device", required=True)
    parser.add_argument("--package", default="com.ufo.galaxy.phone")
    args = parser.parse_args()
    run(args.device, args.package)
