package stirling.software.officeconvert.optimize;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.FilterOutputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNull;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;

import stirling.software.officeconvert.extract.PdfFiles;
import stirling.software.officeconvert.extract.Salvage;
import stirling.software.officeconvert.memory.Admission;
import stirling.software.officeconvert.memory.Deadline;

public final class PdfOptimizer {

    public static final long MAX_INPUT_BYTES = PdfFiles.MAX_INPUT_BYTES;

    private static final Deadline DEADLINE = new Deadline("pdf-optimize", "Optimization interrupted", "optimize",
            "optimizing", TimedOut::new);

    public enum Effort {
        FAST, DEFAULT, MAX
    }

    public record Images(int targetDpi, float quality) {

        public Images {
            if (targetDpi < 1) {
                throw new IllegalArgumentException("The target resolution must be at least 1 dpi, was " + targetDpi);
            }
            if (!(quality > 0 && quality <= 1)) {
                throw new IllegalArgumentException("The image quality must be above 0 and at most 1, was " + quality);
            }
        }
    }

    public record Options(String password, Duration timeout, Effort effort, boolean keepPrivateData,
            boolean alwaysRewrite, Images images, boolean grayscale) {

        public Options {
            Objects.requireNonNull(timeout, "timeout");
            Objects.requireNonNull(effort, "effort");
            if (timeout.isNegative()) {
                throw new IllegalArgumentException("The timeout must be zero (none) or more, was " + timeout);
            }
        }

        public static Options defaults() {
            return new Options(null, Duration.ofMinutes(5), Effort.DEFAULT, false, false, null, false);
        }

        public Options password(String secret) {
            return new Options(secret, timeout, effort, keepPrivateData, alwaysRewrite, images, grayscale);
        }

        public Options timeout(Duration limit) {
            return new Options(password, limit, effort, keepPrivateData, alwaysRewrite, images, grayscale);
        }

        public Options effort(Effort level) {
            return new Options(password, timeout, level, keepPrivateData, alwaysRewrite, images, grayscale);
        }

        public Options keepPrivateData(boolean keep) {
            return new Options(password, timeout, effort, keep, alwaysRewrite, images, grayscale);
        }

        public Options alwaysRewrite(boolean always) {
            return new Options(password, timeout, effort, keepPrivateData, always, images, grayscale);
        }

        public Options grayscale(boolean gray) {
            return new Options(password, timeout, effort, keepPrivateData, alwaysRewrite, images, gray);
        }

        public Options images(Images lossy) {
            return new Options(password, timeout, effort, keepPrivateData, alwaysRewrite, lossy, grayscale);
        }

        @Override
        public String toString() {
            return "Options[password=" + (password == null ? "none" : "given") + ", timeout=" + timeout + ", effort="
                    + effort + ", keepPrivateData=" + keepPrivateData + ", alwaysRewrite=" + alwaysRewrite
                    + ", images=" + images + ", grayscale=" + grayscale + "]";
        }
    }

    public record Result(long inputBytes, long outputBytes, boolean rewritten, int objects, int mergedObjects,
            int recodedStreams, List<String> warnings) {

        public Result {
            warnings = List.copyOf(warnings);
        }
    }

    public static final class TimedOut extends IOException {
        TimedOut(Duration limit) {
            super("The optimization took longer than " + limit.toMillis() + " ms and was stopped");
        }
    }

    private PdfOptimizer() {}

    public static Result optimize(Path in, Path out) throws IOException {
        return optimize(in, out, Options.defaults());
    }

    public static Result optimize(Path in, Path out, Options options) throws IOException {
        return Admission.readmitting(() -> optimizeOnce(in, out, options));
    }

    private static Result optimizeOnce(Path in, Path out, Options options) throws IOException {
        Objects.requireNonNull(in, "in");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(options, "options");
        PdfFiles.stopIfInterrupted();
        long size = PdfFiles.checkSize(in);
        Path folder = PdfFiles.outputFolder(out);
        Path part = Files.createTempFile(folder, ".optimize-", ".part");
        Path lines = Files.createTempFile(folder, ".lines-", ".part");
        try {
            int[] shown = {0};
            String[] failed = {null};
            Rewrite.Run run = DEADLINE.run(options.timeout(), () -> {
                Admission.Ticket ticket = Admission.jvm().enter(estimate(size));
                try {
                    Rewrite.Run done = attempt(in, lines, part, folder, options, size, shown);
                    if (done.result().rewritten()) {
                        try {
                            check(part, options.password(), shown[0]);
                        } catch (InterruptedIOException e) {
                            throw e;
                        } catch (IOException e) {
                            failed[0] = e.getMessage();
                        }
                    }
                    return done;
                } finally {
                    ticket.close();
                }
            });
            Result result = run.result();
            PdfFiles.stopIfInterrupted();
            if (failed[0] != null) {
                if (shown[0] == 0) {
                    throw new IOException("The PDF could not be repaired: the rebuilt file failed its own check ("
                            + failed[0] + ")");
                }
                List<String> warnings = new ArrayList<>(result.warnings());
                warnings.removeIf(w -> w.startsWith("The PDF was damaged") || w.startsWith("The PDF's line endings"));
                warnings.add("The rewritten PDF failed its own check (" + failed[0] + "), so the input was copied"
                        + " unchanged");
                Files.copy(in, part, StandardCopyOption.REPLACE_EXISTING);
                PdfFiles.moveIntoPlace(part, out);
                return new Result(size, size, false, result.objects(), result.mergedObjects(), result.recodedStreams(),
                        warnings);
            }
            if (run.repaired() && result.rewritten()) {
                PdfFiles.moveIntoPlace(part, out);
                return result;
            }
            if (!result.rewritten()
                    || !options.alwaysRewrite() && !options.grayscale() && result.outputBytes() >= size) {
                Files.copy(in, part, StandardCopyOption.REPLACE_EXISTING);
                result = new Result(size, size, false, result.objects(), result.mergedObjects(),
                        result.recodedStreams(), result.warnings());
            }
            PdfFiles.moveIntoPlace(part, out);
            return result;
        } catch (IOException e) {
            throw PdfFiles.interrupted(e);
        } finally {
            Files.deleteIfExists(part);
            Files.deleteIfExists(lines);
        }
    }

    private static Rewrite.Run attempt(Path in, Path lines, Path part, Path folder, Options options, long size,
            int[] shown) throws IOException {
        List<String> notes = new ArrayList<>();
        Path source = in;
        int restored = LineEndings.restore(in, lines);
        if (restored > 0) {
            source = lines;
            notes.add("The PDF's line endings had been converted to CRLF, which corrupts binary data; " + restored
                    + (restored == 1 ? " stream was restored to its declared length"
                            : " streams were restored to their declared lengths"));
        }
        PDDocument doc = PdfFiles.openAsStored(source, options.password());
        Salvage.Rebuilt salvaged = PdfFiles.repairs(doc).salvaged();
        try (PDDocument open = doc) {
            if (salvaged == null) {
                shown[0] = PageTree.census(open.getDocument(), false);
            }
            int incomplete = 0;
            if (salvaged == null && !open.isEncrypted() && open.getNumberOfPages() > 0) {
                incomplete = incompletePages(open);
                if (incomplete > 0) {
                    Path incompleteRepair = Files.createTempFile(folder, ".salvage-", ".part");
                    try {
                        Salvage.Rebuilt recovered = null;
                        try {
                            recovered = Salvage.rebuild(source, incompleteRepair);
                        } catch (InterruptedIOException e) {
                            throw e;
                        } catch (IOException e) {
                            recovered = null;
                        }
                        if (recovered != null) {
                            try (PDDocument recoveredDoc = PdfFiles.openAsStored(incompleteRepair,
                                    options.password());
                                    OutputStream os = new BufferedOutputStream(
                                            Files.newOutputStream(part), 1 << 16)) {
                                if (incompletePages(recoveredDoc) < incomplete
                                        && recoveredDoc.getNumberOfPages() < open.getNumberOfPages()) {
                                    Rewrite.Run r = Rewrite.run(recoveredDoc, os, options, size);
                                    return repaired(r, recovered, notes);
                                }
                            } catch (InterruptedIOException e) {
                                throw e;
                            } catch (IOException e) {
                                // The rebuild could not be read back; fall through and warn below.
                            }
                        }
                    } finally {
                        Files.deleteIfExists(incompleteRepair);
                    }
                }
            }
            if (salvaged == null && !open.isEncrypted() && open.getNumberOfPages() == 0) {
                Path emptyRepair = Files.createTempFile(folder, ".salvage-", ".part");
                try {
                    var root = open.getDocumentCatalog().getCOSObject().getItem(COSName.PAGES);
                    Long offset = root instanceof COSObject ref
                            ? open.getDocument().getXrefTable().get(ref.getKey()) : null;
                    Salvage.Rebuilt recovered = offset == null ? null
                            : Salvage.rebuildEmpty(source, emptyRepair, offset);
                    if (recovered != null) {
                        try (PDDocument recoveredDoc = PdfFiles.openAsStored(emptyRepair, options.password());
                                OutputStream os = new BufferedOutputStream(Files.newOutputStream(part), 1 << 16)) {
                            Rewrite.Run r = Rewrite.run(recoveredDoc, os, options, size);
                            return repaired(r, recovered, notes);
                        }
                    }
                } finally {
                    Files.deleteIfExists(emptyRepair);
                }
            }
            try (OutputStream os = new BufferedOutputStream(Files.newOutputStream(part), 1 << 16)) {
                Rewrite.Run r = Rewrite.run(open, os, options, size);
                if (salvaged == null && incomplete > 0) {
                    List<String> warnings = new ArrayList<>(notes);
                    warnings.addAll(r.result().warnings());
                    warnings.add(incomplete + " page(s) reference missing objects (contents or "
                            + "fonts); those pages may be blank in the output");
                    PdfOptimizer.Result result = new PdfOptimizer.Result(r.result().inputBytes(),
                            r.result().outputBytes(), r.result().rewritten(), r.result().objects(),
                            r.result().mergedObjects(), r.result().recodedStreams(), warnings);
                    return new Rewrite.Run(result, r.repaired());
                }
                return repaired(r, salvaged, notes);
            }
        }
    }

    static int check(Path pdf, String password, int pages) throws IOException {
        try (PDDocument doc = PdfFiles.openUnrepaired(pdf, password)) {
            int found = PageTree.census(doc.getDocument(), true);
            if (found < pages) {
                throw new IOException("it has " + found + " usable pages where the input has " + pages);
            }
            return found;
        } catch (RuntimeException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    /**
     * Pages a tolerant reader opens but cannot render faithfully: placeholder
     * page-tree entries (missing kid), dangling /Contents or font references.
     * A genuinely blank page (no /Contents key) is not counted, and neither is
     * an explicit null object or a present-but-wrong-typed node: the page-tree
     * repair in the rewrite already replaces those with a sized blank page and
     * says so, whereas a dangling reference ships silently.
     */
    private static int incompletePages(PDDocument doc) {
        long budget = Math.min(1_000_000L, Math.max(8192L, 4L * doc.getNumberOfPages()));
        try {
            COSBase pages = doc.getDocumentCatalog().getCOSObject().getItem(COSName.PAGES);
            return incompleteInTree(doc, pages, 0, new java.util.HashSet<>(), new long[] {budget});
        } catch (ProbeLimit e) {
            return 0;
        } catch (RuntimeException e) {
            return 1;
        }
    }

    private static final class ProbeLimit extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    private static COSBase resolveBase(PDDocument doc, COSBase base) {
        if (base instanceof COSObject ref) {
            try {
                COSBase obj = ref.getObject();
                if (obj == null || obj instanceof COSNull) {
                    return doc.getDocument().getXrefTable().get(ref.getKey()) == null ? null : obj;
                }
                return obj;
            } catch (RuntimeException e) {
                return null;
            }
        }
        return base instanceof COSNull ? null : base;
    }

    private static int incompleteInTree(PDDocument doc, COSBase node, int depth,
            java.util.Set<Object> path, long[] budget) {
        if (budget[0]-- <= 0) {
            throw new ProbeLimit();
        }
        if (depth > 32) {
            return 0;
        }
        COSBase resolved = resolveBase(doc, node);
        if (resolved == null) {
            return 1;
        }
        if (resolved instanceof COSNull) {
            return 0;
        }
        if (!(resolved instanceof COSDictionary dict)) {
            return 0;
        }
        Object marker = node instanceof COSObject ref ? ref.getKey() : dict;
        if (marker == null || !path.add(marker)) {
            return 0;
        }
        try {
            COSBase kids = dict.getItem(COSName.KIDS);
            if (kids != null) {
                int incomplete = 0;
                COSBase resolvedKids = resolveBase(doc, kids);
                if (resolvedKids instanceof COSArray array) {
                    for (COSBase kid : array) {
                        incomplete += incompleteInTree(doc, kid, depth + 1, path, budget);
                    }
                    return incomplete;
                }
                return 1;
            }
            // Leaf page: placeholder pages created by the reader for missing kids
            // never reach here (their kid ref failed to resolve above), so a leaf
            // with no /Contents key is a genuinely blank page and is not counted.
            try {
                COSBase contents = dict.getItem(COSName.CONTENTS);
                if (contents != null) {
                    COSBase resolvedContents = resolveBase(doc, contents);
                    if (resolvedContents == null) {
                        return 1;
                    }
                    if (resolvedContents instanceof COSStream stream
                            && stream.getItem(COSName.LENGTH) instanceof COSObject lenRef
                            && resolveBase(doc, lenRef) == null) {
                        return 1;
                    }
                    if (resolvedContents instanceof COSArray refs) {
                        for (COSBase ref : refs) {
                            if (resolveBase(doc, ref) == null) {
                                return 1;
                            }
                        }
                    }
                }
                COSBase resourcesBase = resolveBase(doc, dict.getItem(COSName.RESOURCES));
                if (resourcesBase instanceof COSDictionary resources) {
                    COSBase fonts = resolveBase(doc, resources.getItem(COSName.FONT));
                    if (fonts instanceof COSDictionary fontDict) {
                        for (COSName name : fontDict.keySet()) {
                            if (resolveBase(doc, fontDict.getItem(name)) == null) {
                                return 1;
                            }
                        }
                    }
                }
            } catch (ProbeLimit e) {
                throw e;
            } catch (RuntimeException e) {
                return 1;
            }
            return 0;
        } finally {
            path.remove(marker);
        }
    }

    private static Rewrite.Run repaired(Rewrite.Run run, Salvage.Rebuilt salvaged, List<String> notes) {
        Result result = run.result();
        if (!result.rewritten() || salvaged == null && notes.isEmpty()) {
            return run;
        }
        List<String> warnings = new ArrayList<>(notes);
        warnings.addAll(result.warnings());
        if (salvaged != null) {
            warnings.add("The PDF was damaged past its own repair data; its page tree was rebuilt from the "
                    + salvaged.pages() + " pages found in the file" + (salvaged.unpacked() > 0 ? ", and "
                            + salvaged.unpacked() + " objects were read back out of its object streams" : ""));
        }
        return new Rewrite.Run(new Result(result.inputBytes(), result.outputBytes(), true, result.objects(),
                result.mergedObjects(), result.recodedStreams(), warnings), true);
    }

    public static Result optimize(PDDocument document, OutputStream out, Options options) throws IOException {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(options, "options");
        PdfFiles.stopIfInterrupted();
        PdfFiles.checkOpen(document);
        Path saved = Files.createTempFile("pdf-optimize-", ".pdf");
        try {
            return DEADLINE.run(options.timeout(), () -> {
                Admission.Ticket saving = Admission.jvm().enter(Admission.BASE_BYTES * 8);
                try {
                    save(document, saved, MAX_INPUT_BYTES);
                } finally {
                    saving.close();
                }
                long size = Files.size(saved);
                Admission.Ticket ticket = Admission.jvm().enter(estimate(size));
                try {
                    Result r;
                    try (PDDocument doc = PdfFiles.openAsStored(saved, options.password())) {
                        r = Rewrite.run(doc, out, options, size).result();
                    }
                    if (r.rewritten()) {
                        return r;
                    }
                    Files.copy(saved, out);
                    return new Result(r.inputBytes(), size, false, r.objects(), r.mergedObjects(),
                            r.recodedStreams(), r.warnings());
                } finally {
                    ticket.close();
                }
            });
        } finally {
            Files.deleteIfExists(saved);
        }
    }

    static void save(PDDocument document, Path saved, long limit) throws IOException {
        try (OutputStream file = new BufferedOutputStream(Files.newOutputStream(saved), 1 << 16)) {
            document.save(new FilterOutputStream(file) {
                private long written;

                private void check(int count) throws IOException {
                    PdfFiles.stopIfInterrupted();
                    if (count > limit - written) {
                        throw new IOException("The PDF is larger than " + limit + " bytes");
                    }
                    written += count;
                }

                @Override
                public void write(int value) throws IOException {
                    check(1);
                    out.write(value);
                }

                @Override
                public void write(byte[] bytes, int offset, int length) throws IOException {
                    Objects.checkFromIndexSize(offset, length, bytes.length);
                    check(length);
                    out.write(bytes, offset, length);
                }
            });
        }
    }

    static long estimate(long bytes) {
        return Admission.BASE_BYTES * 8 + Math.min(bytes, 256L << 20) * 3 + Recoder.MAX_DECODED_BYTES * 3;
    }
}
