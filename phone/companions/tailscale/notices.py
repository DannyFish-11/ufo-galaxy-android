#!/usr/bin/env python3
"""Writes the license texts of everything linked into libmikats.so (Go standard library + every module in the
binary's build info) to app/src/main/assets/licenses/Tailscale.txt. Run after changing go.mod:

    python3 companions/tailscale/notices.py path/to/libmikats.so
"""
import os, subprocess, sys

root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
binary = sys.argv[1]
modcache = subprocess.check_output(["go", "env", "GOMODCACHE"], text=True).strip()
goroot = subprocess.check_output(["go", "env", "GOROOT"], text=True).strip()
info = subprocess.check_output(["go", "version", "-m", binary], text=True)
gover = info.split()[1]
mods = [l.split()[1:3] for l in info.splitlines() if l.strip().startswith("dep")]

def escape(path):  # the module cache spells capitals as !lowercase
    return "".join("!" + c.lower() if c.isupper() else c for c in path)

def license_text(directory):
    for name in ("LICENSE", "LICENSE.md", "LICENSE.txt", "COPYING", "LICENSE-MIT"):
        p = os.path.join(directory, name)
        if os.path.isfile(p):
            return open(p, encoding="utf-8").read().strip()
    sys.exit(f"no license file in {directory}")

# Homebrew keeps Go's LICENSE one level above GOROOT
stdlib = goroot if os.path.isfile(os.path.join(goroot, "LICENSE")) else os.path.dirname(goroot)
parts = [f"Go standard library ({gover})\n\n" + license_text(stdlib)]
for path, version in mods:
    parts.append(f"{path} {version}\n\n" + license_text(os.path.join(modcache, escape(path) + "@" + version)))
out = os.path.join(root, "app/src/main/assets/licenses/Tailscale.txt")
with open(out, "w", encoding="utf-8") as f:
    f.write("Licenses of the code linked into libmikats.so (companions/tailscale).\n\n")
    f.write(("\n\n" + "=" * 72 + "\n\n").join(parts) + "\n")
print(out, len(mods) + 1, "components")
