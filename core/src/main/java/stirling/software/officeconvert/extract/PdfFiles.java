package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.channels.ClosedChannelException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSDocument;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSObjectKey;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.io.RandomAccessRead;
import org.apache.pdfbox.io.RandomAccessReadBufferedFile;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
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

    private record Source(Path path, String password) {}

    private static final Map<COSDocument, Source> SOURCES = Collections.synchronizedMap(new WeakHashMap<>());

    private static final Set<COSDocument> RECOVERY_TRIED = Collections.synchronizedSet(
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
        SOURCES.put(doc.getDocument(), new Source(pdf.toAbsolutePath(), password));
        Damage damage = damageOf(doc);
        boolean triggered = damage.triggered();
        if (tolerant) {
            boolean rebuiltTree;
            try {
                rebuiltTree = repairPageTree(doc);
            } catch (RuntimeException e) {
                doc.close();
                throw new IOException("The PDF could not be opened: " + e.getMessage(), e);
            }
            if (rebuiltTree) {
                // Tree repair can also mask damage (dropping a garbled page makes the remainder
                // look sound), so a signal from before the repair still triggers the scan; the
                // swap decision in completeBySalvage compares against this post-repair state.
                damage = damageOf(doc);
                triggered = triggered || damage.triggered();
            }
        }
        if (triggered) {
            doc = completeBySalvage(pdf, password, allStreams, tolerant, doc, damage);
        }
        return doc;
    }

    // Cheap damage signals only: (a) declared /Count vs reachable leaves, (b) first/last page probes.
    // A clean document pays one dictionary-tree walk (no stream/font resolution for any page except
    // the two probed); the expensive scan rebuild runs only when a signal fires. Xref/ObjStm/predictor
    // damage is structural and correlated across pages, so first+last catches it; a lone damaged
    // middle page is left to the use-time fallback in GlyphCollector, which checks each page it reads.
    private record Damage(int leaves, boolean mismatch, int probeBroken, int contentless) {
        boolean triggered() {
            return mismatch || probeBroken > 0;
        }
    }

    private record Frame(COSDictionary dict, int depth) {}

    private static Damage damageOf(PDDocument doc) {
        int leaves = 0;
        int contentless = 0;
        int declared = -1;
        boolean mismatch = false;
        COSDictionary first = null;
        COSDictionary last = null;
        try {
            COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
            COSBase pages = catalog == null ? null : catalog.getDictionaryObject(COSName.PAGES);
            COSDictionary root = pages instanceof COSDictionary d ? d : null;
            if (root == null || root instanceof COSStream) {
                return new Damage(0, true, 1, 0);
            }
            declared = root.getInt(COSName.COUNT, -1);
            Deque<Frame> stack = new ArrayDeque<>();
            Set<COSDictionary> nodes = Collections.newSetFromMap(new IdentityHashMap<>());
            stack.push(new Frame(root, 0));
            while (!stack.isEmpty()) {
                Frame frame = stack.pop();
                COSDictionary dict = frame.dict();
                if (PageNodes.intermediate(dict)) {
                    if (frame.depth() > 64 || !nodes.add(dict)) {
                        mismatch = true;
                        continue;
                    }
                    COSArray kids = dict.getCOSArray(COSName.KIDS);
                    if (kids == null) {
                        mismatch = true;
                        continue;
                    }
                    for (int i = kids.size() - 1; i >= 0; i--) {
                        COSBase kid = resolve(kids.get(i));
                        if (kid instanceof COSDictionary d && !(kid instanceof COSStream)) {
                            stack.push(new Frame(d, frame.depth() + 1));
                        } else {
                            mismatch = true;
                        }
                    }
                } else if (PageNodes.leaf(dict)) {
                    leaves++;
                    if (dict.getItem(COSName.CONTENTS) == null) {
                        contentless++;
                    }
                    if (first == null) {
                        first = dict;
                    }
                    last = dict;
                    if (leaves > 1_000_000) {
                        mismatch = true;
                        break;
                    }
                } else {
                    mismatch = true;
                }
            }
        } catch (RuntimeException e) {
            return new Damage(leaves, true, 1, contentless);
        }
        List<COSDictionary> probed = new ArrayList<>();
        if (first != null) {
            probed.add(first);
        }
        if (last != null && last != first) {
            probed.add(last);
        }
        Set<COSDictionary> offsetBad = offsetBrokenPages(doc, probed);
        int broken = 0;
        for (COSDictionary page : probed) {
            if (contentsBroken(page) || !fontsOk(page) || offsetBad.contains(page)) {
                broken++;
            }
        }
        return new Damage(leaves, mismatch || declared >= 0 && declared != leaves, broken, contentless);
    }

    // PDFBox brute-force-corrects a lying xref table while parsing, so the in-memory table looks
    // healthy afterwards. Compare the object header at the offset recorded in the file's own
    // classic xref table (via its final startxref) with the header that should be there.
    // One channel open and one table pass serve both probed pages.
    private static Set<COSDictionary> offsetBrokenPages(PDDocument doc, List<COSDictionary> probed) {
        Source source = SOURCES.get(doc.getDocument());
        if (source == null) {
            return Set.of();
        }
        Map<COSDictionary, List<COSObjectKey>> keysByPage = new IdentityHashMap<>();
        Set<Long> wanted = new java.util.HashSet<>();
        for (COSDictionary page : probed) {
            COSBase raw = page.getItem(COSName.CONTENTS);
            if (raw == null) {
                continue;
            }
            List<COSObjectKey> keys = contentsKeys(raw);
            if (!keys.isEmpty()) {
                keysByPage.put(page, keys);
                keys.forEach(k -> wanted.add(k.getNumber()));
            }
        }
        if (keysByPage.isEmpty()) {
            return Set.of();
        }
        Set<COSDictionary> bad = Collections.newSetFromMap(new IdentityHashMap<>());
        try (var channel = java.nio.channels.FileChannel.open(source.path(), java.nio.file.StandardOpenOption.READ)) {
            Map<Long, Long> rawOffsets = rawClassicOffsets(channel, wanted);
            java.nio.ByteBuffer head = java.nio.ByteBuffer.allocate(80);
            for (Map.Entry<COSDictionary, List<COSObjectKey>> e : keysByPage.entrySet()) {
                for (COSObjectKey key : e.getValue()) {
                    Long offset = rawOffsets.get(key.getNumber());
                    if (offset == null) {
                        offset = doc.getDocument().getXrefTable().get(key);
                    }
                    if (offset == null || offset < 0 || offset >= channel.size()) {
                        continue;
                    }
                    head.clear();
                    while (head.hasRemaining() && channel.read(head, offset + head.position()) >= 0) {
                        stopIfInterrupted();
                    }
                    String at = new String(head.array(), 0, head.position(), StandardCharsets.ISO_8859_1);
                    String want = key.getNumber() + " " + key.getGeneration() + " obj";
                    if (!at.startsWith(want)
                            && !at.matches("(?s)\\s*" + key.getNumber() + "\\s+"
                                    + key.getGeneration() + "\\s+obj\\b.*")) {
                        bad.add(e.getKey());
                        break;
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            return Set.of();
        }
        return bad;
    }

    // Offsets recorded for the wanted objects in the file's final classic xref table, in one
    // pass; empty when the file ends with an xref stream or the table cannot be read.
    private static Map<Long, Long> rawClassicOffsets(java.nio.channels.FileChannel channel, Set<Long> wanted)
            throws IOException {
        Map<Long, Long> found = new java.util.HashMap<>();
        long size = channel.size();
        long tailStart = Math.max(0, size - 1024);
        java.nio.ByteBuffer tail = java.nio.ByteBuffer.allocate((int) (size - tailStart));
        while (tail.hasRemaining() && channel.read(tail, tailStart + tail.position()) >= 0) {
            stopIfInterrupted();
        }
        String tailText = new String(tail.array(), 0, tail.position(), StandardCharsets.ISO_8859_1);
        int at = tailText.lastIndexOf("startxref");
        if (at < 0) {
            return found;
        }
        long xrefAt;
        try {
            String[] parts = tailText.substring(at + "startxref".length()).trim().split("\\s+");
            xrefAt = Long.parseLong(parts[0]);
        } catch (RuntimeException e) {
            return found;
        }
        if (xrefAt < 0 || xrefAt >= size) {
            return found;
        }
        channel.position(xrefAt);
        var reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                java.nio.channels.Channels.newInputStream(channel), StandardCharsets.ISO_8859_1));
        String first = reader.readLine();
        if (first == null || !"xref".equals(first.trim())) {
            return found;
        }
        long lines = 0;
        String line;
        while ((line = reader.readLine()) != null && lines++ < 2_000_000) {
            String trimmed = line.trim();
            if (trimmed.startsWith("trailer")) {
                break;
            }
            String[] range = trimmed.split("\\s+");
            if (range.length != 2) {
                break;
            }
            long start;
            long count;
            try {
                start = Long.parseLong(range[0]);
                count = Long.parseLong(range[1]);
            } catch (NumberFormatException e) {
                break;
            }
            if (count < 0 || count > 2_000_000) {
                break;
            }
            for (long i = 0; i < count && lines < 2_000_000; i++, lines++) {
                String entry = reader.readLine();
                if (entry == null) {
                    return found;
                }
                long number = start + i;
                if (wanted.contains(number)) {
                    String[] fields = entry.trim().split("\\s+");
                    if (fields.length >= 3 && "n".equals(fields[2])) {
                        try {
                            found.put(number, Long.parseLong(fields[0]));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
            }
            if (found.keySet().containsAll(wanted)) {
                break;
            }
        }
        return found;
    }

    private static PDDocument completeBySalvage(Path pdf, String password, boolean allStreams, boolean tolerant,
            PDDocument doc, Damage original) throws IOException {
        if (repairs(doc).salvaged() != null) {
            return doc;
        }
        PDDocument salvaged = salvage(pdf, password, allStreams, tolerant, null);
        if (salvaged == null) {
            return doc;
        }
        boolean better;
        try {
            if (tolerant) {
                try {
                    repairPageTree(salvaged);
                } catch (RuntimeException ignored) {
                }
            }
            Damage rebuilt = damageOf(salvaged);
            better = rebuilt.probeBroken() < original.probeBroken()
                    || rebuilt.probeBroken() == original.probeBroken() && rebuilt.leaves() >= original.leaves()
                            && rebuilt.contentless() < original.contentless()
                    || original.leaves() == 0 && rebuilt.leaves() > 0
                            && rebuilt.probeBroken() <= original.probeBroken();
        } catch (RuntimeException e) {
            better = false;
        }
        if (!better) {
            salvaged.close();
            return doc;
        }
        doc.close();
        return salvaged;
    }

    static boolean contentsBroken(COSDictionary page) {
        COSBase raw = page.getItem(COSName.CONTENTS);
        if (raw == null) {
            return false;
        }
        try {
            COSBase contents = resolve(raw);
            if (contents instanceof COSArray array) {
                if (array.size() == 0) {
                    return false;
                }
                for (COSBase item : array) {
                    if (!(resolve(item) instanceof COSStream)) {
                        return true;
                    }
                }
                return false;
            }
            return !(contents instanceof COSStream);
        } catch (RuntimeException e) {
            return true;
        }
    }

    private static boolean fontsOk(COSDictionary pageDict) {
        try {
            PDPage page = new PDPage(pageDict);
            if (page.getResources() == null) {
                return true;
            }
            COSDictionary fonts = page.getResources().getCOSObject().getCOSDictionary(COSName.FONT);
            if (fonts == null) {
                return true;
            }
            for (COSBase font : fonts.entrySet().stream().map(Map.Entry::getValue).toList()) {
                if (!(resolve(font) instanceof COSDictionary)) {
                    return false;
                }
            }
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static COSBase resolve(COSBase base) {
        return base instanceof COSObject ref ? ref.getObject() : base;
    }

    // Use-time fallback (signal c): a page the caller is actually reading has a /Contents
    // reference that does not resolve to a stream. Rebuild by scan once, then graft the
    // rebuilt stream with the same object number into this document. Returns false when
    // no rebuild can supply it; the caller then fails that page loudly instead of blank.
    static boolean recoverContents(PDDocument doc, COSDictionary page) throws InterruptedIOException {
        COSDocument cos = doc.getDocument();
        if (repairs(doc).salvaged() != null) {
            return false;
        }
        synchronized (RECOVERY_TRIED) {
            if (!RECOVERY_TRIED.add(cos)) {
                return false;
            }
        }
        Source source = SOURCES.get(cos);
        COSBase raw = page.getItem(COSName.CONTENTS);
        if (source == null || raw == null) {
            return false;
        }
        List<COSObjectKey> keys = contentsKeys(raw);
        if (keys.isEmpty()) {
            return false;
        }
        PDDocument salvaged;
        try {
            salvaged = salvage(source.path(), source.password(), true, false, null);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            return false;
        }
        if (salvaged == null) {
            return false;
        }
        try {
            List<COSStream> copies = new ArrayList<>();
            for (COSObjectKey key : keys) {
                COSObject found = salvaged.getDocument().getObjectFromPool(key);
                if (!(found != null && found.getObject() instanceof COSStream stream)) {
                    return false;
                }
                byte[] bytes;
                try (InputStream in = stream.createInputStream()) {
                    // Damaged-file path only, but a decompression bomb must not turn the graft
                    // into an OOM: give up (loud at the caller) past a generous content-stream cap.
                    bytes = in.readNBytes((64 << 20) + 1);
                    if (bytes.length > (64 << 20)) {
                        return false;
                    }
                }
                COSStream copy = cos.createCOSStream();
                try (OutputStream out = copy.createRawOutputStream()) {
                    out.write(bytes);
                }
                copies.add(copy);
            }
            if (copies.size() == 1 && !(resolve(raw) instanceof COSArray)) {
                page.setItem(COSName.CONTENTS, copies.get(0));
            } else {
                COSArray array = new COSArray();
                copies.forEach(array::add);
                page.setItem(COSName.CONTENTS, array);
            }
            Salvage.Rebuilt rebuilt = repairs(salvaged).salvaged();
            if (rebuilt != null) {
                REPAIRS.merge(cos, new Repairs(rebuilt, false),
                        (a, b) -> new Repairs(b.salvaged() != null ? b.salvaged() : a.salvaged(), a.pageTree()));
            }
            return !contentsBroken(page);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            return false;
        } finally {
            try {
                salvaged.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static List<COSObjectKey> contentsKeys(COSBase raw) {
        List<COSObjectKey> keys = new ArrayList<>();
        COSBase contents = resolve(raw);
        if (contents instanceof COSArray array) {
            for (COSBase item : array) {
                if (!(item instanceof COSObject ref)) {
                    return List.of();
                }
                keys.add(ref.getKey());
            }
            return keys;
        }
        return raw instanceof COSObject ref ? List.of(ref.getKey()) : List.of();
    }

    private static PDDocument salvage(Path pdf, String password, boolean allStreams, boolean tolerant,
            Exception failure)
            throws IOException {
        if (failure instanceof BrotliBudget.Spent
                || failure != null && failure.getCause() instanceof BrotliBudget.Spent) {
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
            SOURCES.put(doc.getDocument(), new Source(rebuilt.toAbsolutePath(), password));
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
