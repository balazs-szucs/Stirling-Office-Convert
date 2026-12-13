package stirling.software.officeconvert.topdf.io;

import java.io.Closeable;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;

public final class BoundedZip implements Closeable {

    private final ZipFile zip;

    private final OfficeZip.Limits limits;

    private long budget;

    private long denseBudget;

    private BoundedZip(ZipFile zip, OfficeZip.Limits limits) {
        this.zip = zip;
        this.limits = limits;
        this.budget = limits.maxTotalBytes();
        this.denseBudget = limits.maxDenseBytes();
    }

    public static BoundedZip open(Path file) throws IOException {
        return open(file, OfficeZip.Limits.DEFAULT);
    }

    public static BoundedZip open(Path file, OfficeZip.Limits limits) throws IOException {
        OfficeZip.checkNotInterrupted();
        ZipFile zip = new ZipFile(file.toFile());
        try {
            BoundedZip bounded = new BoundedZip(zip, limits);
            bounded.checkEntries();
            bounded.checkOverlap(Files.size(file));
            bounded.checkEntryNames();
            bounded.checkDeclaredSizes();
            refuseSymbolicLinks(file);
            return bounded;
        } catch (IOException | RuntimeException e) {
            zip.close();
            throw e;
        }
    }

    // ZipFile.getEntry(name) returns the last copy of a repeated name while enumeration and the map readers in
    // HtmlPackage, OdfDocument and OfdPackage take the first, so a repeated name reads as two different parts
    // depending on the reader; refuse the ambiguity instead of picking a copy (OfficeZip refuses it too)
    private void checkEntryNames() throws IOException {
        Set<String> seen = new HashSet<>();
        var entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry e = entries.nextElement();
            if (e.isDirectory()) {
                continue;
            }
            String name = normalised(e.getName());
            if (!name.isEmpty() && !seen.add(name)) {
                throw new IOException("The document is damaged: the part /" + e.getName() + " appears twice");
            }
        }
    }

    // The declared sizes are checked before anything is inflated, as OfficeZip checks them: a part past the entry
    // limit, or a package whose parts together inflate past the ratio, is refused without reading it
    private void checkDeclaredSizes() throws OfficeZip.Oversized {
        long total = 0;
        long compressed = 0;
        var entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry e = entries.nextElement();
            if (e.isDirectory()) {
                continue;
            }
            long size = e.getSize();
            if (size > limits.maxEntryBytes()) {
                throw partTooLarge(e, limits.maxEntryBytes());
            }
            total += Math.max(0, size);
            compressed += Math.max(0, e.getCompressedSize());
        }
        if (total > Math.max(limits.graceBytes(), limits.maxDenseBytes())
                && (double) compressed / total < limits.minInflateRatio()) {
            throw new OfficeZip.Oversized("The document looks like a zip bomb: it inflates "
                    + (compressed == 0 ? "without limit" : total / compressed + " times"));
        }
    }

    // The JDK ZipEntry carries no Unix mode, so the symbolic links are read from the directory with Commons
    // Compress; a directory it cannot parse is left to the checks above, as no reader follows a link either way
    static void refuseSymbolicLinks(Path file) throws IOException {
        String link = null;
        try (org.apache.commons.compress.archivers.zip.ZipFile cc = org.apache.commons.compress.archivers.zip.ZipFile
                .builder().setSeekableByteChannel(Files.newByteChannel(file)).get()) {
            Enumeration<? extends ZipArchiveEntry> entries = cc.getEntries();
            while (link == null && entries.hasMoreElements()) {
                ZipArchiveEntry e = entries.nextElement();
                if (e.isUnixSymlink()) {
                    link = e.getName();
                }
            }
        } catch (IOException | RuntimeException ignored) {
            link = null;
        }
        if (link != null) {
            throw new IOException("The document is damaged: the part /" + link + " is a symbolic link");
        }
    }

    public int size() {
        return zip.size();
    }

    public void checkEntries() throws OfficeZip.Oversized {
        if (zip.size() > limits.maxEntries()) {
            throw new OfficeZip.Oversized("The document is too large: it has more than " + limits.maxEntries()
                    + " parts");
        }
    }

    private void checkOverlap(long fileSize) throws IOException {
        long compressed = 0;
        var entries = zip.entries();
        while (entries.hasMoreElements()) {
            compressed += Math.max(0, entries.nextElement().getCompressedSize());
            if (compressed > fileSize) {
                throw new IOException("The document is damaged: its zip entries overlap");
            }
        }
    }

    public ZipEntry entry(String name) {
        return zip.getEntry(name);
    }

    public List<? extends ZipEntry> entries() {
        return Collections.list(zip.entries());
    }

    public InputStream open(ZipEntry e, long max) throws IOException {
        long cap = Math.min(max, limits.maxEntryBytes());
        if (e.getSize() > cap) {
            throw partTooLarge(e, cap);
        }
        OfficeZip.checkNotInterrupted();
        return new Counted(zip.getInputStream(e), e, cap);
    }

    public byte[] read(ZipEntry e, long max) throws IOException {
        try (InputStream in = open(e, max)) {
            return in.readAllBytes();
        }
    }

    public long copy(ZipEntry e, OutputStream out, long max) throws IOException {
        try (InputStream in = open(e, max)) {
            return in.transferTo(out);
        }
    }

    public static String normalised(String name) {
        return name.replace('\\', '/').replaceFirst("^/+", "");
    }

    public static long inflatedSize(Path file, List<String> names, long max) throws IOException {
        Map<String, Long> sizes = new HashMap<>();
        for (String name : names) {
            sizes.put(normalised(name), 0L);
        }
        Set<String> measured = new HashSet<>();
        try (BoundedZip bounded = open(file)) {
            ZipFile z = bounded.zip;
            byte[] scratch = new byte[1 << 16];
            var entries = z.entries();
            while (entries.hasMoreElements()) {
                OfficeZip.checkNotInterrupted();
                ZipEntry e = entries.nextElement();
                String name = normalised(e.getName());
                if (!e.isDirectory() && sizes.containsKey(name) && measured.add(name)) {
                    sizes.put(name, inflated(z, e, scratch, max));
                }
            }
        }
        return sizes.values().stream().mapToLong(Long::longValue).sum();
    }

    private static long inflated(ZipFile z, ZipEntry e, byte[] scratch, long max) throws IOException {
        long size = 0;
        try (InputStream in = z.getInputStream(e)) {
            for (int n; size <= max && (n = in.read(scratch)) > 0;) {
                OfficeZip.checkNotInterrupted();
                size += n;
            }
        }
        return Math.min(size, max + 1);
    }

    @Override
    public void close() throws IOException {
        zip.close();
    }

    private static OfficeZip.Oversized partTooLarge(ZipEntry e, long cap) {
        return new OfficeZip.Oversized("The document is too large: the part /" + e.getName() + " is over "
                + Math.max(1, cap >> 20) + " MB");
    }

    private final class Counted extends FilterInputStream {

        private final ZipEntry entry;

        private final long cap;

        private long count;

        private boolean dense;

        Counted(InputStream in, ZipEntry entry, long cap) {
            super(in);
            this.entry = entry;
            this.cap = cap;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            OfficeZip.checkNotInterrupted();
            int n = super.read(b, off, len);
            if (n > 0) {
                count += n;
                budget -= n;
                if (count > cap || count == cap && in.read() >= 0) {
                    throw partTooLarge(entry, cap);
                }
                // OfficeZip's rule, charged on the bytes actually read: past the grace size a part may not
                // inflate over the ratio, bar dense parts up to the shared dense budget in all
                if (!dense && count > limits.graceBytes()
                        && Math.max(0, entry.getCompressedSize()) < count * limits.minInflateRatio()) {
                    dense = true;
                    denseBudget -= count - n;
                }
                if (dense && (denseBudget -= n) < 0) {
                    throw new OfficeZip.Oversized("The document looks like a zip bomb: the part /"
                            + entry.getName() + " inflates more than "
                            + Math.round(1 / limits.minInflateRatio()) + " times");
                }
                if (budget < 0) {
                    throw new OfficeZip.Oversized("The document is too large: over " + (limits.maxTotalBytes() >> 20)
                            + " MB uncompressed");
                }
            }
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            byte[] scratch = new byte[8192];
            long skipped = 0;
            while (skipped < n) {
                int r = read(scratch, 0, (int) Math.min(scratch.length, n - skipped));
                if (r < 0) {
                    break;
                }
                skipped += r;
            }
            return skipped;
        }
    }
}
