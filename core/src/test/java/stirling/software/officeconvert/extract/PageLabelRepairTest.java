package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.StringJoiner;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.testing.DamagedPdf;

class PageLabelRepairTest {

    @TempDir Path dir;

    private DamagedPdf sixPages(String pageLabels) {
        String page = "<< /Parent 1 0 R /MediaBox [0 0 612 792] /Resources 3 0 R /Type /Page /Contents [4 0 R] >>";
        DamagedPdf pdf = DamagedPdf.hello()
                .object(1, "<< /Kids [2 0 R 6 0 R 7 0 R 8 0 R 9 0 R 10 0 R] /Type /Pages /Count 6 >>");
        for (int n = 6; n <= 10; n++) {
            pdf.object(n, page);
        }
        String catalog = pageLabels.isEmpty()
                ? "<< /Pages 1 0 R /Type /Catalog >>"
                : "<< /Pages 1 0 R /Type /Catalog /PageLabels " + pageLabels + " >>";
        return pdf.object(5, catalog);
    }

    private Path write(String pageLabels) throws IOException {
        return sixPages(pageLabels).write(Files.createTempFile(dir, "labels-", ".pdf"));
    }

    private static String nums(PDDocument doc) {
        COSBase stored = doc.getDocumentCatalog().getCOSObject().getDictionaryObject(COSName.PAGE_LABELS);
        if (stored == null) {
            return "(none)";
        }
        COSDictionary root = stored instanceof COSObject o ? (COSDictionary) o.getObject() : (COSDictionary) stored;
        COSBase rawNums = root.getDictionaryObject(COSName.NUMS);
        if (!(rawNums instanceof COSArray nums)) {
            return "(kids)";
        }
        StringJoiner joiner = new StringJoiner(" ");
        for (int i = 0; i + 1 < nums.size(); i += 2) {
            COSBase value = nums.getObject(i + 1);
            COSDictionary label =
                    value instanceof COSObject o ? (COSDictionary) o.getObject() : (COSDictionary) value;
            StringBuilder entry = new StringBuilder();
            entry.append(((COSNumber) nums.getObject(i)).intValue()).append('<');
            if (label.getDictionaryObject(COSName.P) instanceof COSString prefix) {
                entry.append('(').append(prefix.getString()).append(')');
            }
            if (label.getDictionaryObject(COSName.S) instanceof COSName style) {
                entry.append('/').append(style.getName());
            }
            if (label.getDictionaryObject(COSName.ST) instanceof COSNumber start) {
                entry.append("/St").append(start.intValue());
            }
            joiner.add(entry.append('>').toString());
        }
        return joiner.toString();
    }

    @Test
    void aSoundTreeIsLeftAlone() throws IOException {
        try (PDDocument doc = PdfFiles.open(write("<< /Nums [0 <</S/r>> 2 <</S/D>>] >>"), null)) {
            assertFalse(PdfFiles.repairs(doc).pageLabels());
            assertEquals("0</r> 2</D>", nums(doc));
            assertArrayEquals(new String[] {"i", "ii", "1", "2", "3", "4"},
                    doc.getDocumentCatalog().getPageLabels().getLabelsByPageIndices());
        }
    }

    @Test
    void aRedundantContinuationIsSoundAndLeftAlone() throws IOException {
        try (PDDocument doc = PdfFiles.open(write(
                "<< /Nums [0 <</P(A-)/S/D/St 1>> 3 <</P(A-)/S/D/St 4>>] >>"), null)) {
            assertFalse(PdfFiles.repairs(doc).pageLabels());
            assertEquals("0<(A-)/D/St1> 3<(A-)/D/St4>", nums(doc));
            assertArrayEquals(new String[] {"A-1", "A-2", "A-3", "A-4", "A-5", "A-6"},
                    doc.getDocumentCatalog().getPageLabels().getLabelsByPageIndices());
        }
    }

    @Test
    void unsortedAndDuplicatedKeysAreSortedWithTheLaterEntryWinning() throws IOException {
        try (PDDocument doc = PdfFiles.open(write(
                "<< /Nums [3 <</P(X-)/S/D/St 1>> 0 <</P(FIRST-)/S/D>> 0 <</P(SECOND-)/S/D>>] >>"), null)) {
            assertTrue(PdfFiles.repairs(doc).pageLabels());
            assertEquals("0<(SECOND-)/D> 3<(X-)/D/St1>", nums(doc));
            assertArrayEquals(new String[] {"SECOND-1", "SECOND-2", "SECOND-3", "X-1", "X-2", "X-3"},
                    doc.getDocumentCatalog().getPageLabels().getLabelsByPageIndices());
        }
    }

    @Test
    void anExactContinuationIsMergedWhenTheTreeIsRebuiltAnyway() throws IOException {
        try (PDDocument doc = PdfFiles.open(write(
                "<< /Nums [3 <</P(A-)/S/D/St 4>> 0 <</P(A-)/S/D/St 1>>] >>"), null)) {
            assertTrue(PdfFiles.repairs(doc).pageLabels());
            assertEquals("0<(A-)/D/St1>", nums(doc));
            assertArrayEquals(new String[] {"A-1", "A-2", "A-3", "A-4", "A-5", "A-6"},
                    doc.getDocumentCatalog().getPageLabels().getLabelsByPageIndices());
        }
    }

    @Test
    void pagesBeforeTheFirstEntryGetDecimalLabels() throws IOException {
        try (PDDocument doc = PdfFiles.open(write("<< /Nums [2 <</S/D/St 1>>] >>"), null)) {
            assertTrue(PdfFiles.repairs(doc).pageLabels());
            assertEquals("0</D> 2</D/St1>", nums(doc));
            assertArrayEquals(new String[] {"1", "2", "1", "2", "3", "4"},
                    doc.getDocumentCatalog().getPageLabels().getLabelsByPageIndices());
        }
    }

    @Test
    void danglingNonDictionaryNegativeAndOutOfRangeEntriesAreDropped() throws IOException {
        try (PDDocument doc = PdfFiles.open(write(
                "<< /Nums [-1 <</S/D>> 0 <</S/r>> 2 (oops) 4 <</S/D>> 99] >>"), null)) {
            assertTrue(PdfFiles.repairs(doc).pageLabels());
            assertEquals("0</r> 4</D>", nums(doc));
            assertArrayEquals(new String[] {"i", "ii", "iii", "iv", "1", "2"},
                    doc.getDocumentCatalog().getPageLabels().getLabelsByPageIndices());
        }
    }

    @Test
    void aFractionalKeyIsDroppedAndAnIntegralRealKeyIsCoercedAndSorted() throws IOException {
        try (PDDocument doc = PdfFiles.open(write(
                "<< /Nums [0 <</S/r>> 2.5 <</S/D>>] >>"), null)) {
            assertTrue(PdfFiles.repairs(doc).pageLabels());
            assertEquals("0</r>", nums(doc));
        }
        try (PDDocument doc = PdfFiles.open(write(
                "<< /Nums [2.0 <</S/D>> 0 <</S/r>>] >>"), null)) {
            assertTrue(PdfFiles.repairs(doc).pageLabels());
            assertEquals("0</r> 2</D>", nums(doc));
            assertArrayEquals(new String[] {"i", "ii", "1", "2", "3", "4"},
                    doc.getDocumentCatalog().getPageLabels().getLabelsByPageIndices());
        }
    }

    @Test
    void aStartThatIsNotAPositiveIntegerFallsBackToTheDefault() throws IOException {
        for (String bad : new String[] {"2.5", "(7)", "0", "-3"}) {
            try (PDDocument doc = PdfFiles.open(write("<< /Nums [0 <</S/D/St " + bad + ">>] >>"), null)) {
                assertTrue(PdfFiles.repairs(doc).pageLabels(), bad);
                assertEquals("0</D>", nums(doc), bad);
                assertArrayEquals(new String[] {"1", "2", "3", "4", "5", "6"},
                        doc.getDocumentCatalog().getPageLabels().getLabelsByPageIndices(), bad);
            }
        }
        try (PDDocument doc = PdfFiles.open(write("<< /Nums [0 <</S/D/St 3.0>>] >>"), null)) {
            assertFalse(PdfFiles.repairs(doc).pageLabels());
            assertArrayEquals(new String[] {"3", "4", "5", "6", "7", "8"},
                    doc.getDocumentCatalog().getPageLabels().getLabelsByPageIndices());
        }
    }

    @Test
    void anUnknownStyleAndANonStringPrefixAreDropped() throws IOException {
        try (PDDocument doc = PdfFiles.open(write(
                "<< /Nums [0 <</S/X/P(Z)>> 2 <</S/D/P/XX>>] >>"), null)) {
            assertTrue(PdfFiles.repairs(doc).pageLabels());
            assertEquals("0<(Z)> 2</D>", nums(doc));
            assertArrayEquals(new String[] {"Z", "Z", "1", "2", "3", "4"},
                    doc.getDocumentCatalog().getPageLabels().getLabelsByPageIndices());
        }
    }

    @Test
    void duplicatedKeysAcrossTreeKidsAreRebuiltFlat() throws IOException {
        try (PDDocument doc = PdfFiles.open(write(
                "<< /Kids [<< /Limits [0 0] /Nums [0 <</S/D>>] >>"
                        + " << /Limits [0 2] /Nums [0 <</S/r>> 2 <</S/D>>] >>] >>"), null)) {
            assertTrue(PdfFiles.repairs(doc).pageLabels());
            assertEquals("0</r> 2</D>", nums(doc));
        }
    }

    @Test
    void labelsThatCannotBeRecoveredAreRemoved() throws IOException {
        try (PDDocument doc = PdfFiles.open(write("<< /Nums [-1 <</S/D>> 2.5 <</S/D>>] >>"), null)) {
            assertTrue(PdfFiles.repairs(doc).pageLabels());
            assertEquals("(none)", nums(doc));
            assertNull(doc.getDocumentCatalog().getPageLabels());
        }
    }

    @Test
    void aDocumentWithoutLabelsIsLeftAlone() throws IOException {
        Path pdf = sixPages("").write(Files.createTempFile(dir, "labels-", ".pdf"));
        try (PDDocument doc = PdfFiles.open(pdf, null)) {
            assertFalse(PdfFiles.repairs(doc).pageLabels());
        }
    }
}
