package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.RenderJob;
import stirling.software.officeconvert.topdf.font.FontFace;
import stirling.software.officeconvert.topdf.font.FontLibrary;
import stirling.software.officeconvert.topdf.io.OfficeZip;
import stirling.software.officeconvert.topdf.pdf.PdfOutput;
import stirling.software.officeconvert.topdf.testing.Fixtures;

/**
 * The synth trio in {@code synth/composite-kern}: a DOCX (Arial, 72pt, kerning
 * on) with plain and accented pairs, and the PDF SOC makes of it with only the
 * bundled Liberation Sans. Á/é/á are composite glyphs of A/e/a plus an accent,
 * carrying the base letter's advance, so each accented pair must sit exactly
 * where its plain pair sits, kern included.
 */
class DocxCompositeKernTest {

    @TempDir
    Path dir;

    @Test
    void accentedPairsSitWhereTheirPlainPairsSit() throws Exception {
        FontLibrary fonts = FontLibrary.of(List.of(Files.createDirectories(dir.resolve("bundled-only"))));
        FontFace face = fonts.find("Arial", false, false);
        assertEquals("Liberation Sans", face.family());

        byte[] docx = resource("/synth/composite-kern/input.docx");
        Map<String, Float> converted = displacements(convert(docx, fonts));
        Map<String, Float> committed = displacements(resource("/synth/composite-kern/output.pdf"));
        assertEquals(converted.keySet(), committed.keySet(), "committed output.pdf is this conversion");
        for (Map<String, Float> drawn : List.of(converted, committed)) {
            assertPair(drawn, face, "Av", "\u00C1v", 'A', 'v');
            assertPair(drawn, face, "Te", "T\u00E9", 'T', 'e');
            assertPair(drawn, face, "Va", "V\u00E1", 'V', 'a');
        }
    }

    private void assertPair(Map<String, Float> drawn, FontFace face, String plain, String accented,
            int left, int right) {
        Float p = drawn.get(plain);
        Float a = drawn.get(accented);
        assertNotNull(p, "plain pair drawn: " + plain + " in " + drawn.keySet());
        assertNotNull(a, "accented pair drawn: " + accented + " in " + drawn.keySet());
        int kern = face.kerning(left, right);
        assertTrue(kern < 0, left + "/" + right + " kerns in this font");
        float expect = (face.advance(left) + kern) * 72f / face.unitsPerEm();
        assertEquals(expect, p, 0.1f, plain + " includes its kern");
        assertEquals(expect, a, 0.1f, accented + " kerns by its base letter, not by nothing");
    }

    private byte[] convert(byte[] docx, FontLibrary fonts) throws Exception {
        Path in = Fixtures.write(dir, "composite-kern.docx", docx);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (OfficeZip zip = OfficeZip.open(in); PdfOutput output = new PdfOutput(fonts)) {
            RenderJob job = new RenderJob(zip, OfficeToPdf.Format.DOCX, OfficeToPdf.Options.defaults(), fonts,
                    output);
            DocxRenderer.render(in, job);
            output.save(out);
        }
        return out.toByteArray();
    }

    /** Word drawn -> distance from its first glyph to its second, on each line. */
    private static Map<String, Float> displacements(byte[] pdf) throws Exception {
        List<TextPosition> all = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void processTextPosition(TextPosition position) {
                    all.add(position);
                }
            };
            stripper.setSortByPosition(true);
            stripper.getText(doc);
        }
        all.sort(Comparator.comparingDouble((TextPosition p) -> Math.round(p.getYDirAdj()))
                .thenComparingDouble(TextPosition::getXDirAdj));
        Map<String, Float> out = new LinkedHashMap<>();
        List<TextPosition> line = new ArrayList<>();
        for (TextPosition p : all) {
            if (!line.isEmpty() && Math.abs(p.getYDirAdj() - line.get(0).getYDirAdj()) > 1) {
                put(out, line);
                line.clear();
            }
            line.add(p);
        }
        put(out, line);
        return out;
    }

    private static void put(Map<String, Float> out, List<TextPosition> line) {
        if (line.size() < 2) {
            return;
        }
        StringBuilder word = new StringBuilder();
        for (TextPosition p : line) {
            word.append(p.getUnicode());
        }
        out.put(word.toString(), line.get(1).getXDirAdj() - line.get(0).getXDirAdj());
    }

    private static byte[] resource(String name) throws Exception {
        try (InputStream in = DocxCompositeKernTest.class.getResourceAsStream(name)) {
            assertNotNull(in, name);
            return in.readAllBytes();
        }
    }
}
