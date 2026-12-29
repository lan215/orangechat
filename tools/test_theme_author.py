"""Regression checks for theme authoring and compatibility validation."""
import json
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[1]
IMAGE = ROOT / "release/watermelonchat-themes/previews/mint-morning-preview.png"
BUILDERS = [ROOT / "tools/build_theme_from_image.py"] + [
    ROOT / folder / "skills/watermelonchat-theme-author/scripts/build_theme_from_image.py"
    for folder in (".agents", ".codebuddy")
]


class ThemeAuthorTest(unittest.TestCase):
    def test_checkers_follow_a_changed_repository_version_without_requiring_gradle(self):
        demo = ROOT / "release/watermelonchat-themes/mint-morning-1.0.0.zip"
        with tempfile.TemporaryDirectory() as out:
            gradle = Path(out) / "app/build.gradle.kts"
            gradle.parent.mkdir()
            gradle.write_text('applicationId = "me.rerere.orangechat"\nversionName = "99.0.1"\n', encoding="utf-8")
            for builder in BUILDERS[1:]:
                checker = Path(out) / builder.relative_to(ROOT).with_name("check_theme.py")
                checker.parent.mkdir(parents=True)
                checker.write_bytes(builder.with_name("check_theme.py").read_bytes())
                with self.subTest(checker=checker):
                    result = subprocess.run(
                        [sys.executable, str(checker), str(demo)], capture_output=True, text=True,
                    )
                    self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
                    self.assertIn("compatibility.maxAppVersion", result.stdout)
                    self.assertIn("99.0.1", result.stdout)

    def test_checker_accepts_current_app_at_both_bounds_and_rejects_other_versions(self):
        gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
        version = re.search(r'^\s*versionName\s*=\s*"([^"]+)"', gradle, re.MULTILINE).group(1)
        demo = ROOT / "release/watermelonchat-themes/mint-morning-1.0.0.zip"
        with tempfile.TemporaryDirectory() as out:
            package = Path(out) / "exact-version.zip"
            with zipfile.ZipFile(demo) as source, zipfile.ZipFile(package, "w") as archive:
                for name in source.namelist():
                    data = source.read(name)
                    if name == "manifest.json":
                        manifest = json.loads(data)
                        manifest["compatibility"] = {"minAppVersion": version, "maxAppVersion": version}
                        data = json.dumps(manifest).encode()
                    archive.writestr(name, data)
            for builder in BUILDERS[1:]:
                checker = builder.with_name("check_theme.py")
                for target, expected in [(None, 0), (version, 0), ("2.2.11", 1), ("99.0.0", 1), ("bad", 2)]:
                    args = ["--app-version", target] if target else []
                    with self.subTest(checker=checker, target=target):
                        result = subprocess.run(
                            [sys.executable, str(checker), str(package), *args], capture_output=True, text=True,
                        )
                        self.assertEqual(result.returncode, expected, result.stdout + result.stderr)
                        if expected == 1:
                            self.assertIn(target, result.stdout)
                            self.assertIn("compatibility.", result.stdout)

    def run_builder(self, script, destination, *args):
        return subprocess.run(
            [sys.executable, str(script), "--light", str(IMAGE), "--name", "Review",
             "--id", "com.example.review", "--out", destination, "--no-fonts", *args],
            capture_output=True, text=True,
        )

    def test_unset_and_blank_author_never_create_a_package(self):
        for builder in BUILDERS:
            for args in [(), ("--author", "   "), ("--author", "OrangeChat Demo")]:
                with self.subTest(builder=builder, args=args), tempfile.TemporaryDirectory() as out:
                    result = self.run_builder(builder, out, *args)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn("--author", result.stderr)
                    self.assertFalse(list(Path(out).glob("*.zip")))

    def test_author_is_preserved_in_manifest(self):
        for builder in BUILDERS:
            author = "Example Author"
            with self.subTest(builder=builder), tempfile.TemporaryDirectory() as out:
                result = self.run_builder(builder, out, "--author", f"  {author}  ")
                self.assertEqual(result.returncode, 0, result.stderr)
                package = next(Path(out).glob("*.zip"))
                with zipfile.ZipFile(package) as archive:
                    self.assertEqual(json.loads(archive.read("manifest.json"))["author"], author)
                checker = builder.parent / "check_theme.py"
                if checker.is_file():
                    checked = subprocess.run(
                        [sys.executable, str(checker), str(package)],
                        capture_output=True, text=True,
                    )
                    self.assertEqual(checked.returncode, 0, checked.stdout + checked.stderr)


if __name__ == "__main__":
    unittest.main()
