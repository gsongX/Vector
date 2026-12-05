package org.matrix.vector.legacy;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import pxb.android.axml.AxmlWriter;
import pxb.android.axml.NodeVisitor;

public class LegacyDelegateImplTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private File apk(String entryName, byte[] content) throws Exception {
        File file = tmp.newFile("module.apk");
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file))) {
            zip.putNextEntry(new ZipEntry(entryName));
            zip.write(content);
            zip.closeEntry();
        }
        return file;
    }

    private static final String ANDROID = "http://schemas.android.com/apk/res/android";

    /** A binary manifest whose application carries one meta-data: name, an int or string value. */
    private File apkWithMetaData(String name, int type, Object value) throws Exception {
        AxmlWriter writer = new AxmlWriter();
        writer.ns("android", ANDROID, -1);
        NodeVisitor manifest = writer.child(null, "manifest");
        manifest.attr(null, "package", -1, NodeVisitor.TYPE_STRING, "com.example.module");
        NodeVisitor application = manifest.child(null, "application");
        NodeVisitor metaData = application.child(null, "meta-data");
        metaData.attr(ANDROID, "name", 0x01010003, NodeVisitor.TYPE_STRING, name);
        metaData.attr(ANDROID, "value", 0x01010024, type, value);
        metaData.end();
        application.end();
        manifest.end();
        writer.end();
        return apk("AndroidManifest.xml", writer.toByteArray());
    }

    @Test
    public void aMinimumVersionAbove92AsksForTheNewPreferences() throws Exception {
        assertTrue(LegacyDelegateImpl.usesNewXSharedPreferences(
                apkWithMetaData("xposedminversion", NodeVisitor.TYPE_FIRST_INT, 93)));
    }

    @Test
    public void aMinimumVersionOf92AsksForNothing() throws Exception {
        assertFalse(LegacyDelegateImpl.usesNewXSharedPreferences(
                apkWithMetaData("xposedminversion", NodeVisitor.TYPE_FIRST_INT, 92)));
    }

    @Test
    public void xposedSharedPrefsAsksForTheNewPreferences() throws Exception {
        assertTrue(LegacyDelegateImpl.usesNewXSharedPreferences(
                apkWithMetaData("xposedsharedprefs", NodeVisitor.TYPE_INT_BOOLEAN, true)));
    }

    @Test
    public void anApkWithoutAManifestAsksForNothing() throws Exception {
        File apk = apk("classes.dex", new byte[] {0});

        assertFalse(LegacyDelegateImpl.usesNewXSharedPreferences(apk));
    }

    @Test
    public void aMalformedManifestAsksForNothing() throws Exception {
        File apk = apk("AndroidManifest.xml", "not binary xml".getBytes(StandardCharsets.US_ASCII));

        assertFalse(LegacyDelegateImpl.usesNewXSharedPreferences(apk));
    }
}
