import importlib.util
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "generate_adapter_validation_manifest.py"
SPEC = importlib.util.spec_from_file_location("adapter_manifest", SCRIPT)
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)

COMMIT = "a" * 40


class AdapterValidationManifestTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.project = self.root / "app"
        self.source = self.project / "src/main/java/com/google/ai/edge/gallery/data/cloud/CloudCapabilityDiscovery.kt"
        self.results = self.root / "results"
        self.source.parent.mkdir(parents=True)
        self.results.mkdir()
        self.source.write_text(
            'enum class GalleryAdapterTestCase(\\n'
            '  GEMINI_TEXT("CloudInferenceTransportTest", "geminiText"),\\n'
            '  OPENROUTER_TEXT("CloudInferenceTransportTest", "openRouterText"),\\n'
            '}\\n',
            encoding="utf-8",
        )

    def tearDown(self):
        self.temp.cleanup()

    def write_results(self, testcases):
        body = "".join(
            f'<testcase classname="com.example.{class_name}" name="{method}">{children}</testcase>'
            for class_name, method, children in testcases
        )
        (self.results / "TEST-results.xml").write_text(
            f"<testsuite>{body}</testsuite>", encoding="utf-8"
        )

    def build(self):
        return MODULE.build_manifest(self.project, self.results, COMMIT, "12345")

    def test_manifest_passes_only_when_every_registered_test_passed_once(self):
        self.write_results([
            ("CloudInferenceTransportTest", "geminiText", ""),
            ("CloudInferenceTransportTest", "openRouterText", ""),
        ])
        manifest = self.build()
        self.assertEqual("passed", manifest["overallStatus"])
        self.assertEqual(2, manifest["passedTestCount"])

    def test_missing_test_fails_closed(self):
        self.write_results([("CloudInferenceTransportTest", "geminiText", "")])
        manifest = self.build()
        self.assertEqual("failed", manifest["overallStatus"])
        self.assertEqual("missing", manifest["tests"][1]["status"])

    def test_skipped_and_failed_tests_do_not_count_as_passed(self):
        self.write_results([
            ("CloudInferenceTransportTest", "geminiText", '<skipped/>'),
            ("CloudInferenceTransportTest", "openRouterText", '<failure message="no"/>'),
        ])
        manifest = self.build()
        self.assertEqual("failed", manifest["overallStatus"])
        self.assertEqual(["skipped", "failed"], [item["status"] for item in manifest["tests"]])

    def test_duplicate_execution_is_ambiguous_and_fails_closed(self):
        self.write_results([
            ("CloudInferenceTransportTest", "geminiText", ""),
            ("CloudInferenceTransportTest", "geminiText", ""),
            ("CloudInferenceTransportTest", "openRouterText", ""),
        ])
        manifest = self.build()
        self.assertEqual("failed", manifest["overallStatus"])
        self.assertEqual("ambiguous", manifest["tests"][0]["status"])

    def test_invalid_revision_is_rejected(self):
        with self.assertRaises(ValueError):
            MODULE.build_manifest(self.project, self.results, "short", "12345")


if __name__ == "__main__":
    unittest.main()
