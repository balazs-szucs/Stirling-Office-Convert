package stirling.software.officeconvert.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.UnsupportedFormatException;

class OutputFormatTest {

    @Test
    void everyExtensionResolvesToItsFormat() {
        for (OutputFormat f : OutputFormat.values()) {
            assertSame(f, OutputFormat.of(f.extension()));
        }
        assertNull(OutputFormat.of(OutputFormat.PDF));
        assertNull(OutputFormat.of("DOCX"));
    }

    @Test
    void unknownFormatListsTheChoices() throws Usage {
        assertEquals("pdf", OutputFormat.known("pdf"));
        assertEquals("ods", OutputFormat.known("ods"));
        assertEquals("unknown output format 'foo': use docx, odt, fodt, xml, rtf, txt, html, json, md, epub, azw3,"
                + " pptx, odp, ppt, xlsx, ods, csv or svg (pdf for Office input)",
                assertThrows(Usage.class, () -> OutputFormat.known("foo")).getMessage());
    }

    @Test
    void mobiSuggestsAzw3BecauseKindleRetiredIt() {
        String message = assertThrows(Usage.class, () -> OutputFormat.known("mobi")).getMessage();
        assertEquals("unknown output format 'mobi': Kindle retired MOBI for Send-to-Kindle in 2022;"
                + " use azw3 instead (epub also works)", message);
        assertFalse(message.contains("docx, odt"), message);
    }

    @Test
    void ebookFormatsSuggestTheirSupportedNeighbour() {
        assertHint("fb2", "epub");
        assertHint("kepub", "epub");
        assertHint("txtz", "txt");
        assertHint("htmlz", "html", "epub");
    }

    @Test
    void legacyFormatsSayWhyAndNameTheNearestAlternative() {
        for (String ext : new String[] {"pdb", "pmlz", "snb", "tcr", "lrf", "lit", "rb", "oeb"}) {
            String message = assertThrows(Usage.class, () -> OutputFormat.known(ext)).getMessage();
            assertTrue(message.contains("legacy"), ext + ": " + message);
            assertTrue(message.contains("epub"), ext + ": " + message);
            assertFalse(message.contains("docx, odt"), ext + ": " + message);
        }
        String zip = assertThrows(Usage.class, () -> OutputFormat.known("zip")).getMessage();
        assertTrue(zip.contains("input package"), zip);
        assertTrue(zip.contains("html") && zip.contains("epub"), zip);
        assertFalse(zip.contains("docx, odt"), zip);
    }

    @Test
    void anUnlistedUnknownFormatKeepsTheGenericList() {
        String message = assertThrows(Usage.class, () -> OutputFormat.known("pdfx")).getMessage();
        assertTrue(message.startsWith("unknown output format 'pdfx': use docx, odt, "), message);
        assertTrue(message.endsWith("csv or svg (pdf for Office input)"), message);
    }

    @Test
    void theDormantPdfToOfficePathCarriesTheSameRefusal() {
        OutputFormat.Settings settings = new OutputFormat.Settings(null, null, null, null);
        UnsupportedFormatException mobi = assertThrows(UnsupportedFormatException.class,
                () -> Main.pdfToOffice(Path.of("in.pdf"), Path.of("out.mobi"), settings));
        assertTrue(mobi.getMessage().contains("'mobi'") && mobi.getMessage().contains("azw3"), mobi.getMessage());
        UnsupportedFormatException unknown = assertThrows(UnsupportedFormatException.class,
                () -> Main.pdfToOffice(Path.of("in.pdf"), Path.of("out.foo"), settings));
        assertTrue(unknown.getMessage().contains("use docx, odt, ") && unknown.getMessage().contains("or svg"),
                unknown.getMessage());
    }

    private static void assertHint(String format, String... alternatives) {
        String message = assertThrows(Usage.class, () -> OutputFormat.known(format)).getMessage();
        assertTrue(message.startsWith("unknown output format '" + format + "': "), message);
        for (String alternative : alternatives) {
            assertTrue(message.contains(alternative), format + ": " + message);
        }
        assertFalse(message.contains("docx, odt"), format + ": " + message);
    }

    @Test
    void wordDocOutputIsRefused() {
        assertNull(OutputFormat.of("doc"));
        assertEquals("Word 97-2003 .doc output is not supported: use docx, or rtf for a file Word 97 opens",
                assertThrows(Usage.class, () -> OutputFormat.known("doc")).getMessage());
    }
}
