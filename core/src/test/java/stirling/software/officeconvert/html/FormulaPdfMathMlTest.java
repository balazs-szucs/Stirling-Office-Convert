package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.OfficeConvert;

/** The synth trio in {@code synth/formula-mathml/}: TeX geometry built in code, no corpus PDF. */
class FormulaPdfMathMlTest {

    @TempDir static Path dir;
    static Path pdf;

    @BeforeAll
    static void copyFixture() throws IOException {
        pdf = dir.resolve("formula.pdf");
        try (InputStream in = FormulaPdfMathMlTest.class.getResourceAsStream("/synth/formula-mathml/input.pdf")) {
            assertTrue(in != null, "synth fixture missing");
            Files.copy(in, pdf);
        }
    }

    private static String convert(String ext) throws IOException {
        Path out = dir.resolve("formula" + ext);
        OfficeConvert.convert(pdf, out);
        if (ext.equals(".html")) {
            return Files.readString(out, StandardCharsets.UTF_8);
        }
        StringBuilder chapters = new StringBuilder();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(Files.readAllBytes(out)))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                if (e.getName().endsWith(".xhtml")) {
                    chapters.append(new String(z.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
        return chapters.toString();
    }

    @Test
    void detectedFractionAndScriptsBecomeMathMlInHtml() throws IOException {
        String html = convert(".html");
        assertTrue(html.contains("<mfrac><mrow><mn>1</mn></mrow><mrow><mi>N</mi></mrow></mfrac>"), html);
        assertTrue(html.contains("alttext=\"1/N\""), html);
        assertTrue(html.contains("<msubsup>"), html);
        // the Helvetica control line is not TeX mathematics: its stacked rows stay plain text
        assertTrue(html.contains("a+b") && html.contains("c+d"), html);
        assertEquals(3, html.split("<math ", -1).length - 1, html);
    }

    @Test
    void detectedFractionAndScriptsBecomeMathMlInEpub() throws IOException {
        String epub = convert(".epub");
        assertTrue(epub.contains("<math xmlns=\"http://www.w3.org/1998/Math/MathML\""), epub);
        assertTrue(epub.contains("<mfrac>") && epub.contains("<msubsup>"), epub);
        assertFalse(epub.contains("oMath"), epub);
    }
}
