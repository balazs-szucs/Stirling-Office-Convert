package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UnverifiedRefusalTest {

    @TempDir
    Path dir;

    @Test
    void garbageIccProfileWithUnrepairableComponentCountIsRefused() throws Exception {
        for (PdfALevel level : PdfALevel.values()) {
            Path in = iccBased("bad.pdf", "NOTANICC".getBytes(StandardCharsets.US_ASCII), 2, "0.5 0.5 scn");
            Path out = dir.resolve("bad-" + level + ".pdf");
            IOException e = assertThrows(IOException.class,
                    () -> PdfToPdfA.convert(in, out,
                            PdfToPdfA.Options.defaults().level(level).levelFallback(true)),
                    level.toString());
            assertTrue(e.getMessage().contains("ICC colour profile"), level + ": " + e.getMessage());
            assertFalse(Files.exists(out), level + " wrote a labelled output it refused");
        }
    }

    @Test
    void validProfileWithWrongComponentCountHasItsCountCorrected() throws Exception {
        Path in = iccBased("wrong-n.pdf", IccProfiles.srgb(), 2, "0.5 0.5 scn");
        Path out = dir.resolve("wrong-n-out.pdf");
        PdfToPdfA.Result result = PdfToPdfA.convert(in, out,
                PdfToPdfA.Options.defaults().level(PdfALevel.A1B));
        assertTrue(result.unverified().isEmpty(), result.unverified().toString());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("component count")),
                result.warnings().toString());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            boolean checked = false;
            for (PDPage page : doc.getPages()) {
                COSDictionary spaces = ContentGraph.dict(
                        page.getResources().getCOSObject().getDictionaryObject(COSName.COLORSPACE));
                if (spaces == null) {
                    continue;
                }
                for (COSName key : spaces.keySet()) {
                    COSArray space = ContentGraph.array(spaces.getDictionaryObject(key));
                    if (space != null && space.size() >= 2 && COSName.ICCBASED.equals(space.getObject(0))
                            && space.getObject(1) instanceof COSStream s) {
                        IccProfiles.Header h = IccProfiles.header(ColourFixer.read(s));
                        if (h != null && "RGB ".equals(h.colourSpace())) {
                            assertEquals(3, s.getInt(COSName.N, -1),
                                    "veraPDF 6.2.3.2-2: /N must match the profile");
                            checked = true;
                        }
                    }
                }
            }
            assertTrue(checked, "no sRGB ICCBased space in output");
        }
    }

    @Test
    void deviceNWithUnrepairableAlternateIsRefused() throws Exception {
        Path in = dir.resolve("devicen.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            PDResources res = new PDResources();
            res.put(COSName.getPDFName("F1"), Samples.std(Standard14Fonts.FontName.HELVETICA));
            COSStream stream = doc.getDocument().createCOSStream();
            try (OutputStream o = stream.createOutputStream(COSName.FLATE_DECODE)) {
                o.write("NOTANICC".getBytes(StandardCharsets.US_ASCII));
            }
            stream.setInt(COSName.N, 6);
            COSArray alternate = new COSArray();
            alternate.add(COSName.ICCBASED);
            alternate.add(stream);
            COSArray names = new COSArray();
            StringBuilder operands = new StringBuilder();
            for (int i = 0; i < 33; i++) {
                names.add(COSName.getPDFName("C" + i));
                operands.append(" 0.5");
            }
            COSDictionary function = new COSDictionary();
            function.setInt(COSName.FUNCTION_TYPE, 2);
            COSArray domain = new COSArray();
            COSArray c0 = new COSArray();
            COSArray c1 = new COSArray();
            for (int i = 0; i < 66; i++) {
                domain.add(new org.apache.pdfbox.cos.COSFloat(i % 2));
            }
            for (int i = 0; i < 6; i++) {
                c0.add(new org.apache.pdfbox.cos.COSFloat(0));
                c1.add(new org.apache.pdfbox.cos.COSFloat(1));
            }
            function.setItem(COSName.DOMAIN, domain);
            function.setItem(COSName.C0, c0);
            function.setItem(COSName.C1, c1);
            function.setInt(COSName.N, 1);
            COSArray deviceN = new COSArray();
            deviceN.add(COSName.DEVICEN);
            deviceN.add(names);
            deviceN.add(alternate);
            deviceN.add(function);
            COSDictionary spaces = new COSDictionary();
            spaces.setItem("CS", deviceN);
            res.getCOSObject().setItem(COSName.COLORSPACE, spaces);
            page.setResources(res);
            Samples.raw(page, doc, "BT /F1 14 Tf 50 780 Td (DeviceN probe) Tj ET /CS cs" + operands
                    + " scn 50 650 200 80 re f");
            doc.save(in.toFile());
        }
        Path out = dir.resolve("devicen-out.pdf");
        assertThrows(IOException.class, () -> PdfToPdfA.convert(in, out,
                PdfToPdfA.Options.defaults().level(PdfALevel.A2B).levelFallback(true)));
        assertFalse(Files.exists(out), "refused conversion wrote a labelled output");
    }

    private Path iccBased(String name, byte[] profile, int n, String colourOperands) throws Exception {
        Path in = dir.resolve(name);
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            PDResources res = new PDResources();
            res.put(COSName.getPDFName("F1"), Samples.std(Standard14Fonts.FontName.HELVETICA));
            COSStream stream = doc.getDocument().createCOSStream();
            try (OutputStream o = stream.createOutputStream(COSName.FLATE_DECODE)) {
                o.write(profile);
            }
            stream.setInt(COSName.N, n);
            stream.setItem(COSName.ALTERNATE, COSName.DEVICERGB);
            COSArray space = new COSArray();
            space.add(COSName.ICCBASED);
            space.add(stream);
            COSDictionary spaces = new COSDictionary();
            spaces.setItem("CS", space);
            res.getCOSObject().setItem(COSName.COLORSPACE, spaces);
            page.setResources(res);
            Samples.raw(page, doc, "BT /F1 14 Tf 50 780 Td (ICC probe) Tj ET /CS cs " + colourOperands
                    + " 50 650 200 80 re f");
            doc.save(in.toFile());
        }
        return in;
    }
}
