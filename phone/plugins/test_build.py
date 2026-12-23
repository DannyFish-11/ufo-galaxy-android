"""plugins/build.py 打出的包要能装进 App。

App 的安装器(PluginInstaller.checkName)把含反斜杠或冒号的条目判成不安全路径,整包拒装;
而 Windows 上 os.path.relpath 返回的正是反斜杠。另外 __pycache__/.pyc 和 Finder 的
.DS_Store 不是安装包的内容,却会被 os.walk 一起带进去。

跑法:python3 -m unittest discover -s plugins -v
"""
import json
import os
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import build  # noqa: E402


def make_plugin(root: str, name: str = "com.probe.demo", version: str = "1.0.0") -> str:
    """造一个带脚本、字节码缓存和 Finder 记录的最小插件。"""
    src = os.path.join(root, name)
    os.makedirs(os.path.join(src, "scripts"))
    os.makedirs(os.path.join(src, "__pycache__"))
    manifest = '{"schema":1,"id":"%s","name":"probe","version":"%s","kind":"capability"}\n' % (name, version)
    with open(os.path.join(src, "manifest.json"), "w", encoding="utf-8") as f:
        f.write(manifest)
    with open(os.path.join(src, "scripts", "run.sh"), "w", encoding="utf-8") as f:
        f.write("#!/bin/sh\necho hi\n")
    with open(os.path.join(src, "__pycache__", "run.cpython-312.pyc"), "wb") as f:
        f.write(b"\x00")
    with open(os.path.join(src, ".DS_Store"), "wb") as f:
        f.write(b"\x00")
    return src


class EntryNameTest(unittest.TestCase):
    def test_windows_relative_path_becomes_forward_slashes(self):
        self.assertEqual("scripts/rewrite_prompt.sh", build.entry_name("scripts\\rewrite_prompt.sh"))

    def test_posix_relative_path_is_left_alone(self):
        self.assertEqual("scripts/rewrite_prompt.sh", build.entry_name("scripts/rewrite_prompt.sh"))


class PackageTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = tmp.name
        make_plugin(self.root)
        module_root, module_dist = build.ROOT, build.DIST
        build.ROOT = self.root
        build.DIST = os.path.join(self.root, "dist")
        self.addCleanup(self._restore, module_root, module_dist)

    @staticmethod
    def _restore(module_root, module_dist):
        build.ROOT, build.DIST = module_root, module_dist

    def _names(self):
        zips = [f for f in os.listdir(build.DIST) if f.endswith(".zip")]
        self.assertEqual(1, len(zips), zips)
        with zipfile.ZipFile(os.path.join(build.DIST, zips[0])) as zf:
            return zf.namelist()

    def test_manifest_sits_at_the_zip_root(self):
        self.assertEqual(0, build.build())
        names = self._names()
        self.assertIn("manifest.json", names)
        self.assertIn("scripts/run.sh", names)

    def test_cache_and_finder_files_stay_out_of_the_package(self):
        self.assertEqual(0, build.build())
        names = self._names()
        left_overs = [n for n in names if "__pycache__" in n or n.endswith(".pyc") or n == ".DS_Store"]
        self.assertEqual([], left_overs)

    def test_windows_separators_never_reach_the_zip(self):
        # 安装器拒收含反斜杠的条目,而 Windows 上 os.path.relpath 给的就是反斜杠。
        # 这里把它打桩成 Windows 的返回值,让真正的打包路径自己走一遍。
        real = build.os.path.relpath

        def windows_relpath(path, start):
            return real(path, start).replace("/", "\\")

        build.os.path.relpath = windows_relpath
        self.addCleanup(setattr, build.os.path, "relpath", real)
        self.assertEqual(0, build.build())
        names = self._names()
        self.assertEqual([], [n for n in names if "\\" in n])
        self.assertIn("scripts/run.sh", names)

    def test_every_entry_is_a_relative_slash_path(self):
        # checkName 拒收绝对路径、反斜杠、冒号和 `..` 段
        self.assertEqual(0, build.build())
        for name in self._names():
            self.assertNotIn("\\", name)
            self.assertNotIn(":", name)
            self.assertFalse(name.startswith("/"), name)
            self.assertNotIn("..", name.split("/"))


class BrokenManifestTest(unittest.TestCase):
    """清单写坏了要报出是哪个插件、为什么。

    manifest.json 是手写的 JSON,写错是预期内的输入:App 侧的 PluginManifest 也按 fail-closed
    拒收这种清单。所以这里要一句人话,不是 json.decoder / KeyError 的栈 —— 栈还会让排在前面的
    插件打完、后面的一个都不打,打包的人看不出少的是哪个。
    """

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = tmp.name
        module_root, module_dist = build.ROOT, build.DIST
        build.ROOT = self.root
        build.DIST = os.path.join(self.root, "dist")
        self.addCleanup(PackageTest._restore, module_root, module_dist)

    def _manifest(self, text: str, name: str = "com.probe.broken") -> str:
        src = os.path.join(self.root, name)
        os.makedirs(src, exist_ok=True)
        with open(os.path.join(src, "manifest.json"), "w", encoding="utf-8") as f:
            f.write(text)
        return name

    def _report(self, name: str = "com.probe.broken") -> str:
        with self.assertRaises(SystemExit) as caught:
            build.build()
        message = str(caught.exception.code)
        self.assertIn(name, message, message)
        self.assertNotIn("Traceback", message)
        return message

    def test_truncated_json_reports_the_plugin(self):
        self._manifest('{"schema":1,"id":"com.probe.broken",\n')
        self._report()

    def test_missing_version_reports_the_field(self):
        self._manifest('{"schema":1,"id":"com.probe.broken"}')
        self.assertIn("version", self._report())

    def test_missing_id_reports_the_field(self):
        self._manifest('{"schema":1,"version":"1.0.0"}')
        self.assertIn("id", self._report())

    def test_json_that_is_not_an_object_is_reported(self):
        self._manifest('[1,2,3]')
        self._report()

    def test_the_report_names_the_plugin_that_is_broken(self):
        # 好的排在前、坏的排在后:报错指的是坏的那个,不是先撞上的第一个目录。
        make_plugin(self.root, name="com.probe.a-good")
        self._manifest('{"schema":1,"version":"1.0.0"}', name="com.probe.z-broken")
        self.assertIn("com.probe.z-broken", self._report("com.probe.z-broken"))


class FilenameFieldTest(BrokenManifestTest):
    """id 和 version 拼进产物文件名,所以形状也要在打包前卡住。

    这两个字段原来只查「有没有」,不查「长什么样」。手写的清单写成 "com.example/x" 时,
    拼出来的路径在 dist 下面多一层不存在的目录,打包的人拿到的是 FileNotFoundError 的栈;
    App 侧对同样的清单是拒收的(invalid_id),所以这里要的也是一句人话。
    version 同理:"../oops" 会把产物写到 dist 外面。
    """

    def test_id_with_a_path_separator_is_reported(self):
        # PluginManifestTest.invalidIdRejected 里的 "com/example"。
        self._manifest('{"schema":1,"id":"com.probe/escaped","name":"p","version":"1.0.0"}')
        self.assertIn("id", self._report())

    def test_id_that_cannot_form_a_path_is_reported(self):
        # 同一个测试里的 "../evil":App 拒收,打包这边也不能拿它拼文件名。
        self._manifest('{"schema":1,"id":"../evil","name":"p","version":"1.0.0"}')
        self.assertIn("id", self._report())

    def test_version_that_escapes_the_output_directory_is_reported(self):
        # PluginManifestTest.invalidSemanticVersionRejected 里的 "1.0";"../oops" 更糟。
        self._manifest('{"schema":1,"id":"com.probe.broken","name":"p","version":"../oops"}')
        self.assertIn("version", self._report())

    def test_two_part_version_is_reported(self):
        self._manifest('{"schema":1,"id":"com.probe.broken","name":"p","version":"1.0"}')
        self.assertIn("version", self._report())

    def test_id_that_is_not_a_string_is_reported(self):
        self._manifest('{"schema":1,"id":["com.probe.broken"],"name":"p","version":"1.0.0"}')
        self.assertIn("id", self._report())

    def test_the_real_plugins_still_build(self):
        # 卡形状不能把仓库里现有的插件挡在外面:两个官方插件的清单都要过。
        for name in ("com.mika.purge-lite", "mika.translate"):
            manifest = os.path.join(os.path.dirname(os.path.abspath(__file__)), name, "manifest.json")
            self.assertTrue(os.path.isfile(manifest), manifest)
            with open(manifest, encoding="utf-8") as f:
                m = json.load(f)
            self.assertTrue(build.ID_PATTERN.match(m["id"]), m["id"])
            self.assertTrue(build.VERSION_PATTERN.match(m["version"]), m["version"])


class DuplicateIdTest(unittest.TestCase):
    """两个插件目录声明同一个 id,产物文件名就相同,后打的静默盖掉先打的。

    dist 里只剩一个包,而打包的人看不出少了一个插件 —— 盖掉发生在写文件的时候,没有任何
    报错。App 侧 id 是全局唯一的(files/plugins/<id>/),所以重名是清单的问题,不是产物
    可以合并的。
    """

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = tmp.name
        module_root, module_dist = build.ROOT, build.DIST
        build.ROOT = self.root
        build.DIST = os.path.join(self.root, "dist")
        self.addCleanup(PackageTest._restore, module_root, module_dist)

    def test_the_second_plugin_is_reported_not_silently_merged(self):
        make_plugin(self.root, name="com.probe.alpha", version="1.0.0")
        # 目录名不同、清单里的 id 相同 —— 这正是复制目录改版本时最容易发生的事。
        make_plugin(self.root, name="com.probe.beta", version="2.0.0")
        with open(os.path.join(self.root, "com.probe.beta", "manifest.json"), "w",
                  encoding="utf-8") as f:
            f.write('{"schema":1,"id":"com.probe.alpha","name":"probe","version":"2.0.0",'
                    '"kind":"capability"}\n')
        with self.assertRaises(SystemExit) as caught:
            build.build()
        message = str(caught.exception.code)
        self.assertIn("com.probe.beta", message, message)
        self.assertIn("com.probe.alpha", message, message)
        self.assertNotIn("Traceback", message)

    def test_two_different_ids_still_build_two_packages(self):
        make_plugin(self.root, name="com.probe.alpha", version="1.0.0")
        make_plugin(self.root, name="com.probe.beta", version="2.0.0")
        self.assertEqual(0, build.build())
        self.assertEqual(
            ["com.probe.alpha-1.0.0.zip", "com.probe.beta-2.0.0.zip"],
            sorted(os.listdir(build.DIST)))


if __name__ == "__main__":
    unittest.main()
