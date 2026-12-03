import pathlib
import plistlib
import unittest


class ShareActivationTest(unittest.TestCase):
    def test_multiple_web_urls_are_eligible(self):
        plist = pathlib.Path(__file__).resolve().parents[2] / "ShareExtension" / "Info.plist"
        with plist.open("rb") as source:
            attributes = plistlib.load(source)["NSExtension"]["NSExtensionAttributes"]
        rule = attributes["NSExtensionActivationRule"]
        self.assertTrue(rule["NSExtensionActivationSupportsText"])
        self.assertGreaterEqual(rule["NSExtensionActivationSupportsWebURLWithMaxCount"], 2)


if __name__ == "__main__":
    unittest.main()
