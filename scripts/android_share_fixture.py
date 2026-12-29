"""Build a stand-alone synthetic gallery APK for emulator-only share tests.

Unlike adb's Intent.EXTRA_STREAM parser, Android app startActivity() sends
ClipData and an actual, scoped content-provider read grant to the receiver.
The provider exposes exactly one synthetic asset and has no device permissions.
Nothing in this module is packaged with the BAG application.
"""
from pathlib import Path
import os
import shutil
import subprocess
import tempfile
import zipfile


PACKAGE = "app.bag.smokegallery"

MANIFEST = """<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="app.bag.smokegallery">
    <uses-sdk android:minSdkVersion="23" android:targetSdkVersion="33" />
    <application android:label="BAG smoke gallery" android:allowBackup="false">
        <activity android:name=".ShareActivity" android:exported="true" />
        <provider android:name=".ClipProvider" android:authorities="app.bag.smokegallery.clip"
            android:exported="false" android:grantUriPermissions="true" />
    </application>
</manifest>
"""

SENDER = """package app.bag.smokegallery;
import android.app.Activity;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
public class ShareActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Uri uri = Uri.parse("content://app.bag.smokegallery.clip/BAG-smoke-video.mp4");
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setComponent(new ComponentName("app.bag.messenger",
            "app.bag.messenger.ShareMediaActivity"));
        share.setType("video/mp4");
        share.putExtra(Intent.EXTRA_STREAM, uri);
        share.setClipData(ClipData.newUri(getContentResolver(), "Smoke video", uri));
        if (!getIntent().getBooleanExtra("without_grant", false)) {
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        startActivity(share);
        finish();
    }
}
"""

PROVIDER = """package app.bag.smokegallery;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

public class ClipProvider extends ContentProvider {
    static final String NAME = "BAG-smoke-video.mp4";
    File clip;
    @Override public boolean onCreate() {
        clip = new File(getContext().getFilesDir(), NAME);
        try (InputStream input = getContext().getAssets().open(NAME);
             FileOutputStream output = new FileOutputStream(clip)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = input.read(buf)) != -1) output.write(buf, 0, n);
        } catch (IOException e) {
            throw new IllegalStateException("Could not initialize synthetic fixture", e);
        }
        return true;
    }
    private boolean matches(Uri uri) {
        return uri != null && ("/" + NAME).equals(uri.getPath());
    }
    @Override public String getType(Uri uri) {
        return matches(uri) ? "video/mp4" : null;
    }
    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] args, String sortOrder) {
        String[] columns = projection == null
            ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        MatrixCursor result = new MatrixCursor(columns);
        if (!matches(uri)) return result;
        Object[] row = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) row[i] = NAME;
            if (OpenableColumns.SIZE.equals(columns[i])) row[i] = clip.length();
        }
        result.addRow(row);
        return result;
    }
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!matches(uri) || !"r".equals(mode)) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(clip, ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
    @Override public int delete(Uri uri, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
"""


def run(*args):
    subprocess.check_call([str(arg) for arg in args])


def install_share_fixture(clip, adb):
    """Compile/sign/install the isolated fixture using the CI Android SDK."""
    sdk = Path(os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"])
    platforms = [p for p in (sdk / "platforms").glob("android-*")
                 if p.name[8:].isdigit() and (p / "android.jar").is_file()]
    android_jar = max(platforms, key=lambda p: int(p.name[8:])) / "android.jar"
    builds = [p for p in (sdk / "build-tools").iterdir()
              if all((p / tool).is_file() for tool in ("aapt2", "d8", "zipalign", "apksigner"))]
    tools = max(builds, key=lambda p: tuple(int(x) for x in p.name.split(".")[:3]
                                             if x.isdigit()))
    with tempfile.TemporaryDirectory(prefix="bag-smoke-gallery-") as temp:
        root = Path(temp)
        for sub in ("assets", "classes", "dex", "src"):
            (root / sub).mkdir()
        shutil.copyfile(clip, root / "assets" / "BAG-smoke-video.mp4")
        (root / "AndroidManifest.xml").write_text(MANIFEST, encoding="utf-8")
        (root / "src" / "ShareActivity.java").write_text(SENDER, encoding="utf-8")
        (root / "src" / "ClipProvider.java").write_text(PROVIDER, encoding="utf-8")
        run("javac", "-source", "8", "-target", "8", "-classpath", android_jar,
            "-d", root / "classes", *sorted((root / "src").glob("*.java")))
        run(tools / "d8", "--min-api", "23", "--lib", android_jar,
            "--output", root / "dex", *sorted((root / "classes").rglob("*.class")))
        unsigned = root / "unsigned.apk"
        aligned = root / "aligned.apk"
        signed = root / "signed.apk"
        run(tools / "aapt2", "link", "-I", android_jar, "--manifest", root / "AndroidManifest.xml",
            "-A", root / "assets", "-o", unsigned)
        with zipfile.ZipFile(unsigned, "a", compression=zipfile.ZIP_DEFLATED) as apk:
            apk.write(root / "dex" / "classes.dex", "classes.dex")
        run(tools / "zipalign", "-f", "4", unsigned, aligned)
        key = root / "smoke.jks"
        run("keytool", "-genkeypair", "-keystore", key, "-storepass", "android",
            "-keypass", "android", "-alias", "smokegallery", "-dname", "CN=BAG synthetic CI fixture",
            "-keyalg", "RSA", "-keysize", "2048", "-validity", "30", "-storetype", "JKS")
        run(tools / "apksigner", "sign", "--ks", key, "--ks-pass", "pass:android",
            "--key-pass", "pass:android", "--out", signed, aligned)
        adb("install", "-r", str(signed))
