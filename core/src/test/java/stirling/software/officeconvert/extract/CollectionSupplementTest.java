package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.junit.jupiter.api.Test;

/**
 * A descendant CIDSystemInfo supplement with no bundled Identity CMap resource
 * (Adobe-GB1-6, Adobe-Korea1-3, Adobe-Japan1-8, Adobe-CNS1-7 are absent from
 * FontBox 3.0.8) must not lose the collection's UCS2 text: PDFBox keys its
 * UCS2 lookup off that missing resource and leaves {@code getCMapUCS2()}
 * null, so extraction loads {@code Adobe-<Ordering>-UCS2} directly.
 */
class CollectionSupplementTest {

    private static final String EMPTY_MAP = "/CIDInit /ProcSet findresource begin 12 dict begin begincmap "
            + "/CMapType 2 def /CMapName /R1 def 1 begincodespacerange <00> <FF> endcodespacerange "
            + "endcmap CMapName currentdict /CMap defineresource pop end end";

    @Test
    void gb1SupplementBeyondBundledResourcesStillReadsThroughGb1Ucs2() throws IOException {
        assertEquals("暖掌", text("GB1", 6));
    }

    @Test
    void korea1SupplementBeyondBundledResourcesStillReadsThroughKorea1Ucs2() throws IOException {
        assertEquals("쵬驪", text("Korea1", 3));
    }

    @Test
    void japan1SupplementBeyondBundledResourcesStillReadsThroughJapan1Ucs2() throws IOException {
        assertEquals("嘆囈", text("Japan1", 8));
    }

    @Test
    void cns1SupplementBeyondBundledResourcesStillReadsThroughCns1Ucs2() throws IOException {
        assertEquals("脤播", text("CNS1", 7));
    }

    @Test
    void japan1SupplementSevenControlStillReads() throws IOException {
        assertEquals("嘆囈", text("Japan1", 7));
    }

    @Test
    void cidAddedAfterTheBundledUcs2SupplementStaysUnmapped() throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDType0Font font = type0(document, "Japan1", 7);
            // Adobe-Japan1-7 adds CIDs 23058..23059 past the bundled
            // Adobe-Japan1-UCS2 (Supplement 6, max CID 23057); no bundled
            // resource maps them, so they must stay unmapped, not invented.
            assertNull(CidLookup.text(font, 23058));
            assertEquals("龣", CidLookup.text(font, 23057));
        }
    }

    private static String text(String ordering, int supplement) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            document.addPage(page);
            PDType0Font font = type0(document, ordering, supplement);
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("F1"), font);
            page.setResources(resources);
            PDStream stream = new PDStream(document);
            try (OutputStream out = stream.createOutputStream()) {
                out.write("BT /F1 20 Tf 72 600 Td <0B701167> Tj ET".getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(stream);
            List<PageData> pages = new ArrayList<>();
            new PageReader(document).read(0, 0, false, pages::add);
            StringBuilder sb = new StringBuilder();
            for (Glyph g : pages.getFirst().glyphs()) {
                sb.append(g.text);
            }
            return sb.toString();
        }
    }

    private static PDType0Font type0(PDDocument document, String ordering, int supplement) throws IOException {
        PDType0Font loaded;
        try (InputStream in = PDDocument.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            loaded = PDType0Font.load(document, in, false);
        }
        COSDictionary info = new COSDictionary();
        info.setString(COSName.REGISTRY, "Adobe");
        info.setString(COSName.ORDERING, ordering);
        info.setInt(COSName.SUPPLEMENT, supplement);
        loaded.getDescendantFont().getCOSObject().setItem(COSName.CIDSYSTEMINFO, info);
        COSStream map = document.getDocument().createCOSStream();
        try (OutputStream out = map.createOutputStream()) {
            out.write(EMPTY_MAP.getBytes(StandardCharsets.US_ASCII));
        }
        loaded.getCOSObject().setItem(COSName.TO_UNICODE, map);
        return new PDType0Font(loaded.getCOSObject());
    }
}
