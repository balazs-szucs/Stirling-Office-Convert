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

    private Result convert(byte[] pageOneRaw, COSBase filter, COSDictionary parms) throws IOException {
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
    void anUnknownSecondFilterIsReportedPartial() throws IOException {
        COSArray chain = new COSArray();
        chain.add(COSName.FLATE_DECODE);
        chain.add(COSName.getPDFName("BogusDecode"));
        Result result = convert(flate(ONE.getBytes(StandardCharsets.ISO_8859_1)), chain, null);
        assertFalse(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
        assertTrue(result.partial(), () -> result.warnings().toString());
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

    private void writeTwoPages(Path file, byte[] pageOneRaw, COSBase filter, COSDictionary parms)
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

    private static COSStream pageOneStream(PDDocument doc, byte[] raw, COSBase filter, COSDictionary parms)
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
