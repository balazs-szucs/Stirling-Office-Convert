package stirling.software.officeconvert.topdf.text;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.font.FontLibrary;

class CsvDialectTest {

    @TempDir
    Path dir;

    private record Case(String name, char hint, byte[] content, List<List<String>> grid) {}

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] encoded(String text, Charset charset) {
        return text.getBytes(charset);
    }

    private static byte[] withBom(byte[] bom, String text, Charset charset) {
        byte[] body = text.getBytes(charset);
        byte[] out = new byte[bom.length + body.length];
        System.arraycopy(bom, 0, out, 0, bom.length);
        System.arraycopy(body, 0, out, bom.length, body.length);
        return out;
    }

    private static List<List<String>> rows(String[]... rows) {
        List<List<String>> out = new ArrayList<>();
        for (String[] row : rows) {
            out.add(List.of(row));
        }
        return out;
    }

    private List<List<String>> grid(String name, byte[] content, char hint) throws Exception {
        Path in = Files.write(dir.resolve(name + ".csv"), content);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        CsvPackage.write(in, out, hint, "Report", 0, FontLibrary.system());
        String sheet = null;
        try (ZipInputStream zip = new ZipInputStream(new java.io.ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null;) {
                if (e.getName().equals("xl/worksheets/sheet1.xml")) {
                    sheet = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        assertNotNull(sheet, "sheet1.xml missing");
        Map<Integer, Map<Integer, String>> cells = new HashMap<>();
        int maxRow = 0;
        int maxCol = 0;
        Matcher m = Pattern.compile("<c r=\"([A-Z]+)(\\d+)\"[^>]*><is><t[^>]*>(.*?)</t>").matcher(sheet);
        while (m.find()) {
            int col = 0;
            for (char ch : m.group(1).toCharArray()) {
                col = col * 26 + (ch - 'A' + 1);
            }
            int row = Integer.parseInt(m.group(2));
            cells.computeIfAbsent(row, r -> new HashMap<>()).put(col, unescape(m.group(3)));
            maxRow = Math.max(maxRow, row);
            maxCol = Math.max(maxCol, col);
        }
        List<List<String>> grid = new ArrayList<>();
        for (int r = 1; r <= maxRow; r++) {
            List<String> row = new ArrayList<>();
            for (int c = 1; c <= maxCol; c++) {
                row.add(cells.getOrDefault(r, Map.of()).getOrDefault(c, ""));
            }
            grid.add(row);
        }
        return grid;
    }

    private static String unescape(String xml) {
        return xml.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
                .replace("&amp;", "&");
    }

    @Test
    void dialectMatrixParsesToTheExpectedTable() throws Exception {
        List<Case> cases = List.of(
                new Case("comma-double-quote", ',', utf8("name,note,qty\n\"a,b\",\"say \"\"hi\"\"\",3\nplain,x,4\n"),
                        rows(new String[]{"name", "note", "qty"}, new String[]{"a,b", "say \"hi\"", "3"},
                                new String[]{"plain", "x", "4"})),
                new Case("semicolon-double-quote-decimal-commas", ',',
                        utf8("name;note;price\n\"a;b\";1,50;plain\ngamma;2,75;x\n"),
                        rows(new String[]{"name", "note", "price"}, new String[]{"a;b", "1,50", "plain"},
                                new String[]{"gamma", "2,75", "x"})),
                new Case("tab-in-a-csv-file", ',', utf8("name\tcity\tqty\nalpha\tcaf\u00e9\t3\nbeta\tgamma\t4\n"),
                        rows(new String[]{"name", "city", "qty"}, new String[]{"alpha", "caf\u00e9", "3"},
                                new String[]{"beta", "gamma", "4"})),
                new Case("pipe-in-a-csv-file", ',', utf8("name|note|qty\nalpha|\"b|c\"|3\nbeta|x,y|4\n"),
                        rows(new String[]{"name", "note", "qty"}, new String[]{"alpha", "b|c", "3"},
                                new String[]{"beta", "x,y", "4"})),
                new Case("comma-in-a-tsv-file", '\t', utf8("name,note,qty\nalpha,\"b,c\",3\nbeta,x,4\n"),
                        rows(new String[]{"name", "note", "qty"}, new String[]{"alpha", "b,c", "3"},
                                new String[]{"beta", "x", "4"})),
                new Case("semicolon-in-a-tsv-file", '\t',
                        utf8("name;city;price\nalpha;caf\u00e9;1,50\nbeta;gamma;2,75\n"),
                        rows(new String[]{"name", "city", "price"}, new String[]{"alpha", "caf\u00e9", "1,50"},
                                new String[]{"beta", "gamma", "2,75"})),
                new Case("pipe-in-a-tsv-file", '\t', utf8("name|city\nalpha|caf\u00e9\nbeta|gamma\n"),
                        rows(new String[]{"name", "city"}, new String[]{"alpha", "caf\u00e9"},
                                new String[]{"beta", "gamma"})),
                new Case("semicolon-single-quote", ',',
                        utf8("name;note;qty\n'a;b';'it''s';3\n'c;d';plain;4\n"),
                        rows(new String[]{"name", "note", "qty"}, new String[]{"a;b", "it's", "3"},
                                new String[]{"c;d", "plain", "4"})),
                new Case("comma-single-quote", ',', utf8("name,note,qty\n'a,b','c''d',3\n'e,f',plain,4\n"),
                        rows(new String[]{"name", "note", "qty"}, new String[]{"a,b", "c'd", "3"},
                                new String[]{"e,f", "plain", "4"})),
                new Case("utf8-bom-semicolon", ',',
                        withBom(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF},
                                "name;price\nalpha;1,50\nbeta;2,75\n", StandardCharsets.UTF_8),
                        rows(new String[]{"name", "price"}, new String[]{"alpha", "1,50"},
                                new String[]{"beta", "2,75"})),
                new Case("utf16le-bom-pipe", ',',
                        withBom(new byte[]{(byte) 0xFF, (byte) 0xFE}, "name|city|qty\nalpha|caf\u00e9|3\nbeta|gamma|4\n",
                                StandardCharsets.UTF_16LE),
                        rows(new String[]{"name", "city", "qty"}, new String[]{"alpha", "caf\u00e9", "3"},
                                new String[]{"beta", "gamma", "4"})),
                new Case("utf16be-bom-comma", ',',
                        withBom(new byte[]{(byte) 0xFE, (byte) 0xFF}, "name,city\nalpha,caf\u00e9\nbeta,gamma\n",
                                StandardCharsets.UTF_16BE),
                        rows(new String[]{"name", "city"}, new String[]{"alpha", "caf\u00e9"},
                                new String[]{"beta", "gamma"})),
                new Case("utf16le-no-bom-semicolon", ',',
                        encoded("name;city\nalpha;caf\u00e9\nbeta;gamma\n", StandardCharsets.UTF_16LE),
                        rows(new String[]{"name", "city"}, new String[]{"alpha", "caf\u00e9"},
                                new String[]{"beta", "gamma"})),
                new Case("utf16be-no-bom-pipe", ',',
                        encoded("name|city\nalpha|caf\u00e9\nbeta|gamma\n", StandardCharsets.UTF_16BE),
                        rows(new String[]{"name", "city"}, new String[]{"alpha", "caf\u00e9"},
                                new String[]{"beta", "gamma"})),
                new Case("semicolons-inside-quotes-stay-in-the-cell", ',',
                        utf8("name,note,qty\n\"a;b;c\",x,3\n\"d;e\",y,4\n"),
                        rows(new String[]{"name", "note", "qty"}, new String[]{"a;b;c", "x", "3"},
                                new String[]{"d;e", "y", "4"})),
                new Case("tsv-hint-wins-over-commas-in-cells", '\t',
                        utf8("n,c\tn2,c2\tqty\na,one\tb,two\t3\nx,tre\ty,four\t4\n"),
                        rows(new String[]{"n,c", "n2,c2", "qty"}, new String[]{"a,one", "b,two", "3"},
                                new String[]{"x,tre", "y,four", "4"})),
                new Case("apostrophes-in-names-stay-plain", ',', utf8("name,qty\nO'Brien,3\nD'Angelo,4\n"),
                        rows(new String[]{"name", "qty"}, new String[]{"O'Brien", "3"},
                                new String[]{"D'Angelo", "4"})),
                new Case("headerless-first-row-is-data", ',', utf8("10;alpha;3\n20;beta;4\n"),
                        rows(new String[]{"10", "alpha", "3"}, new String[]{"20", "beta", "4"})),
                new Case("single-row-semicolon", ',', utf8("name;city;qty\n"),
                        rows(new String[]{"name", "city", "qty"})),
                new Case("single-row-tsv-hint-keeps-the-tab", '\t', utf8("a,b\tc\n"),
                        rows(new String[]{"a,b", "c"})),
                new Case("single-column-text-is-unchanged", ',', utf8("alpha\nbeta\ngamma\n"),
                        rows(new String[]{"alpha"}, new String[]{"beta"}, new String[]{"gamma"})));
        for (Case dialectCase : cases) {
            assertEquals(dialectCase.grid(), grid(dialectCase.name(), dialectCase.content(), dialectCase.hint()),
                    dialectCase.name());
        }
    }

    @Test
    void sniffKeepsTheHintWhenNoCandidateIsConsistent() {
        assertEquals(new CsvDialect.Dialect(',', '"'), CsvDialect.sniff("alpha\nbeta\n", ','));
        assertEquals(new CsvDialect.Dialect('\t', '"'), CsvDialect.sniff("alpha\nbeta\n", '\t'));
        assertEquals(new CsvDialect.Dialect(';', '"'), CsvDialect.sniff("a;b;c\n1,50;2,75;3\n", ','));
        assertEquals(new CsvDialect.Dialect('|', '\''), CsvDialect.sniff("'a|b'|'c'\n'd|e'|'f'\n", ','));
    }

    private String pdfText(Path input) throws Exception {
        Path out = dir.resolve(input.getFileName().toString() + ".pdf");
        OfficeToPdf.convert(input, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(1, doc.getNumberOfPages());
            return new PDFTextStripper().getText(doc);
        }
    }

    @Test
    void semicolonAndPipeFilesPrintAsSeparateColumns() throws Exception {
        Path semi = Files.write(dir.resolve("semi.csv"),
                utf8("name;city;price\nalpha;caf\u00e9;1,50\nbeta;gamma;2,75\n"));
        String text = pdfText(semi);
        assertTrue(text.contains("alpha") && text.contains("caf\u00e9") && text.contains("1,50"), text);
        assertFalse(text.contains("name;city"), text);
        assertFalse(text.contains("alpha;caf\u00e9"), text);

        Path pipe = Files.write(dir.resolve("pipe.csv"),
                withBom(new byte[]{(byte) 0xFF, (byte) 0xFE}, "name|city\nalpha|caf\u00e9\nbeta|gamma\n",
                        StandardCharsets.UTF_16LE));
        String pipeText = pdfText(pipe);
        assertTrue(pipeText.contains("alpha") && pipeText.contains("caf\u00e9"), pipeText);
        assertFalse(pipeText.contains("name|city"), pipeText);
    }

    @Test
    void synthCsvDialectTrioConvertsToItsOutputPdfText() throws Exception {
        Path input = dir.resolve("input.csv");
        try (InputStream in = getClass().getResourceAsStream("/synth/csv-dialect/input.csv")) {
            assertNotNull(in, "synth input missing");
            Files.copy(in, input);
        }
        String converted = pdfText(input);
        String expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/csv-dialect/output.pdf")) {
            assertNotNull(in, "synth output missing");
            try (PDDocument doc = Loader.loadPDF(in.readAllBytes())) {
                expected = new PDFTextStripper().getText(doc);
            }
        }
        for (String token : new String[] {"name", "city", "price", "alpha;beta", "caf\u00e9", "1,50", "gamma",
                "M\u00fcnchen", "2,75", "delta", "3,25"}) {
            assertTrue(converted.contains(token), "converted output lacks " + token + ": " + converted);
            assertTrue(expected.contains(token), "recorded output lacks " + token + ": " + expected);
        }
        assertFalse(converted.contains("name;city"), converted);
        assertFalse(converted.contains("alpha;beta;caf\u00e9"), converted);
    }
}
