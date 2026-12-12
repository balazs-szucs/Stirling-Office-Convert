package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * PDF/UA 7.4.2: heading tags must start at H1 and never skip a level in a descending
 * sequence. Authored HTML/DOCX levels that violate this (h1-&gt;h3, h3-first) are
 * renumbered in the structure tree; the PDF outline keeps the authored levels.
 */
class A11yHeadingNestingTest {

    @TempDir
    Path dir;

    private List<String> headingTypes(String name, String body) throws IOException {
        String html = "<html lang=\"en\"><head><title>Nesting</title></head><body>" + body + "</body></html>";
        Path in = Files.writeString(dir.resolve(name), html, StandardCharsets.UTF_8);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults()
                .timeout(Duration.ofMinutes(2)).structuring(true));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
            COSBase rootBase = catalog.getDictionaryObject(COSName.getPDFName("StructTreeRoot"));
            assertNotNull(rootBase, "StructTreeRoot");
            COSDictionary root = rootBase instanceof COSObject o ? (COSDictionary) o.getObject()
                    : (COSDictionary) rootBase;
            List<String> types = new ArrayList<>();
            COSBase k = root.getDictionaryObject(COSName.K);
            if (k instanceof COSArray array) {
                for (COSBase kid : array) {
                    COSDictionary elem = kid instanceof COSObject o ? (COSDictionary) o.getObject()
                            : (COSDictionary) kid;
                    COSName s = elem.getCOSName(COSName.S);
                    if (s != null && s.getName().startsWith("H")) {
                        types.add(s.getName());
                    }
                }
            }
            return types;
        }
    }

    @Test
    void skippedLevelIsRenumbered() throws IOException {
        assertEquals(List.of("H1", "H2"),
                headingTypes("skip.html", "<h1>Top</h1><h3>Skipped</h3><p>Body.</p>"));
    }

    @Test
    void firstHeadingBecomesH1() throws IOException {
        assertEquals(List.of("H1", "H1", "H2"),
                headingTypes("first.html",
                        "<h3>Deep first</h3><p>Body.</p><h2>Second authored</h2><p>More.</p><h4>Deep</h4>"));
    }

    @Test
    void wellFormedSequenceUnchanged() throws IOException {
        assertEquals(List.of("H1", "H2", "H2", "H3", "H1"),
                headingTypes("ok.html",
                        "<h1>A</h1><h2>B</h2><h2>C</h2><h3>D</h3><h1>E</h1><p>Body.</p>"));
    }
}
