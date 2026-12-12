package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Type3RepairTest {

    @TempDir
    Path dir;

    @Test
    void sharedGlyphProgramsRetainEachCodesOwnAdvance() throws Exception {
        RawPdf pdf = RawPdf.page("/Font<</T3<</Type/Font/Subtype/Type3/FontBBox[0 0 750 750]"
                + "/FontMatrix[0.001 0 0 0.001 0 0]/CharProcs<</a 5 0 R>>"
                + "/Encoding<</Type/Encoding/Differences[97 /a /a]>>"
                + "/FirstChar 97/LastChar 98/Widths[900 600]>>>>", "BT /T3 50 Tf 20 100 Td (ab) Tj ET");
        pdf.add(RawPdf.stream("", "500 0 0 0 500 500 d1 0 0 500 500 re f"));
        Path output = dir.resolve("shared-out.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "shared", pdf), output, PdfToPdfA.Options.defaults());
        VeraPdf.assertCompliant(output, PdfALevel.A2B);
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            PDType3Font font = (PDType3Font) doc.getPage(0).getResources().getFont(COSName.getPDFName("T3"));
            assertEquals(900, font.getWidthFromFont(97));
            assertEquals(600, font.getWidthFromFont(98));
        }
    }

    @Test
    void glyphWidthsMatchTheAdvanceAndMissingGlyphsHaveAppearances() throws Exception {
        RawPdf pdf = RawPdf.page("/Font<</T3<</Type/Font/Subtype/Type3/FontBBox[0 0 750 750]"
                + "/FontMatrix[0.001 0 0 0.001 0 0]/CharProcs<</a 5 0 R>>"
                + "/Encoding<</Type/Encoding/Differences[97 /a /b /c]>>"
                + "/FirstChar 97/LastChar 99/Widths[900 600 700]>>>>",
                "BT /T3 50 Tf 20 100 Td (abc) Tj ET");
        pdf.add(RawPdf.stream("", "500 0 0 0 500 500 d1 0 0 500 500 re f"));
        Path input = Hostile.write(dir, "type3", pdf);
        Path output = dir.resolve("out.pdf");
        PdfToPdfA.convert(input, output, PdfToPdfA.Options.defaults());
        VeraPdf.assertCompliant(output, PdfALevel.A2B);
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            PDType3Font font = (PDType3Font) doc.getPage(0).getResources().getFont(COSName.getPDFName("T3"));
            assertEquals(900, font.getWidthFromFont(97));
            assertNotNull(font.getCharProc(98));
            assertNotNull(font.getCharProc(99));
            assertEquals(600, font.getWidthFromFont(98));
            assertEquals(700, font.getWidthFromFont(99));
        }
    }

    @Test
    void fontsSharingAnEncodingAreRepairedInTheOrderTheContentUsesThem() throws Exception {
        StringBuilder fonts = new StringBuilder("/Font<<");
        StringBuilder content = new StringBuilder("BT 20 100 Td");
        for (int i = 1; i <= 8; i++) {
            fonts.append("/T").append(i).append("<</Type/Font/Subtype/Type3/FontBBox[0 0 750 750]")
                    .append("/FontMatrix[0.001 0 0 0.001 0 0]/CharProcs 5 0 R/Encoding 6 0 R")
                    .append("/FirstChar 97/LastChar 98/Widths[900 ").append(100 + i).append("]>>");
            content.append(" /T").append(i).append(" 50 Tf (ab) Tj");
        }
        RawPdf pdf = RawPdf.page(fonts.append(">>").toString(), content.append(" ET").toString());
        pdf.add("<</a 7 0 R>>");
        pdf.add("<</Type/Encoding/Differences[97 /a /x]>>");
        pdf.add(RawPdf.stream("", "500 0 0 0 500 500 d1 0 0 500 500 re f"));
        Path input = Hostile.write(dir, "shared-encoding", pdf);
        for (int run = 0; run < 3; run++) {
            Path output = dir.resolve("shared-encoding-" + run + ".pdf");
            PdfToPdfA.convert(input, output, PdfToPdfA.Options.defaults());
            try (PDDocument doc = Loader.loadPDF(output.toFile())) {
                for (int i = 1; i <= 8; i++) {
                    PDType3Font font = (PDType3Font) doc.getPage(0).getResources().getFont(COSName.getPDFName("T" + i));
                    assertEquals(100 + i, font.getWidthFromFont(98), "T" + i);
                }
            }
        }
    }
    @Test
    void shortWidthsTakeEachGlyphsOwnAdvanceAndCompleteTheRange() throws Exception {
        Path output = converted("fd59-short",
                type3("/FirstChar 97/LastChar 99/Widths[900]", "/a 5 0 R/b 6 0 R/c 7 0 R", "abc",
                        new String[] {"900 0 0 0 500 500 d1 " + SQUARE, "600 0 0 0 500 500 d1 " + SQUARE,
                                "700 0 0 0 500 500 d1 " + SQUARE}));
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            PDType3Font font = font(doc);
            assertEquals(900, font.getWidth(97));
            assertEquals(600, font.getWidthFromFont(98));
            assertEquals(700, font.getWidthFromFont(99));
        }
    }

    @Test
    void usedCodeOutsideTheDeclaredRangeExtendsWidths() throws Exception {
        Path output = converted("fd59-outside",
                type3("/FirstChar 98/LastChar 99/Widths[600 700]", "/a 5 0 R/b 6 0 R", "a",
                        new String[] {"900 0 0 0 500 500 d1 " + SQUARE, "600 0 0 0 500 500 d1 " + SQUARE}));
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            PDType3Font font = font(doc);
            assertEquals(900, font.getWidthFromFont(97));
            assertEquals(900, font.getWidth(97));
        }
    }

    @Test
    void missingWidthsArrayIsRebuiltFromGlyphAdvances() throws Exception {
        Path output = converted("fd59-nowidths",
                type3("/FirstChar 97/LastChar 98", "/a 5 0 R/b 6 0 R", "ab",
                        new String[] {"900 0 0 0 500 500 d1 " + SQUARE, "600 0 0 0 500 500 d1 " + SQUARE}));
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            PDType3Font font = font(doc);
            assertEquals(900, font.getWidthFromFont(97));
            assertEquals(600, font.getWidthFromFont(98));
        }
    }

    @Test
    void invertedFirstAndLastCharAreReplacedByTheUsedCodes() throws Exception {
        Path output = converted("fd59-inverted",
                type3("/FirstChar 98/LastChar 97/Widths[600 700]", "/a 5 0 R", "a",
                        new String[] {"900 0 0 0 500 500 d1 " + SQUARE}));
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            PDType3Font font = font(doc);
            assertEquals(97, font.getCOSObject().getInt(COSName.FIRST_CHAR, -1));
            assertEquals(97, font.getCOSObject().getInt(COSName.LAST_CHAR, -1));
            assertEquals(900, font.getWidthFromFont(97));
        }
    }

    @Test
    void absentFirstAndLastCharAreSupplied() throws Exception {
        Path output = converted("fd59-nofirstlast",
                type3("/Widths[900 600]", "/a 5 0 R/b 6 0 R", "ab",
                        new String[] {"900 0 0 0 500 500 d1 " + SQUARE, "600 0 0 0 500 500 d1 " + SQUARE}));
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            PDType3Font font = font(doc);
            assertEquals(97, font.getCOSObject().getInt(COSName.FIRST_CHAR, -1));
            assertEquals(98, font.getCOSObject().getInt(COSName.LAST_CHAR, -1));
        }
    }

    @Test
    void glyphWithoutWidthsOrWidthOperatorDoesNotAbortTheConversion() throws Exception {
        Path output = converted("fd59-damaged",
                type3("/FirstChar 97/LastChar 98", "/a 5 0 R/b 6 0 R", "ab",
                        new String[] {SQUARE, SQUARE}));
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            assertNotNull(font(doc).getCharProc(97));
        }
    }

    @Test
    void missingEncodingDoesNotAbortTheConversion() throws Exception {
        RawPdf pdf = RawPdf.page("/Font<</T3<</Type/Font/Subtype/Type3/FontBBox[0 0 750 750]"
                + "/FontMatrix[0.001 0 0 0.001 0 0]/CharProcs<</a 5 0 R>>"
                + "/FirstChar 97/LastChar 97/Widths[900]>>>>", "BT /T3 50 Tf 20 100 Td (a) Tj ET");
        pdf.add(RawPdf.stream("", "900 0 0 0 500 500 d1 " + SQUARE));
        Path output = converted("fd59-noencoding", pdf);
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            assertNotNull(font(doc).getCharProc(97));
        }
    }

    @Test
    void colouredGlyphWithBoxOperandsTakesTheDeclaredAdvance() throws Exception {
        Path output = converted("fd59-d0box",
                type3("/FirstChar 97/LastChar 98/Widths[600 600]", "/a 5 0 R/b 6 0 R", "ab",
                        new String[] {"900 0 0 0 500 500 d0 " + SQUARE,
                                "600 0 0 0 500 500 d1 " + SQUARE}));
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            assertEquals(600, font(doc).getWidthFromFont(97));
        }
    }

    @Test
    void paintingBeforeTheWidthOperatorStillGetsALeadingWidth() throws Exception {
        Path output = converted("fd59-notfirst",
                type3("/FirstChar 97/LastChar 98/Widths[900 600]", "/a 5 0 R/b 6 0 R", "ab",
                        new String[] {SQUARE + " 900 0 0 0 500 500 d1",
                                "600 0 0 0 500 500 d1 " + SQUARE}));
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            assertEquals(900, font(doc).getWidthFromFont(97));
        }
    }

    @Test
    void strayOperandBeforeTheWidthOperatorDoesNotBecomeTheWidth() throws Exception {
        Path output = converted("fd59-stray",
                type3("/FirstChar 97/LastChar 98/Widths[900 600]", "/a 5 0 R/b 6 0 R", "ab",
                        new String[] {"42 900 0 0 0 500 500 d1 " + SQUARE,
                                "600 0 0 0 500 500 d1 " + SQUARE}));
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            assertEquals(900, font(doc).getWidthFromFont(97));
        }
    }

    @Test
    void nonStreamGlyphProcedureIsReplaced() throws Exception {
        RawPdf pdf = RawPdf.page("/Font<</T3<</Type/Font/Subtype/Type3/FontBBox[0 0 750 750]"
                + "/FontMatrix[0.001 0 0 0.001 0 0]/CharProcs<</a 5 0 R/b 6 0 R>>"
                + "/Encoding<</Type/Encoding/Differences[97/a/b]>>"
                + "/FirstChar 97/LastChar 98/Widths[900 600]>>>>", "BT /T3 50 Tf 20 100 Td (ab) Tj ET");
        pdf.add("42");
        pdf.add(RawPdf.stream("", "600 0 0 0 500 500 d1 " + SQUARE));
        Path output = converted("fd59-nonstream", pdf);
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            assertNotNull(font(doc).getCharProc(97));
        }
    }

    @Test
    void fontsOnlyFormsShowAreRepairedInTheOrderTheContentUsesThem() throws Exception {
        StringBuilder fonts = new StringBuilder("/Font<<");
        StringBuilder forms = new StringBuilder("/XObject<<");
        StringBuilder content = new StringBuilder();
        for (int i = 1; i <= 8; i++) {
            fonts.append("/T").append(i).append("<</Type/Font/Subtype/Type3/FontBBox[0 0 750 750]")
                    .append("/FontMatrix[0.001 0 0 0.001 0 0]/CharProcs 5 0 R/Encoding 6 0 R")
                    .append("/FirstChar 97/LastChar 98/Widths[900 ").append(100 + i).append("]>>");
            forms.append("/X").append(i).append(' ').append(7 + i).append(" 0 R");
            content.append("/T").append(i).append(" 50 Tf /X").append(i).append(" Do ");
        }
        RawPdf pdf = RawPdf.page(fonts.append(">>").append(forms).append(">>").toString(), content.toString());
        pdf.add("<</a 7 0 R>>");
        pdf.add("<</Type/Encoding/Differences[97 /a /x]>>");
        pdf.add(RawPdf.stream("", "500 0 0 0 500 500 d1 0 0 500 500 re f"));
        for (int i = 1; i <= 8; i++) {
            pdf.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 595 842]", "BT 20 " + (10 * i) + " Td (ab) Tj ET"));
        }
        Path input = Hostile.write(dir, "form-encoding", pdf);
        for (int run = 0; run < 3; run++) {
            Path output = dir.resolve("form-encoding-" + run + ".pdf");
            PdfToPdfA.convert(input, output, PdfToPdfA.Options.defaults());
            try (PDDocument doc = Loader.loadPDF(output.toFile())) {
                for (int i = 1; i <= 8; i++) {
                    PDType3Font font = (PDType3Font) doc.getPage(0).getResources().getFont(COSName.getPDFName("T" + i));
                    assertEquals(100 + i, font.getWidthFromFont(98), "T" + i);
                }
            }
        }
    }

    private static final String SQUARE = "0 0 500 500 re f";

    private Path converted(String name, RawPdf pdf) throws Exception {
        Path output = dir.resolve(name + "-out.pdf");
        PdfToPdfA.convert(Hostile.write(dir, name, pdf), output, PdfToPdfA.Options.defaults());
        VeraPdf.assertCompliant(output, PdfALevel.A2B);
        return output;
    }

    private static PDType3Font font(PDDocument doc) throws Exception {
        return (PDType3Font) doc.getPage(0).getResources().getFont(COSName.getPDFName("T3"));
    }

    private static RawPdf type3(String widths, String procs, String text, String[] glyphs) {
        RawPdf pdf = RawPdf.page("/Font<</T3<</Type/Font/Subtype/Type3/FontBBox[0 0 750 750]"
                + "/FontMatrix[0.001 0 0 0.001 0 0]/CharProcs<<" + procs + ">>"
                + "/Encoding<</Type/Encoding/Differences[97/a/b/c]>>" + widths + ">>>>",
                "BT /T3 50 Tf 20 100 Td (" + text + ") Tj ET");
        for (String glyph : glyphs) {
            pdf.add(RawPdf.stream("", glyph));
        }
        return pdf;
    }
}
