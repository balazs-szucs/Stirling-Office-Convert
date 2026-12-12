package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.json.Json;

/**
 * A PDF catalog {@code /Lang} is the document language a PDF/UA file declares (UA-1 7.2);
 * PDF-to-JSON conversion carries it into {@code styles.languages} instead of guessing the
 * language from the text alone. Counting still decides the slots the tag does not name.
 */
class PdfDeclaredLanguageTest {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);

    private static final String ENGLISH = "The quick brown fox jumps over the lazy dog near the river bank.";

    @TempDir Path dir;

    @Test
    void declaredCatalogLanguageWinsOverCounting() throws IOException {
        Map<?, ?> languages = languages("FR-fr");
        assertEquals("fr-FR", languages.get("latin"), languages.toString());
    }

    @Test
    void undeclaredDocumentKeepsTheCountedLanguage() throws IOException {
        Map<?, ?> languages = languages(null);
        assertEquals("en-US", languages.get("latin"), languages.toString());
    }

    @Test
    void invalidDeclaredLanguageIsIgnored() throws IOException {
        Map<?, ?> languages = languages("not a language!");
        assertEquals("en-US", languages.get("latin"), languages.toString());
    }

    @Test
    void declaredEastAsianLanguageUsesItsOwnSlot() throws IOException {
        Map<?, ?> languages = languages("ja-JP");
        assertEquals("ja-JP", languages.get("eastAsian"), languages.toString());
        assertEquals("en-US", languages.get("latin"), languages.toString());
    }

    private Map<?, ?> languages(String declared) throws IOException {
        Path pdf = dir.resolve("page.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            if (declared != null) {
                doc.getDocumentCatalog().setLanguage(declared);
            }
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(REGULAR, 11);
                cs.newLineAtOffset(72, 700);
                cs.showText(ENGLISH);
                cs.endText();
            }
            doc.save(pdf.toFile());
        }
        Path json = dir.resolve("page.json");
        OfficeConvert.convert(pdf, json);
        Map<?, ?> root = (Map<?, ?>) Json.parse(Files.readString(json, StandardCharsets.UTF_8));
        Map<?, ?> styles = (Map<?, ?>) root.get("styles");
        assertTrue(styles != null, root.toString());
        Map<?, ?> languages = styles.get("languages") instanceof Map<?, ?> m ? m : Map.of();
        return languages;
    }
}
