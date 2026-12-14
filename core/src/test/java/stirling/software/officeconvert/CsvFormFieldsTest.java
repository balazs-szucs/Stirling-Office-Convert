package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * PDF to CSV with AcroForm text fields in a ruled table. The Label column holds the field widgets; Ref and
 * Amount are ordinary page text, so the grid is a table either way and only the field handling varies.
 */
class CsvFormFieldsTest {

    @TempDir Path dir;

    private static final PDType1Font FONT = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final float[] X = {60, 120, 340, 400};
    private static final float TOP = 720;
    private static final float ROW = 20;
    private static final String[] VALUES = {"Alpha, One", "Say \"hi\"", "=1+2", "Hélène", "Plain"};

    private enum State {
        DRAWN,
        STORED_ONLY,
        STALE_NEEDING_REDRAW
    }

    @Test
    void drawnFieldValuesReachTheCsvQuotedAndInert() throws IOException {
        String csv = csv(form(State.DRAWN));
        assertEquals("Ref,Label,Amount\r\n"
                + "1,\"Alpha, One\",100\r\n"
                + "2,\"Say \"\"hi\"\"\",200\r\n"
                + "3,'=1+2,300\r\n"
                + "4,Hélène,400\r\n"
                + "5,Plain,500\r\n", csv);
    }

    @Test
    void storedValuesWithoutAnAppearanceReachTheCsv() throws IOException {
        // The widget carries /V but no /AP: a viewer draws the value, so the CSV must not leave the cell blank.
        String csv = csv(form(State.STORED_ONLY));
        assertTrue(csv.contains("1,\"Alpha, One\",100\r\n"), csv);
        assertTrue(csv.contains("4,Hélène,400\r\n"), csv);
    }

    @Test
    void needAppearancesRedrawsStaleValuesFromTheStoredOnes() throws IOException {
        // The /AP still shows OLD values while /V holds the current ones and the AcroForm asks for a redraw.
        String csv = csv(form(State.STALE_NEEDING_REDRAW));
        assertTrue(csv.contains("1,\"Alpha, One\",100\r\n"), csv);
        assertTrue(csv.contains("5,Plain,500\r\n"), csv);
        assertTrue(!csv.contains("OLD"), csv);
    }

    @Test
    void synthTrioStoredFormConvertsToTheCommittedCsv() throws IOException {
        byte[] input;
        byte[] expected;
        try (InputStream in = CsvFormFieldsTest.class.getResourceAsStream("/synth/fd17-csv/input.pdf")) {
            assertNotNull(in, "synth input.pdf on the test classpath");
            input = in.readAllBytes();
        }
        try (InputStream in = CsvFormFieldsTest.class.getResourceAsStream("/synth/fd17-csv/output.csv")) {
            assertNotNull(in, "synth output.csv on the test classpath");
            expected = in.readAllBytes();
        }
        Path pdf = dir.resolve("trio-input.pdf");
        Files.write(pdf, input);
        Path out = dir.resolve("trio-output.csv");
        OfficeConvert.convert(pdf, out, OfficeConvert.Format.CSV, OfficeConvert.Settings.defaults());
        assertArrayEquals(expected, Files.readAllBytes(out));
    }

    private String csv(Path pdf) throws IOException {
        Path out = dir.resolve(pdf.getFileName() + ".csv");
        OfficeConvert.convert(pdf, out, OfficeConvert.Format.CSV, OfficeConvert.Settings.defaults());
        return Files.readString(out, StandardCharsets.UTF_8);
    }

    private Path form(State state) throws IOException {
        Path pdf = dir.resolve(state.name().toLowerCase().replace('_', '-') + ".pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            int rows = VALUES.length + 1;
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                grid(cs, rows);
                text(cs, "Ref", X[0] + 4, TOP - ROW + 6);
                text(cs, "Label", X[1] + 4, TOP - ROW + 6);
                text(cs, "Amount", X[2] + 4, TOP - ROW + 6);
                for (int r = 0; r < VALUES.length; r++) {
                    text(cs, String.valueOf(r + 1), X[0] + 4, TOP - (r + 2) * ROW + 6);
                    text(cs, String.valueOf((r + 1) * 100), X[2] + 4, TOP - (r + 2) * ROW + 6);
                }
            }
            PDAcroForm acro = new PDAcroForm(doc);
            doc.getDocumentCatalog().setAcroForm(acro);
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("Helv"), FONT);
            acro.setDefaultResources(resources);
            acro.setDefaultAppearance("/Helv 10 Tf 0 g");
            if (state == State.STALE_NEEDING_REDRAW) {
                acro.setNeedAppearances(true);
            }
            for (int r = 0; r < VALUES.length; r++) {
                PDTextField field = new PDTextField(acro);
                field.setPartialName("label" + (r + 1));
                PDAnnotationWidget widget = field.getWidgets().getFirst();
                float cellTop = TOP - (r + 1) * ROW;
                widget.setRectangle(new PDRectangle(X[1] + 2, cellTop - ROW + 2, X[2] - X[1] - 4, ROW - 4));
                widget.setPage(page);
                page.getAnnotations().add(widget);
                acro.getFields().add(field);
                switch (state) {
                    case DRAWN -> field.setValue(VALUES[r]);
                    case STORED_ONLY -> {
                        field.setValue(VALUES[r]);
                        widget.getCOSObject().removeItem(COSName.AP);
                    }
                    case STALE_NEEDING_REDRAW -> {
                        field.setValue("OLD" + (r + 1));
                        field.getCOSObject().setString(COSName.V, VALUES[r]);
                    }
                }
            }
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private static void grid(PDPageContentStream cs, int rows) throws IOException {
        cs.setLineWidth(0.75f);
        float bottom = TOP - rows * ROW;
        cs.addRect(X[0], bottom, X[X.length - 1] - X[0], rows * ROW);
        for (int r = 1; r < rows; r++) {
            cs.moveTo(X[0], TOP - r * ROW);
            cs.lineTo(X[X.length - 1], TOP - r * ROW);
        }
        for (int c = 1; c < X.length - 1; c++) {
            cs.moveTo(X[c], TOP);
            cs.lineTo(X[c], bottom);
        }
        cs.stroke();
    }

    private static void text(PDPageContentStream cs, String s, float x, float y) throws IOException {
        cs.beginText();
        cs.setFont(FONT, 10);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }
}
