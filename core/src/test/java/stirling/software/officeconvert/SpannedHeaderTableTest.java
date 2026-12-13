package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipFile;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SpannedHeaderTableTest {

    @TempDir Path dir;

    @Test
    void bandAndHeaderRowsAreTheHeaderStripedBodyRowsAreNot() throws Exception {
        Path epub = dir.resolve("t.epub");
        OfficeConvert.convert(spannedHeaderPdf(), epub);
        String chapter = chapterWithBand(epub);

        assertTrue(chapter.contains("colspan=\"3\""), chapter);
        int headStart = chapter.indexOf("<thead>");
        int headEnd = chapter.indexOf("</thead>");
        int bodyStart = chapter.indexOf("<tbody>");
        assertTrue(headStart >= 0 && headEnd > headStart, "header rows in thead: " + chapter);
        assertTrue(bodyStart > headEnd, "body rows in tbody: " + chapter);
        String head = chapter.substring(headStart, headEnd);
        assertTrue(head.contains("BANDHEAD"), "span band is a header row: " + head);
        assertTrue(head.contains("Code"), "column titles are header rows: " + head);
        String body = chapter.substring(bodyStart);
        assertTrue(body.contains("A1"), "first body row text: " + body);
        assertFalse(body.contains("<th"), "striped first body row stays body: " + body);
    }

    private String chapterWithBand(Path epub) throws IOException {
        try (ZipFile zip = new ZipFile(epub.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                if (!entry.getName().endsWith(".xhtml")) {
                    continue;
                }
                String text = new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8);
                if (text.contains("BANDHEAD")) {
                    return text;
                }
            }
        }
        throw new AssertionError("no chapter contains the span band");
    }

    private Path spannedHeaderPdf() throws IOException {
        Path pdf = dir.resolve("spanned.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            page.setResources(new PDResources());
            COSName regular = page.getResources().add(new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            COSName bold = page.getResources().add(new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD));
            StringBuilder cs = new StringBuilder();
            // Shaded band + header rows, then striped body rows (light fill on rows 0, 2, 4).
            cs.append("0.13 0.23 0.42 rg 72 676 468 24 re f 72 652 468 24 re f\n");
            cs.append("0.85 0.89 0.95 rg 72 628 468 24 re f 72 580 468 24 re f 72 532 468 24 re f\n");
            cs.append("0 0 0 RG 0.6 w\n");
            for (float y : new float[] {700, 676, 652, 628, 604, 580, 556, 532, 508}) {
                cs.append("72 ").append(y).append(" m 540 ").append(y).append(" l S\n");
            }
            for (float x : new float[] {72, 540}) {
                cs.append(x).append(" 700 m ").append(x).append(" 508 l S\n");
            }
            for (float x : new float[] {170, 380}) {
                cs.append(x).append(" 676 m ").append(x).append(" 508 l S\n");
            }
            cs.append("1 1 1 rg BT /").append(bold.getName())
                    .append(" 11 Tf 1 0 0 1 76 684 Tm (BANDHEAD) Tj ET\n");
            String[] head = {"Code", "Description", "Amount"};
            float[] headX = {76, 174, 384};
            for (int c = 0; c < head.length; c++) {
                cs.append("BT /").append(bold.getName()).append(" 10 Tf 1 0 0 1 ").append(headX[c])
                        .append(" 660 Tm (").append(head[c]).append(") Tj ET\n");
            }
            cs.append("0 0 0 rg BT /").append(regular.getName()).append(" 10 Tf\n");
            for (int r = 0; r < 6; r++) {
                float y = 638 - r * 24;
                cs.append("1 0 0 1 76 ").append(y).append(" Tm (A").append(r + 1).append(") Tj\n");
                cs.append("1 0 0 1 174 ").append(y).append(" Tm (body row ").append(r + 1).append(") Tj\n");
                cs.append("1 0 0 1 384 ").append(y).append(" Tm (").append((r + 1) * 10).append(".00) Tj\n");
            }
            cs.append("ET\n");
            PDStream stream = new PDStream(doc);
            try (OutputStream os = stream.createOutputStream(COSName.FLATE_DECODE)) {
                os.write(cs.toString().getBytes(StandardCharsets.ISO_8859_1));
            }
            page.setContents(stream);
            doc.save(pdf.toFile());
        }
        return pdf;
    }
}
