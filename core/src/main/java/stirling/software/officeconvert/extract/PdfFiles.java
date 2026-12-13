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
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;

import org.apache.pdfbox.cos.COSDocument;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.io.RandomAccessRead;
import org.apache.pdfbox.io.RandomAccessReadBufferedFile;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;

import stirling.software.officeconvert.CopyPermissionDeniedException;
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
        PDDocument doc = load(pdf, password, true, true);
        try {
            requireCopyPermission(doc);
        } catch (IOException | RuntimeException e) {
            try {
                doc.close();
            } catch (IOException | RuntimeException closeFailure) {
                e.addSuppressed(closeFailure);
            }
            throw e;
        }
        return doc;
    }

    /**
     * The copy-permission policy for content-extracting work: an encrypted document opened with a
     * password whose permission bits deny copying (bit 5, {@link AccessPermission#canExtractContent()}) may not
     * be extracted into another document, however the password opened it. Opening with the owner password grants
     * every permission in PDFBox, so it is always allowed; the separate extract-for-accessibility bit does not
     * satisfy a general conversion, and the print/modify bits alone do not block one. {@link #open} is the
     * extracting open, so it enforces this; the loaded-document converters call this again because their caller
     * may have loaded the document without {@link #open}. Storage/metadata opens ({@link #openAsStored},
     * {@link #openUnrepaired}, {@link #pageCount}) deliberately do not: they keep or describe the PDF itself,
     * encryption and permissions included, as the optimizer does.
     */
    public static void requireCopyPermission(PDDocument doc) throws CopyPermissionDeniedException {
        Objects.requireNonNull(doc, "doc");
        if (!doc.isEncrypted()) {
            return;
        }
        AccessPermission granted = doc.getCurrentAccessPermission();
        if (granted != null && !granted.canExtractContent()) {
            throw new CopyPermissionDeniedException();
        }
    }

    public static PDDocument openAsStored(Path pdf, String password) throws IOException {
        JpxImageIO.install();
        return load(pdf, password, false, false);
    }

    public static PDDocument openUnrepaired(Path pdf, String password) throws IOException {
        JpxImageIO.install();
        try {
            return parse(new InterruptibleRead(new RandomAccessReadBufferedFile(pdf.toFile())), password, false, false);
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
            doc = parse(new InterruptibleRead(new RandomAccessReadBufferedFile(pdf.toFile())), password, allStreams,
                    tolerant);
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
