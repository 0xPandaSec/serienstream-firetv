import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Rewrite-Eintrag-Normalisierung fuer APKs unter Windows:
 *  - aapt2 schreibt Asset-Namen mit '\' -> wird zu '/' normalisiert
 *    (Androids AssetManager findet assets/img\x.jpg sonst nicht)
 *  - resources.arsc und *.dex bleiben STORED (ungecompressiert, wie Android es will)
 *  - optional wird eine zusaetzliche Datei als STORED-Eintrag angehaengt (classes.dex)
 *
 * Hintergrund: .NET Framework 4.x (Windows PowerShell 5.1) ignoriert hier
 * CompressionLevel.NoCompression und deflateed trotzdem — deshalb Java.
 *
 * Aufruf: java FixApkZip <in.apk> <out.apk> [--dexdir <dex-Verzeichnis>]
 *        oder: java FixApkZip <in.apk> <out.apk> <extraName> <extraDatei>
 *
 * --dexdir haengt ALLE classes*.dex aus dem Verzeichnis als STORED-Eintraege an
 * (Multidex: classes.dex, classes2.dex, ...).
 */
public final class FixApkZip {

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Aufruf: java FixApkZip <in.apk> <out.apk> [--dexdir <dir> | <extraName> <extraDatei>]");
            System.exit(2);
        }
        String inPath = args[0];
        String outPath = args[1];

        ZipInputStream zin = new ZipInputStream(new BufferedInputStream(new FileInputStream(inPath)));
        ZipOutputStream zout = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(outPath)));
        byte[] buf = new byte[65536];
        ZipEntry e;
        while ((e = zin.getNextEntry()) != null) {
            String name = e.getName().replace('\\', '/');
            boolean store = name.endsWith("resources.arsc") || name.endsWith(".dex");
            int n;
            if (store) {
                // alles puffern, CRC + Groesse setzen, dann stored schreiben
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                while ((n = zin.read(buf)) > 0) bos.write(buf, 0, n);
                byte[] data = bos.toByteArray();
                CRC32 crc = new CRC32();
                crc.update(data);
                ZipEntry out = new ZipEntry(name);
                out.setMethod(ZipEntry.STORED);
                out.setSize(data.length);
                out.setCompressedSize(data.length);
                out.setCrc(crc.getValue());
                zout.putNextEntry(out);
                zout.write(data);
                zout.closeEntry();
            } else {
                ZipEntry out = new ZipEntry(name);
                out.setMethod(ZipEntry.DEFLATED);
                zout.putNextEntry(out);
                while ((n = zin.read(buf)) > 0) zout.write(buf, 0, n);
                zout.closeEntry();
            }
        }
        zin.close();

        // Extra-Dateien anhaengen: --dexdir <dir> (alle classes*.dex) oder <name> <datei>
        int ai = 2;
        if (ai < args.length && "--dexdir".equals(args[ai])) {
            java.io.File dir = new java.io.File(args[ai + 1]);
            java.io.File[] dexFiles = dir.listFiles();
            if (dexFiles != null) {
                java.util.Arrays.sort(dexFiles);
                for (java.io.File f : dexFiles) {
                    if (f.getName().startsWith("classes") && f.getName().endsWith(".dex")) {
                        addStored(zout, f.getName(), f);
                    }
                }
            }
        } else if (args.length >= 4) {
            addStored(zout, args[2], new java.io.File(args[3]));
        }

        zout.close();
        System.out.println("FixApkZip: " + inPath + " -> " + outPath);
    }

    private static void addStored(ZipOutputStream zout, String name, java.io.File f) throws Exception {
        InputStream fis = new BufferedInputStream(new FileInputStream(f));
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int m;
        while ((m = fis.read(buf)) > 0) bos.write(buf, 0, m);
        fis.close();
        byte[] data = bos.toByteArray();
        CRC32 crc = new CRC32();
        crc.update(data);
        ZipEntry out = new ZipEntry(name);
        out.setMethod(ZipEntry.STORED);
        out.setSize(data.length);
        out.setCompressedSize(data.length);
        out.setCrc(crc.getValue());
        zout.putNextEntry(out);
        zout.write(data);
        zout.closeEntry();
        System.out.println("  + " + name + " (" + data.length + " Bytes, STORED)");
    }
}
