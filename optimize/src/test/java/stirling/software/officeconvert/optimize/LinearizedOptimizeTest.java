package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.InflaterInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PageMode;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitWidthDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LinearizedOptimizeTest {

    @TempDir
    Path dir;

    private static final Pattern LIN = Pattern.compile("/Linearized\\s+1");
    private static final Pattern INT_OBJ = Pattern.compile("(?m)^(\\d+) 0 obj\\b");

    /** Five-page synthetic PDF: tiny first page, fat later pages, one shared font. */
    private Path synth(boolean encrypted) throws IOException {
        Path in = dir.resolve(encrypted ? "synth-enc.pdf" : "synth.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (int p = 0; p < 5; p++) {
                PDPage page = new PDPage();
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(font, 12);
                    cs.newLineAtOffset(72, 720);
                    cs.showText("FD28 PAGE " + (p + 1));
                    if (p > 0) {
                        cs.newLineAtOffset(0, -20);
                        cs.showText("x".repeat(3000));
                    }
                    cs.endText();
                }
            }
            if (encrypted) {
                StandardProtectionPolicy policy = new StandardProtectionPolicy("owner", "user",
                        new AccessPermission());
                policy.setEncryptionKeyLength(128);
                doc.protect(policy);
            }
            doc.save(in.toFile());
        }
        return in;
    }

    private static long linValue(String head, String key) {
        Matcher m = Pattern.compile("/" + key + "\\s+(\\d+)").matcher(head);
        assertTrue(m.find(), "missing /" + key + " in linearization dictionary: " + head);
        return Long.parseLong(m.group(1));
    }

    private static Map<Integer, Long> objectOffsets(String text) {
        Map<Integer, Long> offsets = new TreeMap<>();
        Matcher m = INT_OBJ.matcher(text);
        while (m.find()) {
            offsets.put(Integer.parseInt(m.group(1)), (long) m.start());
        }
        return offsets;
    }

    private static long objectLength(Map<Integer, Long> offsets, int num, long endLimit) {
        Long off = offsets.get(num);
        assertTrue(off != null, "missing object " + num);
        Long next = offsets.get(num + 1);
        if (next != null && next > off) {
            return next - off;
        }
        // Last object of the first-page section: its end is /E.
        assertTrue(endLimit > off, "object " + num + " has no successor and no section end");
        return endLimit - off;
    }

    private static final class Bits {
        private final byte[] data;
        private int bitPos;

        Bits(byte[] data) {
            this.data = data;
        }

        int read(int nbits) {
            int value = 0;
            for (int i = 0; i < nbits; i++) {
                int byteIndex = bitPos >>> 3;
                int bit = byteIndex < data.length
                        ? (data[byteIndex] >>> (7 - (bitPos & 7))) & 1 : 0;
                value = (value << 1) | bit;
                bitPos++;
            }
            return value;
        }

        long readLong(int nbits) {
            long value = 0;
            for (int i = 0; i < nbits; i++) {
                value = (value << 1) | read(1);
            }
            return value;
        }

        void align() {
            bitPos = (bitPos + 7) & ~7;
        }

        int bytePos() {
            return bitPos >>> 3;
        }
    }

    private static byte[] gunzipHint(byte[] pdf, int hintOffset) throws IOException {
        String head = new String(pdf, hintOffset, Math.min(512, pdf.length - hintOffset),
                StandardCharsets.ISO_8859_1);
        int streamAt = head.indexOf("stream\n");
        assertTrue(streamAt >= 0, "hint stream not found at /H offset: " + head);
        Matcher lm = Pattern.compile("/Length\\s+(\\d+)").matcher(head);
        assertTrue(lm.find());
        int len = Integer.parseInt(lm.group(1));
        int start = hintOffset + streamAt + "stream\n".length();
        try (InputStream in = new InflaterInputStream(
                new ByteArrayInputStream(pdf, start, len))) {
            return in.readAllBytes();
        }
    }

    private static int pageObjectNumber(byte[] pdf, int pageIndex) throws IOException {
        Path tmp = Files.createTempFile("fd28-page-", ".pdf");
        try {
            Files.write(tmp, pdf);
            try (PDDocument doc = Loader.loadPDF(tmp.toFile())) {
                int i = 0;
                for (PDPage page : doc.getPages()) {
                    if (i++ == pageIndex) {
                        return Math.toIntExact(page.getCOSObject().getKey().getNumber());
                    }
                }
                throw new AssertionError("no page " + pageIndex);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    @Test
    void linearizedOutputIsStructurallyValidAndFirstPageFitsHeadFetch() throws Exception {
        Path in = synth(false);
        Path out = dir.resolve("lin.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out,
                PdfOptimizer.Options.defaults().alwaysRewrite(true).linearize(true));
        assertTrue(result.rewritten(), () -> "not rewritten: " + result.warnings());
        byte[] pdf = Files.readAllBytes(out);
        String text = new String(pdf, StandardCharsets.ISO_8859_1);
        String head = text.substring(0, Math.min(1024, text.length()));
        assertTrue(LIN.matcher(head).find(), "no /Linearized in first 1024 bytes");
        long fileSize = linValue(head, "L");
        long hintOffset = -1;
        long hintLength = -1;
        Matcher hm = Pattern.compile("/H\\s*\\[\\s*(\\d+)\\s+(\\d+)\\s*\\]").matcher(head);
        assertTrue(hm.find(), "no /H in linearization dictionary");
        hintOffset = Long.parseLong(hm.group(1));
        hintLength = Long.parseLong(hm.group(2));
        long firstPageObj = linValue(head, "O");
        long firstEnd = linValue(head, "E");
        long npagesVal = linValue(head, "N");
        long trailerAt = linValue(head, "T");
        assertEquals(pdf.length, fileSize, "/L must equal file length");
        assertEquals(5, npagesVal, "/N");

        Map<Integer, Long> offsets = objectOffsets(text);
        long page0Offset = offsets.get(asInt(firstPageObj));
        assertTrue(page0Offset < firstEnd, "first page object must lie in first-page section");
        assertTrue(page0Offset < 4096, "first page object beyond a 4K head fetch");
        assertTrue(firstEnd <= 4096,
                "first-page section should fit a 4K head fetch for this tiny-page synth, /E="
                        + firstEnd);

        // startxref at EOF points at the first-page xref; its trailer /Prev at the main xref.
        int startxrefAt = text.lastIndexOf("startxref");
        long firstXref = Long.parseLong(
                text.substring(startxrefAt).split("\\s+")[1].strip());
        assertTrue(text.startsWith("xref\n", (int) firstXref), "startxref must hit first xref");
        assertTrue(firstXref < 4096, "first-page xref beyond a 4K head fetch");
        int firstTrailerAt = text.indexOf("trailer", (int) firstXref);
        Matcher pm = Pattern.compile("/Prev\\s+(\\d+)")
                .matcher(text.substring(firstTrailerAt, firstTrailerAt + 600));
        assertTrue(pm.find(), "first trailer has no /Prev");
        long mainXref = Long.parseLong(pm.group(1));
        assertTrue(text.startsWith("xref\n", (int) mainXref), "/Prev must hit main xref");

        // /T precedes the main xref's object-0 entry (whitespace-skipping lands on it).
        int t = (int) trailerAt;
        while (t < text.length() && Character.isWhitespace(text.charAt(t))) {
            t++;
        }
        assertTrue(text.startsWith("0000000000 65535 f", t), "/T must precede main xref entry 0");

        // Every first-section object (first xref table) for page 1 fits the head fetch:
        // objects from the first page object through /E.
        int firstEntryCount = 0;
        Matcher xm = Pattern.compile("xref\\n(\\d+) (\\d+)\\n").matcher(text);
        assertTrue(xm.find());
        int xFirst = Integer.parseInt(xm.group(1));
        firstEntryCount = Integer.parseInt(xm.group(2));
        for (int num = xFirst; num < xFirst + firstEntryCount; num++) {
            Long off = offsets.get(num);
            assertTrue(off != null, "first xref entry " + num + " has no object in the file");
            assertTrue(text.startsWith(num + " 0 obj", off.intValue()),
                    "first xref entry " + num + " must point at its object");
            if (off >= page0Offset && off < firstEnd) {
                assertTrue(off < 4096, "first-page object " + num + " beyond 4K head fetch");
            }
        }

        // Hint table decode: page-offset table, then shared-object table at /S.
        byte[] hint = gunzipHint(pdf, (int) hintOffset);
        String hintHead = new String(pdf, (int) hintOffset,
                Math.min(512, pdf.length - (int) hintOffset), StandardCharsets.ISO_8859_1);
        Matcher sm = Pattern.compile("/S\\s+(\\d+)").matcher(hintHead);
        assertTrue(sm.find(), "hint stream has no /S");
        int sharedAt = Integer.parseInt(sm.group(1));
        Bits bits = new Bits(hint);
        int minNobjects = bits.read(32);
        long firstPageOffsetHint = bits.readLong(32);
        int bitsDeltaNobjects = bits.read(16);
        long minLength = bits.readLong(32);
        int bitsDeltaLength = bits.read(16);
        bits.read(32);
        bits.read(16);
        bits.readLong(32);
        bits.read(16);
        int bitsNshared = bits.read(16);
        int bitsSharedId = bits.read(16);
        int bitsSharedNum = bits.read(16);
        bits.read(16);
        int[] deltaN = new int[5];
        long[] deltaLen = new long[5];
        int[] nshared = new int[5];
        for (int i = 0; i < 5; i++) {
            deltaN[i] = bits.read(bitsDeltaNobjects);
        }
        bits.align();
        for (int i = 0; i < 5; i++) {
            deltaLen[i] = bits.readLong(bitsDeltaLength);
        }
        bits.align();
        for (int i = 0; i < 5; i++) {
            nshared[i] = bits.read(bitsNshared);
        }
        bits.align();
        List<List<Integer>> sharedIds = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            List<Integer> ids = new ArrayList<>();
            for (int k = 0; k < nshared[i]; k++) {
                ids.add(bits.read(bitsSharedId));
            }
            sharedIds.add(ids);
        }
        bits.align();
        // Shared numerators and delta content offsets are zero-width in this writer.
        bits.align();
        for (int i = 0; i < 5; i++) {
            bits.readLong(bitsDeltaLength);
        }
        bits.align();
        assertEquals(sharedAt, bits.bytePos(),
                "page-offset hint rows must end where the shared table starts (/S)");

        long adjusted = firstPageOffsetHint
                + (firstPageOffsetHint >= hintOffset ? hintLength : 0);
        assertEquals(page0Offset, adjusted, "hint first-page offset (adjusted)");

        for (int i = 0; i < 5; i++) {
            int nobjects = minNobjects + deltaN[i];
            long hintLengthForPage = minLength + deltaLen[i];
            int pageNum = pageObjectNumber(pdf, i);
            long computed = 0;
            for (int k = 0; k < nobjects; k++) {
                computed += objectLength(offsets, pageNum + k, firstEnd);
            }
            assertEquals(hintLengthForPage, computed, "page " + i + " hint length");
        }

        Bits shared = new Bits(java.util.Arrays.copyOfRange(hint, sharedAt, hint.length));
        int firstSharedObj = shared.read(32);
        long firstSharedOffset = shared.readLong(32);
        int nsharedFirst = shared.read(32);
        int nsharedTotal = shared.read(32);
        int bitsNobjectsShared = shared.read(16);
        long minGroup = shared.readLong(32);
        int bitsDeltaGroup = shared.read(16);
        int page0Nobjects = minNobjects + deltaN[0];
        assertEquals(page0Nobjects, nsharedFirst,
                "shared table must start with the whole first-page group");
        long[] deltaGroup = new long[nsharedTotal];
        for (int i = 0; i < nsharedTotal; i++) {
            deltaGroup[i] = shared.readLong(bitsDeltaGroup);
        }
        shared.align();
        for (int i = 0; i < nsharedTotal; i++) {
            assertEquals(0, shared.read(1), "signature_present must be zero");
        }
        shared.align();
        for (int i = 0; i < nsharedTotal; i++) {
            assertEquals(0, shared.read(bitsNobjectsShared), "nobjects_minus_one");
        }
        int page0Num = pageObjectNumber(pdf, 0);
        for (int i = 0; i < nsharedTotal; i++) {
            int objNum = i < nsharedFirst ? page0Num + i : firstSharedObj + (i - nsharedFirst);
            assertEquals(minGroup + deltaGroup[i], objectLength(offsets, objNum, firstEnd),
                    "shared entry " + i + " (object " + objNum + ") group length");
            if (i == nsharedFirst && nsharedTotal > nsharedFirst) {
                long adj = firstSharedOffset
                        + (firstSharedOffset >= hintOffset ? hintLength : 0);
                assertEquals(offsets.get(firstSharedObj), adj,
                        "first shared (part 8) offset (adjusted)");
            }
        }

        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(5, doc.getNumberOfPages());
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setStartPage(1);
            stripper.setEndPage(1);
            assertTrue(stripper.getText(doc).contains("FD28 PAGE 1"));
        }
    }

    private static int asInt(long v) {
        return (int) v;
    }

    @Test
    void defaultOptimizeStaysUnlinearized() throws Exception {
        Path in = synth(false);
        Path out = dir.resolve("plain.pdf");
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults().alwaysRewrite(true));
        String text = Files.readString(out, StandardCharsets.ISO_8859_1);
        assertFalse(LIN.matcher(text.substring(0, Math.min(1024, text.length()))).find());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(5, doc.getNumberOfPages());
        }
    }

    @Test
    void linearizedInputCanBeRewrittenLinearized() throws Exception {
        Path in = synth(false);
        Path first = dir.resolve("lin1.pdf");
        Path second = dir.resolve("lin2.pdf");
        PdfOptimizer.Options lin = PdfOptimizer.Options.defaults().alwaysRewrite(true)
                .linearize(true);
        PdfOptimizer.optimize(in, first, lin);
        PdfOptimizer.Result result = PdfOptimizer.optimize(first, second, lin);
        assertTrue(result.rewritten(), () -> "not rewritten: " + result.warnings());
        byte[] pdf = Files.readAllBytes(second);
        String head = new String(pdf, 0, Math.min(1024, pdf.length),
                StandardCharsets.ISO_8859_1);
        assertTrue(LIN.matcher(head).find(), () -> "second pass not linearized, warnings=" + result.warnings());
        assertEquals(pdf.length, linValue(head, "L"));
        try (PDDocument doc = Loader.loadPDF(second.toFile())) {
            assertEquals(5, doc.getNumberOfPages());
        }
    }

    /** Three-page synthetic PDF with an outline (root + 3 items, one nested). */
    private Path synthWithOutline(boolean useOutlines) throws IOException {
        Path in = dir.resolve(useOutlines ? "synth-outlines-use.pdf" : "synth-outlines.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            List<PDPage> pages = new ArrayList<>();
            for (int p = 0; p < 3; p++) {
                PDPage page = new PDPage();
                pages.add(page);
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(font, 12);
                    cs.newLineAtOffset(72, 720);
                    cs.showText("FD28 OUTLINE PAGE " + (p + 1));
                    if (p > 0) {
                        cs.newLineAtOffset(0, -20);
                        cs.showText("x".repeat(3000));
                    }
                    cs.endText();
                }
            }
            PDDocumentOutline outline = new PDDocumentOutline();
            outline.addLast(outlineItem("Chapter One", pages.get(0)));
            PDOutlineItem two = outlineItem("Chapter Two", pages.get(1));
            outline.addLast(two);
            two.addLast(outlineItem("Section Two A", pages.get(1)));
            doc.getDocumentCatalog().setDocumentOutline(outline);
            if (useOutlines) {
                doc.getDocumentCatalog().setPageMode(PageMode.USE_OUTLINES);
            }
            doc.save(in.toFile());
        }
        return in;
    }

    private static PDOutlineItem outlineItem(String title, PDPage page) {
        PDOutlineItem item = new PDOutlineItem();
        item.setTitle(title);
        PDPageFitWidthDestination dest = new PDPageFitWidthDestination();
        dest.setPage(page);
        dest.setTop((int) page.getCropBox().getUpperRightY());
        item.setDestination(dest);
        return item;
    }

    private void assertOutlineHintTable(Path in, String name) throws Exception {
        Path out = dir.resolve(name);
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out,
                PdfOptimizer.Options.defaults().alwaysRewrite(true).linearize(true));
        assertTrue(result.rewritten(), () -> "not rewritten: " + result.warnings());
        byte[] pdf = Files.readAllBytes(out);
        String text = new String(pdf, StandardCharsets.ISO_8859_1);
        String head = text.substring(0, Math.min(1024, text.length()));
        assertTrue(LIN.matcher(head).find(), () -> "not linearized, warnings=" + result.warnings());
        Matcher hm = Pattern.compile("/H\\s*\\[\\s*(\\d+)\\s+(\\d+)\\s*\\]").matcher(head);
        assertTrue(hm.find(), "no /H in linearization dictionary");
        long hintOffset = Long.parseLong(hm.group(1));
        long hintLength = Long.parseLong(hm.group(2));
        String hintHead = new String(pdf, (int) hintOffset,
                Math.min(512, pdf.length - (int) hintOffset), StandardCharsets.ISO_8859_1);
        Matcher om = Pattern.compile("/O\\s+(\\d+)").matcher(hintHead);
        assertTrue(om.find(), () -> "hint stream has no outline table (/O): " + hintHead);
        int outlineAt = Integer.parseInt(om.group(1));
        byte[] hint = gunzipHint(pdf, (int) hintOffset);
        Bits generic = new Bits(java.util.Arrays.copyOfRange(hint, outlineAt, hint.length));
        int firstObject = generic.read(32);
        long firstObjectOffset = generic.readLong(32);
        int nobjects = generic.read(32);
        long groupLength = generic.readLong(32);
        // Outline root plus the three items.
        assertEquals(4, nobjects, "outline hint object count");
        Map<Integer, Long> offsets = objectOffsets(text);
        long adjusted = firstObjectOffset
                + (firstObjectOffset >= hintOffset ? hintLength : 0);
        assertEquals(offsets.get(firstObject), adjusted,
                "outline hint first object offset (adjusted)");
        for (int k = 0; k < nobjects; k++) {
            assertTrue(offsets.containsKey(firstObject + k),
                    "outline hint object " + (firstObject + k) + " missing from output");
        }
        // Group length spans the first outline object through the last one's endobj; the last
        // outline object may be the final written object, with no successor offset.
        int lastOffset = offsets.get(firstObject + nobjects - 1).intValue();
        int endObj = text.indexOf("\nendobj\n", lastOffset);
        assertTrue(endObj > lastOffset, "last outline object has no endobj");
        long computed = endObj + "\nendobj\n".length() - offsets.get(firstObject);
        assertEquals(groupLength, computed, "outline hint group length");
        String firstBody = text.substring(offsets.get(firstObject).intValue(),
                Math.min(text.length(), offsets.get(firstObject).intValue() + 512));
        assertTrue(firstBody.contains("/Outlines") || firstBody.contains("/Type/Outlines")
                || firstBody.contains("/Type /Outlines"),
                "outline hint first object must be the outlines dictionary: " + firstBody);
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(3, doc.getNumberOfPages());
            PDDocumentOutline outline = doc.getDocumentCatalog().getDocumentOutline();
            assertTrue(outline != null, "outline lost");
            List<String> titles = new ArrayList<>();
            for (PDOutlineItem item = outline.getFirstChild(); item != null;
                    item = item.getNextSibling()) {
                titles.add(item.getTitle());
            }
            assertEquals(List.of("Chapter One", "Chapter Two"), titles);
        }
    }

    @Test
    void outlineHintTableWrittenWhenOutlinesStayOutOfFirstPageSection() throws Exception {
        // Without /PageMode /UseOutlines the outline objects sit in part 9; the outline hint
        // table must still be written (qpdf: "incorrect object count in outline hint table").
        assertOutlineHintTable(synthWithOutline(false), "lin-outlines.pdf");
    }

    @Test
    void outlineHintTableWrittenForUseOutlines() throws Exception {
        assertOutlineHintTable(synthWithOutline(true), "lin-outlines-use.pdf");
    }

    @Test
    void encryptedInputFallsBackWithoutLinearization() throws Exception {
        Path in = synth(true);
        Path out = dir.resolve("lin-enc.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out,
                PdfOptimizer.Options.defaults().password("user").alwaysRewrite(true)
                        .linearize(true));
        String text = Files.readString(out, StandardCharsets.ISO_8859_1);
        assertFalse(LIN.matcher(text.substring(0, Math.min(1024, text.length()))).find());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("without linearization")),
                () -> "expected fallback warning, got " + result.warnings());
        try (PDDocument doc = stirling.software.officeconvert.extract.PdfFiles
                .openUnrepaired(out, "user")) {
            assertEquals(5, doc.getNumberOfPages());
        }
    }
}
