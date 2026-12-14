package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.color.PDICCBased;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * DP04 (OPF "PDF Validation with ExifTool"): the blog's "Bad length
 * ICC-profile" class. ExifTool warns when the ICC header's declared size
 * (bytes 0-3) disagrees with the profile stream length. The blog found this
 * usually blocked PDF/A-2b migration. A profile that is otherwise complete
 * can be corrected to its actual length instead of being carried verbatim
 * into the PDF/A output, still invalid.
 */
class IccDeclaredLengthTest {

    @TempDir
    Path dir;

    @ParameterizedTest
    @ValueSource(ints = {-100, 5000, 0})
    void aProfileWhoseDeclaredSizeLiesAboutItsLengthIsCorrectedNotCarriedOver(int delta) throws Exception {
        byte[] lied = IccProfiles.srgb();
        if (delta != 0) {
            ByteBuffer.wrap(lied).putInt(0, lied.length + delta);
        }
        Path in = dir.resolve("icc-" + delta + ".pdf");
        try (PDDocument d = new PDDocument()) {
            PDPage page = Samples.page(d);
            COSStream profile = d.getDocument().createCOSStream();
            try (OutputStream o = profile.createOutputStream(COSName.FLATE_DECODE)) {
                o.write(lied);
            }
            profile.setInt(COSName.N, 3);
            COSArray space = new COSArray();
            space.add(COSName.ICCBASED);
            space.add(profile);
            PDResources resources = new PDResources();
            page.setResources(resources);
            resources.getCOSObject().setItem(COSName.COLORSPACE,
                    singleEntry(COSName.getPDFName("Cs1"), space));
            try (PDPageContentStream cs = new PDPageContentStream(d, page)) {
                PDColorSpace cs1 = resources.getColorSpace(COSName.getPDFName("Cs1"));
                cs.setNonStrokingColor(new org.apache.pdfbox.pdmodel.graphics.color.PDColor(
                        new float[] {0.2f, 0.4f, 0.6f}, cs1));
                cs.addRect(72, 680, 200, 20);
                cs.fill();
            }
            d.save(in.toFile());
        }
        Path out = dir.resolve("icc-" + delta + "-2b.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
        List<byte[]> profiles = iccStreams(out);
        assertTrue(!profiles.isEmpty(), "no ICC profile stream in the output");
        for (byte[] p : profiles) {
            assertEquals(p.length, ByteBuffer.wrap(p).getInt(0),
                    "ICC declared length still disagrees with the stream length");
            assertTrue(IccProfiles.fits(p));
        }
        if (delta != 0) {
            assertTrue(r.warnings().stream().anyMatch(w -> w.contains("declared length")),
                    r.warnings().toString());
        }
    }

    @Test
    void aTinyDeclaredSizeIsCorrectedWhenTheTagsFit() throws Exception {
        byte[] lied = IccProfiles.srgb();
        ByteBuffer.wrap(lied).putInt(0, 32);
        Path in = dir.resolve("icc-tiny.pdf");
        try (PDDocument d = new PDDocument()) {
            Samples.page(d);
            COSStream profile = d.getDocument().createCOSStream();
            try (OutputStream o = profile.createOutputStream(COSName.FLATE_DECODE)) {
                o.write(lied);
            }
            profile.setInt(COSName.N, 3);
            COSArray space = new COSArray();
            space.add(COSName.ICCBASED);
            space.add(profile);
            PDResources resources = new PDResources();
            d.getPage(0).setResources(resources);
            resources.getCOSObject().setItem(COSName.COLORSPACE,
                    singleEntry(COSName.getPDFName("Cs1"), space));
            d.save(in.toFile());
        }
        Path out = dir.resolve("icc-tiny-2b.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
        for (byte[] p : iccStreams(out)) {
            assertEquals(p.length, ByteBuffer.wrap(p).getInt(0));
        }
    }

    private static COSDictionary singleEntry(COSName name, COSBase value) {
        COSDictionary d = new COSDictionary();
        d.setItem(name, value);
        return d;
    }

    private static List<byte[]> iccStreams(Path pdf) throws Exception {
        List<byte[]> out = new ArrayList<>();
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            for (PDPage page : d.getPages()) {
                PDResources res = page.getResources();
                if (res == null) {
                    continue;
                }
                for (COSName name : res.getColorSpaceNames()) {
                    PDColorSpace space = res.getColorSpace(name);
                    if (space instanceof PDICCBased icc) {
                        PDStream stream = icc.getPDStream();
                        out.add(stream.createInputStream().readAllBytes());
                    }
                }
            }
            // The generated output intent is a corrected/valid profile too.
            COSArray intents = ContentGraph.array(
                    d.getDocumentCatalog().getCOSObject().getDictionaryObject(COSName.OUTPUT_INTENTS));
            if (intents != null) {
                for (int i = 0; i < intents.size(); i++) {
                    COSDictionary oi = ContentGraph.dict(intents.getObject(i));
                    if (oi != null && oi.getDictionaryObject(COSName.getPDFName("DestOutputProfile"))
                            instanceof COSStream s) {
                        out.add(ColourFixer.read(s));
                    }
                }
            }
        }
        return out;
    }
}
