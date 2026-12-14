package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.zip.DeflaterOutputStream;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToText;

/**
 * A stream that breaks off mid-way loses its tail to every reader, the stock filters
 * included. The conversion keeps the decoded prefix, as they do, but it must say so.
 */
class StreamDamageWarningsTest {

    private static final String ONE = "BT /F0 18 Tf 72 700 Td (PAGEONESECRET) Tj ET\n";

    private static final String TWO = "BT /F0 18 Tf 72 700 Td (PAGETWOSECRET) Tj ET\n";

    @TempDir Path dir;

    private record Result(String text, boolean partial, List<String> warnings) {}

    private Result convert(byte[] pageOneRaw, COSBase filter, COSBase parms) throws IOException {
        Path pdf = dir.resolve("damaged.pdf");
        writeTwoPages(pdf, pageOneRaw, filter, parms);
        Path txt = dir.resolve("damaged.txt");
        Result result;
        try (Warnings.Sink sink = Warnings.open()) {
            PdfToText.convert(pdf, txt, PdfToDocx.Options.defaults());
            result = new Result(Files.readString(txt, StandardCharsets.UTF_8), sink.partial(), sink.messages());
        }
        return result;
    }

    @Test
    void aFlateStreamCutInHalfIsReportedPartial() throws IOException {
        byte[] plain = (ONE + "1 0 0 rg 10 10 100 100 re f\n".repeat(200)).getBytes(StandardCharsets.ISO_8859_1);
        byte[] full = flate(plain);
        byte[] cut = Arrays.copyOf(full, full.length / 2);
        Result result = convert(cut, COSName.FLATE_DECODE, null);
        assertFalse(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
        assertTrue(result.partial(), () -> result.warnings().toString());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("damaged") || w.contains("broke off")),
                () -> result.warnings().toString());
    }

    @Test
    void aCleanFlateStreamIsNotReportedPartial() throws IOException {
        Result result = convert(flate(ONE.getBytes(StandardCharsets.ISO_8859_1)), COSName.FLATE_DECODE, null);
        assertTrue(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
        assertFalse(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void anLzwStreamDecodedWithTheWrongEarlyChangeIsReportedPartial() throws IOException {
        byte[] plain = (ONE + "BT /F0 12 Tf 72 650 Td (PAGEONESECRET) Tj ET\n".repeat(120))
                .getBytes(StandardCharsets.ISO_8859_1);
        byte[] encoded = lzw(plain);
        COSDictionary parms = new COSDictionary();
        parms.setInt(COSName.EARLY_CHANGE, 0);
        Result result = convert(encoded, COSName.LZW_DECODE, parms);
        assertTrue(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
        assertTrue(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void aRunLengthStreamRunningPastItsBytesIsReportedPartial() throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        raw.write(127);
        raw.write("BT /F0 18".getBytes(StandardCharsets.ISO_8859_1));
        Result result = convert(raw.toByteArray(), COSName.RUN_LENGTH_DECODE, null);
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
        assertTrue(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void anUnknownSecondFilterIsNotReportedDamaged() throws IOException {
        COSArray chain = new COSArray();
        chain.add(COSName.FLATE_DECODE);
        chain.add(COSName.getPDFName("BogusDecode"));
        Result result = convert(flate(ONE.getBytes(StandardCharsets.ISO_8859_1)), chain, null);
        assertFalse(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
        assertFalse(result.partial(), () -> result.warnings().toString());
        assertTrue(result.warnings().stream().noneMatch(w -> w.contains("damaged")),
                () -> result.warnings().toString());
    }

    @Test
    void anExternalFileStreamIsReportedPartial() throws IOException {
        COSDictionary spec = new COSDictionary();
        spec.setItem(COSName.getPDFName("F"), new org.apache.pdfbox.cos.COSString("page1content.bin"));
        Result result = convert(new byte[0], spec, null);
        assertFalse(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
        assertTrue(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void textAfterAnInlineImageIsKept() throws IOException {
        Result result = convert(inlineContent(false), null, null);
        assertTrue(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.text().contains("AFTERIMAGESECRET"), result.text());
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
    }

    @Test
    void textAfterAnInlineImageWhoseDataContainsEiIsKept() throws IOException {
        Result result = convert(inlineContent(true), null, null);
        assertTrue(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.text().contains("AFTERIMAGESECRET"), result.text());
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
    }

    @Test
    void anInvalidCharacterInAFinalAscii85StageIsReportedPartial() throws IOException {
        byte[] plain = (ONE + "1 0 0 rg 10 10 100 100 re f\n".repeat(200)).getBytes(StandardCharsets.ISO_8859_1);
        byte[] encoded = ascii85(plain);
        encoded[(int) (encoded.length * 0.4)] = '{';
        Result result = convert(flate(encoded), chain2(COSName.FLATE_DECODE, COSName.getPDFName("ASCII85Decode")), null);
        assertTrue(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
        assertTrue(result.partial(), () -> result.warnings().toString());
    }

    @Test
    // A predictor lie garbles the rows but decoding itself does not fail, so it is not
    // reported as damage: only a stream that cannot be decoded is.
    void aPredictorLieInASecondFlateStageIsNotReportedPartial() throws IOException {
        byte[] plain = (ONE + "1 0 0 rg 10 10 100 100 re f\n".repeat(200)).getBytes(StandardCharsets.ISO_8859_1);
        byte[] encoded = ascii85(flate(predictorRows(plain, 24)));
        Result result = convert(encoded, chain2(COSName.getPDFName("ASCII85Decode"), COSName.FLATE_DECODE),
                parms2(predictor(12, 5)));
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
        assertFalse(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void aCorrectPredictorInAChainIsNotReportedPartial() throws IOException {
        byte[] plain = (ONE + "1 0 0 rg 10 10 100 100 re f\n".repeat(200)).getBytes(StandardCharsets.ISO_8859_1);
        byte[] encoded = ascii85(flate(predictorRows(plain, 24)));
        Result result = convert(encoded, chain2(COSName.getPDFName("ASCII85Decode"), COSName.FLATE_DECODE),
                parms2(predictor(12, 24)));
        assertTrue(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
        assertFalse(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void aPredictorLieInASecondLzwStageIsNotReportedPartial() throws IOException {
        byte[] plain = (ONE + "BT /F0 12 Tf 72 650 Td (PAGEONESECRET) Tj ET\n".repeat(120))
                .getBytes(StandardCharsets.ISO_8859_1);
        byte[] encoded = ascii85(lzw(predictorRows(plain, 24)));
        COSDictionary lzwParms = predictor(12, 5);
        lzwParms.setInt(COSName.EARLY_CHANGE, 1);
        Result result = convert(encoded, chain2(COSName.getPDFName("ASCII85Decode"), COSName.LZW_DECODE),
                parms2(lzwParms));
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
        assertFalse(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void aFlateStreamWithoutAFinalBlockIsNotReportedPartial() throws IOException {
        Result result = convert(syncFlushedFlate(ONE.getBytes(StandardCharsets.ISO_8859_1)),
                COSName.FLATE_DECODE, null);
        assertTrue(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
        assertFalse(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void aFlateStreamWithAWrongAdlerTrailerIsNotReportedPartial() throws IOException {
        byte[] full = flate((ONE + "1 0 0 rg 10 10 100 100 re f\n".repeat(50)).getBytes(StandardCharsets.ISO_8859_1));
        full[full.length - 1] ^= (byte) 0xFF;
        Result result = convert(full, COSName.FLATE_DECODE, null);
        assertTrue(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
        assertFalse(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void anLzwStreamWithoutAnEndCodeIsNotReportedPartial() throws IOException {
        byte[] plain = (ONE + "BT /F0 12 Tf 72 650 Td (PAGEONESECRET) Tj ET\n".repeat(20))
                .getBytes(StandardCharsets.ISO_8859_1);
        Result result = convert(lzwWithoutEndCode(plain), COSName.LZW_DECODE, null);
        assertTrue(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
        assertFalse(result.partial(), () -> result.warnings().toString());
    }

    private static COSArray chain2(COSName first, COSName second) {
        COSArray chain = new COSArray();
        chain.add(first);
        chain.add(second);
        return chain;
    }

    private static COSArray parms2(COSDictionary second) {
        COSArray parms = new COSArray();
        parms.add(new COSDictionary());
        parms.add(second);
        return parms;
    }

    private static COSDictionary predictor(int value, int columns) {
        COSDictionary parms = new COSDictionary();
        parms.setInt(COSName.PREDICTOR, value);
        parms.setInt(COSName.COLUMNS, columns);
        return parms;
    }

    private static byte[] ascii85(byte[] plain) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < plain.length; i += 4) {
            int n = Math.min(4, plain.length - i);
            long value = 0;
            for (int k = 0; k < 4; k++) {
                value = value << 8 | (k < n ? plain[i + k] & 0xFFL : 0L);
            }
            char[] digits = new char[5];
            long rest = value;
            for (int k = 4; k >= 0; k--) {
                digits[k] = (char) ('!' + rest % 85);
                rest /= 85;
            }
            for (int k = 0; k < n + 1; k++) {
                out.write(digits[k]);
            }
        }
        out.write('~');
        out.write('>');
        return out.toByteArray();
    }

    private static byte[] predictorRows(byte[] plain, int columns) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < plain.length; i += columns) {
            out.write(0);
            int n = Math.min(columns, plain.length - i);
            out.write(plain, i, n);
            for (int k = n; k < columns; k++) {
                out.write(0);
            }
        }
        return out.toByteArray();
    }

    private static byte[] inlineContent(boolean eiInside) throws IOException {
        byte[] image = new byte[48];
        for (int i = 0; i < image.length; i++) {
            image[i] = (byte) (16 + 16 * (i % 3));
        }
        if (eiInside) {
            image[12] = '\n';
            image[13] = 'E';
            image[14] = 'I';
            image[15] = '\n';
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(ONE.getBytes(StandardCharsets.ISO_8859_1));
        out.write("BI /W 4 /H 4 /CS /RGB /BPC 8 ID ".getBytes(StandardCharsets.ISO_8859_1));
        out.write(image);
        out.write("\nEI\nBT /F0 12 Tf 72 650 Td (AFTERIMAGESECRET) Tj ET\n"
                .getBytes(StandardCharsets.ISO_8859_1));
        return out.toByteArray();
    }

    private static byte[] flate(byte[] plain) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DeflaterOutputStream deflate = new DeflaterOutputStream(out)) {
            deflate.write(plain);
        }
        return out.toByteArray();
    }

    // A zlib stream cut at a sync flush: every byte of the plain data is there, only
    // the final block and the Adler-32 trailer were never written.
    private static byte[] syncFlushedFlate(byte[] plain) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x78);
        out.write(0x9C);
        java.util.zip.Deflater deflater = new java.util.zip.Deflater(java.util.zip.Deflater.DEFAULT_COMPRESSION, true);
        deflater.setInput(plain);
        byte[] buffer = new byte[8192];
        while (!deflater.needsInput()) {
            int n = deflater.deflate(buffer, 0, buffer.length, java.util.zip.Deflater.SYNC_FLUSH);
            out.write(buffer, 0, n);
        }
        deflater.end();
        return out.toByteArray();
    }

    // Literal 9-bit codes with a clear code every hundred bytes, so the width never
    // grows, and no end code at the end.
    private static byte[] lzwWithoutEndCode(byte[] plain) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int accumulator = 0;
        int bits = 0;
        int sinceClear = -1;
        for (int i = -1; i < plain.length; i++) {
            if (sinceClear < 0 || sinceClear >= 100) {
                int code = 256;
                accumulator = accumulator << 9 | code;
                bits += 9;
                sinceClear = 0;
                if (i < 0) {
                    continue;
                }
            }
            int code = plain[i] & 0xFF;
            accumulator = accumulator << 9 | code;
            bits += 9;
            sinceClear++;
            while (bits >= 8) {
                bits -= 8;
                out.write(accumulator >>> bits & 0xFF);
            }
            accumulator &= (1 << bits) - 1;
        }
        if (bits > 0) {
            out.write(accumulator << 8 - bits & 0xFF);
        }
        return out.toByteArray();
    }

    private static byte[] lzw(byte[] plain) throws IOException {
        try (PDDocument scratch = new PDDocument()) {
            COSStream stream = scratch.getDocument().createCOSStream();
            try (OutputStream out = stream.createOutputStream(COSName.LZW_DECODE)) {
                out.write(plain);
            }
            try (var in = stream.createRawInputStream()) {
                return in.readAllBytes();
            }
        }
    }

    private void writeTwoPages(Path file, byte[] pageOneRaw, COSBase filter, COSBase parms)
            throws IOException {
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(page(doc, pageOneStream(doc, pageOneRaw, filter, parms)));
            doc.addPage(page(doc, flateStream(doc, TWO)));
            doc.save(file.toFile());
        }
    }

    private static PDPage page(PDDocument doc, COSStream contents) {
        PDPage page = new PDPage(PDRectangle.LETTER);
        page.setResources(resources());
        page.getCOSObject().setItem(COSName.CONTENTS, contents);
        return page;
    }

    private static COSStream pageOneStream(PDDocument doc, byte[] raw, COSBase filter, COSBase parms)
            throws IOException {
        COSStream stream = doc.getDocument().createCOSStream();
        if (filter != null && !(filter instanceof COSDictionary)) {
            stream.setItem(COSName.FILTER, filter);
        }
        if (filter instanceof COSDictionary spec) {
            stream.setItem(COSName.getPDFName("F"), spec);
        }
        if (parms != null) {
            stream.setItem(COSName.DECODE_PARMS, parms);
        }
        try (OutputStream out = stream.createRawOutputStream()) {
            out.write(raw);
        }
        return stream;
    }

    private static COSStream flateStream(PDDocument doc, String plain) throws IOException {
        COSStream stream = doc.getDocument().createCOSStream();
        try (OutputStream out = stream.createOutputStream(COSName.FLATE_DECODE)) {
            out.write(plain.getBytes(StandardCharsets.ISO_8859_1));
        }
        return stream;
    }

    private static PDResources resources() {
        COSDictionary font = new COSDictionary();
        font.setItem(COSName.TYPE, COSName.FONT);
        font.setItem(COSName.SUBTYPE, COSName.TYPE1);
        font.setItem(COSName.BASE_FONT, COSName.getPDFName("Helvetica"));
        COSDictionary byName = new COSDictionary();
        byName.setItem(COSName.getPDFName("F0"), font);
        COSDictionary fonts = new COSDictionary();
        fonts.setItem(COSName.FONT, byName);
        return new PDResources(fonts);
    }

}
