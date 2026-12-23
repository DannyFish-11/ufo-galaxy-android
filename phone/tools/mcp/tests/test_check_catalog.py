# SPDX-License-Identifier: Apache-2.0
# Copyright (c) 2026 Mika authors
"""Tests for tools/mcp/check_catalog.py — offline validation and probe classification."""

import json
import os
import shutil
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

import check_catalog  # noqa: E402


LOCALES = ["en", "zh", "zh-Hant", "ar", "fa", "ja", "ko", "es", "pt", "ru", "id", "tr", "vi"]


def copy(text):
    return {loc: text for loc in LOCALES}


def preset(pid="svc", transport="streamable-http", endpoint="https://api.example.com/mcp",
           auth="oauth", fields=(), command=(), package=None):
    p = {
        "id": pid,
        "name": "Example",
        "summary": copy("Example service"),
        "category": "dev",
        "transport": transport,
        "auth": auth,
        "officialSource": "https://example.com/docs",
    }
    if transport == "stdio":
        p["command"] = list(command) or ["svc"]
        if package:
            p["packageSpec"] = package
    else:
        p["endpoint"] = endpoint
    if fields:
        p["fields"] = [dict(f, label=copy(f.get("label", "Field"))) for f in fields]
    return p


class ValidateCatalogTest(unittest.TestCase):
    def test_validPresetPasses(self):
        catalog = {"formatVersion": 1, "presets": [preset()]}
        report = check_catalog.validate_catalog(catalog)
        self.assertTrue(report["ok"], report)
        self.assertEqual(report["valid"], 1)

    def test_invalidTransportIsFlagged(self):
        catalog = {"formatVersion": 1, "presets": [preset(), preset("bad", transport="bogus")]}
        report = check_catalog.validate_catalog(catalog)
        self.assertFalse(report["ok"])
        self.assertEqual(report["valid"], 1)
        self.assertEqual(report["invalid"][0]["id"], "bad")

    def test_missingLocaleIsFlagged(self):
        p = preset()
        p["summary"].pop("ar")
        report = check_catalog.validate_catalog({"formatVersion": 1, "presets": [p]})
        self.assertFalse(report["ok"])
        self.assertIn("missing locales", report["invalid"][0]["reason"])

    def test_duplicateIdIsFlagged(self):
        catalog = {"formatVersion": 1, "presets": [preset(), preset()]}
        report = check_catalog.validate_catalog(catalog)
        self.assertFalse(report["ok"])
        self.assertEqual(report["valid"], 1)

    def test_secretCannotEnterUrl(self):
        p = preset("x", auth="fields", endpoint="https://{{key}}.example.com",
                   fields=[{"id": "key", "secret": True, "required": True, "target": "url", "name": ""}])
        report = check_catalog.validate_catalog({"formatVersion": 1, "presets": [p]})
        self.assertFalse(report["ok"])

    def test_badVersionFails(self):
        p = preset("x", transport="stdio", package={"ecosystem": "npm", "name": "p", "version": "latest", "source": "https://example.com"})
        report = check_catalog.validate_catalog({"formatVersion": 1, "presets": [p]})
        self.assertFalse(report["ok"])


class ClassifyProbeTest(unittest.TestCase):
    def test_networkFailuresAreNeverVerified(self):
        for kind in ("network_error", "http_error", "timeout"):
            self.assertEqual(check_catalog.classify_probe(kind, "x"), "unreachable", kind)
            self.assertNotEqual(check_catalog.classify_probe(kind, "x"), "verified")

    def test_verifiedOnlyForRealHandshake(self):
        self.assertEqual(check_catalog.classify_probe("mcp_ok"), "verified")
        self.assertEqual(check_catalog.classify_probe("not_mcp"), "unsupported")

    def test_unknownKindFallsBackToUnsupported(self):
        self.assertEqual(check_catalog.classify_probe("something_else"), "unsupported")

    def test_oauthDiscoveryIsAuthRequiredNotVerified(self):
        self.assertEqual(check_catalog.classify_probe("oauth_ok", "x", "oauth"), "auth_required")

    def test_missingClientRegistrationOnlyPassesForTokenPresets(self):
        # The app signs in as a dynamically registered client; without registration only a user token works.
        self.assertEqual(check_catalog.classify_probe("oauth_no_registration", "x", "oauth"), "unsupported")
        self.assertEqual(check_catalog.classify_probe("oauth_no_registration", "x", "fields"), "auth_required")

    def test_unauthenticatedOrTemplatedEndpointsAreUnsupported(self):
        self.assertEqual(check_catalog.classify_probe("oauth_unusable", "x", "fields"), "unsupported")
        self.assertEqual(check_catalog.probe_http("https://{{tenant}}.example.com/mcp", 1)[0], "templated")


class DiscoverOAuthTest(unittest.TestCase):
    def setUp(self):
        self.docs = {}
        self._orig = check_catalog._get_json
        check_catalog._get_json = lambda url, timeout: self.docs.get(url)

    def tearDown(self):
        check_catalog._get_json = self._orig

    def test_resourceMetadataWithRegistrationIsOk(self):
        self.docs["https://mcp.example.com/.well-known/oauth-protected-resource/mcp"] = {
            "resource": "https://mcp.example.com/mcp", "authorization_servers": ["https://auth.example.com"]}
        self.docs["https://auth.example.com/.well-known/oauth-authorization-server"] = {
            "authorization_endpoint": "https://auth.example.com/a", "token_endpoint": "https://auth.example.com/t",
            "registration_endpoint": "https://auth.example.com/r"}
        kind, _ = check_catalog.discover_oauth("https://mcp.example.com/mcp", "", 1)
        self.assertEqual(kind, "oauth_ok")

    def test_resourceMetadataHintFromHeaderIsFollowed(self):
        self.docs["https://mcp.example.com/meta"] = {"authorization_servers": ["https://auth.example.com"]}
        self.docs["https://auth.example.com/.well-known/openid-configuration"] = {
            "authorization_endpoint": "https://auth.example.com/a", "token_endpoint": "https://auth.example.com/t"}
        kind, _ = check_catalog.discover_oauth(
            "https://mcp.example.com/mcp", 'Bearer resource_metadata="https://mcp.example.com/meta"', 1)
        self.assertEqual(kind, "oauth_no_registration")

    def test_plainRestUnauthorizedIsNotMcp(self):
        kind, _ = check_catalog.discover_oauth("https://api.example.com/v1", "Bearer", 1)
        self.assertEqual(kind, "oauth_unusable")

    def test_originAuthorizationServerFallbackNeedsRegistration(self):
        self.docs["https://mcp.example.com/.well-known/oauth-authorization-server"] = {
            "authorization_endpoint": "https://mcp.example.com/a", "token_endpoint": "https://mcp.example.com/t"}
        self.assertEqual(check_catalog.discover_oauth("https://mcp.example.com/v1/mcp", "", 1)[0], "oauth_unusable")
        self.docs["https://mcp.example.com/.well-known/oauth-authorization-server"]["registration_endpoint"] = "https://mcp.example.com/r"
        self.assertEqual(check_catalog.discover_oauth("https://mcp.example.com/v1/mcp", "", 1)[0], "oauth_ok")


class RunTest(unittest.TestCase):
    def test_runOfflineOnValidCatalog(self):
        out = check_catalog.run(json.dumps({"formatVersion": 1, "presets": [preset()]}), online=False)
        report = json.loads(out)
        self.assertTrue(report["ok"])
        self.assertNotIn("probed", report)

    def test_runRejectsWrongFormatVersion(self):
        out = check_catalog.run(json.dumps({"formatVersion": 99, "presets": []}))
        report = json.loads(out)
        self.assertFalse(report["ok"])


class BundledCatalogTest(unittest.TestCase):
    """The shipped asset against the locale rule the gate enforces.

    tools/mcp has no CI job, and the Kotlin twin of this check
    (McpCatalogAssetsTest.everyPresetHasAllLocaleCopyAndValidOfficialSource) needs Gradle, so this is
    the copy that actually runs wherever the suite runs. Adding a locale to LOCALES without writing
    its copy reports all 74 presets invalid, which is a loud failure here instead of a silent English
    fallback in the app.
    """

    ASSET = os.path.join(
        os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))),
        "app", "src", "main", "assets", "mcp", "catalog.json",
    )

    def bundled(self):
        with open(self.ASSET, encoding="utf-8") as fh:
            return json.load(fh)

    def test_bundledCatalogCoversEveryLocale(self):
        report = check_catalog.validate_catalog(self.bundled())
        self.assertTrue(report["ok"], report["invalid"][:3])
        self.assertEqual(report["total"], report["valid"])

    def test_everyRequiredLocaleIsPresentOnEveryPreset(self):
        # Asserted directly, not only through the gate, so a future loosening of validate_catalog's
        # locale rule cannot quietly take this coverage with it.
        for p in self.bundled()["presets"]:
            for loc in check_catalog.LOCALES:
                self.assertIn(loc, p["summary"], f"{p['id']}: summary missing {loc}")
                for f in p.get("fields", []):
                    self.assertIn(loc, f["label"], f"{p['id']}.{f['id']}: label missing {loc}")


class RequireOnlineTest(unittest.TestCase):
    """--require-online judges the online probe, so it cannot stand on its own."""

    def setUp(self):
        self.dir = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.dir, ignore_errors=True)
        # Same save/restore shape as DiscoverOAuthTest: the probe is a module global callers reach by name.
        original = check_catalog.probe_http
        self.addCleanup(setattr, check_catalog, "probe_http", original)

    def stub_probe(self, kind):
        check_catalog.probe_http = lambda endpoint, timeout, transport="streamable-http": (kind, "")

    def catalog_file(self, presets):
        path = os.path.join(self.dir, "catalog.json")
        with open(path, "w", encoding="utf-8") as fh:
            json.dump({"formatVersion": 1, "presets": presets}, fh)
        return path

    def run_main(self, argv):
        return check_catalog.main([*argv, "--output", os.path.join(self.dir, "report.json")])

    def test_requireOnlineWithoutOnlineIsRejected(self):
        # An offline run carries no per-preset status, so the gate used to exit 0 having probed nothing.
        with self.assertRaises(SystemExit) as caught:
            self.run_main([self.catalog_file([preset()]), "--require-online"])
        self.assertNotEqual(0, caught.exception.code)

    def test_requireOnlinePassesWhenEveryPresetVerifies(self):
        # The documented combination still runs: one probe, verified, exit 0.
        self.stub_probe("mcp_ok")
        self.assertEqual(0, self.run_main([self.catalog_file([preset()]), "--online", "--require-online"]))

    def test_requireOnlineFailsWhenAPresetIsUnreachable(self):
        # The gate still bites: an unreachable preset is not a verified one.
        self.stub_probe("network_error")
        self.assertEqual(1, self.run_main([self.catalog_file([preset()]), "--online", "--require-online"]))

    def test_stdioPresetIsTheOneExemption(self):
        # A stdio preset runs locally, so the probe cannot judge it; it must not fail the gate.
        self.stub_probe("mcp_ok")
        local = preset("local", transport="stdio")
        self.assertEqual(0, self.run_main([self.catalog_file([local]), "--online", "--require-online"]))

    def test_unsupportedRemotePresetIsNotExempt(self):
        # The exemption is stdio only: "unsupported" alone must still fail, or the gate stops meaning
        # anything for a server that answered but is not MCP.
        self.stub_probe("not_mcp")
        self.assertEqual(1, self.run_main([self.catalog_file([preset()]), "--online", "--require-online"]))


if __name__ == "__main__":
    unittest.main()
