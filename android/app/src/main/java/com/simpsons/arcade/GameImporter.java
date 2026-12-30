package com.simpsons.arcade;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Installs the game from a ZIP that holds your own copy of The Simpsons Arcade (XBLA)
 * extracted: default.xex at the root (or inside one top-level folder), with the game archives somewhere below it.
 *
 * The ZIP is extracted into a staging folder, checked, and only then moved into place.
 * If anything fails, the previous installation is kept. No Android dependencies, so it
 * is tested on the host (android/host-tests).
 */
public final class GameImporter {

    /**
     * Provisional: the Earthworm size and SHA-1 do not apply to The Simpsons Arcade. Until this binary's values are
     * known, default.xex is checked only for the XEX2 magic, and the game files for the .SR archives.
     */
    static final byte[] XEX_MAGIC = {'X', 'E', 'X', '2'};

    public interface Progress {
        /** rawBytes: bytes read from the ZIP so far. totalBytes: ZIP size, or -1 if unknown. */
        void onProgress(long rawBytes, long totalBytes, String entryName);
    }

    public static final class ImportException extends IOException {
        public ImportException(String message) {
            super(message);
        }
    }

    private GameImporter() {}

    /** True when the game folder already has default.xex and the game archives. */
    public static boolean isInstalled(File gameDir) {
        File xex = new File(gameDir, "default.xex");
        return xex.isFile() && hasXexMagic(xex) && hasData(gameDir);
    }

    /** Same as above with the expected default.xex values (the tests use other values). */
    public static void importZip(InputStream zip, long zipSize, File gameDir, Progress progress)
            throws IOException {
        File parent = gameDir.getAbsoluteFile().getParentFile();
        String name = gameDir.getName();
        File staging = new File(parent, name + ".import");
        File old = new File(parent, name + ".old");

        deleteRecursively(staging);
        mkdirs(staging);
        try {
            extract(zip, zipSize, staging, progress);
            File root = findRoot(staging);
            validate(root);

            deleteRecursively(old);
            boolean hadOld = gameDir.exists();
            if (hadOld && !gameDir.renameTo(old)) {
                throw new ImportException("No se pudo apartar la instalación anterior");
            }
            if (!root.renameTo(gameDir)) {
                if (hadOld) old.renameTo(gameDir);  // put the previous install back
                throw new ImportException("No se pudo instalar el juego");
            }
        } finally {
            deleteRecursively(staging);
        }
        deleteRecursively(old);
    }

    private static void extract(InputStream zip, long zipSize, File dest, Progress progress)
            throws IOException {
        CountingInputStream counter = new CountingInputStream(zip);
        byte[] buf = new byte[1 << 16];
        boolean any = false;
        try (ZipInputStream zin = new ZipInputStream(new BufferedInputStream(counter))) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                any = true;
                String name = e.getName();
                if (isJunk(name)) continue;  // macOS metadata: __MACOSX/ and ._ files
                File out = resolve(dest, name);
                if (e.isDirectory()) {
                    mkdirs(out);
                    continue;
                }
                mkdirs(out.getParentFile());
                try (OutputStream os = new BufferedOutputStream(new FileOutputStream(out))) {
                    int n;
                    while ((n = zin.read(buf)) != -1) {
                        os.write(buf, 0, n);
                        if (progress != null) progress.onProgress(counter.count, zipSize, name);
                    }
                }
            }
        } catch (java.util.zip.ZipException e) {
            throw new ImportException("El archivo no es un ZIP válido");
        }
        if (!any) throw new ImportException("El ZIP está vacío");
    }

    private static boolean isJunk(String name) {
        String n = name.replace('\\', '/');
        if (n.startsWith("__MACOSX/")) return true;
        String last = n.substring(n.lastIndexOf('/') + 1);
        return last.startsWith("._");
    }

    /** Resolves an entry name inside [base] and refuses paths that leave it ("zip slip"). */
    static File resolve(File base, String entryName) throws IOException {
        String n = entryName.replace('\\', '/');
        if (n.startsWith("/") || n.matches("^[A-Za-z]:.*")) {
            throw new ImportException("Ruta no permitida en el ZIP: " + entryName);
        }
        File f = new File(base, n);
        String canonicalBase = base.getCanonicalPath();
        String canonical = f.getCanonicalPath();
        if (!canonical.equals(canonicalBase) && !canonical.startsWith(canonicalBase + File.separator)) {
            throw new ImportException("Ruta no permitida en el ZIP: " + entryName);
        }
        return f;
    }

    /** The folder that holds default.xex: the staging folder, or its single subfolder. */
    private static File findRoot(File staging) throws ImportException {
        if (new File(staging, "default.xex").isFile()) return staging;
        File[] kids = staging.listFiles();
        if (kids != null) {
            for (File kid : kids) {
                if (kid.isDirectory() && new File(kid, "default.xex").isFile()) return kid;
            }
        }
        throw new ImportException(
                "El ZIP no contiene default.xex. Si tienes el paquete LIVE de Xbox, "
                        + "extráelo primero con el script de PC (ver docs/ANDROID.md).");
    }

    private static void validate(File root) throws IOException {
        File xex = new File(root, "default.xex");
        if (!xex.isFile()) {
            throw new ImportException("El ZIP no contiene default.xex.");
        }
        if (!hasXexMagic(xex)) {
            throw new ImportException("default.xex no es un XEX2: ¿es el paquete de The Simpsons Arcade?");
        }
        java.util.List<String> missing = missingData(root);
        if (!missing.isEmpty()) {
            throw new ImportException("Faltan archivos del juego: " + String.join(", ", missing)
                    + " (van en la carpeta del paquete, por ejemplo 0B/SIMPSONS.SR).");
        }
    }

    private static boolean hasXexMagic(File xex) {
        try (InputStream in = new java.io.FileInputStream(xex)) {
            byte[] head = new byte[XEX_MAGIC.length];
            return in.read(head) == head.length && java.util.Arrays.equals(head, XEX_MAGIC);
        } catch (IOException e) {
            return false;
        }
    }

    /** The two archives of the package (docs/binary-analysis.md). The package keeps them in a subfolder (0B/). */
    static final String[] GAME_ARCHIVES = {"simpsons.sr", "simpsons_fw.sr"};

    static boolean hasData(File dir) {
        return missingData(dir).isEmpty();
    }

    /** Names of the archives not found anywhere under dir. */
    static java.util.List<String> missingData(File dir) {
        java.util.Set<String> found = new java.util.HashSet<>();
        collectNames(dir, found, 0);
        java.util.List<String> missing = new java.util.ArrayList<>();
        for (String name : GAME_ARCHIVES) if (!found.contains(name)) missing.add(name);
        return missing;
    }

    private static void collectNames(File dir, java.util.Set<String> found, int depth) {
        File[] files = dir.listFiles();
        if (files == null || depth > 4) return;
        for (File f : files) {
            if (f.isDirectory()) collectNames(f, found, depth + 1);
            else found.add(f.getName().toLowerCase(java.util.Locale.ROOT));
        }
    }

    static String sha1(File f) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            try (InputStream in = new BufferedInputStream(new FileInputStream(f))) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) != -1) md.update(buf, 0, n);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02X", b));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    private static void mkdirs(File dir) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new ImportException("No se pudo crear la carpeta " + dir.getName());
        }
    }

    static void deleteRecursively(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File kid : kids) deleteRecursively(kid);
        }
        f.delete();
    }

    /** Counts the raw bytes read from the ZIP, for the progress bar. */
    private static final class CountingInputStream extends FilterInputStream {
        long count;

        CountingInputStream(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b != -1) count++;
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) count += n;
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            long s = super.skip(n);
            if (s > 0) count += s;
            return s;
        }
    }
}
