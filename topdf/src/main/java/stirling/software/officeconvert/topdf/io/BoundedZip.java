package stirling.software.officeconvert.topdf.io;

import java.io.Closeable;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

public final class BoundedZip implements Closeable {

    private final ZipFile zip;

    private final OfficeZip.Limits limits;

    private final Path scratch;

    private long budget;

    private BoundedZip(ZipFile zip, OfficeZip.Limits limits, Path scratch) {
        this.zip = zip;
        this.limits = limits;
        this.scratch = scratch;
        this.budget = limits.maxTotalBytes();
    }

    public static BoundedZip open(Path file) throws IOException {
        return open(file, OfficeZip.Limits.DEFAULT);
    }

    public static BoundedZip open(Path file, OfficeZip.Limits limits) throws IOException {
        OfficeZip.checkNotInterrupted();
        ZipFile zip;
        Path scratch = null;
        try {
            zip = new ZipFile(file.toFile());
        } catch (ZipException e) {
            // No readable central directory: a truncated package lost its end record with the tail. Rebuild it
            // from its local headers, as OfficeZip does for Office Open XML, keeping exactly the entries that
            // still inflate whole (and the well-formed start of a cut markup entry); when nothing reads, refuse
            // in plain words instead of leaking the zip END complaint
            ZipRepair.Repaired repaired = ZipRepair.rebuild(file, limits, Set.of(), false);
            if (repaired == null) {
                throw new IOException("The document is damaged: its zip directory is missing or broken"
                        + " and no readable entries could be recovered", e);
            }
            scratch = repaired.file();
            try {
                zip = new ZipFile(scratch.toFile());
            } catch (IOException | RuntimeException x) {
                Files.deleteIfExists(scratch);
                x.addSuppressed(e);
                throw x;
            }
        }
        try {
            BoundedZip bounded = new BoundedZip(zip, limits, scratch);
            bounded.checkEntries();
            bounded.checkOverlap(Files.size(scratch == null ? file : scratch));
            return bounded;
        } catch (IOException | RuntimeException e) {
            zip.close();
            if (scratch != null) {
                Files.deleteIfExists(scratch);
            }
            throw e;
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
        Map<String, ZipEntry> first = new HashMap<>();
        try (BoundedZip bounded = open(file)) {
            ZipFile z = bounded.zip;
            byte[] scratch = new byte[1 << 16];
            var entries = z.entries();
            while (entries.hasMoreElements()) {
                OfficeZip.checkNotInterrupted();
                ZipEntry e = entries.nextElement();
                String name = normalised(e.getName());
                if (!e.isDirectory() && sizes.containsKey(name) && first.putIfAbsent(name, e) == null) {
                    sizes.put(name, inflated(z, e, scratch, max));
                }
            }
            for (Map.Entry<String, ZipEntry> f : first.entrySet()) {
                ZipEntry looked = z.getEntry(f.getValue().getName());
                if (looked != null && !sameEntry(looked, f.getValue())) {
                    sizes.merge(f.getKey(), inflated(z, looked, scratch, max), Math::max);
                }
            }
        }
        return sizes.values().stream().mapToLong(Long::longValue).sum();
    }

    private static boolean sameEntry(ZipEntry a, ZipEntry b) {
        return a.getCrc() == b.getCrc() && a.getCompressedSize() == b.getCompressedSize() && a.getSize() == b.getSize()
                && a.getMethod() == b.getMethod();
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
        try {
            zip.close();
        } finally {
            if (scratch != null) {
                Files.deleteIfExists(scratch);
            }
        }
    }

    private static OfficeZip.Oversized partTooLarge(ZipEntry e, long cap) {
        return new OfficeZip.Oversized("The document is too large: the part /" + e.getName() + " is over "
                + Math.max(1, cap >> 20) + " MB");
    }

    private final class Counted extends FilterInputStream {

        private final ZipEntry entry;

        private final long cap;

        private long count;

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
