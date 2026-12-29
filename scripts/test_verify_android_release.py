"""Regression tests for APK permission and ZIP validation."""
import io
import unittest
import warnings
import zipfile

from verify_android_release import verify_manifest_permissions, verify_zip_structure


class SecurityChecksTest(unittest.TestCase):
    baseline = "uses-permission: name='android.permission.INTERNET'\n"

    def test_expected_permissions_allowed(self):
        verify_manifest_permissions(
            self.baseline
            + "uses-permission: name='android.permission.REQUEST_INSTALL_PACKAGES'\n"
            + "uses-permission: name='android.permission.CAMERA'\n"
            + "uses-permission: name='android.permission.READ_MEDIA_IMAGES'\n",
            ""
        )

    def test_sms_permission_rejected(self):
        with self.assertRaisesRegex(AssertionError, "READ_SMS"):
            verify_manifest_permissions(
                self.baseline + "uses-permission-sdk-23: name='android.permission.READ_SMS'\n", "")

    def test_accessibility_service_binding_rejected(self):
        with self.assertRaisesRegex(AssertionError, "BIND_ACCESSIBILITY_SERVICE"):
            verify_manifest_permissions(
                self.baseline,
                'A: android:permission(0x01010006)="android.permission.BIND_ACCESSIBILITY_SERVICE"')

    def test_missing_inspection_output_rejected(self):
        with self.assertRaisesRegex(AssertionError, "Unable to inspect"):
            verify_manifest_permissions("", "")

    @staticmethod
    def archive(entries):
        stream = io.BytesIO()
        with warnings.catch_warnings():
            warnings.simplefilter("ignore", UserWarning)
            with zipfile.ZipFile(stream, "w") as z:
                for n in entries:
                    z.writestr(n, b"fixture")
        stream.seek(0)
        return stream

    def test_valid_apk_structure(self):
        verify_zip_structure(self.archive(["AndroidManifest.xml", "classes.dex", "assets/pics/p.png"]))

    def test_duplicate_and_traversal_rejected(self):
        for entries in [
            ["AndroidManifest.xml", "classes.dex", "classes.dex"],
            ["AndroidManifest.xml", "../classes.dex"],
            ["AndroidManifest.xml", "assets\\file"],
            ["classes.dex"],
        ]:
            with self.subTest(entries=entries), self.assertRaises(AssertionError):
                verify_zip_structure(self.archive(entries))


if __name__ == "__main__":
    unittest.main()
