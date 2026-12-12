package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToText;

class WinAnsiHyphenTest {

    @TempDir Path dir;

    @Test
    void winAnsiCodeAdExtractsAsAHyphen() throws IOException {
        Path pdf = dir.resolve("winansi.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            font.getCOSObject().setItem(COSName.ENCODING, COSName.getPDFName("WinAnsiEncoding"));
            page.setResources(new PDResources());
            page.getResources().put(COSName.getPDFName("F1"), font);
            page.getCOSObject().setItem(COSName.CONTENTS,
                    stream(doc, "BT /F1 14 Tf 72 720 Td (well\\255known) Tj ET"));
            doc.save(pdf.toFile());
        }
        Path txt = dir.resolve("winansi.txt");
        PdfToText.convert(pdf, txt, PdfToDocx.Options.defaults());
        String text = Files.readString(txt, StandardCharsets.UTF_8);
        assertTrue(text.contains("well-known"), text);
        assertFalse(text.contains("wellknown"), text);
        assertFalse(text.contains("\u00AD"), text);
    }

    @Test
    void aToUnicodeMapThatSaysSoftHyphenIsKept() throws IOException {
        String cmap = "/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n"
                + "/CMapName /Soft-UCS def\n/CMapType 2 def\n"
                + "1 begincodespacerange\n<00> <FF>\nendcodespacerange\n"
                + "1 beginbfchar\n<AD> <00AD>\nendbfchar\n"
                + "endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n";
        Path pdf = dir.resolve("soft.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            font.getCOSObject().setItem(COSName.ENCODING, COSName.getPDFName("WinAnsiEncoding"));
            COSStream map = doc.getDocument().createCOSStream();
            try (OutputStream out = map.createOutputStream()) {
                out.write(cmap.getBytes(StandardCharsets.US_ASCII));
            }
            font.getCOSObject().setItem(COSName.TO_UNICODE, map);
            page.setResources(new PDResources());
            page.getResources().put(COSName.getPDFName("F1"), font);
            page.getCOSObject().setItem(COSName.CONTENTS,
                    stream(doc, "BT /F1 14 Tf 72 720 Td (well\\255known) Tj ET"));
            doc.save(pdf.toFile());
        }
        Path txt = dir.resolve("soft.txt");
        PdfToText.convert(pdf, txt, PdfToDocx.Options.defaults());
        String text = Files.readString(txt, StandardCharsets.UTF_8);
        assertFalse(text.contains("well-known"), text);
    }

    private static COSStream stream(PDDocument doc, String content) throws IOException {
        COSStream s = doc.getDocument().createCOSStream();
        try (OutputStream out = s.createOutputStream(COSName.FLATE_DECODE)) {
            out.write(content.getBytes(StandardCharsets.ISO_8859_1));
        }
        return s;
    }
}
