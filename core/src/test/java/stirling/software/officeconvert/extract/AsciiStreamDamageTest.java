package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.DeflaterOutputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToText;

/**
 * ASCII85/ASCIIHex streams that break the encoding keep only the decoded prefix, as other
 * readers do, and the conversion says so. Whitespace the PDF allows but the stock ASCII85
 * decoder rejects (tab, form feed, NUL) and whitespace between ASCIIHex nibbles are repaired
 * instead of losing the page.
 */
class AsciiStreamDamageTest {

    private static final String ONE = "BT /F0 18 Tf 72 700 Td (PAGEONESECRET) Tj ET\n";

    private static final String TAIL = "BT /F0 12 Tf 72 650 Td (TAILSECRET) Tj ET\n";

    private static final String TWO = "BT /F0 18 Tf 72 700 Td (PAGETWOSECRET) Tj ET\n";

    private static final String HEADPAD;

    static {
        StringBuilder padded = new StringBuilder(ONE);
        while (padded.length() % 4 != 0) {
            padded.append(' ');
        }
        HEADPAD = padded.toString();
    }

    @TempDir Path dir;

    private record Result(String text, boolean partial, List<String> warnings) {}

    private Result convert(byte[] pageOneRaw, COSBase filter) throws IOException {
        Path pdf = dir.resolve("damaged.pdf");
        writeTwoPages(pdf, pageOneRaw, filter);
        Path txt = dir.resolve("damaged.txt");
        Result result;
        try (Warnings.Sink sink = Warnings.open()) {
            PdfToText.convert(pdf, txt, PdfToDocx.Options.defaults());
            result = new Result(Files.readString(txt, StandardCharsets.UTF_8), sink.partial(), sink.messages());
        }
        return result;
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static String a85(byte[] plain, boolean terminator) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < plain.length; i += 4) {
            int n = Math.min(4, plain.length - i);
            long value = 0;
            for (int j = 0; j < 4; j++) {
                value = value << 8 | (j < n ? plain[i + j] & 0xFF : 0);
            }
            char[] group = new char[5];
            long rest = value;
            for (int k = 4; k >= 0; k--) {
                group[k] = (char) ('!' + rest % 85);
                rest /= 85;
            }
            out.append(group, 0, n == 4 ? 5 : n + 1);
        }
        if (terminator) {
            out.append("~>");
        }
        return out.toString();
    }

    private static String hex(byte[] plain, boolean terminator) {
        return HexFormat.of().formatHex(plain) + (terminator ? ">" : "");
    }

    private static String a85BetweenHeadAndTail(String inserted) {
        return a85(bytes(HEADPAD), false) + inserted + a85(bytes(TAIL), false) + "~>";
    }

    @Test
    void aCleanAscii85StreamIsNotPartial() throws IOException {
        Result result = convert(bytes(a85(bytes(HEADPAD + TAIL), true)), COSName.ASCII85_DECODE);
        assertTrue(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.text().contains("TAILSECRET"), result.text());
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
        assertFalse(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void anAscii85StreamWithoutTerminatorIsNotPartial() throws IOException {
        StringBuilder plain = new StringBuilder(HEADPAD + TAIL);
        while (plain.length() % 4 != 0) {
            plain.append(' ');
        }
        Result result = convert(bytes(a85(bytes(plain.toString()), false)), COSName.ASCII85_DECODE);
        assertTrue(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.text().contains("TAILSECRET"), result.text());
        assertFalse(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void anInvalidAscii85CharacterKeepsOnlyThePrefixAndIsReported() throws IOException {
        Result result = convert(bytes(a85BetweenHeadAndTail("v")), COSName.ASCII85_DECODE);
        assertTrue(result.text().contains("PAGEONESECRET"), result.text());
        assertFalse(result.text().contains("TAILSECRET"), result.text());
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
        assertTrue(result.partial(), () -> result.warnings().toString());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("damaged")),
                () -> result.warnings().toString());
    }

    @Test
    void anAscii85ControlCharacterKeepsThePrefix() throws IOException {
        String tail = a85(bytes(TAIL), false);
        String damaged = a85(bytes(HEADPAD), false) + tail.substring(0, 2) + "\u0001" + tail.substring(2) + "~>";
        Result result = convert(bytes(damaged), COSName.ASCII85_DECODE);
        assertTrue(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
        assertTrue(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void anOverflowingAscii85GroupIsReported() throws IOException {
        Result result = convert(bytes(a85BetweenHeadAndTail("uuuuu")), COSName.ASCII85_DECODE);
        assertTrue(result.text().contains("PAGEONESECRET"), result.text());
        assertFalse(result.text().contains("TAILSECRET"), result.text());
        assertTrue(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void aMisplacedAscii85ZIsReported() throws IOException {
        String tail = a85(bytes(TAIL), false);
        String damaged = a85(bytes(HEADPAD), false) + tail.substring(0, 2) + "z" + tail.substring(2) + "~>";
        Result result = convert(bytes(damaged), COSName.ASCII85_DECODE);
        assertTrue(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void aFinalAscii85GroupOfOneCharacterIsReported() throws IOException {
        String plain = HEADPAD + TAIL;
        String encoded = a85(bytes(plain), false);
        int lastGroup = plain.length() % 4 == 0 ? 5 : plain.length() % 4 + 1;
        String damaged = encoded.substring(0, encoded.length() - lastGroup + 1) + "~>";
        Result result = convert(bytes(damaged), COSName.ASCII85_DECODE);
        assertTrue(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
        assertTrue(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void ascii85TabsBetweenGroupsAreRepaired() throws IOException {
        String encoded = a85(bytes(HEADPAD + TAIL), false);
        StringBuilder damaged = new StringBuilder();
        for (int i = 0; i < encoded.length(); i += 5) {
            if (damaged.length() > 0) {
                damaged.append('\t');
            }
            damaged.append(encoded, i, Math.min(encoded.length(), i + 5));
        }
        damaged.append("~>");
        Result result = convert(bytes(damaged.toString()), COSName.ASCII85_DECODE);
        assertTrue(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.text().contains("TAILSECRET"), result.text());
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
        assertFalse(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void aZeroGroupAscii85ZIsClean() throws IOException {
        // three leading spaces put the zero quad on a four-byte group boundary, so it encodes as 'z'
        String plain = HEADPAD + "   BT /F0 12 Tf 72 650 Td (A\u0000\u0000\u0000\u0000TAILSECRET) Tj ET\n";
        String encoded = a85(bytes(plain), false).replace("!!!!!", "z") + "~>";
        Result result = convert(bytes(encoded), COSName.ASCII85_DECODE);
        assertTrue(result.text().contains("TAILSECRET"), result.text());
        assertFalse(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void aCleanAsciiHexStreamIsNotPartial() throws IOException {
        Result result = convert(bytes(hex(bytes(HEADPAD + TAIL), true)), COSName.ASCII_HEX_DECODE);
        assertTrue(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.text().contains("TAILSECRET"), result.text());
        assertFalse(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void anInvalidAsciiHexCharacterKeepsOnlyThePrefixAndIsReported() throws IOException {
        String damaged = hex(bytes(HEADPAD), false) + "G" + hex(bytes(TAIL), true);
        Result result = convert(bytes(damaged), COSName.ASCII_HEX_DECODE);
        assertTrue(result.text().contains("PAGEONESECRET"), result.text());
        assertFalse(result.text().contains("TAILSECRET"), result.text());
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
        assertTrue(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void asciiHexSpacesBetweenNibblesAreRepaired() throws IOException {
        String encoded = hex(bytes(HEADPAD + TAIL), false);
        StringBuilder damaged = new StringBuilder();
        for (int i = 0; i < encoded.length(); i++) {
            if (i > 0) {
                damaged.append(' ');
            }
            damaged.append(encoded.charAt(i));
        }
        damaged.append('>');
        Result result = convert(bytes(damaged.toString()), COSName.ASCII_HEX_DECODE);
        assertTrue(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.text().contains("TAILSECRET"), result.text());
        assertFalse(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void anOddAsciiHexNibbleIsNotPartial() throws IOException {
        String encoded = hex(bytes(HEADPAD + TAIL), false);
        String damaged = encoded.substring(0, encoded.length() - 1) + ">";
        Result result = convert(bytes(damaged), COSName.ASCII_HEX_DECODE);
        assertTrue(result.text().contains("PAGEONESECRET"), result.text());
        assertTrue(result.text().contains("TAILSECRET"), result.text());
        assertFalse(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void anInvalidCharacterInAnAscii85FlateChainIsReported() throws IOException {
        String outer = a85(flate(bytes(HEADPAD + TAIL)), true);
        String damaged = outer.substring(0, 10) + "v" + outer.substring(10);
        COSArray chain = new COSArray();
        chain.add(COSName.ASCII85_DECODE);
        chain.add(COSName.FLATE_DECODE);
        Result result = convert(bytes(damaged), chain);
        assertTrue(result.text().contains("PAGETWOSECRET"), result.text());
        assertTrue(result.partial(), () -> result.warnings().toString());
    }

    @Test
    void aDamagedStreamIsReportedOnEveryCheck() throws IOException {
        Path pdf = dir.resolve("damaged.pdf");
        writeTwoPages(pdf, bytes(a85BetweenHeadAndTail("v")), COSName.ASCII85_DECODE);
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            for (int run = 0; run < 2; run++) {
                try (Warnings.Sink sink = Warnings.open()) {
                    StreamGuard.check(doc);
                    assertTrue(sink.partial(), () -> sink.messages().toString());
                }
            }
        }
    }

    @Test
    void anImageWithAnUndecodableStreamIsReportedLeftOut() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            page.setResources(resources);
            doc.addPage(page);
            byte[] pixels = new byte[32 * 32 * 3];
            for (int i = 0; i < pixels.length; i++) {
                pixels[i] = (byte) (i * 7);
            }
            COSStream image = doc.getDocument().createCOSStream();
            image.setItem(COSName.TYPE, COSName.XOBJECT);
            image.setItem(COSName.SUBTYPE, COSName.IMAGE);
            image.setInt(COSName.WIDTH, 32);
            image.setInt(COSName.HEIGHT, 32);
            image.setInt(COSName.BITS_PER_COMPONENT, 8);
            image.setItem(COSName.COLORSPACE, COSName.DEVICERGB);
            COSArray filters = new COSArray();
            filters.add(COSName.ASCII_HEX_DECODE);
            filters.add(COSName.ASCII_HEX_DECODE);
            image.setItem(COSName.FILTER, filters);
            try (OutputStream out = image.createRawOutputStream()) {
                out.write(bytes(hex(pixels, true)));
            }
            COSDictionary xobjects = new COSDictionary();
            xobjects.setItem(COSName.getPDFName("Im1"), image);
            resources.getCOSObject().setItem(COSName.XOBJECT, xobjects);
            PDStream content = new PDStream(doc);
            try (OutputStream out = content.createOutputStream()) {
                out.write(bytes("BT /F1 12 Tf 72 720 Td (A page) Tj ET q 64 0 0 64 72 400 cm /Im1 Do Q"));
            }
            page.setContents(content);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (Warnings.Sink sink = Warnings.open()) {
                PdfToDocx.convert(doc, out, PdfToDocx.Options.defaults());
                assertTrue(sink.partial(), () -> sink.messages().toString());
                assertTrue(sink.messages().stream().anyMatch(w -> w.contains("image")),
                        () -> sink.messages().toString());
            }
        }
    }

    private static byte[] flate(byte[] plain) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DeflaterOutputStream deflate = new DeflaterOutputStream(out)) {
            deflate.write(plain);
        }
        return out.toByteArray();
    }

    private void writeTwoPages(Path file, byte[] pageOneRaw, COSBase filter) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(page(doc, pageOneStream(doc, pageOneRaw, filter)));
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

    private static COSStream pageOneStream(PDDocument doc, byte[] raw, COSBase filter) throws IOException {
        COSStream stream = doc.getDocument().createCOSStream();
        if (filter != null) {
            stream.setItem(COSName.FILTER, filter);
        }
        try (OutputStream out = stream.createRawOutputStream()) {
            out.write(raw);
        }
        return stream;
    }

    private static COSStream flateStream(PDDocument doc, String plain) throws IOException {
        COSStream stream = doc.getDocument().createCOSStream();
        try (OutputStream out = stream.createOutputStream(COSName.FLATE_DECODE)) {
            out.write(bytes(plain));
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
