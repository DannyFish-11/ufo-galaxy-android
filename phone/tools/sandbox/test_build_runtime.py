"""Tests for the bundled-runtime build tool; the network and the build are faked, so no download runs."""

import contextlib
import hashlib
import importlib.util
import io
import json
from pathlib import Path
import sys
import tarfile
import tempfile
import unittest
from unittest.mock import patch
import zipfile

SCRIPT = Path(__file__).with_name("build-runtime.py")
spec = importlib.util.spec_from_file_location("build_runtime", SCRIPT)
build_runtime = importlib.util.module_from_spec(spec)
spec.loader.exec_module(build_runtime)

ASSET_BYTES = b"pretend this is a 57 MB rootfs"
RESULT = {"alpine": "3.22.0", "sha256": hashlib.sha256(ASSET_BYTES).hexdigest(),
          "bytes": len(ASSET_BYTES), "fileBytes": 4096, "entries": 7,
          "packages": [{"name": "musl", "version": "1.2.5-r0", "license": "MIT"}]}


class CheckTest(unittest.TestCase):
    """`--check` compares the committed artifacts with a rebuild, so an absent one cannot pass."""

    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        base = Path(self.directory.name)
        self.asset, self.kotlin = base / "rootfs.tar.xz", base / "BundledRuntime.kt"
        self.manifest = base / "packages.json"
        patches = [patch.object(build_runtime, "ASSET", str(self.asset)),
                   patch.object(build_runtime, "KOTLIN", str(self.kotlin)),
                   patch.object(build_runtime, "MANIFEST", str(self.manifest)),
                   patch.object(build_runtime, "build", self.fake_build)]
        for p in patches:
            p.start()
            self.addCleanup(p.stop)

    @staticmethod
    def fake_build(out):
        Path(out).write_bytes(ASSET_BYTES)
        return RESULT

    def run_tool(self, *flags):
        """Run the tool; return (exit code, stdout, stderr)."""
        out, err = io.StringIO(), io.StringIO()
        argv = ["build-runtime.py", *flags]
        with patch.object(sys, "argv", argv), contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            try:
                build_runtime.main()
            except SystemExit as stop:
                return stop.code, out.getvalue(), err.getvalue()
        return 0, out.getvalue(), err.getvalue()

    def check(self):
        return self.run_tool("--check")

    def commit(self, asset=True, kotlin=True, manifest=True):
        """Write the artifacts by running the tool's own build path, then drop the ones asked to be absent.

        The tool generates them, so these tests compare its output with its own comparison rather than
        restating a format that would then have to be kept in step by hand.
        """
        code, out, err = self.run_tool()
        self.assertEqual(0, code, out + err)
        for path, present in ((self.asset, asset), (self.kotlin, kotlin), (self.manifest, manifest)):
            if not present:
                Path(path).unlink()

    def test_matching_artifacts_pass(self):
        self.commit()
        code, out, err = self.check()
        self.assertEqual(0, code, err)
        self.assertIn("ok 3.22.0-", out)

    def test_absent_runtime_asset_fails_instead_of_passing(self):
        # A partial or sparse checkout can lack the 57 MB asset; a check that skips its comparison
        # then prints "ok" for an artifact it never looked at.
        self.commit(asset=False)
        code, out, err = self.check()
        self.assertEqual(1, code, out)
        self.assertIn("rootfs.tar.xz", err)
        self.assertIn("missing", err)
        self.assertNotIn("ok ", out)

    def test_absent_kotlin_names_the_file_rather_than_claiming_a_difference(self):
        self.commit(kotlin=False)
        code, _, err = self.check()
        self.assertEqual(1, code)
        self.assertIn("BundledRuntime.kt", err)
        self.assertIn("missing", err)
        self.assertNotIn("differs", err)

    def test_stale_manifest_fails_instead_of_passing(self):
        # packages.json is a committed artifact of the same build: the licenses page renders it and
        # runtime-sources.py decides from it which sources the GPL source pack must ship.
        self.commit()
        self.manifest.write_text('{\n "version": "3.21.9-deadbeef",\n "alpine": "3.21.9",\n "packages": []\n}\n',
                                 encoding="utf-8")
        code, out, err = self.check()
        self.assertEqual(1, code, out)
        self.assertIn("packages.json", err)
        self.assertIn("differs", err)
        self.assertNotIn("ok ", out)

    def test_absent_manifest_fails_instead_of_passing(self):
        self.commit(manifest=False)
        code, out, err = self.check()
        self.assertEqual(1, code, out)
        self.assertIn("packages.json", err)
        self.assertIn("missing", err)
        self.assertNotIn("ok ", out)


class RuntimePythonTest(unittest.TestCase):
    """The build reads the runtime's python from the image, and refuses a wheel built for another one."""

    def bake(self, python_minor, filename):
        """Bake one wheel into a tree; return (tree, stderr, exit code). None plants no python at all."""
        tree = build_runtime.Tree()
        if python_minor is not None:
            for name in (f"usr/lib/python3.{python_minor}/os.py",
                         f"usr/lib/python3.{python_minor}/EXTERNALLY-MANAGED"):
                tree.put(build_runtime.norm(tarfile.TarInfo(name)), b"")
        entry = {"pkg": "example", "version": "1.0", "filename": filename,
                 "sha256": "0" * 64, "url": "https://example.invalid/" + filename}
        buffer = io.BytesIO()
        with zipfile.ZipFile(buffer, "w") as zf:
            zf.writestr("example/__init__.py", b"")
        wheel = buffer.getvalue()
        installed = "usr/lib/python3.%s/site-packages/example/__init__.py" % python_minor
        err, code = io.StringIO(), 0
        with patch.object(build_runtime, "read_pip_lock", lambda: [entry]), \
                patch.object(build_runtime, "cached", lambda url, name, want=None: wheel), \
                contextlib.redirect_stderr(err):
            try:
                build_runtime.bake_pip_wheels(tree, 0)
            except SystemExit as stop:
                code = stop.code
        return tree, err.getvalue(), code, installed

    def test_baked_wheels_land_in_the_site_packages_the_image_has(self):
        # python3 comes from WANT, so its minor version moves with Alpine: a path pinned in the
        # builder leaves every wheel in a directory the runtime does not have.
        tree, err, code, installed = self.bake(13, "example-1.0-py3-none-any.whl")
        self.assertEqual(0, code, err)
        self.assertIn(installed, tree.entries)

    def test_a_wheel_built_for_another_cpython_is_refused(self):
        # lxml ships a cp312 wheel; unpacked into a 3.13 runtime it fails at import on the phone.
        tree, err, code, _ = self.bake(13, "lxml-6.1.3-cp312-cp312-manylinux2014_aarch64.whl")
        self.assertEqual(1, code, list(tree.entries))
        self.assertIn("3.12", err)
        self.assertIn("3.13", err)
        self.assertIn("pip-requires.lock", err)

    def test_an_abi3_wheel_still_works_on_a_newer_python(self):
        tree, err, code, installed = self.bake(13, "cryptography-50.0.2-cp311-abi3-manylinux2014_aarch64.whl")
        self.assertEqual(0, code, err)
        self.assertIn(installed, tree.entries)

    def test_an_abi3_wheel_is_refused_by_an_older_python(self):
        tree, err, code, _ = self.bake(10, "cryptography-50.0.2-cp311-abi3-manylinux2014_aarch64.whl")
        self.assertEqual(1, code, list(tree.entries))
        self.assertIn("3.11", err)

    def test_a_pure_python_wheel_needs_no_particular_version(self):
        tree, err, code, installed = self.bake(14, "requests-2.34.2-py3-none-any.whl")
        self.assertEqual(0, code, err)
        self.assertIn(installed, tree.entries)

    def test_a_runtime_without_python_is_a_build_error(self):
        tree, err, code, _ = self.bake(None, "requests-2.34.2-py3-none-any.whl")
        self.assertEqual(1, code, list(tree.entries))
        self.assertIn("python3", err)


class PipLockTest(unittest.TestCase):
    """The pip lock is a required input: the wheels it lists are the runtime's site-packages."""

    def read(self, path):
        """Read a lock through the real reader; return (exit code, stderr, wheels or None)."""
        err = io.StringIO()
        with patch.object(build_runtime, "PIP_LOCK", str(path)), contextlib.redirect_stderr(err):
            try:
                wheels = build_runtime.read_pip_lock()
            except SystemExit as stop:
                return stop.code, err.getvalue(), None
        return 0, err.getvalue(), wheels

    def test_an_absent_pip_lock_is_a_build_error(self):
        # Returning [] baked zero wheels, and the build then rewrote the asset and BundledRuntime.kt
        # from that result: reportlab, lxml and requests left the shipped runtime saying nothing.
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        code, err, wheels = self.read(Path(directory.name) / "pip-requires.lock")
        self.assertEqual(1, code, err)
        self.assertIn("pip-requires.lock", err)
        self.assertIn("missing", err)
        self.assertIsNone(wheels)

    def test_a_wheel_with_no_license_is_a_build_error(self):
        # runtime-sources.py reads this field to decide which wheels the source pack owes a source for,
        # so an entry without it would be skipped there in silence.
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        lock = Path(directory.name) / "pip-requires.lock"
        lock.write_text(json.dumps({"spec": "mika.pip-requires/v1", "wheels": [
            {"pkg": "fpdf2", "version": "2.9.0", "filename": "fpdf2-2.9.0-py3-none-any.whl",
             "sha256": "0" * 64, "url": "https://example.invalid/fpdf2-2.9.0-py3-none-any.whl"}]}),
            encoding="utf-8")
        code, err, wheels = self.read(lock)
        self.assertEqual(1, code, wheels)
        self.assertIn("missing license", err)

    def test_the_committed_lock_is_read(self):
        code, err, wheels = self.read(build_runtime.PIP_LOCK)
        self.assertEqual(0, code, err)
        self.assertTrue(wheels)


class PipDependencyTest(unittest.TestCase):
    """A baked wheel must arrive with what it imports; the lock lists top-level wheels only."""

    @staticmethod
    def tree():
        tree = build_runtime.Tree()
        tree.put(build_runtime.norm(tarfile.TarInfo("usr/lib/python3.12/os.py")), b"")
        return tree

    @staticmethod
    def dist(tree, name, version, *requires):
        path = "usr/lib/python3.12/site-packages/%s-%s.dist-info/METADATA" % (name.replace("-", "_"), version)
        metadata = "Name: %s\nVersion: %s\n" % (name, version) + "".join("Requires-Dist: %s\n" % r for r in requires)
        tree.put(build_runtime.norm(tarfile.TarInfo(path)), metadata.encode())

    def check(self, tree, wheels=None):
        err = io.StringIO()
        with contextlib.redirect_stderr(err):
            try:
                build_runtime.check_pip_dependencies(tree, wheels or [])
            except SystemExit as stop:
                return stop.code, err.getvalue()
        return 0, err.getvalue()

    def test_a_missing_requirement_stops_the_build_and_names_it(self):
        tree = self.tree()
        self.dist(tree, "beautifulsoup4", "4.15.0", "soupsieve>=1.6.1")
        code, err = self.check(tree)
        self.assertEqual(1, code)
        self.assertIn("beautifulsoup4 4.15.0", err)
        self.assertIn("soupsieve", err)
        self.assertIn("pip-requires.lock", err)

    def test_a_requirement_that_is_baked_alongside_passes(self):
        tree = self.tree()
        self.dist(tree, "beautifulsoup4", "4.15.0", "soupsieve>=1.6.1")
        self.dist(tree, "soupsieve", "4.1.4")
        code, err = self.check(tree)
        self.assertEqual(0, code, err)

    def test_an_extra_only_requirement_is_not_needed(self):
        # bs4 lists html5lib under an extra; the sandbox installs no extras.
        tree = self.tree()
        self.dist(tree, "beautifulsoup4", "4.15.0", 'html5lib; extra == "html5lib"')
        code, err = self.check(tree)
        self.assertEqual(0, code, err)

    def test_a_marker_false_for_the_runtime_python_is_not_needed(self):
        # pypdf needs typing_extensions only before 3.11; the runtime's python decides, not the host's.
        tree = self.tree()
        self.dist(tree, "pypdf", "5.3.1", "typing_extensions >= 4.0; python_version < '3.11'")
        code, err = self.check(tree)
        self.assertEqual(0, code, err)

    def test_a_marker_true_for_the_runtime_python_is_needed(self):
        tree = self.tree()
        self.dist(tree, "anyio", "4.16.0", "typing_extensions>=4.16.0; python_version < '3.15'")
        code, err = self.check(tree)
        self.assertEqual(1, code)
        self.assertIn("typing_extensions", err)

    def test_a_version_outside_the_specifier_is_rejected(self):
        tree = self.tree()
        self.dist(tree, "httpx", "0.28.1", "httpcore==1.*")
        self.dist(tree, "httpcore", "2.0.0")
        code, err = self.check(tree)
        self.assertEqual(1, code)
        self.assertIn("httpcore", err)
        self.assertIn("2.0.0", err)

    def test_two_dist_infos_for_one_name_are_rejected(self):
        # The report's ReportLab symptom: two versions of one distribution installed at once.
        tree = self.tree()
        self.dist(tree, "reportlab", "3.6.13")
        self.dist(tree, "reportlab", "5.1.0")
        code, err = self.check(tree)
        self.assertEqual(1, code)
        self.assertIn("two distributions named reportlab", err)

    def test_a_pinned_wheel_must_be_present_at_its_pinned_version(self):
        tree = self.tree()
        self.dist(tree, "reportlab", "4.0.0")
        code, err = self.check(tree, [{"pkg": "reportlab", "version": "5.1.0"}])
        self.assertEqual(1, code)
        self.assertIn("5.1.0", err)
        self.assertIn("4.0.0", err)

    def test_a_vendored_copy_does_not_satisfy_a_requirement(self):
        # setuptools vendors its own typing_extensions; bs4 still cannot import that copy.
        tree = self.tree()
        self.dist(tree, "beautifulsoup4", "4.15.0", "typing-extensions>=4.0.0")
        path = ("usr/lib/python3.12/site-packages/setuptools/_vendor/"
                "typing_extensions-4.12.2.dist-info/METADATA")
        tree.put(build_runtime.norm(tarfile.TarInfo(path)),
                 b"Name: typing_extensions\nVersion: 4.12.2\n")
        code, err = self.check(tree)
        self.assertEqual(1, code)
        self.assertIn("typing-extensions", err)

    def test_and_or_and_parentheses_are_evaluated(self):
        tree = self.tree()
        # False on 3.12: the first arm's extra is not installed, the second needs python < 3.11.
        self.dist(tree, "demo", "1.0", 'left-pad; (python_version < "3.13" and extra == "x") or python_version < "3.11"')
        code, err = self.check(tree)
        self.assertEqual(0, code, err)


class ResolveAdoptionTest(unittest.TestCase):
    """`--resolve` against a minirootfs that lags the branch index: nothing can upgrade it."""

    BASE = "P:busybox\nV:1.36.0-r0\nD:musl\n\nP:musl\nV:1.2.5-r9\nD:\n\n"
    INDEX = ("P:busybox\nV:1.37.0-r20\nD:musl\nC:Q1aaa=\n\n"
             "P:busybox-binsh\nV:1.37.0-r20\nD:busybox=1.37.0-r20\nC:Q1bbb=\n\n"
             "P:musl\nV:1.2.5-r9\nD:\nC:Q1ccc=\n")

    @staticmethod
    def member(name):
        """A tar member stand-in: parse_index and the signature check want .name only."""
        class Name:
            pass
        m = Name()
        m.name = name
        return m

    def resolve(self, want, index=None):
        """Run --resolve on a fixed minirootfs and index; return (exit code, stdout, stderr, lock)."""
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        base = Path(directory.name)
        lock = base / "sources.lock"
        body = (self.INDEX if index is None else index).encode()
        alpine = {"version": "3.22.7", "url": "https://example.invalid/mr.tar.gz", "sha256": "0" * 64}

        def tarball():
            buf = io.BytesIO()
            with tarfile.open(fileobj=buf, mode="w:") as t:
                data = self.BASE.encode()
                ti = tarfile.TarInfo("./lib/apk/db/installed")
                ti.size = len(data)
                t.addfile(ti, io.BytesIO(data))
            return buf.getvalue()

        def download(url, path):
            Path(path).parent.mkdir(parents=True, exist_ok=True)
            Path(path).write_bytes(b"")

        member = self.member
        out, err, code = io.StringIO(), io.StringIO(), 0
        with patch.object(build_runtime, "read_lock", lambda: (alpine, [])), \
                patch.object(build_runtime, "minirootfs", lambda a: (tarball(), {})), \
                patch.object(build_runtime, "fetch", download), \
                patch.object(build_runtime, "gzip_streams", lambda raw: [b"sig", b"body", b""]), \
                patch.object(build_runtime, "tar_members",
                             lambda raw: [(member("sig"), b"")] if raw == b"sig"
                             else [(member("APKINDEX"), body)]), \
                patch.object(build_runtime, "rsa_verify", lambda *a: None), \
                patch.object(build_runtime, "cached", lambda *a, **k: b"apk"), \
                patch.object(build_runtime, "WANT", want), \
                patch.object(build_runtime, "CACHE", str(base)), \
                patch.object(build_runtime, "LOCK", str(lock)), \
                contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            try:
                build_runtime.resolve()
            except SystemExit as stop:
                code = stop.code
        return code, out.getvalue(), err.getvalue(), lock.read_text(encoding="utf-8") if lock.exists() else ""

    def test_a_lagging_package_is_reported_with_the_version_that_ships(self):
        # The message exists to say which package lagged and by how much. p and q are one record,
        # so reading the version after the overwrite printed the index version on both sides.
        code, out, err, _ = self.resolve([])
        self.assertEqual(0, code, err)
        self.assertIn("minirootfs busybox 1.36.0-r0 -> index 1.37.0-r20", out)
        self.assertIn("the runtime keeps 1.36.0-r0", out)

    def test_an_exact_requirement_a_lagging_minirootfs_cannot_meet_fails(self):
        # busybox-binsh pins busybox=1.37.0-r20; the runtime would carry 1.36.0-r0 from the
        # minirootfs and nothing in the build can replace it, so the lock must not be written.
        code, out, err, lock = self.resolve(["busybox-binsh"])
        self.assertEqual(1, code, out)
        self.assertIn("busybox=1.37.0-r20", err)
        self.assertIn("1.36.0-r0", err)
        self.assertIn("minirootfs", err)
        self.assertEqual("", lock)

    def test_a_lagging_package_nobody_pins_still_resolves(self):
        # Nothing needs the exact version, so the older one is harmless and --resolve goes on.
        index = self.INDEX.replace("D:busybox=1.37.0-r20", "D:busybox")
        code, out, err, lock = self.resolve(["busybox-binsh"], index)
        self.assertEqual(0, code, err)
        self.assertIn("busybox-binsh 1.37.0-r20", lock)
        self.assertNotIn("apk main busybox 1.", lock)


if __name__ == "__main__":
    unittest.main()
