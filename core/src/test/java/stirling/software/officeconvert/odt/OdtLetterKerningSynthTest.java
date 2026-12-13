package stirling.software.officeconvert.odt;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.StyleSheet;
import stirling.software.officeconvert.sink.SampleDocument;

/**
 * The ODT writer must carry the document kerning flag into the default style, as the DOCX
 * writer does with w:kern. HTML input sets StyleSheet.kerning, so HTML to ODT kept the
 * flag in DOCX output but always wrote letter-kerning=false in ODT output.
 */
class OdtLetterKerningSynthTest {

    private static String writeOdt(boolean kerning) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (OdtWriter w = new OdtWriter(out, true)) {
            StyleSheet styles = new StyleSheet(SampleDocument.BODY);
            styles.kerning = kerning;
            w.begin(styles, null);
            w.block(SampleDocument.paragraph("Kerning AV pair."));
            w.finish(SampleDocument.section(1), null, new Numbering(), styles, "Kerning", "Tester");
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    @Test
    void kerningFlagIsWrittenToTheOdtDefaultStyle() throws IOException {
        String s = writeOdt(true);
        assertTrue(s.contains("style:letter-kerning=\"true\""), s);
        assertFalse(s.contains("style:letter-kerning=\"false\""), s);
    }

    @Test
    void unsetKerningFlagStaysFalseInTheOdtDefaultStyle() throws IOException {
        String s = writeOdt(false);
        assertTrue(s.contains("style:letter-kerning=\"false\""), s);
        assertFalse(s.contains("style:letter-kerning=\"true\""), s);
    }

    @Test
    void synthTrioOutputCarriesTheFlag() throws Exception {
        Path trio = Path.of("src/test/resources/synth/odt-letter-kerning/output.odt");
        String styles;
        try (var in = new java.util.zip.ZipInputStream(Files.newInputStream(trio))) {
            styles = null;
            for (java.util.zip.ZipEntry e; (e = in.getNextEntry()) != null; ) {
                if (e.getName().equals("styles.xml")) {
                    styles = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        assertTrue(styles != null && styles.contains("style:letter-kerning=\"true\""),
                "trio output.odt styles.xml should carry letter-kerning=true");
        assertFalse(styles.contains("style:letter-kerning=\"false\""), styles);
    }
}
