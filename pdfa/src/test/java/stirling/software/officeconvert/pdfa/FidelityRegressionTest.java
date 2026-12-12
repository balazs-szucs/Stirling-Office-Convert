package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.image.BufferedImage;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** Fidelity regressions: converting to PDF/A must not change content beyond what the target level requires. */
class FidelityRegressionTest {

    @TempDir
    Path dir;

    // ---------- dc:creator ----------

    @Test
    void creatorsStayOneEntryEachInXmp() throws Exception {
        Path in = authorsInput(dir.resolve("authors.pdf"));
        for (PdfALevel level : PdfALevel.values()) {
            if (level.tagged()) {
                continue;
            }
            Path out = dir.resolve("authors-" + level + ".pdf");
            PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(level));
            VeraPdf.assertCompliant(out, level);
            try (PDDocument d = Loader.loadPDF(out.toFile())) {
                if (level.part() < 4) {
                    // PDF/A-4 carries metadata in XMP only and drops the Info dictionary.
                    assertEquals("Alice A; Bob B; Carol C", d.getDocumentInformation().getAuthor());
                    assertEquals("My Title", d.getDocumentInformation().getTitle());
                }
                // PDF/A-1 requires exactly one dc:creator entry equal to Author (6.7.3); parts 2-4 keep one entry per creator.
                List<String> expected = level.part() == 1
                        ? List.of("Alice A; Bob B; Carol C")
                        : List.of("Alice A", "Bob B", "Carol C");
                assertEquals(expected, creators(d), level.label());
            }
        }
        assertEquals(1.0, recall(Converted.text(in), Converted.text(dir.resolve("authors-A2B.pdf"))), 0.0);
    }

    static List<String> creators(PDDocument d) throws Exception {
        String xmp = new String(d.getDocumentCatalog().getMetadata().toByteArray(), StandardCharsets.UTF_8);
        var xml = XmpCarryOver.parse(xmp.getBytes(StandardCharsets.UTF_8));
        var seqs = xml.getElementsByTagNameNS(XmpProperties.DC, "creator");
        assertEquals(1, seqs.getLength(), xmp);
        List<String> names = new ArrayList<>();
        Element creator = (Element) seqs.item(0);
        for (Node seq : XmpCarryOver.children(creator)) {
            for (Node li : XmpCarryOver.children((Element) seq)) {
                names.add(li.getTextContent());
            }
        }
        return names;
    }

    static Path authorsInput(Path in) throws Exception {
        String xmp = "<?xpacket begin='﻿' id='W5M0MpCehiHzreSzNTczkc9d'?>"
                + "<x:xmpmeta xmlns:x='adobe:ns:meta/'><rdf:RDF xmlns:rdf='http://www.w3.org/1999/02/22-rdf-syntax-ns#'>"
                + "<rdf:Description rdf:about='' xmlns:dc='http://purl.org/dc/elements/1.1/'>"
                + "<dc:creator><rdf:Seq><rdf:li>Alice A</rdf:li><rdf:li>Bob B</rdf:li><rdf:li>Carol C</rdf:li>"
                + "</rdf:Seq></dc:creator>"
                + "<dc:title><rdf:Alt><rdf:li xml:lang='x-default'>My Title</rdf:li>"
                + "<rdf:li xml:lang='de'>Mein Titel</rdf:li></rdf:Alt></dc:title>"
                + "</rdf:Description></rdf:RDF></x:xmpmeta><?xpacket end='w'?>";
        try (PDDocument d = new PDDocument()) {
            PDPage p = new PDPage(PDRectangle.A4);
            d.addPage(p);
            try (PDPageContentStream cs = new PDPageContentStream(d, p)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(72, 700);
                cs.showText("Authors doc");
                cs.endText();
            }
            var info = d.getDocumentInformation();
            info.setAuthor("Alice A; Bob B; Carol C");
            info.setTitle("My Title");
            info.setCreator("SomeTool 1.0");
            info.setProducer("MakerCo");
            info.setCreationDate(new java.util.GregorianCalendar(2020, 0, 2, 3, 4, 5));
            COSStream m = d.getDocument().createCOSStream();
            m.setItem(COSName.TYPE, COSName.METADATA);
            m.setItem(COSName.SUBTYPE, COSName.getPDFName("XML"));
            try (OutputStream o = m.createOutputStream()) {
                o.write(xmp.getBytes(StandardCharsets.UTF_8));
            }
            d.getDocumentCatalog().getCOSObject().setItem(COSName.METADATA, m);
            d.save(in.toFile());
        }
        return in;
    }

    // ---------- invisible posters ----------

    @Test
    void invisiblePostersAreNotDrawnIntoThePage() throws Exception {
        for (PdfALevel level : new PdfALevel[] {PdfALevel.A1B, PdfALevel.A2B}) {
            for (int flags : new int[] {1, 5}) {
                Path out = poster(dir, "Screen", level, flags);
                VeraPdf.assertCompliant(out, level);
                try (PDDocument d = Loader.loadPDF(out.toFile())) {
                    assertEquals(0, d.getPage(0).getAnnotations().size(), level + " F=" + flags);
                    assertEquals(0xFFFFFFFF, new PDFRenderer(d).renderImage(0).getRGB(50, 50),
                            level + " F=" + flags);
                }
            }
            // Same poster visible (F=4): still drawn, as before.
            Path visible = poster(dir, "Screen", level, 4);
            try (PDDocument d = Loader.loadPDF(visible.toFile())) {
                assertEquals(0xFFFF0000, new PDFRenderer(d).renderImage(0).getRGB(50, 50), level.label());
            }
        }
        // PDF/A-1 flatten type with an invisible appearance must not become visible either.
        RawPdf pdf = RawPdf.page("", "");
        pdf.add("<</Type/Annot/Subtype/Polygon/Rect[20 20 80 80]/F 1/AP<</N 6 0 R>>>>");
        pdf.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 60 60]/Resources<<>>", "1 0 0 rg 0 0 60 60 re f"));
        pdf.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 100 100]/Resources<<>>/Contents 4 0 R/Annots[5 0 R]>>");
        Path out = dir.resolve("invisible-polygon.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "invisible-polygon", pdf), out,
                PdfToPdfA.Options.defaults().level(PdfALevel.A1B));
        VeraPdf.assertCompliant(out, PdfALevel.A1B);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            assertEquals(0xFFFFFFFF, new PDFRenderer(d).renderImage(0).getRGB(50, 50));
        }
    }

    private Path poster(Path dir, String type, PdfALevel level, int flags) throws Exception {
        RawPdf pdf = RawPdf.page("", "");
        pdf.add("<</Type/Annot/Subtype/" + type + "/Rect[20 20 80 80]/F " + flags
                + "/AP<</N 6 0 R>>/A<</S/Rendition/OP 0>>>>");
        pdf.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 60 60]/Resources<<>>", "1 0 0 rg 0 0 60 60 re f"));
        pdf.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 100 100]/Resources<<>>/Contents 4 0 R/Annots[5 0 R]>>");
        Path output = dir.resolve(type + "-" + level + "-" + flags + ".pdf");
        PdfToPdfA.convert(Hostile.write(dir, type + "-" + level + "-" + flags, pdf), output,
                PdfToPdfA.Options.defaults().level(level));
        return output;
    }

    // ---------- 16-bit samples ----------

    @Test
    void sixteenBitSamplesAreScaledNotTruncatedForPdfA1() throws Exception {
        Path in = sixteenInput(dir.resolve("sixteen.pdf"));
        Path out = dir.resolve("sixteen-A1B.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A1B));
        VeraPdf.assertCompliant(out, PdfALevel.A1B);
        // 0xFE01 -> 253, 0x00FF -> 1, 0xFF00 -> 254 by round(v * 255 / 65535); truncation gave 254, 0, 255.
        assertEquals(List.of(253, 1, 254), imageSamples(out));
    }

    static Path sixteenInput(Path in) throws Exception {
        try (PDDocument d = new PDDocument()) {
            PDPage p = new PDPage(new PDRectangle(200, 200));
            d.addPage(p);
            COSStream img = d.getDocument().createCOSStream();
            img.setItem(COSName.TYPE, COSName.XOBJECT);
            img.setItem(COSName.SUBTYPE, COSName.IMAGE);
            img.setInt(COSName.WIDTH, 1);
            img.setInt(COSName.HEIGHT, 1);
            img.setInt(COSName.BITS_PER_COMPONENT, 16);
            img.setItem(COSName.COLORSPACE, COSName.DEVICERGB);
            byte[] data = {(byte) 0xFE, 0x01, 0x00, (byte) 0xFF, (byte) 0xFF, 0x00};
            try (OutputStream o = img.createOutputStream()) {
                o.write(data);
            }
            COSDictionary xo = new COSDictionary();
            xo.setItem("Im1", img);
            COSDictionary res = new COSDictionary();
            res.setItem(COSName.XOBJECT, xo);
            p.getCOSObject().setItem(COSName.RESOURCES, res);
            COSStream content = d.getDocument().createCOSStream();
            try (OutputStream o = content.createOutputStream()) {
                o.write("q 100 0 0 100 50 50 cm /Im1 Do Q".getBytes(StandardCharsets.US_ASCII));
            }
            p.getCOSObject().setItem(COSName.CONTENTS, content);
            d.save(in.toFile());
        }
        return in;
    }

    static List<Integer> imageSamples(Path pdf) throws Exception {
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            COSDictionary xo = ContentGraph.dict(
                    d.getPage(0).getResources().getCOSObject().getDictionaryObject(COSName.XOBJECT));
            PDImageXObject img = new PDImageXObject(new org.apache.pdfbox.pdmodel.common.PDStream(
                    (COSStream) xo.getDictionaryObject(COSName.getPDFName("Im1"))), null);
            byte[] data = img.getCOSObject().createInputStream().readAllBytes();
            assertEquals(8, img.getCOSObject().getInt(COSName.BITS_PER_COMPONENT));
            return List.of(data[0] & 0xFF, data[1] & 0xFF, data[2] & 0xFF);
        }
    }

    // ---------- human fixture ----------

    /** Regenerates synth/fid-pdf-pdfa/{input.pdf,pdfa.pdf,README.md} when -Dfid.writeFixture=true. */
    @Test
    void writeHumanFixture() throws Exception {
        assumeTrue(Boolean.getBoolean("fid.writeFixture"), "fixture generation only");
        Path base = Path.of("src/test/resources/synth/fid-pdf-pdfa");
        Files.createDirectories(base);
        Path in = fixtureInput(base.resolve("input.pdf"));
        Path out = base.resolve("pdfa.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A1B));
        VeraPdf.assertCompliant(out, PdfALevel.A1B);
        String srcText = Converted.text(in);
        String dstText = Converted.text(out);
        double[] diff = differing(in, out);
        String readme = "# Fidelity fixture: 16-bit image and text (PDF/A-1b)\n\n"
                + "Open `input.pdf` and `pdfa.pdf` side by side. The image is one 16-bit RGB pixel "
                + "(0xFE01, 0x00FF, 0xFF00) drawn 100x100pt; PDF/A-1 allows only 8 bits per sample, so the "
                + "converter must scale (253, 1, 254), not truncate the high byte (254, 0, 255). The page "
                + "text is unchanged.\n\n"
                + "Measured at generation (fixed code):\n"
                + "- text recall: " + recall(srcText, dstText) + " (\"" + srcText.strip() + "\" -> \""
                + dstText.strip() + "\")\n"
                + "- render pixel-diff (share of pixels differing by >24 at 72dpi): " + diff[0]
                + ", mean abs diff " + diff[1] + "\n"
                + "- image samples in pdfa.pdf: " + imageSamples(out) + "\n"
                + "- warnings: " + r.warnings() + "\n"
                + "- veraPDF PDF/A-1b: pass\n";
        Files.writeString(base.resolve("README.md"), readme, StandardCharsets.UTF_8);
        System.out.println(readme);
    }

    static Path fixtureInput(Path in) throws Exception {
        // The 16-bit document plus a line of text sharing the page.
        sixteenInput(in);
        try (PDDocument d = Loader.loadPDF(in.toFile())) {
            PDPage p = d.getPage(0);
            COSDictionary res = new COSDictionary(p.getResources().getCOSObject());
            COSDictionary fonts = new COSDictionary();
            fonts.setItem(COSName.getPDFName("F1"),
                    new PDType1Font(Standard14Fonts.FontName.HELVETICA).getCOSObject());
            res.setItem(COSName.FONT, fonts);
            p.getCOSObject().setItem(COSName.RESOURCES, res);
            COSStream content = d.getDocument().createCOSStream();
            try (OutputStream o = content.createOutputStream()) {
                o.write(("BT /F1 12 Tf 72 750 Td (Fidelity fixture text) Tj ET "
                        + "q 100 0 0 100 72 500 cm /Im1 Do Q").getBytes(StandardCharsets.US_ASCII));
            }
            p.getCOSObject().setItem(COSName.CONTENTS, content);
            d.save(in.toFile());
        }
        return in;
    }

    static double recall(String src, String dst) {
        List<String> b = new ArrayList<>(List.of(dst.strip().split("\\s+")));
        int hit = 0;
        int total = 0;
        for (String t : src.strip().split("\\s+")) {
            if (t.isEmpty()) {
                continue;
            }
            total++;
            if (b.remove(t)) {
                hit++;
            }
        }
        return total == 0 ? 1.0 : (double) hit / total;
    }

    static double[] differing(Path a, Path b) throws Exception {
        try (PDDocument x = Loader.loadPDF(a.toFile()); PDDocument y = Loader.loadPDF(b.toFile())) {
            BufferedImage i = new PDFRenderer(x).renderImage(0, 1);
            BufferedImage j = new PDFRenderer(y).renderImage(0, 1);
            long diff = 0;
            double sum = 0;
            for (int yy = 0; yy < i.getHeight(); yy++) {
                for (int xx = 0; xx < i.getWidth(); xx++) {
                    int p = i.getRGB(xx, yy);
                    int q = j.getRGB(xx, yy);
                    int d = Math.max(Math.abs((p >> 16 & 255) - (q >> 16 & 255)),
                            Math.max(Math.abs((p >> 8 & 255) - (q >> 8 & 255)), Math.abs((p & 255) - (q & 255))));
                    if (d > 24) {
                        diff++;
                    }
                    sum += d;
                }
            }
            double total = (double) i.getWidth() * i.getHeight();
            return new double[] {diff / total, sum / total};
        }
    }
}
