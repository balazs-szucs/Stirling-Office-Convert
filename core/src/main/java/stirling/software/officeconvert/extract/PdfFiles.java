package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.channels.ClosedChannelException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import org.apache.pdfbox.cos.COSDocument;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.io.RandomAccessRead;
import org.apache.pdfbox.io.RandomAccessReadBufferedFile;
import org.apache.pdfbox.io.RandomAccessReadView;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;

import stirling.software.officeconvert.UnsupportedFormatException;
import stirling.software.officeconvert.jpx.JpxImageIO;
import stirling.software.officeconvert.memory.Admission;

public final class PdfFiles {

    public static final long MAX_INPUT_BYTES = 1L << 30;

    @FunctionalInterface
    public interface Output<T> {
        T writeTo(Path part) throws IOException;
    }

    private PdfFiles() {}

    public record Repairs(Salvage.Rebuilt salvaged, boolean pageTree) {}

    private static final Map<COSDocument, Repairs> REPAIRS = Collections.synchronizedMap(new WeakHashMap<>());

    private static final Set<COSDocument> TREE_CHECKED = Collections.synchronizedSet(
            Collections.newSetFromMap(new WeakHashMap<>()));

    public static PDDocument open(Path pdf, String password) throws IOException {
        JpxImageIO.install();
        return load(pdf, password, true, true);
    }

    public static PDDocument openAsStored(Path pdf, String password) throws IOException {
        JpxImageIO.install();
        return load(pdf, password, false, false);
    }

    public static PDDocument openUnrepaired(Path pdf, String password) throws IOException {
        JpxImageIO.install();
        try {
            return parse(source(pdf), password, false, false);
        } catch (Unopened e) {
            throw unopened(pdf, e.getCause());
        }
    }

    public static Repairs repairs(PDDocument doc) {
        Repairs found = REPAIRS.get(doc.getDocument());
        return found != null ? found : new Repairs(null, false);
    }

    public static boolean repairPageTree(PDDocument doc) {
        if (!TREE_CHECKED.add(doc.getDocument()) || !PageTreeRepair.run(doc)) {
            return false;
        }
        REPAIRS.merge(doc.getDocument(), new Repairs(null, true), (a, b) -> new Repairs(a.salvaged(), true));
        return true;
    }

    public static boolean decodedBrotli(PDDocument doc) {
        return BrotliStreams.decoded(doc.getDocument());
    }

    public static String property(String value) {
        return GlyphCollector.clean(value == null ? null : value.strip());
    }

    public static int pageCount(Path pdf, String password) {
        try (PDDocument doc = load(pdf, password, false, true)) {
            return doc.getNumberOfPages();
        } catch (IOException | RuntimeException e) {
            return 0;
        }
    }

    public static int[] pageRange(int total, int firstPage, int lastPage) throws IOException {
        if (total == 0) {
            throw new IOException("The PDF has no pages");
        }
        if (firstPage > total) {
            throw new IOException("Page " + firstPage + " is past the end of this " + total + "-page PDF");
        }
        int first = firstPage > 0 ? firstPage - 1 : 0;
        int last = lastPage > 0 ? Math.min(lastPage, total) - 1 : total - 1;
        if (last < first) {
            throw new IOException("The page range ends before it starts: " + firstPage + "-" + lastPage);
        }
        Warnings.pages(last - first + 1);
        return new int[] {first, last};
    }

    public static Path outputFolder(Path target) throws IOException {
        Path dir = target.toAbsolutePath().getParent();
        if (dir == null || !Files.isDirectory(dir)) {
            throw new NoSuchFileException(String.valueOf(dir), null, "The output folder does not exist");
        }
        return dir;
    }

    public static long checkSize(Path pdf) throws IOException {
        long size = Files.size(pdf);
        if (size > MAX_INPUT_BYTES) {
            throw new IOException("The PDF is larger than " + (MAX_INPUT_BYTES >> 20) + " MB");
        }
        return size;
    }

    public static <T> T writeThenMove(Path target, String prefix, Output<T> output) throws IOException {
        Path part = Files.createTempFile(outputFolder(target), prefix, ".part");
        try {
            T result = output.writeTo(part);
            stopIfInterrupted();
            moveIntoPlace(part, target);
            return result;
        } catch (IOException e) {
            throw interrupted(e);
        } finally {
            Files.deleteIfExists(part);
        }
    }

    public static void moveIntoPlace(Path part, Path target) throws IOException {
        try {
            Files.move(part, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static void checkOpen(PDDocument doc) throws IOException {
        if (doc.getDocument().isClosed()) {
            throw new IOException("The PDF document is closed");
        }
    }

    /** Stops when the thread is interrupted, or when memory is nearly exhausted and this conversion must give way. */
    public static void stopIfInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("Conversion interrupted");
        }
        Admission.checkpoint();
    }

    public static IOException interrupted(IOException e) {
        if (e instanceof ClosedChannelException && Thread.currentThread().isInterrupted()) {
            InterruptedIOException stop = new InterruptedIOException("Conversion interrupted");
            stop.initCause(e);
            return stop;
        }
        return e;
    }

    private static PDDocument load(Path pdf, String password, boolean allStreams, boolean tolerant)
            throws IOException {
        PDDocument doc;
        try {
            doc = parse(source(pdf), password, allStreams, tolerant);
        } catch (Unopened e) {
            doc = salvage(pdf, password, allStreams, tolerant, e.getCause());
            if (doc == null) {
                throw unopened(pdf, e.getCause());
            }
        }
        if (tolerant) {
            try {
                repairPageTree(doc);
            } catch (RuntimeException e) {
                doc.close();
                throw new IOException("The PDF could not be opened: " + e.getMessage(), e);
            }
        }
        return doc;
    }

    private static PDDocument salvage(Path pdf, String password, boolean allStreams, boolean tolerant,
            Exception failure)
            throws IOException {
        if (failure instanceof BrotliBudget.Spent || failure.getCause() instanceof BrotliBudget.Spent) {
            return null;
        }
        Path rebuilt = Files.createTempFile("pdf-salvage-", ".pdf");
        boolean opened = false;
        try {
            Salvage.Rebuilt found;
            try {
                found = Salvage.rebuild(pdf, rebuilt);
            } catch (InterruptedIOException e) {
                throw e;
            } catch (IOException | RuntimeException e) {
                return null;
            }
            if (found == null) {
                return null;
            }
            PDDocument doc;
            try {
                doc = parse(new InterruptibleRead(new RandomAccessReadBufferedFile(rebuilt.toFile()), rebuilt),
                        password, allStreams, tolerant);
            } catch (Unopened again) {
                return null;
            }
            opened = true;
            REPAIRS.put(doc.getDocument(), new Repairs(found, false));
            return doc;
        } finally {
            if (!opened) {
                Files.deleteIfExists(rebuilt);
            }
        }
    }

    private static PDDocument parse(RandomAccessRead source, String password, boolean allStreams, boolean tolerant)
            throws IOException {
        try {
            return new KeyedPdfParser(source, password == null ? "" : password,
                    IOUtils.createTempFileOnlyStreamCache(), allStreams, tolerant).parse();
        } catch (NoClassDefFoundError e) {
            source.close();
            throw new IOException("This PDF is encrypted with a certificate, which needs BouncyCastle (bcpkix) on the classpath", e);
        } catch (InvalidPasswordException | InterruptedIOException e) {
            source.close();
            throw e;
        } catch (IOException | RuntimeException e) {
            source.close();
            throw new Unopened(e);
        }
    }

    /**
     * Opens the file, restricting the reader to the last complete document when the file is a
     * chimera: a second {@code %PDF-} header after a first document's {@code %%EOF}, whose own
     * {@code startxref} resolves inside the suffix (the shape of a concatenated or zip-appended
     * second PDF). Every other reader (PDFium, Poppler, MuPDF, qpdf, Ghostscript, pdf.js) shows
     * that last document, while PDFBox keeps the first, so a conversion could present pages no
     * viewer shows. A genuine incremental update has no second header and is unaffected, as is a
     * {@code %PDF-} token inside a stream or comment: the prefix must already contain an
     * {@code %%EOF}, and the suffix must validate structurally, before anything is sliced.
     */
    private static RandomAccessRead source(Path pdf) throws IOException {
        RandomAccessReadBufferedFile raw = new RandomAccessReadBufferedFile(pdf.toFile());
        long slice;
        try {
            slice = chimeraSlice(raw);
        } catch (RuntimeException e) {
            slice = -1;
        }
        if (slice <= 0) {
            raw.seek(0);
            return new InterruptibleRead(raw);
        }
        return new InterruptibleRead(new SlicedRead(raw, slice));
    }

    /** A window of the underlying file starting at {@code base}; sub-views delegate to the file. */
    private static final class SlicedRead implements RandomAccessRead {

        private final RandomAccessReadBufferedFile in;

        private final long base;

        private final long length;

        private long position;

        SlicedRead(RandomAccessReadBufferedFile in, long base) throws IOException {
            this.in = in;
            this.base = base;
            this.length = in.length() - base;
        }

        @Override
        public int read() throws IOException {
            if (position >= length) {
                return -1;
            }
            in.seek(base + position);
            int value = in.read();
            if (value >= 0) {
                position++;
            }
            return value;
        }

        @Override
        public int read(byte[] buf, int offset, int len) throws IOException {
            if (position >= length) {
                return -1;
            }
            in.seek(base + position);
            int read = in.read(buf, offset, (int) Math.min(len, length - position));
            if (read > 0) {
                position += read;
            }
            return read;
        }

        @Override
        public long getPosition() {
            return position;
        }

        @Override
        public void seek(long newPosition) throws IOException {
            if (newPosition < 0) {
                throw new IOException("Invalid position " + newPosition);
            }
            position = newPosition;
        }

        @Override
        public long length() {
            return length;
        }

        @Override
        public boolean isClosed() {
            return in.isClosed();
        }

        @Override
        public boolean isEOF() {
            return position >= length;
        }

        @Override
        public RandomAccessReadView createView(long start, long viewLength) throws IOException {
            return in.createView(base + start, viewLength);
        }

        @Override
        public void close() throws IOException {
            in.close();
        }
    }

    private static final byte[] PDF_HEADER = "%PDF-".getBytes(StandardCharsets.ISO_8859_1);

    private static final byte[] PDF_EOF = "%%EOF".getBytes(StandardCharsets.ISO_8859_1);

    private static final byte[] STARTXREF = "startxref".getBytes(StandardCharsets.ISO_8859_1);

    private static final int SCAN_CHUNK = 1 << 16;

    private static final long CHIMERA_TAIL = 1 << 20;

    private static final long CHIMERA_TRAILING = 1 << 16;

    // Counts whole-file chimera scans; tests use the delta to prove ordinary opens never scan.
    static final java.util.concurrent.atomic.AtomicLong CHIMERA_FULL_SCANS =
            new java.util.concurrent.atomic.AtomicLong();

    /**
     * Offset of the last complete document's header, or -1 when the file holds only one. The
     * whole-file scan is a fallback only: a second header visible in the tail window is validated
     * first, and when the file's final {@code startxref} resolves from offset 0 the file is anchored
     * at its first document as far as any reader is concerned, so ordinary PDFs scan nothing beyond
     * the tail. Only a final {@code startxref} that does not resolve from 0 (a chimera whose last
     * document starts before the tail window, or a damaged file) pays for the full scan.
     */
    private static long chimeraSlice(RandomAccessRead raw) throws IOException {
        long length = raw.length();
        if (length == 0) {
            return -1;
        }
        long tailStart = Math.max(0, length - CHIMERA_TAIL);
        byte[] tail = new byte[(int) (length - tailStart)];
        if (readAt(raw, tailStart, tail, tail.length) == tail.length) {
            long candidate = tailHeader(raw, tail, tailStart);
            if (candidate > 0 && completeSuffix(raw, candidate, length)) {
                return candidate;
            }
            if (finalStartxrefResolves(raw, tail)) {
                return -1;
            }
        }
        CHIMERA_FULL_SCANS.incrementAndGet();
        long lastHeader = -1;
        boolean sawEof = false;
        boolean eofBeforeLast = false;
        byte[] buf = new byte[SCAN_CHUNK + PDF_HEADER.length];
        for (long base = 0; base < length; base += SCAN_CHUNK) {
            stopIfInterrupted();
            int got = readAt(raw, base, buf, (int) Math.min(buf.length, length - base));
            if (got <= 0) {
                break;
            }
            long counted = base < length - SCAN_CHUNK ? SCAN_CHUNK : got;
            for (int i = 0; i + PDF_HEADER.length <= got && i < counted; i++) {
                if (matches(buf, i, PDF_EOF)) {
                    sawEof = true;
                } else if (matches(buf, i, PDF_HEADER)) {
                    lastHeader = base + i;
                    eofBeforeLast = sawEof;
                }
            }
        }
        if (lastHeader <= 0 || !eofBeforeLast) {
            return -1;
        }
        return completeSuffix(raw, lastHeader, length) ? lastHeader : -1;
    }

    /**
     * The last {@code %PDF-} header in the tail window that has a {@code %%EOF} before it (in the
     * window, or just before it when the header sits at the window's edge), or -1. Mirrors the
     * whole-file scan's "EOF before last header" condition; {@link #completeSuffix} still decides.
     */
    private static long tailHeader(RandomAccessRead raw, byte[] tail, long tailStart) throws IOException {
        for (int i = tail.length - PDF_HEADER.length; i >= 0; i--) {
            if (!matches(tail, i, PDF_HEADER) || tailStart + i <= 0) {
                continue;
            }
            if (indexOfIn(tail, PDF_EOF, 0, i) >= 0) {
                return tailStart + i;
            }
            if (tailStart > 0 && i < CHIMERA_TRAILING) {
                long beforeStart = Math.max(0, tailStart - CHIMERA_TRAILING);
                byte[] before = new byte[(int) (tailStart - beforeStart)];
                if (readAt(raw, beforeStart, before, before.length) == before.length
                        && indexOfIn(before, PDF_EOF, 0, before.length) >= 0) {
                    return tailStart + i;
                }
            }
            return -1;
        }
        return -1;
    }

    private static int indexOfIn(byte[] buf, byte[] needle, int from, int to) {
        for (int i = from; i + needle.length <= to; i++) {
            if (matches(buf, i, needle)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Whether the tail's final {@code startxref} value points at a cross-reference section or xref
     * stream read from offset 0, as it does in every ordinary (and incrementally updated) file.
     * A concatenated second document keeps its own relative offsets, so this fails there.
     */
    private static boolean finalStartxrefResolves(RandomAccessRead raw, byte[] tail) throws IOException {
        int startxref = lastIndexOf(tail, STARTXREF);
        int eof = lastIndexOf(tail, PDF_EOF);
        if (startxref < 0 || eof < 0 || eof <= startxref) {
            return false;
        }
        long xref = startxrefValue(tail, startxref + STARTXREF.length);
        if (xref < 0 || xref >= raw.length()) {
            return false;
        }
        byte[] at = new byte[1024];
        int got = readAt(raw, xref, at, (int) Math.min(at.length, raw.length() - xref));
        if (got < 4) {
            return false;
        }
        if (matches(at, 0, "xref".getBytes(StandardCharsets.ISO_8859_1))) {
            return true;
        }
        return objectHeader(at, got) && lastIndexOfPrefix(at, got, "/XRef".getBytes(StandardCharsets.ISO_8859_1)) >= 0;
    }

    private static boolean completeSuffix(RandomAccessRead raw, long header, long length) throws IOException {
        long suffix = length - header;
        if (suffix < 64) {
            return false;
        }
        long tailStart = Math.max(header, length - CHIMERA_TAIL);
        byte[] tail = new byte[(int) (length - tailStart)];
        if (readAt(raw, tailStart, tail, tail.length) < tail.length) {
            return false;
        }
        int startxref = lastIndexOf(tail, STARTXREF);
        int eof = lastIndexOf(tail, PDF_EOF);
        if (startxref < 0 || eof < 0 || tailStart + eof <= tailStart + startxref) {
            return false;
        }
        if (length - (tailStart + eof + PDF_EOF.length) > CHIMERA_TRAILING) {
            return false;
        }
        long xref = startxrefValue(tail, startxref + STARTXREF.length);
        if (xref < 0 || xref >= suffix) {
            return false;
        }
        byte[] at = new byte[1024];
        int got = readAt(raw, header + xref, at, (int) Math.min(at.length, suffix - xref));
        if (got < 4) {
            return false;
        }
        if (matches(at, 0, "xref".getBytes(StandardCharsets.ISO_8859_1))) {
            return true;
        }
        return objectHeader(at, got) && lastIndexOfPrefix(at, got, "/XRef".getBytes(StandardCharsets.ISO_8859_1)) >= 0;
    }

    private static long startxrefValue(byte[] tail, int from) {
        long value = 0;
        boolean any = false;
        for (int i = from; i < tail.length && i < from + 24; i++) {
            byte b = tail[i];
            if (b >= '0' && b <= '9') {
                value = value * 10 + (b - '0');
                any = true;
            } else if (any) {
                return value;
            } else if (b != ' ' && b != '\t' && b != '\n' && b != '\r' && b != '\f' && b != 0) {
                return -1;
            }
        }
        return any ? value : -1;
    }

    private static boolean objectHeader(byte[] buf, int length) {
        int i = 0;
        while (i < length && buf[i] >= '0' && buf[i] <= '9') {
            i++;
        }
        if (i == 0 || i >= length || buf[i] != ' ') {
            return false;
        }
        i++;
        int genStart = i;
        while (i < length && buf[i] >= '0' && buf[i] <= '9') {
            i++;
        }
        return i > genStart && i + 4 <= length && buf[i] == ' '
                && buf[i + 1] == 'o' && buf[i + 2] == 'b' && buf[i + 3] == 'j';
    }

    /** Reads up to {@code length} bytes at {@code position}; returns how many were read. */
    private static int readAt(RandomAccessRead raw, long position, byte[] buf, int length) throws IOException {
        raw.seek(position);
        int read = 0;
        while (read < length) {
            int n = raw.read(buf, read, length - read);
            if (n < 0) {
                break;
            }
            read += n;
        }
        return read;
    }

    private static boolean matches(byte[] buf, int at, byte[] needle) {
        if (at + needle.length > buf.length) {
            return false;
        }
        for (int i = 0; i < needle.length; i++) {
            if (buf[at + i] != needle[i]) {
                return false;
            }
        }
        return true;
    }

    private static int lastIndexOf(byte[] buf, byte[] needle) {
        return lastIndexOfPrefix(buf, buf.length, needle);
    }

    private static int lastIndexOfPrefix(byte[] buf, int length, byte[] needle) {
        for (int i = Math.min(length, buf.length) - needle.length; i >= 0; i--) {
            if (matches(buf, i, needle)) {
                return i;
            }
        }
        return -1;
    }

    private static final class Unopened extends IOException {

        Unopened(Exception cause) {
            super(cause);
        }

        @Override
        public synchronized Exception getCause() {
            return (Exception) super.getCause();
        }
    }

    private static final int HEADER_SEARCH_BYTES = 1 << 20;

    private static IOException unopened(Path pdf, Exception e) {
        try (InputStream in = Files.newInputStream(pdf)) {
            byte[] head = in.readNBytes(HEADER_SEARCH_BYTES);
            if (head.length == 0) {
                return new IOException("The PDF could not be opened: the file is empty", e);
            }
            if (!new String(head, StandardCharsets.ISO_8859_1).contains("%PDF-")) {
                return new UnsupportedFormatException("The PDF could not be opened: the file is not a PDF", e);
            }
        } catch (IOException ignored) {
        }
        return new IOException("The PDF could not be opened: " + e.getMessage(), e);
    }
}
