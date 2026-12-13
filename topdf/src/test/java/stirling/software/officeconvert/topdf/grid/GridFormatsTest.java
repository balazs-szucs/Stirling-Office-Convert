package stirling.software.officeconvert.topdf.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

class GridFormatsTest {

    @TempDir
    Path dir;

    private String convert(String name, byte[] data) throws IOException {
        Path in = Files.write(dir.resolve(name), data);
        Path pdf = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, pdf);
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            return new PDFTextStripper().getText(d);
        }
    }

    @Test
    void sylkCellsKeepTheirCachedValuesAndFormats() throws IOException {
        String slk = "ID;PWXL;N;E\r\nP;PGeneral\r\nP;P0.00%\r\nF;W1 1 20\r\nC;Y1;X1;K\"Item;;name\"\r\nC;X2;K\"Total\"\r\n"
                + "F;P1;FG0R;SDB;Y2;X2\r\nC;Y2;X1;K\"Ratio\"\r\nC;X2;K0.25;ER2C1*2\r\nC;Y3;X1;KTRUE\r\nE\r\n";
        String t = convert("table.slk", slk.getBytes(StandardCharsets.US_ASCII));
        assertTrue(t.contains("Item;name") && t.contains("Total") && t.contains("25.00%") && t.contains("TRUE"), t);
    }

    @Test
    void difTuplesBecomeRows() throws IOException {
        String dif = "TABLE\r\n0,1\r\n\"EXCEL\"\r\nVECTORS\r\n0,2\r\n\"\"\r\nTUPLES\r\n0,2\r\n\"\"\r\nDATA\r\n0,0\r\n\"\"\r\n"
                + "-1,0\r\nBOT\r\n1,0\r\n\"Name\"\r\n1,0\r\n\"Count\"\r\n-1,0\r\nBOT\r\n1,0\r\n\"Apples\"\r\n0,12\r\nV\r\n"
                + "-1,0\r\nEOD\r\n";
        String t = convert("data.dif", dif.getBytes(StandardCharsets.US_ASCII));
        assertTrue(t.contains("Name") && t.contains("Apples") && t.contains("12"), t);
    }

    @Test
    void dbaseRecordsFollowTheFieldNamesAndDeletedOnesAreLeftOut() throws IOException {
        String[][] rows = {{" ", "Widget    ", "  12.50", "20040305", "T"}, {"*", "Gone      ", "   1.00", "20040101", "F"},
            {" ", "Gadget    ", "   3.25", "19991231", "F"}};
        int recordLength = 1 + 10 + 7 + 8 + 1;
        ByteBuffer b = ByteBuffer.allocate(32 + 4 * 32 + 1 + rows.length * recordLength + 1)
                .order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 3).put((byte) 104).put((byte) 3).put((byte) 5).putInt(rows.length).putShort((short) (32 + 4 * 32 + 1))
                .putShort((short) recordLength);
        b.position(29);
        b.put((byte) 0x03);
        b.position(32);
        field(b, "NAME", 'C', 10, 0);
        field(b, "PRICE", 'N', 7, 2);
        field(b, "SOLD", 'D', 8, 0);
        field(b, "ACTIVE", 'L', 1, 0);
        b.put((byte) 0x0D);
        for (String[] r : rows) {
            b.put(String.join("", r).getBytes(StandardCharsets.US_ASCII));
        }
        b.put((byte) 0x1A);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(b.array(), 0, b.position());
        String t = convert("stock.dbf", out.toByteArray());
        assertTrue(t.contains("NAME") && t.contains("Widget") && t.contains("12.50") && t.contains("3/5/2004")
                && t.contains("Gadget"), t);
        assertFalse(t.contains("Gone"), t);
    }

    private static void field(ByteBuffer b, String name, char type, int length, int decimals) {
        byte[] n = new byte[11];
        System.arraycopy(name.getBytes(StandardCharsets.US_ASCII), 0, n, 0, name.length());
        b.put(n).put((byte) type).putInt(0).put((byte) length).put((byte) decimals);
        b.put(new byte[14]);
    }

    private Path dbf(String name, Object[][] fields, byte[]... records) throws IOException {
        int recordLength = 1;
        for (Object[] f : fields) {
            recordLength += (int) f[2];
        }
        int header = 32 + fields.length * 32 + 1;
        ByteBuffer b = ByteBuffer.allocate(header + records.length * recordLength + 1).order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 0x30).put((byte) 104).put((byte) 3).put((byte) 5).putInt(records.length).putShort((short) header)
                .putShort((short) recordLength);
        b.position(32);
        for (Object[] f : fields) {
            int length = (int) f[2];
            boolean wide = (char) f[1] == 'C' && length > 255;
            field(b, (String) f[0], (char) f[1], wide ? length & 0xFF : length, wide ? length >> 8 : (int) f[3]);
        }
        b.put((byte) 0x0D);
        for (byte[] r : records) {
            b.put((byte) ' ').put(r);
        }
        b.put((byte) 0x1A);
        return Files.write(dir.resolve(name), java.util.Arrays.copyOf(b.array(), b.position()));
    }

    @Test
    void wideCharacterFieldsTakeTheirLengthHighByteFromTheDecimals() throws IOException {
        byte[] r = (String.format("%-300s", "LONG") + "TAILTEXT").getBytes(StandardCharsets.US_ASCII);
        Grid g = Dbf.read(dbf("wide.dbf", new Object[][] {{"NOTE", 'C', 300, 0}, {"TAIL", 'C', 8, 0}}, r));
        assertEquals("LONG", g.get(1, 0).value());
        assertEquals("TAILTEXT", g.get(1, 1).value());
    }

    @Test
    void characterFieldDecimalsWidenTheLengthOnlyWhenTheRecordAgrees() throws IOException {
        byte[] r = "first     second    third     ".getBytes(StandardCharsets.US_ASCII);
        Grid g = Dbf.read(dbf("cdec.dbf", new Object[][] {{"A", 'C', 10, 2}, {"B", 'C', 10, 2}, {"C", 'C', 10, 2}}, r));
        assertEquals("first", g.get(1, 0).value());
        assertEquals("second", g.get(1, 1).value());
        assertEquals("third", g.get(1, 2).value());
        assertTrue(g.warnings().isEmpty(), g.warnings().toString());
    }

    @Test
    void gbkDriverFieldsKeepGb18030ExtensionCharacters() throws IOException {
        byte[] text = "\uD840\uDC00\u4f60".getBytes(Charset.forName("GB18030"));
        byte[] r = new byte[10];
        System.arraycopy(text, 0, r, 0, text.length);
        java.util.Arrays.fill(r, text.length, r.length, (byte) ' ');
        Path in = dbf("gb18030.dbf", new Object[][] {{"NOTE", 'C', 10, 0}}, r);
        byte[] b = Files.readAllBytes(in);
        b[29] = 0x4D;
        Grid g = Dbf.read(Files.write(in, b));
        assertEquals("\uD840\uDC00\u4f60", g.get(1, 0).value());
    }

    @Test
    void fieldsThatDoNotFitTheRecordAreReportedLost() throws IOException {
        byte[] r = "first     tail ".getBytes(StandardCharsets.US_ASCII);
        Path in = dbf("short.dbf", new Object[][] {{"A", 'C', 10, 0}, {"B", 'C', 5, 0}}, r);
        byte[] b = Files.readAllBytes(in);
        b[32 + 32 + 16] = 10;
        Grid g = Dbf.read(Files.write(in, b));
        assertEquals("first", g.get(1, 0).value());
        assertFalse(g.warnings().isEmpty());
        Path pdf = dir.resolve("short.pdf");
        assertTrue(OfficeToPdf.convert(in, pdf).truncated());
    }

    @Test
    void earlyNineteenHundredDatesAndFoxProDateTimesAreRead() throws IOException {
        ByteBuffer t = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        t.putInt((int) java.time.LocalDate.of(2004, 3, 5).getLong(java.time.temporal.JulianFields.JULIAN_DAY))
                .putInt((13 * 60 + 30) * 60_000);
        byte[] r = new byte[16];
        System.arraycopy("19000115".getBytes(StandardCharsets.US_ASCII), 0, r, 0, 8);
        System.arraycopy(t.array(), 0, r, 8, 8);
        Grid g = Dbf.read(dbf("dates.dbf", new Object[][] {{"DAY", 'D', 8, 0}, {"STAMP", 'T', 8, 0}}, r));
        assertEquals(15.0, g.get(1, 0).value());
        assertEquals(38051 + 13.5 / 24, (double) g.get(1, 1).value(), 1e-9);
        String text = convert("dates.dbf", Files.readAllBytes(dir.resolve("dates.dbf")));
        assertTrue(text.contains("1/15/1900") && text.contains("3/5/2004 13:30"), text);
    }

    @Test
    void aSylkLineBreakEscapeIsANewLine() throws IOException {
        Path in = Files.write(dir.resolve("lines.slk"), "ID;PWXL\r\nC;Y1;X1;K\"Line one\u001B :Line two\"\r\nE\r\n"
                .getBytes(StandardCharsets.US_ASCII));
        assertEquals("Line one\nLine two", Sylk.read(in).get(0, 0).value());
    }

    @Test
    void wideBlankFieldsEndingInALetterAreTrimmedInLinearTime() throws IOException {
        String value = " ".repeat(64_999) + "x";
        byte[][] records = new byte[8][];
        java.util.Arrays.fill(records, value.getBytes(StandardCharsets.US_ASCII));
        Path in = dbf("blank.dbf", new Object[][] {{"NOTE", 'C', 65_000, 0}}, records);
        Grid g = assertTimeoutPreemptively(java.time.Duration.ofSeconds(5), () -> Dbf.read(in));
        assertEquals(value, g.get(1, 0).value());
        assertEquals("ab", Dbf.trimEnd("ab \u0000\t\r\n\f\u000B"));
        assertEquals("", Dbf.trimEnd(" \u0000"));
        assertEquals("a\u00A0", Dbf.trimEnd("a\u00A0 "));
    }
}
