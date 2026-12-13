package stirling.software.officeconvert.topdf.xls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.common.usermodel.HyperlinkType;
import org.apache.poi.ddf.EscherBSERecord;
import org.apache.poi.ddf.EscherPropertyTypes;
import org.apache.poi.ddf.EscherSimpleProperty;
import org.apache.poi.hssf.record.BOFRecord;
import org.apache.poi.hssf.record.DefaultColWidthRecord;
import org.apache.poi.hssf.record.Record;
import org.apache.poi.hssf.record.RecordBase;
import org.apache.poi.hssf.record.UnknownRecord;
import org.apache.poi.hssf.record.crypto.Biff8EncryptionKey;
import org.apache.poi.hssf.usermodel.HSSFCell;
import org.apache.poi.hssf.usermodel.HSSFCellStyle;
import org.apache.poi.hssf.usermodel.HSSFClientAnchor;
import org.apache.poi.hssf.usermodel.HSSFConditionalFormattingRule;
import org.apache.poi.hssf.usermodel.HSSFFont;
import org.apache.poi.hssf.usermodel.HSSFHyperlink;
import org.apache.poi.hssf.usermodel.HSSFPatriarch;
import org.apache.poi.hssf.usermodel.HSSFRichTextString;
import org.apache.poi.hssf.usermodel.HSSFRow;
import org.apache.poi.hssf.usermodel.HSSFChildAnchor;
import org.apache.poi.hssf.usermodel.HSSFShape;
import org.apache.poi.hssf.usermodel.HSSFShapeGroup;
import org.apache.poi.hssf.usermodel.HSSFSheet;
import org.apache.poi.hssf.usermodel.HSSFSheetConditionalFormatting;
import org.apache.poi.hssf.usermodel.HSSFSimpleShape;
import org.apache.poi.hssf.usermodel.HSSFTextbox;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.hssf.util.HSSFColor;
import org.apache.poi.poifs.filesystem.DirectoryEntry;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.ColorScaleFormatting;
import org.apache.poi.ss.usermodel.ComparisonOperator;
import org.apache.poi.ss.usermodel.ConditionalFormattingThreshold;
import org.apache.poi.ss.usermodel.ExtendedColor;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.PrintSetup;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.util.LittleEndian;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.testing.Fixtures;
import stirling.software.officeconvert.topdf.testing.HostileImagePlugin;
import stirling.software.officeconvert.topdf.testing.NoNetwork;

class XlsTest {

    @TempDir
    Path dir;

    record Converted(OfficeToPdf.Result result, List<String> pages, List<float[]> sizes, int images) {
        String all() {
            return String.join("\n", pages);
        }

        String warnings() {
            return String.join("\n", result.warnings());
        }
    }

    static byte[] xls(Consumer<HSSFWorkbook> build) {
        try (HSSFWorkbook wb = new HSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            build.accept(wb);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    Converted convert(String name, byte[] data) throws IOException {
        Path in = Fixtures.write(dir, name, data);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.Result result = OfficeToPdf.convert(in, out,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        return read(result, out);
    }

    static Converted read(OfficeToPdf.Result result, Path pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            List<String> pages = new ArrayList<>();
            List<float[]> sizes = new ArrayList<>();
            int images = 0;
            PDFTextStripper strip = new PDFTextStripper();
            for (int i = 1; i <= doc.getNumberOfPages(); i++) {
                strip.setStartPage(i);
                strip.setEndPage(i);
                pages.add(strip.getText(doc));
                PDPage page = doc.getPage(i - 1);
                sizes.add(new float[] {page.getMediaBox().getWidth(), page.getMediaBox().getHeight()});
                for (COSName n : page.getResources().getXObjectNames()) {
                    if (page.getResources().getXObject(n) instanceof PDImageXObject) {
                        images++;
                    }
                }
            }
            return new Converted(result, pages, sizes, images);
        }
    }

    @Test
    void cellsStylesAndCachedFormulaValuesPrint() throws Exception {
        byte[] data = xls(wb -> {
            HSSFSheet s = wb.createSheet("Budget");
            HSSFFont bold = wb.createFont();
            bold.setBold(true);
            bold.setFontName("Arial");
            bold.setFontHeightInPoints((short) 14);
            wb.getCustomPalette().setColorAtIndex(HSSFColor.HSSFColorPredefined.LIME.getIndex(), (byte) 0x12,
                    (byte) 0x34, (byte) 0xAB);
            HSSFCellStyle head = wb.createCellStyle();
            head.setFont(bold);
            head.setFillForegroundColor(HSSFColor.HSSFColorPredefined.LIME.getIndex());
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            head.setBorderBottom(BorderStyle.DOUBLE);
            HSSFCellStyle money = wb.createCellStyle();
            money.setDataFormat(wb.createDataFormat().getFormat("#,##0.00 \"EUR\""));
            HSSFCellStyle date = wb.createCellStyle();
            date.setDataFormat(wb.createDataFormat().getFormat("yyyy-mm-dd"));
            HSSFRow r0 = s.createRow(0);
            HSSFCell title = r0.createCell(0);
            title.setCellValue("Quarterly budget");
            title.setCellStyle(head);
            s.addMergedRegion(new CellRangeAddress(0, 0, 0, 2));
            HSSFRow r1 = s.createRow(1);
            r1.createCell(0).setCellValue("Rent");
            HSSFCell amount = r1.createCell(1);
            amount.setCellValue(1234.5);
            amount.setCellStyle(money);
            HSSFCell when = r1.createCell(2);
            Calendar c = Calendar.getInstance();
            c.clear();
            c.set(2024, Calendar.MARCH, 15);
            when.setCellValue(c);
            when.setCellStyle(date);
            HSSFRow r2 = s.createRow(2);
            HSSFCell f = r2.createCell(1);
            f.setCellFormula("1+1");
            f.setCellValue(424242);
            r2.createCell(0).setCellValue(true);
            HSSFRow hidden = s.createRow(3);
            hidden.createCell(0).setCellValue("HiddenRowText");
            hidden.setZeroHeight(true);
            s.createRow(4).createCell(4).setCellValue("HiddenColumnText");
            s.setColumnHidden(4, true);
            s.setColumnWidth(0, 30 * 256);
            s.setColumnWidth(1, 16 * 256);
            s.setColumnWidth(2, 14 * 256);
            s.createRow(5).createCell(0).setCellValue("Visible end");
        });
        Converted out = convert("budget.xls", data);
        String text = out.all();
        assertEquals(1, out.pages().size(), text);
        for (String s : new String[] {"Quarterly budget", "Rent", "1,234.50 EUR", "2024-03-15", "424242", "TRUE",
            "Visible end"}) {
            assertTrue(text.contains(s), s + " in " + text);
        }
        assertFalse(text.contains("HiddenRowText") || text.contains("HiddenColumnText"), text);
        assertFalse(text.contains("1+1"), text);
        assertFalse(out.result().truncated());
        assertTrue(hasColour(dir.resolve("budget.xls.pdf"), new Color(0x12, 0x34, 0xAB)), "custom palette fill");
    }

    @Test
    void richTextAndWorldScriptsKeepTheirText() throws Exception {
        byte[] data = xls(wb -> {
            HSSFSheet s = wb.createSheet("Scripts");
            HSSFFont red = wb.createFont();
            red.setColor(HSSFColor.HSSFColorPredefined.RED.getIndex());
            red.setItalic(true);
            HSSFRichTextString rich = new HSSFRichTextString("plain RED tail");
            rich.applyFont(6, 9, red);
            s.createRow(0).createCell(0).setCellValue(rich);
            String[] words = {"مرحبا بالعالم", "שלום עולם", "नमस्ते दुनिया", "你好世界", "こんにちは", "안녕하세요",
                "Γειά σου", "Привет мир"};
            for (int i = 0; i < words.length; i++) {
                s.createRow(i + 1).createCell(0).setCellValue(words[i]);
            }
            s.setColumnWidth(0, 40 * 256);
        });
        Converted out = convert("scripts.xls", data);
        String text = out.all();
        assertTrue(text.contains("plain RED tail"), text);
        for (String w : new String[] {"你好世界", "Привет мир", "Γειά σου"}) {
            assertTrue(text.contains(w), w + " in " + text);
        }
    }

    @Test
    void printSetupHeadersAreasAndTitlesAreKept() throws Exception {
        byte[] data = xls(wb -> {
            HSSFSheet s = wb.createSheet("Report");
            s.getPrintSetup().setLandscape(true);
            s.getPrintSetup().setPaperSize(PrintSetup.A4_PAPERSIZE);
            s.getHeader().setCenter("Header &P of &N");
            s.getFooter().setRight("FooterText");
            for (int r = 0; r < 120; r++) {
                HSSFRow row = s.createRow(r);
                row.createCell(0).setCellValue(r == 0 ? "TitleRow" : "Row " + r);
                row.createCell(1).setCellValue(r);
                row.createCell(8).setCellValue("OutsideArea");
            }
            wb.setPrintArea(0, 0, 1, 0, 119);
            s.setRepeatingRows(CellRangeAddress.valueOf("1:1"));
            s.setRowBreak(59);
        });
        Converted out = convert("report.xls", data);
        assertTrue(out.pages().size() >= 3, "pages " + out.pages().size());
        float[] size = out.sizes().get(0);
        assertEquals(842, size[0], 2, "A4 landscape width");
        assertEquals(595, size[1], 2, "A4 landscape height");
        String text = out.all();
        assertFalse(text.contains("OutsideArea"), "the print area limits the columns");
        assertTrue(out.pages().get(1).contains("TitleRow"), "title row repeats: " + out.pages().get(1));
        assertTrue(out.pages().get(0).contains("Header 1 of " + out.pages().size()), out.pages().get(0));
        assertTrue(text.contains("FooterText"), text);
        int before = -1;
        for (int i = 0; i < out.pages().size(); i++) {
            if (out.pages().get(i).lines().anyMatch(l -> l.strip().startsWith("Row 59"))) {
                before = i;
            }
        }
        assertTrue(before >= 0 && !out.pages().get(before).contains("Row 60")
                && out.pages().get(before + 1).contains("Row 60"), "the manual break comes after row 60");
    }

    @Test
    void picturesAndTextBoxesAreDrawn() throws Exception {
        byte[] data = xls(wb -> {
            HSSFSheet s = wb.createSheet("Drawing");
            s.createRow(0).createCell(0).setCellValue("Drawing sheet");
            int png = wb.addPicture(Fixtures.png(40, 30, Color.RED), Workbook.PICTURE_TYPE_PNG);
            HSSFPatriarch p = s.createDrawingPatriarch();
            p.createPicture(new HSSFClientAnchor(0, 0, 0, 0, (short) 1, 2, (short) 4, 10), png);
            HSSFTextbox box = p.createTextbox(new HSSFClientAnchor(0, 0, 0, 0, (short) 5, 2, (short) 8, 6));
            box.setString(new HSSFRichTextString("Boxed note"));
            HSSFHyperlink link = wb.getCreationHelper().createHyperlink(HyperlinkType.URL);
            link.setAddress("https://example.invalid/");
            s.getRow(0).getCell(0).setHyperlink(link);
        });
        try (HostileImagePlugin plugin = HostileImagePlugin.register()) {
            Converted out = convert("drawing.xls", data);
            assertEquals(1, out.images(), "the PNG is drawn");
            assertTrue(out.all().contains("Boxed note"), out.all());
            plugin.assertNeverUsed();
        }
    }

    @Test
    void macrosAndObjectsAreNeverRunAndTheNetworkIsNeverTouched() throws Exception {
        try (NoNetwork net = NoNetwork.start()) {
            byte[] base = xls(wb -> {
                HSSFSheet s = wb.createSheet("Hostile");
                s.createRow(0).createCell(0).setCellValue("Hostile");
                for (String target : net.hostileTargets("book.xls")) {
                    HSSFCell c = s.createRow(s.getLastRowNum() + 1).createCell(0);
                    c.setCellValue("link");
                    HSSFHyperlink link = wb.getCreationHelper().createHyperlink(HyperlinkType.URL);
                    link.setAddress(target);
                    c.setHyperlink(link);
                }
            });
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (POIFSFileSystem fs = new POIFSFileSystem(new ByteArrayInputStream(base))) {
                DirectoryEntry vba = fs.getRoot().createDirectory("_VBA_PROJECT_CUR");
                vba.createDocument("PROJECT", new ByteArrayInputStream(("ID=\"x\"\r\nDocument=Sheet1/&H00000000\r\n"
                        + "HelpFile=\"" + net.uncPath("help.chm") + "\"").getBytes()));
                DirectoryEntry pool = fs.getRoot().createDirectory("ObjPool");
                pool.createDirectory("_1234").createDocument("\u0001Ole", new ByteArrayInputStream(new byte[20]));
                fs.writeFilesystem(out);
            }
            Converted c = convert("hostile.xls", out.toByteArray());
            assertTrue(c.all().contains("Hostile"), c.all());
            assertTrue(c.warnings().contains("macros (not run)"), c.warnings());
            assertTrue(c.warnings().contains("OLE objects"), c.warnings());
            net.assertNothingConnected();
        }
    }

    @Test
    void aMetafileThatWouldInflatePastTheLimitIsLeftOut() throws Exception {
        byte[] emf = new byte[PictureLimits.OVER];
        emf[0] = 1;
        emf[40] = ' ';
        emf[41] = 'E';
        emf[42] = 'M';
        emf[43] = 'F';
        byte[] data = xls(wb -> {
            HSSFSheet s = wb.createSheet("Bomb");
            s.createRow(0).createCell(0).setCellValue("Still here");
            int pic = wb.addPicture(emf, Workbook.PICTURE_TYPE_EMF);
            s.createDrawingPatriarch().createPicture(new HSSFClientAnchor(0, 0, 0, 0, (short) 1, 1, (short) 3, 5), pic);
        });
        assertTrue(data.length < 1 << 20, "the metafile is stored deflated: " + data.length);
        Converted out = convert("bomb.xls", data);
        assertTrue(out.all().contains("Still here"), out.all());
        assertEquals(0, out.images());
        assertTrue(out.warnings().contains("inflate past"), out.warnings());
        assertTrue(out.result().truncated());
    }

    @Test
    void theGuardCountsEveryCompressedMetafile() {
        byte[] small = deflate(new byte[1 << 20]);
        byte[] big = deflate(new byte[PictureLimits.OVER]);
        assertTrue(new BlipGuard().safe(blip(0xF01A, 0x3D40, small)));
        assertFalse(new BlipGuard().safe(blip(0xF01B, 0x2170, big)), "the second-UID form is found too");
        BlipGuard total = new BlipGuard();
        byte[] many = deflate(new byte[30 << 20]);
        boolean ok = true;
        for (int i = 0; i < 5 && ok; i++) {
            ok = total.safe(blip(0xF01A, 0x3D40, many));
        }
        assertFalse(ok, "the workbook-wide budget runs out");
        assertTrue(new BlipGuard().safe(new byte[] {1, 2, 3}));
        assertTrue(new BlipGuard().safe(null));
    }

    @Test
    void passwordProtectedAndOldWorkbooksAreRefusedPlainly() throws Exception {
        byte[] plain = xls(wb -> wb.createSheet("Secret").createRow(0).createCell(0).setCellValue("secret"));
        byte[] locked;
        try (HSSFWorkbook wb = new HSSFWorkbook(new ByteArrayInputStream(plain));
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Biff8EncryptionKey.setCurrentUserPassword("pass");
            try {
                wb.write(out);
            } finally {
                Biff8EncryptionKey.setCurrentUserPassword(null);
            }
            locked = out.toByteArray();
        }
        Path in = Fixtures.write(dir, "locked.xls", locked);
        IOException e = assertThrows(IOException.class, () -> OfficeToPdf.convert(in, dir.resolve("locked.pdf")));
        assertTrue(e.getMessage().contains("password"), e.getMessage());
        ByteArrayOutputStream old = new ByteArrayOutputStream();
        try (POIFSFileSystem fs = new POIFSFileSystem()) {
            fs.createDocument(new ByteArrayInputStream(new byte[] {9, 8, 0, 0, 0, 5, 0x10, 0}), "Book");
            fs.writeFilesystem(old);
        }
        Path book = Fixtures.write(dir, "old.xls", old.toByteArray());
        IOException o = assertThrows(IOException.class, () -> OfficeToPdf.convert(book, dir.resolve("old.pdf")));
        assertTrue(o.getMessage().contains("Excel 5.0/95"), o.getMessage());
        try (Stream<Path> left = Files.list(dir)) {
            assertTrue(left.noneMatch(p -> p.getFileName().toString().endsWith(".pdf")), "no partial output");
        }
    }

    @Test
    void anExcel97WorkbookInAStreamNamedBookStillConverts() throws Exception {
        byte[] data = xls(wb -> wb.createSheet("Named").createRow(0).createCell(0).setCellValue("Book stream text"));
        byte[] stream;
        try (POIFSFileSystem fs = new POIFSFileSystem(new ByteArrayInputStream(data))) {
            stream = fs.createDocumentInputStream("Workbook").readAllBytes();
        }
        ByteArrayOutputStream renamed = new ByteArrayOutputStream();
        try (POIFSFileSystem fs = new POIFSFileSystem()) {
            fs.createDocument(new ByteArrayInputStream(stream), "Book");
            fs.writeFilesystem(renamed);
        }
        assertTrue(convert("book.xls", renamed.toByteArray()).all().contains("Book stream text"));
    }

    @Test
    void aFixedSizeRecordWithTrailingBytesIsTrimmedNotFatal() throws Exception {
        byte[] data = xls(wb -> wb.createSheet("Long").createRow(0).createCell(0).setCellValue("Survives"));
        byte[] stream;
        try (POIFSFileSystem fs = new POIFSFileSystem(new ByteArrayInputStream(data))) {
            stream = fs.createDocumentInputStream("Workbook").readAllBytes();
        }
        ByteArrayOutputStream patched = new ByteArrayOutputStream();
        int at = 0;
        while (at + 4 <= stream.length) {
            int sid = stream[at] & 0xFF | (stream[at + 1] & 0xFF) << 8;
            int len = stream[at + 2] & 0xFF | (stream[at + 3] & 0xFF) << 8;
            if (sid == 0x10) {
                patched.write(new byte[] {0x10, 0, (byte) (len + 8), 0}, 0, 4);
                patched.write(stream, at + 4, len);
                patched.write(new byte[8], 0, 8);
            } else {
                patched.write(stream, at, 4 + len);
            }
            at += 4 + len;
        }
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        try (POIFSFileSystem fs = new POIFSFileSystem()) {
            fs.createDocument(new ByteArrayInputStream(patched.toByteArray()), "Workbook");
            fs.writeFilesystem(file);
        }
        assertTrue(convert("long.xls", file.toByteArray()).all().contains("Survives"));
    }

    @Test
    void theContentDecidesNotTheExtension() throws Exception {
        byte[] data = xls(wb -> wb.createSheet("One").createRow(0).createCell(0).setCellValue("From a stream"));
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        OfficeToPdf.Result r = OfficeToPdf.convert(new ByteArrayInputStream(data), OfficeToPdf.Format.XLSX, pdf,
                OfficeToPdf.Options.defaults());
        assertEquals(1, r.pages());
        Path file = Files.write(dir.resolve("stream.pdf"), pdf.toByteArray());
        assertTrue(read(r, file).all().contains("From a stream"));
        assertTrue(convert("renamed.xlsx", data).all().contains("From a stream"));
        assertTrue(convert("template.xlt", data).all().contains("From a stream"));
        assertEquals(OfficeToPdf.Format.XLSX, OfficeToPdf.Format.of(Path.of("a.XLS")));
        assertTrue(OfficeToPdf.memoryEstimate(Fixtures.write(dir, "size.xls", data)) > data.length);
        byte[] xlsx = Fixtures.xlsx(new String[][] {{"Real xlsx"}});
        assertTrue(convert("misnamed.xls", xlsx).all().contains("Real xlsx"));
    }

    @Test
    void aLineWithoutTextOrDashingIsDrawnSolid() throws Exception {
        byte[] data = xls(wb -> {
            HSSFSheet s = wb.createSheet("Lines");
            s.createRow(0).createCell(0).setCellValue("Lined");
            HSSFSimpleShape line = s.createDrawingPatriarch()
                    .createSimpleShape(new HSSFClientAnchor(0, 0, 0, 0, (short) 1, 2, (short) 6, 2));
            line.setShapeType(HSSFSimpleShape.OBJECT_TYPE_LINE);
            line.setLineStyleColor(255, 0, 0);
            line.setLineWidth(HSSFShape.LINEWIDTH_ONE_PT * 4);
            line.getOptRecord().removeEscherProperty(EscherPropertyTypes.LINESTYLE__LINEDASHING);
        });
        Path in = Fixtures.write(dir, "line.xls", data);
        Path out = dir.resolve("line.pdf");
        OfficeToPdf.Result result = OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        assertFalse(String.join(" ", result.warnings()).contains("could not be drawn"), result.warnings().toString());
        assertTrue(hasColour(out, Color.RED));
    }

    @Test
    void aPolygonIsDrawnFromItsPoints() throws Exception {
        byte[] data = xls(wb -> {
            HSSFSheet s = wb.createSheet("Poly");
            s.createRow(0).createCell(0).setCellValue("Shapes");
            org.apache.poi.hssf.usermodel.HSSFPolygon p = s.createDrawingPatriarch()
                    .createPolygon(new HSSFClientAnchor(0, 0, 0, 0, (short) 1, 2, (short) 6, 12));
            p.setPolygonDrawArea(100, 100);
            p.setPoints(new int[] {0, 100, 50, 0}, new int[] {100, 100, 0, 100});
            p.setFillColor(255, 0, 0);
            p.setNoFill(false);
        });
        Path in = Fixtures.write(dir, "polygon.xls", data);
        Path out = dir.resolve("polygon.pdf");
        OfficeToPdf.Result result = OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        assertFalse(String.join(" ", result.warnings()).contains("could not be drawn"), result.warnings().toString());
        assertTrue(hasColour(out, Color.RED));
    }

    @Test
    void aFreeformWithCurvesIsDrawnFromItsPath() throws Exception {
        String drawing = freeform(new int[][] {{0, 0}, {100, 0}, {100, 100}, {0, 100}},
                new int[] {0x4000, 0x2001, 0x6001, 0x8000});
        assertTrue(drawing != null && drawing.contains("<a:cubicBezTo>"), String.valueOf(drawing));
    }

    @Test
    void aFreeformKeepsThePathsAfterTheFirstEnd() throws Exception {
        String drawing = freeform(new int[][] {{0, 0}, {100, 0}, {0, 100}, {100, 100}},
                new int[] {0x4000, 0x0001, 0x8000, 0x4000, 0x0001, 0x8000});
        assertTrue(drawing != null && drawing.split("<a:path ", -1).length == 3, String.valueOf(drawing));
        assertTrue(drawing.contains("<a:pt x=\"100\" y=\"100\"/>"), drawing);
    }

    @Test
    void aFreeformPathMarkedNoFillIsNotFilled() throws Exception {
        String drawing = freeform(new int[][] {{0, 0}, {100, 0}, {100, 100}, {0, 100}},
                new int[] {0x4000, 0x2001, 0x6001, 0xAA00, 0x8000});
        assertTrue(drawing != null && drawing.contains("fill=\"none\""), String.valueOf(drawing));
    }

    @Test
    void aFreeformWithAnArcEscapeIsNotDrawnWithoutItsArc() throws Exception {
        String drawing = freeform(new int[][] {{0, 0}, {0, 0}, {100, 100}, {0, 50}, {100, 50}},
                new int[] {0x4000, 0xA304, 0x8000});
        assertTrue(drawing == null || !drawing.contains("custGeom"), String.valueOf(drawing));
    }

    @Test
    void aFreeformWithoutSegmentsFollowsItsShapePath() throws Exception {
        int[][] pts = {{0, 0}, {100, 0}, {100, 100}, {0, 100}};
        String curves = freeform(pts, null, false, 2);
        assertTrue(curves != null && curves.contains("<a:cubicBezTo>") && !curves.contains("<a:close/>"),
                String.valueOf(curves));
        String lines = freeform(new int[][] {{0, 0}, {100, 0}, {100, 100}}, null, false, 0);
        assertTrue(lines != null && lines.contains("<a:pt x=\"100\" y=\"100\"/>") && !lines.contains("cubicBezTo"),
                String.valueOf(lines));
        String complex = freeform(new int[][] {{0, 0}, {100, 0}, {100, 100}}, null, false, 4);
        assertTrue(complex != null && complex.contains("<a:pt x=\"100\" y=\"100\"/>"), String.valueOf(complex));
    }

    @Test
    void aFreeformWithAGuideReferenceInItsVerticesIsNotDrawn() throws Exception {
        String drawing = freeform(new int[][] {{0, 0}, {Integer.MIN_VALUE, 0}, {100, 100}},
                new int[] {0x4000, 0x0002, 0x8000}, true, -1);
        assertTrue(drawing == null || !drawing.contains("custGeom"), String.valueOf(drawing));
    }

    private String freeform(int[][] pts, int[] codes) throws Exception {
        return freeform(pts, codes, false, -1);
    }

    @Test
    void aFreeformWithAnEmptySegmentArrayFollowsItsShapePath() throws Exception {
        String lines = freeform(new int[][] {{0, 0}, {100, 0}, {100, 100}}, new int[0], false, 0);
        assertTrue(lines != null && lines.contains("<a:pt x=\"100\" y=\"100\"/>"), String.valueOf(lines));
    }

    @Test
    void anOpenFreeformDrawsItsArrowhead() throws Exception {
        int[][] pts = {{0, 0}, {100, 50}, {0, 100}};
        int extra = ink(freeformPage("arrow1", pts, null, 0, 1)) - ink(freeformPage("arrow0", pts, null, 0, 0));
        assertTrue(extra > 15, "the arrowhead adds ink: " + extra);
    }

    @Test
    void aCurveWhoseControlsSitOnItsEndsStillGetsBothArrowheads() throws Exception {
        int[][] pts = {{0, 0}, {0, 0}, {100, 100}, {100, 100}};
        int[] codes = {0x4000, 0x2001, 0x8000};
        int extra = ink(freeformPage("curve3", pts, codes, -1, 3)) - ink(freeformPage("curve0", pts, codes, -1, 0));
        assertTrue(extra > 30, "both arrowheads add ink: " + extra);
    }

    @Test
    void aTrailingMoveDoesNotMoveTheTailArrowhead() throws Exception {
        java.awt.image.BufferedImage trailing = freeformPage("trailing", new int[][] {{0, 0}, {100, 0}, {100, 100}},
                new int[] {0x4000, 0x0001, 0x4000, 0x8000}, -1, 1);
        java.awt.image.BufferedImage plain = freeformPage("plain", new int[][] {{0, 0}, {100, 0}},
                new int[] {0x4000, 0x0001, 0x8000}, -1, 1);
        assertEquals(ink(plain), ink(trailing));
    }

    @Test
    void aZeroLengthFirstPathDoesNotAimItsHeadAtTheNextPath() throws Exception {
        int[][] pts = {{0, 0}, {0, 0}, {50, 50}, {100, 50}};
        int[] codes = {0x4000, 0x0001, 0x4000, 0x0001, 0x8000};
        assertEquals(ink(freeformPage("nohead", pts, codes, -1, 0)), ink(freeformPage("head", pts, codes, -1, 2)));
    }

    private java.awt.image.BufferedImage freeformPage(String name, int[][] pts, int[] codes, int shapePath, int arrows)
            throws Exception {
        Path in = Fixtures.write(dir, name + ".xls", freeformXls(pts, codes, false, shapePath, arrows));
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            return new PDFRenderer(doc).renderImage(0, 4f);
        }
    }

    private static int ink(java.awt.image.BufferedImage img) {
        int dark = 0;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                int rgb = img.getRGB(x, y);
                dark += (rgb & 0xFF) < 80 && (rgb >> 16 & 0xFF) < 80 ? 1 : 0;
            }
        }
        return dark;
    }

    private String freeform(int[][] pts, int[] codes, boolean wide, int shapePath) throws Exception {
        return parts(freeformXls(pts, codes, wide, shapePath, 0)).get("xl/drawings/drawing1.xml");
    }

    private byte[] freeformXls(int[][] pts, int[] codes, boolean wide, int shapePath, int arrows)
            throws Exception {
        return xls(wb -> {
            HSSFSheet s = wb.createSheet("Free");
            s.createRow(0).createCell(0).setCellValue("Scribble");
            HSSFSimpleShape shape = s.createDrawingPatriarch()
                    .createSimpleShape(new HSSFClientAnchor(0, 0, 0, 0, (short) 1, 2, (short) 6, 12));
            shape.setShapeType(0);
            shape.setFillColor(255, 0, 0);
            shape.setNoFill(false);
            org.apache.poi.ddf.EscherOptRecord opt = shape.getOptRecord();
            org.apache.poi.ddf.EscherArrayProperty vertices = new org.apache.poi.ddf.EscherArrayProperty(
                    org.apache.poi.ddf.EscherPropertyTypes.GEOMETRY__VERTICES, false, 0);
            vertices.setNumberOfElementsInArray(pts.length);
            vertices.setNumberOfElementsInMemory(pts.length);
            vertices.setSizeOfElements(wide ? 8 : 4);
            for (int i = 0; i < pts.length; i++) {
                byte[] e = new byte[wide ? 8 : 4];
                if (wide) {
                    LittleEndian.putInt(e, 0, pts[i][0]);
                    LittleEndian.putInt(e, 4, pts[i][1]);
                } else {
                    LittleEndian.putShort(e, 0, (short) pts[i][0]);
                    LittleEndian.putShort(e, 2, (short) pts[i][1]);
                }
                vertices.setElement(i, e);
            }
            opt.addEscherProperty(vertices);
            if (codes != null) {
                org.apache.poi.ddf.EscherArrayProperty segments = new org.apache.poi.ddf.EscherArrayProperty(
                        org.apache.poi.ddf.EscherPropertyTypes.GEOMETRY__SEGMENTINFO, false, 0);
                segments.setNumberOfElementsInArray(codes.length);
                segments.setNumberOfElementsInMemory(codes.length);
                segments.setSizeOfElements(2);
                for (int i = 0; i < codes.length; i++) {
                    byte[] e = new byte[2];
                    LittleEndian.putUShort(e, 0, codes[i]);
                    segments.setElement(i, e);
                }
                opt.addEscherProperty(segments);
            }
            if (shapePath >= 0) {
                opt.setEscherProperty(new org.apache.poi.ddf.EscherSimpleProperty(
                        org.apache.poi.ddf.EscherPropertyTypes.GEOMETRY__SHAPEPATH, shapePath));
            }
            opt.addEscherProperty(new org.apache.poi.ddf.EscherSimpleProperty(
                    org.apache.poi.ddf.EscherPropertyTypes.GEOMETRY__RIGHT, 100));
            opt.addEscherProperty(new org.apache.poi.ddf.EscherSimpleProperty(
                    org.apache.poi.ddf.EscherPropertyTypes.GEOMETRY__BOTTOM, 100));
            if ((arrows & 1) != 0) {
                opt.setEscherProperty(new org.apache.poi.ddf.EscherSimpleProperty(
                        org.apache.poi.ddf.EscherPropertyTypes.LINESTYLE__LINEENDARROWHEAD, 1));
            }
            if ((arrows & 2) != 0) {
                opt.setEscherProperty(new org.apache.poi.ddf.EscherSimpleProperty(
                        org.apache.poi.ddf.EscherPropertyTypes.LINESTYLE__LINESTARTARROWHEAD, 1));
            }
            shape.setNoFill(true);
        });
    }

    @Test
    void conditionalFormatsComparingWithConstantsAreApplied() throws Exception {
        byte[] data = xls(wb -> {
            HSSFSheet s = wb.createSheet("Scores");
            for (int i = 0; i < 6; i++) {
                s.createRow(i).createCell(0).setCellValue(i * 10);
            }
            HSSFSheetConditionalFormatting cf = s.getSheetConditionalFormatting();
            HSSFConditionalFormattingRule high = cf.createConditionalFormattingRule(ComparisonOperator.GE, "40");
            high.createPatternFormatting().setFillBackgroundColor(HSSFColor.HSSFColorPredefined.RED.getIndex());
            HSSFConditionalFormattingRule mid = cf.createConditionalFormattingRule(ComparisonOperator.BETWEEN, "10",
                    "20");
            mid.createPatternFormatting().setFillBackgroundColor(HSSFColor.HSSFColorPredefined.BLUE.getIndex());
            HSSFConditionalFormattingRule byFormula = cf.createConditionalFormattingRule("$A$1>0");
            byFormula.createPatternFormatting().setFillBackgroundColor(HSSFColor.HSSFColorPredefined.GREEN.getIndex());
            cf.addConditionalFormatting(new CellRangeAddress[] {CellRangeAddress.valueOf("A1:A6")}, high, mid);
            cf.addConditionalFormatting(new CellRangeAddress[] {CellRangeAddress.valueOf("A1:A6")}, byFormula);
        });
        Path in = Fixtures.write(dir, "cf.xls", data);
        Path out = dir.resolve("cf.pdf");
        OfficeToPdf.Result result = OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        assertTrue(hasColour(out, Color.RED), "40 and 50 are filled");
        assertTrue(hasColour(out, Color.BLUE), "10 and 20 are filled");
        assertFalse(hasColour(out, Color.GREEN), "a formula rule is never evaluated");
        assertTrue(String.join(" ", result.warnings()).contains("conditional formatting"), result.warnings().toString());
    }

    @Test
    void drawingFillAndLineOpacityIsPreserved() throws Exception {
        for (boolean line : new boolean[] {false, true}) {
            for (int opacity : new int[] {0, 32768, 65536}) {
                byte[] data = xls(wb -> {
                    HSSFSheet sheet = wb.createSheet("Opacity");
                    sheet.createRow(0).createCell(0).setCellValue("Transparent shape");
                    HSSFSimpleShape box = sheet.createDrawingPatriarch().createSimpleShape(
                            new HSSFClientAnchor(0, 0, 0, 0, (short) 1, 2, (short) 5, 8));
                    box.setShapeType(HSSFSimpleShape.OBJECT_TYPE_RECTANGLE);
                    box.setFillColor(255, 0, 0);
                    box.setNoFill(line);
                    box.setLineStyle(line ? HSSFShape.LINESTYLE_SOLID : HSSFShape.LINESTYLE_NONE);
                    box.setLineStyleColor(255, 0, 0);
                    box.setLineWidth(HSSFShape.LINEWIDTH_ONE_PT * 6);
                    box.getOptRecord().setEscherProperty(new EscherSimpleProperty(
                            line ? EscherPropertyTypes.LINESTYLE__OPACITY : EscherPropertyTypes.FILL__FILLOPACITY,
                            opacity));
                });
                String name = "opacity-" + line + "-" + opacity + ".xls";
                Converted result = convert(name, data);
                assertTrue(result.all().contains("Transparent shape"));
                Path pdf = dir.resolve(name + ".pdf");
                assertEquals(opacity == 65536, hasColour(pdf, Color.RED), "opaque red at " + opacity);
                if (opacity == 32768) {
                    assertTrue(hasColour(pdf, new Color(255, 127, 127)), "half-transparent shape blends with white");
                }
            }
        }
    }

    @Test
    void hiddenAndUnprintedShapesAreLeftOff() throws Exception {
        int[][] shapes = {{255, 0, 0, 0x20002}, {0, 255, 0, 0x10000}, {0, 0, 255, 0x30001}};
        byte[] data = xls(wb -> {
            HSSFSheet s = wb.createSheet("Shapes");
            s.createRow(0).createCell(0).setCellValue("Shaped");
            HSSFPatriarch p = s.createDrawingPatriarch();
            for (int i = 0; i < shapes.length; i++) {
                HSSFSimpleShape box = p.createSimpleShape(new HSSFClientAnchor(0, 0, 0, 0, (short) 1, 2 + 4 * i,
                        (short) 4, 5 + 4 * i));
                box.setShapeType(HSSFSimpleShape.OBJECT_TYPE_RECTANGLE);
                box.setFillColor(shapes[i][0], shapes[i][1], shapes[i][2]);
                box.getOptRecord().setEscherProperty(new EscherSimpleProperty(EscherPropertyTypes.GROUPSHAPE__FLAGS,
                        shapes[i][3]));
            }
        });
        Path in = Fixtures.write(dir, "hidden.xls", data);
        Path out = dir.resolve("hidden.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        assertFalse(hasColour(out, Color.RED), "a hidden shape is not drawn");
        assertFalse(hasColour(out, Color.GREEN), "a shape set not to print is not drawn");
        assertTrue(hasColour(out, Color.BLUE), "a printed shape is drawn");
    }

    @Test
    void macintoshPictPicturesAreDrawn() throws Exception {
        byte[] pict = {0, 0, 0, 0, 0, 0, 0, 40, 0, 40, 0, 0x11, 0x02, (byte) 0xFF, 0x0C, 0x00, (byte) 0xFF,
            (byte) 0xFF, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x00, 0x1A, (byte) 0xFF,
            (byte) 0xFF, 0, 0, 0, 0, 0x00, 0x31, 0, 0, 0, 0, 0, 40, 0, 40, 0x00, (byte) 0xFF};
        byte[] data = xls(wb -> {
            HSSFSheet s = wb.createSheet("Mac");
            s.createRow(0).createCell(0).setCellValue("Picture");
            int index = wb.addPicture(pict, Workbook.PICTURE_TYPE_EMF);
            EscherBSERecord bse = wb.getInternalWorkbook().getBSERecord(index);
            bse.setBlipTypeWin32((byte) 4);
            bse.setBlipTypeMacOS((byte) 4);
            bse.getBlipRecord().setRecordId((short) 0xF01C);
            bse.getBlipRecord().setOptions((short) 0x5420);
            s.createDrawingPatriarch().createPicture(new HSSFClientAnchor(0, 0, 0, 0, (short) 1, 2, (short) 4, 10),
                    index);
        });
        Path in = Fixtures.write(dir, "pict.xls", data);
        Path out = dir.resolve("pict.pdf");
        OfficeToPdf.Result result = OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        assertFalse(String.join(" ", result.warnings()).contains("PICT"), result.warnings().toString());
        assertTrue(hasColour(out, Color.RED), "the PICT rectangle is painted");
    }

    @Test
    void checkBoxesAndOptionButtonsPrintWithTheirLabels() throws Exception {
        byte[] data = xls(wb -> {
            HSSFSheet s = wb.createSheet("Form");
            s.createRow(0).createCell(0).setCellValue("Form");
            HSSFPatriarch p = s.createDrawingPatriarch();
            String[] labels = {"Tick me", "Pick me"};
            for (int i = 0; i < labels.length; i++) {
                HSSFSimpleShape box = p.createSimpleShape(new HSSFClientAnchor(0, 0, 0, 0, (short) 1, 2 + 3 * i,
                        (short) 5, 3 + 3 * i));
                box.setShapeType(HSSFSimpleShape.OBJECT_TYPE_RECTANGLE);
                box.setString(new HSSFRichTextString(labels[i]));
            }
        });
        byte[] stream;
        try (POIFSFileSystem fs = new POIFSFileSystem(new ByteArrayInputStream(data))) {
            stream = fs.createDocumentInputStream("Workbook").readAllBytes();
        }
        ByteArrayOutputStream patched = new ByteArrayOutputStream();
        int objects = 0;
        int at = 0;
        while (at + 4 <= stream.length) {
            int sid = stream[at] & 0xFF | (stream[at + 1] & 0xFF) << 8;
            int len = stream[at + 2] & 0xFF | (stream[at + 3] & 0xFF) << 8;
            byte[] body = Arrays.copyOfRange(stream, at + 4, at + 4 + len);
            if (sid == 0xEC) {
                for (int k = 0; k + 3 < body.length; k++) {
                    if (body[k] == 0x12 && body[k + 1] == 0 && body[k + 2] == 0x0A && body[k + 3] == (byte) 0xF0) {
                        body[k] = (byte) 0x92;
                        body[k + 1] = 0x0C;
                    }
                }
            }
            if (sid == 0x5D) {
                body[4] = (byte) (objects++ == 0 ? 0x0B : 0x0C);
                byte[] cbls = {0x0A, 0, 0x0C, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
                byte[] grown = new byte[body.length + cbls.length];
                System.arraycopy(body, 0, grown, 0, body.length - 4);
                System.arraycopy(cbls, 0, grown, body.length - 4, cbls.length);
                body = grown;
            }
            patched.write(new byte[] {(byte) sid, (byte) (sid >> 8), (byte) body.length, (byte) (body.length >> 8)},
                    0, 4);
            patched.write(body, 0, body.length);
            at += 4 + len;
        }
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        try (POIFSFileSystem fs = new POIFSFileSystem()) {
            fs.createDocument(new ByteArrayInputStream(patched.toByteArray()), "Workbook");
            fs.writeFilesystem(file);
        }
        assertEquals(2, objects);
        String text = convert("form.xls", file.toByteArray()).all();
        assertTrue(text.contains("Tick me") && text.contains("Pick me"), text);
    }

    @Test
    void bracesArrowsAndFlowChartShapesAreDrawn() throws Exception {
        byte[] data = xls(wb -> {
            HSSFSheet s = wb.createSheet("Shapes");
            s.createRow(0).createCell(0).setCellValue("Shaped");
            HSSFPatriarch p = s.createDrawingPatriarch();
            int[] types = {87, 66, 110};
            for (int i = 0; i < types.length; i++) {
                HSSFSimpleShape shape = p.createSimpleShape(new HSSFClientAnchor(0, 0, 0, 0, (short) (1 + 3 * i), 2,
                        (short) (3 + 3 * i), 8));
                shape.setShapeType(types[i]);
                shape.setLineStyleColor(255, 0, 0);
                shape.setNoFill(true);
            }
        });
        Path in = Fixtures.write(dir, "presets.xls", data);
        Path out = dir.resolve("presets.pdf");
        OfficeToPdf.Result result = OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        assertFalse(String.join(" ", result.warnings()).contains("could not be drawn"), result.warnings().toString());
        assertTrue(hasColour(out, Color.RED));
    }

    @Test
    void colourScalesAreDrawn() throws Exception {
        byte[] data = xls(wb -> {
            HSSFSheet s = wb.createSheet("Scales");
            for (int i = 0; i < 6; i++) {
                s.createRow(i).createCell(0).setCellValue(i);
            }
            HSSFSheetConditionalFormatting cf = s.getSheetConditionalFormatting();
            HSSFConditionalFormattingRule scale = cf.createConditionalFormattingColorScaleRule();
            ColorScaleFormatting cs = scale.getColorScaleFormatting();
            cs.setNumControlPoints(2);
            cs.getThresholds()[0].setRangeType(ConditionalFormattingThreshold.RangeType.MIN);
            cs.getThresholds()[1].setRangeType(ConditionalFormattingThreshold.RangeType.MAX);
            ((ExtendedColor) cs.getColors()[0]).setRGB(new byte[] {(byte) 255, 0, 0});
            ((ExtendedColor) cs.getColors()[1]).setRGB(new byte[] {0, 0, (byte) 255});
            cf.addConditionalFormatting(new CellRangeAddress[] {CellRangeAddress.valueOf("A1:A6")}, scale);
        });
        Path in = Fixtures.write(dir, "scales.xls", data);
        Path out = dir.resolve("scales.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        assertTrue(hasColour(out, Color.RED), "the lowest value takes the first colour");
        assertTrue(hasColour(out, Color.BLUE), "the highest value takes the last colour");
    }

    @Test
    void aColourScaleWithAFormulaThresholdIsReportedAsLeftOut() throws Exception {
        byte[] data = xls(wb -> {
            HSSFSheet s = wb.createSheet("Scales");
            for (int i = 0; i < 6; i++) {
                s.createRow(i).createCell(0).setCellValue(i);
            }
            HSSFSheetConditionalFormatting cf = s.getSheetConditionalFormatting();
            HSSFConditionalFormattingRule scale = cf.createConditionalFormattingColorScaleRule();
            ColorScaleFormatting cs = scale.getColorScaleFormatting();
            cs.setNumControlPoints(2);
            cs.getThresholds()[0].setRangeType(ConditionalFormattingThreshold.RangeType.MIN);
            cs.getThresholds()[1].setRangeType(ConditionalFormattingThreshold.RangeType.FORMULA);
            cs.getThresholds()[1].setFormula("$A$6*2");
            ((ExtendedColor) cs.getColors()[0]).setRGB(new byte[] {(byte) 255, 0, 0});
            ((ExtendedColor) cs.getColors()[1]).setRGB(new byte[] {0, 0, (byte) 255});
            cf.addConditionalFormatting(new CellRangeAddress[] {CellRangeAddress.valueOf("A1:A6")}, scale);
        });
        Converted out = convert("formula-scale.xls", data);
        assertTrue(out.result().truncated(), out.warnings());
        assertTrue(out.warnings().contains("conditional formatting"), out.warnings());
    }

    @Test
    void themeColoursOfExcel2007CellFormatsAreUsed() throws Exception {
        byte[] data = xls(wb -> {
            HSSFSheet s = wb.createSheet("Themed");
            HSSFCellStyle st = wb.createCellStyle();
            st.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            st.setFillForegroundColor(HSSFColor.HSSFColorPredefined.BLUE.getIndex());
            HSSFCell c = s.createRow(1).createCell(1);
            c.setCellValue("Accent");
            c.setCellStyle(st);
            byte[] ext = new byte[40];
            ext[0] = 0x7D;
            ext[1] = 0x08;
            ext[14] = (byte) st.getIndex();
            ext[18] = 1;
            ext[20] = 4;
            ext[22] = 20;
            ext[24] = 3;
            ext[28] = 4;
            List<org.apache.poi.hssf.record.Record> records = wb.getInternalWorkbook().getRecords();
            records.add(records.size() - 1, new UnknownRecord(0x087D, ext));
        });
        Path in = Fixtures.write(dir, "themed.xls", data);
        Path out = dir.resolve("themed.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        assertTrue(hasColour(out, new Color(0x4F81BD)), "accent 1 of the Office 2007 theme");
        assertFalse(hasColour(out, Color.BLUE), "not the palette approximation");
    }

    @Test
    void diagonalBordersCarryOver() throws Exception {
        byte[] data = xls(wb -> {
            HSSFSheet s = wb.createSheet("Diag");
            s.setColumnWidth(0, 40 * 256);
            HSSFRow row = s.createRow(0);
            row.setHeightInPoints(60);
            HSSFCellStyle both = wb.createCellStyle();
            var xfBoth = wb.getInternalWorkbook().getExFormatAt(both.getIndex());
            xfBoth.setDiag((short) 3);
            xfBoth.setAdtlDiag(HSSFColor.HSSFColorPredefined.RED.getIndex());
            xfBoth.setAdtlDiagLineStyle((short) 5);
            HSSFCellStyle down = wb.createCellStyle();
            var xfDown = wb.getInternalWorkbook().getExFormatAt(down.getIndex());
            xfDown.setDiag((short) 1);
            xfDown.setAdtlDiag(HSSFColor.HSSFColorPredefined.BLUE.getIndex());
            xfDown.setAdtlDiagLineStyle((short) 5);
            HSSFCell crossed = row.createCell(0);
            crossed.setCellValue("Crossed");
            crossed.setCellStyle(both);
            HSSFCell sloped = s.createRow(1).createCell(0);
            sloped.setCellValue("Sloped");
            sloped.setCellStyle(down);
        });
        String styles = parts(data).get("xl/styles.xml");
        assertTrue(styles.contains("<border diagonalDown=\"1\" diagonalUp=\"1\"><left/><right/><top/><bottom/>"
                + "<diagonal style=\"thick\"><color indexed=\"10\"/></diagonal></border>"), styles);
        assertTrue(styles.contains("<border diagonalDown=\"1\"><left/><right/><top/><bottom/>"
                + "<diagonal style=\"thick\"><color indexed=\"12\"/></diagonal></border>"), styles);
        Path in = Fixtures.write(dir, "diag.xls", data);
        Path out = dir.resolve("diag.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        assertTrue(hasColour(out, Color.RED), "both diagonals are drawn");
        assertTrue(hasColour(out, Color.BLUE), "the downward diagonal is drawn");
    }

    @Test
    void anAutoShapeKeepsItsOutlineAndCentresItsText() throws Exception {
        byte[] data = xls(wb -> {
            HSSFSheet s = wb.createSheet("Shapes");
            s.createRow(0).createCell(0).setCellValue("Shaped");
            HSSFSimpleShape box = s.createDrawingPatriarch()
                    .createSimpleShape(new HSSFClientAnchor(0, 0, 0, 0, (short) 1, 2, (short) 7, 12));
            box.setShapeType(HSSFSimpleShape.OBJECT_TYPE_RECTANGLE);
            box.setLineStyleColor(255, 0, 0);
            box.setLineWidth(HSSFShape.LINEWIDTH_ONE_PT * 2);
            box.setNoFill(true);
            box.getOptRecord().removeEscherProperty(EscherPropertyTypes.LINESTYLE__LINEDASHING);
            box.setString(new HSSFRichTextString("Mid"));
        });
        Path in = Fixtures.write(dir, "shape.xls", data);
        Path out = dir.resolve("shape.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            BufferedImage img = new PDFRenderer(doc).renderImage(0, 1f);
            int[] red = bounds(img, rgb -> rgb == 0xFF0000);
            assertTrue(red[2] > red[0], "the outline is drawn");
            int[] text = bounds(img, rgb -> (rgb >> 16 & 0xFF) < 80 && (rgb >> 8 & 0xFF) < 80 && (rgb & 0xFF) < 80
                    && rgb != 0xFF0000, red);
            double boxMid = (red[0] + red[2]) / 2.0;
            double textMid = (text[0] + text[2]) / 2.0;
            assertTrue(Math.abs(boxMid - textMid) < 6, boxMid + " vs " + textMid);
            assertTrue(Math.abs((red[1] + red[3]) / 2.0 - (text[1] + text[3]) / 2.0) < 6, "centred vertically");
        }
    }

    private static int[] bounds(BufferedImage img, java.util.function.IntPredicate match) {
        return bounds(img, match, new int[] {0, 0, img.getWidth() - 1, img.getHeight() - 1});
    }

    private static int[] bounds(BufferedImage img, java.util.function.IntPredicate match, int[] within) {
        int[] b = {Integer.MAX_VALUE, Integer.MAX_VALUE, -1, -1};
        for (int y = within[1] + 3; y <= within[3] - 3; y++) {
            for (int x = within[0] + 3; x <= within[2] - 3; x++) {
                if (match.test(img.getRGB(x, y) & 0xFFFFFF)) {
                    b[0] = Math.min(b[0], x);
                    b[1] = Math.min(b[1], y);
                    b[2] = Math.max(b[2], x);
                    b[3] = Math.max(b[3], y);
                }
            }
        }
        return b;
    }

    @Test
    void aSidewaysShapeInAGroupKeepsTheBoxItsAnchorShows() throws Exception {
        byte[] data = xls(wb -> {
            HSSFSheet s = wb.createSheet("Group");
            s.createRow(0).createCell(0).setCellValue("Grouped");
            HSSFShapeGroup g = s.createDrawingPatriarch()
                    .createGroup(new HSSFClientAnchor(0, 0, 0, 0, (short) 1, 2, (short) 9, 12));
            g.setCoordinates(0, 0, 1000, 1000);
            HSSFSimpleShape line = g.createShape(new HSSFChildAnchor(0, 500, 1000, 500));
            line.setShapeType(HSSFSimpleShape.OBJECT_TYPE_LINE);
            line.setLineStyleColor(255, 0, 0);
            line.setLineWidth(HSSFShape.LINEWIDTH_ONE_PT * 4);
            line.setRotationDegree((short) -90);
        });
        Path in = Fixtures.write(dir, "group.xls", data);
        Path out = dir.resolve("group.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            BufferedImage img = new PDFRenderer(doc).renderImage(0, 1f);
            int left = Integer.MAX_VALUE;
            int right = -1;
            int top = Integer.MAX_VALUE;
            int bottom = -1;
            for (int y = 0; y < img.getHeight(); y++) {
                for (int x = 0; x < img.getWidth(); x++) {
                    if ((img.getRGB(x, y) & 0xFFFFFF) == 0xFF0000) {
                        left = Math.min(left, x);
                        right = Math.max(right, x);
                        top = Math.min(top, y);
                        bottom = Math.max(bottom, y);
                    }
                }
            }
            assertTrue(right - left > 4 * (bottom - top), left + "," + top + " " + right + "," + bottom);
        }
    }

    @Test
    void aSidewaysTopLevelShapeKeepsTheBoxItsAnchorShows() throws Exception {
        byte[] data = xls(wb -> {
            HSSFSheet s = wb.createSheet("Line");
            s.createRow(0).createCell(0).setCellValue("Turned");
            HSSFSimpleShape line = s.createDrawingPatriarch()
                    .createSimpleShape(new HSSFClientAnchor(0, 0, 0, 0, (short) 1, 6, (short) 9, 7));
            line.setShapeType(HSSFSimpleShape.OBJECT_TYPE_LINE);
            line.setLineStyleColor(255, 0, 0);
            line.setLineWidth(HSSFShape.LINEWIDTH_ONE_PT * 4);
            line.setRotationDegree((short) 90);
        });
        Path in = Fixtures.write(dir, "turned.xls", data);
        Path out = dir.resolve("turned.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            int[] b = bounds(new PDFRenderer(doc).renderImage(0, 1f), rgb -> rgb == 0xFF0000);
            assertTrue(b[2] - b[0] > 4 * (b[3] - b[1]), b[0] + "," + b[1] + " " + b[2] + "," + b[3]);
        }
    }

    @Test
    void aSidewaysShapeCentredOnTheNextPageStillPrintsItsPartOnThisOne() throws Exception {
        byte[] data = xls(wb -> {
            HSSFSheet s = wb.createSheet("Wide");
            HSSFRow r = s.createRow(0);
            r.createCell(0).setCellValue("Start");
            r.createCell(39).setCellValue("End");
            HSSFSimpleShape line = s.createDrawingPatriarch()
                    .createSimpleShape(new HSSFClientAnchor(0, 0, 0, 0, (short) 1, 6, (short) 39, 7));
            line.setShapeType(HSSFSimpleShape.OBJECT_TYPE_LINE);
            line.setLineStyleColor(255, 0, 0);
            line.setLineWidth(HSSFShape.LINEWIDTH_ONE_PT * 4);
            line.setRotationDegree((short) 90);
        });
        Path in = Fixtures.write(dir, "wide.xls", data);
        Path out = dir.resolve("wide.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertTrue(doc.getNumberOfPages() > 2, "pages " + doc.getNumberOfPages());
            int[] b = bounds(new PDFRenderer(doc).renderImage(0, 1f), rgb -> rgb == 0xFF0000);
            assertTrue(b[2] > b[0], "the first page shows the start of the line");
        }
    }

    @Test
    void theStandardWidthRecordSetsTheDefaultColumnWidth() throws Exception {
        Consumer<HSSFWorkbook> sheet = wb -> {
            HSSFRow r = wb.createSheet("Wide").createRow(0);
            r.createCell(0).setCellValue("Aye");
            r.createCell(5).setCellValue("Eff");
        };
        assertEquals(1, convert("plain.xls", xls(sheet)).pages().size());
        byte[] wide = xls(wb -> {
            sheet.accept(wb);
            List<RecordBase> records = wb.getSheetAt(0).getSheet().getRecords();
            for (int i = 0; i < records.size(); i++) {
                if (records.get(i) instanceof DefaultColWidthRecord) {
                    records.add(i + 1, new UnknownRecord(UnknownRecord.STANDARDWIDTH_0099, new byte[] {0, 20}));
                    break;
                }
            }
        });
        Converted out = convert("wide.xls", wide);
        assertEquals(2, out.pages().size());
        assertTrue(out.pages().get(1).contains("Eff"), out.all());
    }

    @Test
    void onlyAWorkbookLibreOfficeWroteIsMarkedAsCalcs() throws Exception {
        Consumer<HSSFWorkbook> sheet = wb -> {
            HSSFFont bold = wb.createFont();
            bold.setBold(true);
            bold.setFontHeightInPoints((short) 14);
            HSSFCellStyle title = wb.createCellStyle();
            title.setFont(bold);
            HSSFSheet s = wb.createSheet("Ledger");
            HSSFRow r = s.createRow(0);
            r.setHeightInPoints(17.35f);
            s.getSheet().getRow(0).setBadFontHeight(false);
            HSSFCell c = r.createCell(0);
            c.setCellValue("General");
            c.setCellStyle(title);
            HSSFRow fixed = s.createRow(1);
            fixed.setHeightInPoints(30);
            fixed.createCell(0).setCellValue("Tall");
        };
        Map<String, String> excel = parts(xls(sheet));
        assertTrue(excel.get("xl/workbook.xml").contains("appName=\"xl\""));
        assertTrue(excel.get("xl/worksheets/sheet1.xml").contains("<row r=\"1\" ht=\""),
                excel.get("xl/worksheets/sheet1.xml"));
        Map<String, String> unknown = parts(xls(wb -> {
            sheet.accept(wb);
            bof(wb).setHistoryBitMask(0);
        }));
        assertTrue(unknown.get("xl/workbook.xml").contains("appName=\"xl\""));
        Map<String, String> calc = parts(xls(wb -> {
            sheet.accept(wb);
            BOFRecord bof = bof(wb);
            bof.setBuild(0x0DBB);
            bof.setBuildYear(1996);
            bof.setHistoryBitMask(0);
            bof.setRequiredVersion(6);
        }));
        String rows = calc.get("xl/worksheets/sheet1.xml");
        assertTrue(calc.get("xl/workbook.xml").contains("appName=\"Calc\""));
        assertTrue(rows.contains("<row r=\"1\" ht=\"17.35"), rows);
        assertTrue(rows.contains("<row r=\"2\" ht=\"30\" customHeight=\"1\""), rows);
    }

    private static BOFRecord bof(HSSFWorkbook wb) {
        for (Record rec : wb.getInternalWorkbook().getRecords()) {
            if (rec instanceof BOFRecord bof) {
                return bof;
            }
        }
        throw new AssertionError("no BOF");
    }

    private static Map<String, String> parts(byte[] xls) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (POIFSFileSystem fs = new POIFSFileSystem(new ByteArrayInputStream(xls))) {
            XlsPackage.write(fs.getRoot(), out);
        }
        Map<String, String> parts = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                parts.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return parts;
    }

    @Test
    void anEmptyWorkbookGivesOneBlankPage() throws Exception {
        Converted out = convert("empty.xls", xls(wb -> wb.createSheet("Empty")));
        assertEquals(1, out.pages().size());
    }

    private static boolean hasColour(Path pdf, Color c) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            BufferedImage img = new PDFRenderer(doc).renderImage(0, 1f);
            for (int y = 0; y < img.getHeight(); y++) {
                for (int x = 0; x < img.getWidth(); x++) {
                    if ((img.getRGB(x, y) & 0xFFFFFF) == (c.getRGB() & 0xFFFFFF)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    private static byte[] deflate(byte[] raw) {
        Deflater d = new Deflater(Deflater.BEST_COMPRESSION);
        d.setInput(raw);
        d.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1 << 16];
        while (!d.finished()) {
            out.write(buf, 0, d.deflate(buf));
        }
        d.end();
        return out.toByteArray();
    }

    private static byte[] blip(int type, int options, byte[] deflated) {
        boolean second = (options ^ (type == 0xF01A ? 0x3D40 : type == 0xF01B ? 0x2160 : 0x5420)) == 0x10;
        int uids = second ? 32 : 16;
        byte[] b = new byte[8 + uids + 34 + deflated.length];
        b[0] = (byte) options;
        b[1] = (byte) (options >> 8);
        b[2] = (byte) type;
        b[3] = (byte) (type >> 8);
        int h = 8 + uids;
        int cb = deflated.length;
        b[h + 28] = (byte) cb;
        b[h + 29] = (byte) (cb >> 8);
        b[h + 30] = (byte) (cb >> 16);
        b[h + 31] = (byte) (cb >> 24);
        System.arraycopy(deflated, 0, b, h + 34, deflated.length);
        return b;
    }

    private static final class PictureLimits {
        static final int OVER = (32 << 20) + (1 << 20);
    }
}
