package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.extract.GuardedRenderer;

/**
 * Flattening fidelity against MuPDF/Ghostscript oracles (synth probes in
 * {@code subagents/fd95-transflat/}): DeviceCMYK luminosity masks must derive
 * in device space, and the two PDFBox limits that cannot be simulated
 * (overprint, DeviceCMYK group blending) must be reported, not silent.
 */
class TransparencyFlattenFidelityTest {

    @TempDir
    Path dir;

    @Test
    void cmykLuminosityMaskFullKeyDoesNotLeakWhenFlattened() throws Exception {
        Path in = smaskDoc("cmyk100", "0 0 0 0 k 0 80 100 40 re f 0 0 0 1 k 100 80 100 40 re f");
        assertPixel(guarded(in), 150, 100, 255, 0, 0, 5);
        Path out = dir.resolve("cmyk100-1b.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A1B));
        assertEquals(List.of(1), r.flattenedPages());
        assertPixel(rendered(out), 150, 100, 255, 0, 0, 6);
        assertPixel(rendered(out), 50, 100, 0, 0, 255, 6);
        VeraPdf.assertCompliant(out, PdfALevel.A1B);
    }

    @Test
    void cmykLuminosityMaskHalfKeyIsHalfGrey() throws Exception {
        Path in = smaskDoc("cmyk50", "0 0 0 0 k 0 80 100 40 re f 0 0 0 0.5 k 100 80 100 40 re f");
        assertPixel(guarded(in), 150, 100, 128, 0, 127, 5);
    }

    @Test
    void overprintBakedIntoAFlattenedPageIsReported() throws Exception {
        Path in = dir.resolve("opmixed.pdf");
        save(in, overprintMixedResources(),
                "1 0 0 0 k 20 20 160 160 re f /OP gs 0 1 0 0 k 60 60 80 80 re f "
                        + "/Half gs 1 0 0 rg 80 80 80 80 re f");
        Path out = dir.resolve("opmixed-1b.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A1B));
        assertEquals(List.of(1), r.flattenedPages());
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("Overprint on page 1")),
                String.valueOf(r.warnings()));
    }

    @Test
    void overprintWithoutTransparencyStaysLiveAndSilent() throws Exception {
        Path in = dir.resolve("oponly.pdf");
        save(in, overprintMixedResources(),
                "1 0 0 0 k 20 20 160 160 re f /OP gs 0 1 0 0 k 60 60 80 80 re f");
        Path out = dir.resolve("oponly-1b.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A1B));
        assertTrue(r.flattenedPages().isEmpty(), String.valueOf(r.warnings()));
        assertFalse(r.warnings().stream().anyMatch(w -> w.contains("Overprint")),
                String.valueOf(r.warnings()));
    }

    @Test
    void deviceCmykTransparencyGroupBlendIsReported() throws Exception {
        Path in = dir.resolve("cmykgroup.pdf");
        try (PDDocument d = new PDDocument()) {
            PDPage p = new PDPage(new PDRectangle(200, 200));
            d.addPage(p);
            COSDictionary group = new COSDictionary();
            group.setItem(COSName.S, COSName.TRANSPARENCY);
            group.setItem(COSName.CS, COSName.DEVICECMYK);
            group.setBoolean(COSName.I, true);
            PDFormXObject form = new PDFormXObject(d);
            form.setBBox(new PDRectangle(200, 200));
            form.getCOSObject().setItem(COSName.GROUP, group);
            PDResources fres = new PDResources();
            org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState blend =
                    new org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState();
            blend.setBlendMode(org.apache.pdfbox.pdmodel.graphics.blend.BlendMode.DIFFERENCE);
            fres.put(COSName.getPDFName("BMD"), blend);
            form.setResources(fres);
            try (OutputStream o = form.getContentStream().createOutputStream()) {
                o.write(("1 0 0 0 k 20 20 160 160 re f /BMD gs 0 1 0 0 k 60 60 80 80 re f")
                        .getBytes(StandardCharsets.US_ASCII));
            }
            COSDictionary forms = new COSDictionary();
            forms.setItem(COSName.getPDFName("Grp"), form.getCOSObject());
            COSDictionary res = new COSDictionary();
            res.setItem(COSName.XOBJECT, forms);
            p.getCOSObject().setItem(COSName.RESOURCES, res);
            try (OutputStream o = contents(d, p).createOutputStream()) {
                o.write("/Grp Do".getBytes(StandardCharsets.US_ASCII));
            }
            d.save(in.toFile());
        }
        Path out = dir.resolve("cmykgroup-1b.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A1B));
        assertEquals(List.of(1), r.flattenedPages());
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("DeviceCMYK transparency group")),
                String.valueOf(r.warnings()));
    }

    private Path smaskDoc(String name, String maskContent) throws Exception {
        Path in = dir.resolve(name + ".pdf");
        try (PDDocument d = new PDDocument()) {
            PDPage p = new PDPage(new PDRectangle(200, 200));
            d.addPage(p);
            COSDictionary group = new COSDictionary();
            group.setItem(COSName.S, COSName.TRANSPARENCY);
            group.setItem(COSName.CS, COSName.DEVICECMYK);
            group.setBoolean(COSName.I, false);
            PDFormXObject form = new PDFormXObject(d);
            form.setBBox(new PDRectangle(0, 0, 200, 200));
            form.getCOSObject().setItem(COSName.GROUP, group);
            try (OutputStream o = form.getContentStream().createOutputStream()) {
                o.write(maskContent.getBytes(StandardCharsets.US_ASCII));
            }
            COSDictionary mask = new COSDictionary();
            mask.setItem(COSName.TYPE, COSName.getPDFName("Mask"));
            mask.setItem(COSName.S, COSName.LUMINOSITY);
            mask.setItem(COSName.G, form.getCOSObject());
            COSDictionary state = new COSDictionary();
            state.setItem(COSName.TYPE, COSName.EXT_G_STATE);
            state.setItem(COSName.SMASK, mask);
            COSDictionary states = new COSDictionary();
            states.setItem(COSName.getPDFName("M"), state);
            COSDictionary res = new COSDictionary();
            res.setItem(COSName.EXT_G_STATE, states);
            p.getCOSObject().setItem(COSName.RESOURCES, res);
            try (OutputStream o = contents(d, p).createOutputStream()) {
                o.write("1 0 0 rg 0 0 200 200 re f /M gs 0 0 1 rg 20 80 160 40 re f"
                        .getBytes(StandardCharsets.US_ASCII));
            }
            d.save(in.toFile());
        }
        return in;
    }

    @Test
    void cmykPaintCompositedWithTransparencyIsReported() throws Exception {
        Path in = dir.resolve("cmykpaint.pdf");
        save(in, overprintMixedResources(),
                "1 0 0 0 k 20 20 160 160 re f /Half gs 1 0 0 rg 80 80 80 80 re f");
        Path out = dir.resolve("cmykpaint-1b.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A1B));
        assertEquals(List.of(1), r.flattenedPages());
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("DeviceCMYK colours on page 1")),
                String.valueOf(r.warnings()));
        assertFalse(r.warnings().stream().anyMatch(w -> w.contains("Overprint")),
                String.valueOf(r.warnings()));
    }

    @Test
    void rgbTransparencyAloneNeedsNoColourWarning() throws Exception {
        Path in = dir.resolve("rgbalpha.pdf");
        save(in, overprintMixedResources(),
                "0 0 1 rg 20 20 160 160 re f /Half gs 1 0 0 rg 80 80 80 80 re f");
        Path out = dir.resolve("rgbalpha-1b.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A1B));
        assertEquals(List.of(1), r.flattenedPages());
        assertFalse(r.warnings().stream().anyMatch(w -> w.contains("DeviceCMYK")
                || w.contains("Overprint")), String.valueOf(r.warnings()));
    }

    private static COSDictionary overprintMixedResources() {
        COSDictionary op = new COSDictionary();
        op.setItem(COSName.TYPE, COSName.EXT_G_STATE);
        op.setBoolean(COSName.getPDFName("OP"), true);
        op.setBoolean(COSName.getPDFName("op"), true);
        op.setInt(COSName.getPDFName("OPM"), 1);
        COSDictionary half = new COSDictionary();
        half.setItem(COSName.TYPE, COSName.EXT_G_STATE);
        half.setFloat(COSName.CA, 0.5f);
        half.setFloat(COSName.CA_NS, 0.5f);
        COSDictionary states = new COSDictionary();
        states.setItem(COSName.getPDFName("OP"), op);
        states.setItem(COSName.getPDFName("Half"), half);
        COSDictionary res = new COSDictionary();
        res.setItem(COSName.EXT_G_STATE, states);
        return res;
    }

    private void save(Path in, COSDictionary res, String content) throws Exception {
        try (PDDocument d = new PDDocument()) {
            PDPage p = new PDPage(new PDRectangle(200, 200));
            d.addPage(p);
            p.getCOSObject().setItem(COSName.RESOURCES, res);
            try (OutputStream o = contents(d, p).createOutputStream()) {
                o.write(content.getBytes(StandardCharsets.US_ASCII));
            }
            d.save(in.toFile());
        }
    }

    private static org.apache.pdfbox.pdmodel.common.PDStream contents(PDDocument d, PDPage p) {
        org.apache.pdfbox.pdmodel.common.PDStream s = new org.apache.pdfbox.pdmodel.common.PDStream(d);
        p.setContents(s);
        return s;
    }

    private static BufferedImage guarded(Path in) throws Exception {
        try (PDDocument d = Loader.loadPDF(in.toFile())) {
            return new GuardedRenderer(d, "fidelity-test")
                    .draw(0, 1f, org.apache.pdfbox.rendering.ImageType.RGB);
        }
    }

    private static BufferedImage rendered(Path in) throws Exception {
        try (PDDocument d = Loader.loadPDF(in.toFile())) {
            return new PDFRenderer(d).renderImage(0, 1f, org.apache.pdfbox.rendering.ImageType.RGB);
        }
    }

    private static void assertPixel(BufferedImage img, int pdfX, int pdfY, int r, int g, int b,
            int tolerance) {
        int rgb = img.getRGB(pdfX, 200 - pdfY);
        int[] actual = {(rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF};
        int[] expected = {r, g, b};
        for (int i = 0; i < 3; i++) {
            assertTrue(Math.abs(actual[i] - expected[i]) <= tolerance,
                    "channel " + i + ": expected ~" + expected[i] + " got " + actual[i]
                            + " (pixel " + actual[0] + "," + actual[1] + "," + actual[2] + ")");
        }
    }
}
