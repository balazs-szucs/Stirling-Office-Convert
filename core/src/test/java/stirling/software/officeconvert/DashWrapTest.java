package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;

import javax.xml.parsers.DocumentBuilderFactory;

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
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

class DashWrapTest {

    @TempDir Path dir;

    // A prose dash that wraps to the start of the next line is not a bullet item.
    @Test
    void wrappedDashStaysInParagraph() throws Exception {
        Path pdf = dir.resolve("dash-wrap.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            page.setResources(resources);
            PDStream stream = new PDStream(doc);
            String content =
                    "BT /F1 11 Tf 1 0 0 1 72 700 Tm (The programme shows constant support for oceanographic initiatives and has) Tj ET\n"
                            + "BT /F1 11 Tf 1 0 0 1 72 686 Tm (- especially its most precious natural resources and the creatures within them.) Tj ET\n";
            try (OutputStream out = stream.createOutputStream()) {
                out.write(content.getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(stream);
            doc.save(pdf.toFile());
        }
        Path odt = dir.resolve("dash-wrap.odt");
        PdfToOdt.convert(pdf, odt, PdfToDocx.Options.defaults());
        String xml;
        List<String> paragraphs = new ArrayList<>();
        try (ZipFile zip = new ZipFile(odt.toFile())) {
            var entry = zip.getEntry("content.xml");
            xml = new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8);
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            Document document = factory.newDocumentBuilder().parse(zip.getInputStream(entry));
            NodeList nodes = document.getElementsByTagNameNS("*", "p");
            for (int i = 0; i < nodes.getLength(); i++) {
                paragraphs.add(nodes.item(i).getTextContent());
            }
        }
        assertFalse(xml.contains("<text:list"), xml);
        assertTrue(paragraphs.stream().anyMatch(p -> p.contains("and has - especially")), paragraphs.toString());
        assertTrue(Files.size(odt) > 0);
    }
}
