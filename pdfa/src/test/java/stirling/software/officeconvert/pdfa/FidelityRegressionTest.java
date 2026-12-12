package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Fidelity regressions ported from fix/fid-pdf-pdfa-fidelity: an invisible annotation must not be drawn
 * into the page while flattening it for PDF/A-1, and 16-bit samples scaled to 8 bits for PDF/A-1 must be
 * rounded, not truncated to the high byte.
 */
class FidelityRegressionTest {

    @TempDir
    Path dir;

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
}
