import com.reandroid.apk.ApkModule;
import com.reandroid.archive.ByteInputSource;
import com.reandroid.arsc.chunk.xml.ResXmlAttribute;
import com.reandroid.arsc.chunk.xml.ResXmlElement;
import com.reandroid.arsc.value.ValueType;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

public final class PackageWallrace {
    private static final String BASE = "com.francis.blocade";
    private static final String EDITION = BASE + ".wallrace";
    private static final int NAME = 0x01010003;
    private static final int AUTHORITIES = 0x01010018;
    private static final int EXPORTED = 0x01010010;

    public static void main(String[] args) throws Exception {
        if (args.length != 5)
            throw new IllegalArgumentException("Usage: PackageWallrace merged.apk classes.dex native.so bundle output.apk");
        try (ApkModule apk = ApkModule.loadApkFile(new File(args[0]))) {
            var manifest = apk.getAndroidManifest();
            if (apk.getVersionCode() != 39 || !BASE.equals(manifest.getPackageName())
                    || !(BASE + ".MainActivity").equals(manifest.getMainActivityClassName()))
                throw new IllegalArgumentException("Unexpected Blocade manifest");

            // Component class names belong to the existing dex namespace. Authorities and
            // the app's signature permission must be unique on the device.
            var root = manifest.getApplicationElement().getParentElement();
            var attributes = root.recursiveAttributes();
            while (attributes.hasNext()) {
                ResXmlAttribute attribute = attributes.next();
                if (attribute.getValueType() != ValueType.STRING) continue;
                String value = attribute.getValueString();
                if (attribute.getNameId() == AUTHORITIES && value.startsWith(BASE + "."))
                    attribute.setValueAsString(EDITION + value.substring(BASE.length()));
                if ((BASE + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION").equals(value))
                    attribute.setValueAsString(EDITION + value.substring(BASE.length()));
            }
            manifest.setPackageName(EDITION);
            manifest.setApplicationClassName("com.francis.blocade.MainApplication");
            manifest.setApplicationLabel("Blocade · Wallrace");
            apk.setExtractNativeLibs(true);

            ResXmlElement app = manifest.getApplicationElement();
            boolean updatesFound = false;
            var metadata = app.getElements("meta-data");
            while (metadata.hasNext()) {
                ResXmlElement item = metadata.next();
                ResXmlAttribute name = item.searchAttributeByResourceId(NAME);
                if (name != null && "expo.modules.updates.ENABLED".equals(name.getValueString())) {
                    ResXmlAttribute value = item.searchAttributeByResourceId(0x01010024);
                    if (value == null) throw new IllegalArgumentException("Expo updates metadata has no value");
                    value.setValueAsBoolean(false);
                    updatesFound = true;
                }
            }
            if (!updatesFound) throw new IllegalArgumentException("Expo updates metadata missing");
            app.getOrCreateAndroidAttribute("usesCleartextTraffic", android.R.attr.usesCleartextTraffic)
                    .setValueAsBoolean(true);
            ResXmlElement provider = app.newElement("provider");
            provider.createAndroidAttribute("name", NAME).setValueAsString("org.wallrace.lab.WallraceEntryProvider");
            provider.createAndroidAttribute("authorities", AUTHORITIES).setValueAsString(EDITION + ".entry");
            provider.createAndroidAttribute("exported", EXPORTED).setValueAsBoolean(false);
            int dexIndex = 2;
            while (apk.containsFile("classes" + dexIndex + ".dex")) dexIndex++;
            apk.add(new ByteInputSource(Files.readAllBytes(Path.of(args[1])), "classes" + dexIndex + ".dex"));
            apk.add(new ByteInputSource(Files.readAllBytes(Path.of(args[2])),
                    "lib/arm64-v8a/libwallrace-session.so"));
            apk.removeInputSource("assets/index.android.bundle");
            apk.add(new ByteInputSource(Files.readAllBytes(Path.of(args[3])),
                    "assets/index.android.bundle"));
            apk.setApkSignatureBlock(null);
            apk.refreshManifest();
            apk.writeApk(new File(args[4]));
        }
    }
}
