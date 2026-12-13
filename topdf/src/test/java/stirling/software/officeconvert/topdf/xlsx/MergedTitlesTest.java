package stirling.software.officeconvert.topdf.xlsx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MergedTitlesTest {

    @TempDir
    Path dir;

    private record Pos(String text, float x, float y) {}

    private List<Pos> positions(String name) throws Exception {
        List<Pos> out = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(dir.resolve(name + ".pdf").toFile())) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> ps) {
                    if (!ps.isEmpty()) {
                        out.add(new Pos(text, ps.get(0).getXDirAdj(), ps.get(0).getYDirAdj()));
                    }
                }
            }.getText(doc);
        }
        return out;
    }

    private static List<Pos> titled(List<Pos> pos, String token) {
        List<Pos> out = new ArrayList<>();
        for (Pos p : pos) {
            if (p.text().contains(token)) {
                out.add(p);
            }
        }
        return out;
    }

    private static CellStyle style(org.apache.poi.xssf.usermodel.XSSFWorkbook wb, HorizontalAlignment h,
            VerticalAlignment v, boolean wrap) {
        CellStyle s = wb.createCellStyle();
        if (h != null) {
            s.setAlignment(h);
        }
        if (v != null) {
            s.setVerticalAlignment(v);
        }
        s.setWrapText(wrap);
        return s;
    }

    @Test
    void wrappedHorizontalMergeGrowsItsRowToTheMergedWidth() throws Exception {
        byte[] xlsx = XlsxTesting.workbook(wb -> {
            XSSFSheet s = wb.createSheet("S");
            for (int c = 0; c < 4; c++) {
                s.setColumnWidth(c, 10 * 256);
            }
            Row r = s.createRow(0);
            r.createCell(0).setCellValue("alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu nu xi");
            r.getCell(0).setCellStyle(style(wb, HorizontalAlignment.LEFT, VerticalAlignment.TOP, true));
            s.addMergedRegion(CellRangeAddress.valueOf("A1:D1"));
            s.createRow(1).createCell(0).setCellValue("NEXTROW");
            s.createRow(2).createCell(0).setCellValue("THIRDROW");
        });
        XlsxTesting.convert(dir, "wrapmerge.xlsx", xlsx);
        List<Pos> pos = positions("wrapmerge.xlsx");
        Pos alpha = titled(pos, "alpha").get(0);
        Pos kappa = titled(pos, "kappa").get(0);
        Pos next = titled(pos, "NEXTROW").get(0);
        assertTrue(kappa.y() > alpha.y() + 10, "second wrapped line below the first: " + pos);
        assertTrue(next.y() > kappa.y() + 10, "the next row clears the wrapped lines: " + pos);
        assertTrue(titled(pos, "THIRDROW").get(0).y() > next.y() + 10, pos.toString());
    }

    @Test
    void wrappedHorizontalMergeGrowsItsRowInACalcFile() throws Exception {
        String styles = "<fonts count=\"1\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>"
                + "<fills count=\"1\"><fill><patternFill patternType=\"none\"/></fill></fills>"
                + "<borders count=\"1\"><border/></borders><cellStyleXfs count=\"1\">"
                + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                + "<cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
                + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyAlignment=\"1\">"
                + "<alignment vertical=\"top\" wrapText=\"1\"/></xf></cellXfs>";
        String data = "<cols><col min=\"1\" max=\"4\" width=\"10\" customWidth=\"1\"/></cols><sheetData>"
                + "<row r=\"1\"><c r=\"A1\" s=\"1\" t=\"inlineStr\"><is><t>alpha beta gamma delta epsilon zeta eta theta"
                + " iota kappa lambda mu nu xi</t></is></c></row>"
                + "<row r=\"2\">" + RawXlsx.inline("A2", "NEXTROW") + "</row>"
                + "<row r=\"3\">" + RawXlsx.inline("A3", "THIRDROW") + "</row></sheetData>"
                + "<mergeCells count=\"1\"><mergeCell ref=\"A1:D1\"/></mergeCells>";
        byte[] xlsx = new RawXlsx().styles(styles)
                .workbookExtra("<fileVersion appName=\"OpenDocument\"/>").sheet("S", data).bytes();
        XlsxTesting.convert(dir, "calcmerge.xlsx", xlsx);
        List<Pos> pos = positions("calcmerge.xlsx");
        Pos alpha = titled(pos, "alpha").get(0);
        Pos kappa = titled(pos, "kappa").get(0);
        Pos next = titled(pos, "NEXTROW").get(0);
        assertTrue(kappa.y() > alpha.y() + 10, "second wrapped line below the first: " + pos);
        assertTrue(next.y() > kappa.y() + 10, "the next row clears the wrapped lines: " + pos);
    }

    @Test
    void mergedCellAlignmentIsAcrossTheWholeSpan() throws Exception {
        byte[] xlsx = XlsxTesting.workbook(wb -> {
            XSSFSheet s = wb.createSheet("S");
            for (int c = 0; c < 3; c++) {
                s.setColumnWidth(c, 14 * 256);
            }
            HorizontalAlignment[] aligns = {HorizontalAlignment.LEFT, HorizontalAlignment.CENTER,
                    HorizontalAlignment.RIGHT};
            for (int r = 0; r < aligns.length; r++) {
                Row row = s.createRow(r);
                row.createCell(0).setCellValue("ALIGNWORD");
                row.getCell(0).setCellStyle(style(wb, aligns[r], null, false));
                s.addMergedRegion(new CellRangeAddress(r, r, 0, 2));
            }
        });
        XlsxTesting.convert(dir, "align.xlsx", xlsx);
        List<Pos> words = titled(positions("align.xlsx"), "ALIGNWORD");
        assertEquals(3, words.size(), words.toString());
        assertTrue(words.get(1).x() > words.get(0).x() + 20, words.toString());
        assertTrue(words.get(2).x() > words.get(1).x() + 20, words.toString());
        assertEquals((words.get(0).x() + words.get(2).x()) / 2, words.get(1).x(), 3, words.toString());
    }

    @Test
    void mergedTitleRowsRepeatOnEveryPage() throws Exception {
        byte[] xlsx = XlsxTesting.workbook(wb -> {
            XSSFSheet s = wb.createSheet("S");
            for (int c = 0; c < 6; c++) {
                s.setColumnWidth(c, 12 * 256);
            }
            Row title = s.createRow(0);
            title.createCell(0).setCellValue("MERGEDTITLE");
            title.getCell(0).setCellStyle(style(wb, HorizontalAlignment.CENTER, VerticalAlignment.CENTER, false));
            s.addMergedRegion(CellRangeAddress.valueOf("A1:F1"));
            Row head = s.createRow(1);
            head.createCell(0).setCellValue("TITLESECOND");
            head.createCell(1).setCellValue("COLBHEAD");
            for (int r = 2; r < 250; r++) {
                s.createRow(r).createCell(0).setCellValue("item" + r);
            }
            s.setRepeatingRows(CellRangeAddress.valueOf("1:2"));
        });
        XlsxTesting.Converted out = XlsxTesting.convert(dir, "mergedtitles.xlsx", xlsx);
        assertTrue(out.pages().size() >= 3, String.valueOf(out.pages().size()));
        for (String page : out.pages()) {
            assertTrue(page.contains("MERGEDTITLE"), page);
            assertTrue(page.contains("TITLESECOND"), page);
        }
    }

    @Test
    void printTitlesStoredAsCellRangesRepeat() throws Exception {
        for (String[] form : new String[][] {{"wide", "Data!$A$1:$B$1"}, {"square", "Data!$A$1:$B$2"}}) {
            StringBuilder rows = new StringBuilder("<cols><col min=\"1\" max=\"2\" width=\"18\" customWidth=\"1\"/></cols>"
                    + "<sheetData><row r=\"1\">" + RawXlsx.inline("A1", "TITLECELL") + RawXlsx.inline("B1", "TITLEB")
                    + "</row><row r=\"2\">" + RawXlsx.inline("A2", "TITLECELL2") + "</row>");
            for (int i = 3; i <= 220; i++) {
                rows.append("<row r=\"").append(i).append("\">").append(RawXlsx.inline("A" + i, "item" + i))
                        .append(RawXlsx.inline("B" + i, "bitem" + i)).append("</row>");
            }
            rows.append("</sheetData>");
            String dn = "<definedNames><definedName name=\"_xlnm.Print_Titles\" localSheetId=\"0\">" + form[1]
                    + "</definedName></definedNames>";
            byte[] xlsx = new RawXlsx().sheet("Data", rows.toString()).workbookExtra(dn).bytes();
            XlsxTesting.Converted out = XlsxTesting.convert(dir, form[0] + ".xlsx", xlsx);
            assertTrue(out.pages().size() >= 3, form[1] + " pages " + out.pages().size());
            for (String page : out.pages()) {
                assertTrue(page.contains("TITLECELL"), form[1] + " page: " + page);
            }
            if (form[0].equals("square")) {
                for (String page : out.pages()) {
                    assertTrue(page.contains("TITLECELL2"), form[1] + " page: " + page);
                }
            }
        }
    }

    @Test
    void synthMergedWorkbookConvertsAsItsGoldenPdf() throws Exception {
        byte[] input;
        byte[] golden;
        try (InputStream in = getClass().getResourceAsStream("/synth/xlsx-merged/input.xlsx")) {
            input = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/xlsx-merged/output.pdf")) {
            golden = in.readAllBytes();
        }
        XlsxTesting.Converted out = XlsxTesting.convert(dir, "synth.xlsx", input);
        assertTrue(out.pages().size() >= 3, String.valueOf(out.pages().size()));
        for (String page : out.pages()) {
            assertTrue(page.contains("Merged quarterly title"), page);
            assertTrue(page.contains("Sales"), page);
        }
        List<Pos> pos = positions("synth.xlsx");
        Pos first = titled(pos, "alpha").get(0);
        Pos secondLine = titled(pos, "sigma").get(0);
        Pos after = titled(pos, "AfterTitle").get(0);
        assertTrue(secondLine.y() > first.y() + 10, pos.toString());
        assertTrue(after.y() > secondLine.y() + 10, pos.toString());
        Path goldenPdf = dir.resolve("golden.pdf");
        java.nio.file.Files.write(goldenPdf, golden);
        List<String> goldenPages = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(goldenPdf.toFile())) {
            PDFTextStripper strip = new PDFTextStripper();
            for (int i = 1; i <= doc.getNumberOfPages(); i++) {
                strip.setStartPage(i);
                strip.setEndPage(i);
                goldenPages.add(strip.getText(doc));
            }
        }
        assertEquals(goldenPages.size(), out.pages().size(), goldenPages.toString());
        for (int i = 0; i < goldenPages.size(); i++) {
            assertEquals(normalize(goldenPages.get(i)), normalize(out.pages().get(i)), "page " + i);
        }
    }

    private static String normalize(String text) {
        return text.replaceAll("\\s+", " ").trim();
    }
}
