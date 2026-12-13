package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DxpdfGapsTest {

    @TempDir
    Path dir;

    private DocxDoc.Rendered render(String name, String resource) throws IOException {
        byte[] docx;
        try (InputStream in = getClass().getResourceAsStream(resource)) {
            assertTrue(in != null, "missing synth resource " + resource);
            docx = in.readAllBytes();
        }
        return DocxDoc.render(dir, name, docx);
    }

    @Test
    void fractionalShadingPercentsUseTheSpecEighths() throws IOException {
        DocxDoc.Rendered r = render("shading", "/synth/dxpdf-gaps/09-shading-patterns.docx");
        BufferedImage page = DocxPaginationTest.page(r, 0);
        // pct12 is 12.5% black over white, pct87 is 87.5%: interior pixels of the first cells
        Color pct12 = new Color(page.getRGB((int) r.word("PCT12").x() + 100, (int) r.word("PCT12").y() + 3));
        assertTrue(pct12.getRed() <= 223 && pct12.getRed() >= 221, "pct12 cell shade was " + pct12);
        Color pct87 = new Color(page.getRGB((int) r.word("PCT87").x() + 100, (int) r.word("PCT87").y() + 3));
        assertTrue(pct87.getRed() <= 32 && pct87.getRed() >= 30, "pct87 cell shade was " + pct87);
    }

    @Test
    void datePictureNamesFollowTheRunLanguage() throws IOException {
        DocxDoc.Rendered r = render("langdate", "/synth/dxpdf-gaps/10-lang-date.docx");
        String text = r.text();
        // Stored document dates (2021-03-04) named in the field run's own language
        assertTrue(text.contains("Donnerstag 4 M\u00e4rz 2021"), text);
        assertTrue(text.contains("Thursday 4 March 2021"), text);
        assertTrue(text.contains("jeudi 4 mars 2021"), text);
        assertTrue(text.contains("CACHEDPLACEHOLDER"), text);
    }

    @Test
    void decimalTabsWithoutARunLanguageFallBackToCommaAndDot() throws IOException {
        String defaults = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Liberation Sans\""
                + " w:hAnsi=\"Liberation Sans\"/><w:sz w:val=\"20\"/></w:rPr></w:rPrDefault></w:docDefaults>";
        String decimal = "<w:tabs><w:tab w:val=\"decimal\" w:pos=\"4680\"/></w:tabs>";
        String body = "<w:p><w:pPr>" + decimal + "</w:pPr>"
                + "<w:r><w:t xml:space=\"preserve\">Alpha</w:t></w:r>"
                + "<w:r><w:tab/><w:t xml:space=\"preserve\">1,234</w:t></w:r></w:p>"
                + "<w:p><w:pPr>" + decimal + "</w:pPr>"
                + "<w:r><w:t xml:space=\"preserve\">Alpha</w:t></w:r>"
                + "<w:r><w:tab/><w:t xml:space=\"preserve\">12.5</w:t></w:r></w:p>";
        DocxDoc.Rendered r = DocxDoc.render(dir, "decimalnolang",
                new DocxDoc().styles(defaults).body(body).bytes());
        // The decimal tab is at 72 + 234 = 306 pt. With a comma fallback the comma of
        // 1,234 sits on the stop, so the entry starts one digit-width before it; without
        // the fallback the whole entry would right-align at the stop instead.
        float commaX = r.word("1,234").x();
        assertTrue(commaX > 290 && commaX < 306, "comma entry x=" + commaX + " in " + r.words());
        float dotX = r.word("12.5").x();
        assertTrue(dotX > 285 && dotX < 306, "dot entry x=" + dotX + " in " + r.words());
    }

    @Test
    void decimalTabsAlignOnTheLanguageSeparator() throws IOException {
        DocxDoc.Rendered r = render("decimal", "/synth/dxpdf-gaps/12-decimal-tab-lang.docx");
        // The stop is 288 pt from the 72 pt margin. With no separator in the
        // run language's character, the whole entry right-aligns at the stop
        // instead of splitting on the other character.
        assertTrue(r.word("1,234").x() < 345, r.words().toString());
        assertTrue(r.word("1.234").x() < 345, r.words().toString());
        assertTrue(r.word("1.234,5").x() < 345, r.words().toString());
        assertTrue(r.word("1,234.5").x() < 345, r.words().toString());
    }
}
