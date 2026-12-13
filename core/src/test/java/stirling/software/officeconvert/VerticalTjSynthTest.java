package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

/**
 * TJ adjustments on wmode-1 (vertical) text adjust the vertical
 * advance by -tj/1000 em on top of the signed vertical displacement.
 * PDFBox applies them to the text matrix, so glyph baselines already
 * pitch at the adjusted steps; these tests pin that the columns lift
 * into eaVert boxes instead of shattering when TJ pitches them outside
 * the plain 1em step. Fixture: synth/vertical-tj (see its README.txt).
 */
class VerticalTjSynthTest {

    @Test
    void synthVerticalTjColumnsExtractInReadingOrder() throws Exception {
        byte[] pdf;
        String expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/vertical-tj/input.pdf")) {
            assertTrue(in != null, "synth/vertical-tj/input.pdf on the test classpath");
            pdf = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/vertical-tj/output.txt")) {
            assertTrue(in != null, "synth/vertical-tj/output.txt on the test classpath");
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        List<String> want = expected.lines().map(String::strip).filter(l -> !l.isEmpty()).toList();
        assertEquals(want, lines(text(pdf)));

        String body = body(pdf);
        // One eaVert box per vertical column (7); the horizontal control stays plain.
        assertEquals(7, body.split("vert=\"eaVert\"", -1).length - 1, body);
        int at = -1;
        for (String line : want) {
            int next = body.indexOf(line, at + 1);
            assertTrue(next > at, "docx missing or out of order: " + line);
            at = next;
        }
    }

    private static String text(byte[] pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            return PdfToText.text(doc, PdfToDocx.Options.defaults());
        }
    }

    private static String body(byte[] pdf) throws Exception {
        byte[] docx;
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            OfficeConvert.convert(doc, out, OfficeConvert.Format.DOCX, OfficeConvert.Settings.defaults());
            docx = out.toByteArray();
        }
        Map<String, String> parts = new HashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                parts.put(e.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return parts.getOrDefault("word/document.xml", "");
    }

    private static List<String> lines(String text) {
        return text.lines().map(String::strip).filter(l -> !l.isEmpty()).toList();
    }
}
