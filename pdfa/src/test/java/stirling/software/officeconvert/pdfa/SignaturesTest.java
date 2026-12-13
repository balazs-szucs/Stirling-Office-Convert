package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Set;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class SignaturesTest {

    @TempDir
    Path dir;

    @ParameterizedTest
    @EnumSource(value = PdfALevel.class, names = {"A1B", "A2B"})
    void signedFieldsBecomePartOfThePageAndTheSignatureGoes(PdfALevel level) throws Exception {
        Path in = RuleSamples.write(dir, "d02_signature");
        Path out = dir.resolve("out.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(level));
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            assertTrue(d.getPage(0).getAnnotations().isEmpty());
            assertNull(d.getDocumentCatalog().getCOSObject().getDictionaryObject(COSName.PERMS));
            var acro = d.getDocumentCatalog().getAcroForm(null);
            assertTrue(acro == null || acro.getFields().isEmpty());
        }
        assertTrue(ColourRenderingTest.differing(ColourRenderingTest.render(in), ColourRenderingTest.render(out)) < 0.001);
    }

    @Test
    void orphanSignatureDictionaryIsRemovedAndWarned() throws Exception {
        Path in = orphanSigned();
        Path out = dir.resolve("orphan-out.pdf");
        PdfToPdfA.Result result = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("orphan")), result.warnings().toString());
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            COSDictionary catalog = d.getDocumentCatalog().getCOSObject();
            assertNull(catalog.getDictionaryObject(COSName.getPDFName("MySig")));
            assertNull(catalog.getDictionaryObject(COSName.getPDFName("DSS")));
            assertFalse(hasByteRange(d), "no stale /ByteRange survives into the PDF/A output");
        }
    }

    private Path orphanSigned() throws IOException {
        Path in = dir.resolve("orphan.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.addRect(72, 700, 100, 40);
                cs.fill();
            }
            COSDictionary signature = new COSDictionary();
            signature.setItem(COSName.TYPE, COSName.SIG);
            COSArray range = new COSArray();
            for (int value : new int[] {0, 10, 20, 10}) {
                range.add(COSInteger.get(value));
            }
            signature.setItem(COSName.BYTERANGE, range);
            signature.setItem(COSName.CONTENTS, new COSString(new byte[] {0}));
            COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
            catalog.setItem(COSName.getPDFName("MySig"), signature);
            COSDictionary vri = new COSDictionary();
            vri.setItem(COSName.getPDFName("ABC123"), signature);
            COSDictionary dss = new COSDictionary();
            dss.setItem(COSName.getPDFName("VRI"), vri);
            catalog.setItem(COSName.getPDFName("DSS"), dss);
            doc.save(in.toFile());
        }
        return in;
    }

    private static boolean hasByteRange(PDDocument doc) {
        Set<COSBase> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<COSBase> stack = new ArrayDeque<>();
        stack.push(doc.getDocument().getTrailer());
        while (!stack.isEmpty()) {
            COSBase base = stack.pop();
            if (base instanceof COSObject reference) {
                base = reference.getObject();
            }
            if (base == null || !(base instanceof COSDictionary || base instanceof COSArray) || !seen.add(base)) {
                continue;
            }
            if (base instanceof COSDictionary dict) {
                if (dict.containsKey(COSName.BYTERANGE)) {
                    return true;
                }
                stack.addAll(dict.getValues());
            } else {
                for (COSBase entry : (COSArray) base) {
                    stack.push(entry);
                }
            }
        }
        return false;
    }
}
