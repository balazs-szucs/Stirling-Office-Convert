package stirling.software.officeconvert.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.Executors;

import com.sun.net.httpserver.HttpServer;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.memory.Admission;

class ConvertHandlerTest {

    private HttpServer server;
    private ConvertHandler handler;
    private final HttpClient client = HttpClient.newHttpClient();

    private String start(int timeoutSeconds) throws IOException {
        return start(timeoutSeconds, 0);
    }

    private String start(int timeoutSeconds, int maxPages) throws IOException {
        Limits limits = new Limits("127.0.0.1", 0, 64L << 20, maxPages, timeoutSeconds, 2, 4, 30, 0, null, 60, 100, false, "off",
                1, "");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        handler = new ConvertHandler(limits, null);
        server.createContext("/convert", handler);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/convert";
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
        if (handler != null) {
            handler.close();
        }
    }

    private HttpResponse<byte[]> post(String url, byte[] body) throws IOException, InterruptedException {
        return client.send(HttpRequest.newBuilder(URI.create(url)).POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(),
                HttpResponse.BodyHandlers.ofByteArray());
    }

    private static String header(HttpResponse<?> r, String name) {
        return r.headers().firstValue(name).orElse(null);
    }

    private static String text(byte[] pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(doc);
        }
    }

    private void assertPdf(HttpResponse<byte[]> r, String input, String expected) throws IOException {
        assertEquals(200, r.statusCode(), () -> new String(r.body()));
        assertEquals("application/pdf", header(r, "Content-Type"));
        assertEquals("ours", header(r, "X-Engine"));
        assertEquals(input, header(r, "X-Input"));
        assertEquals("1", header(r, "X-Pages"));
        assertTrue(Long.parseLong(header(r, "X-Convert-Ms")) >= 0);
        assertTrue(text(r.body()).contains(expected));
    }

    @Test
    void admissionRefusalsBecomeBusyAndTooLargeAnswers() {
        assertEquals(503, ConvertHandler.refusal(new Admission.Busy()).status);
        assertEquals(413, ConvertHandler.refusal(new Admission.TooLarge()).status);
        assertEquals(503, ConvertHandler.refusal(new Admission.Stopped()).status);
        assertEquals(503, ConvertHandler.refusal(Admission.NeedsMemory.causedBy(new OutOfMemoryError())).status);
    }

    @Test
    void convertsWordPowerPointAndExcelToPdf() throws Exception {
        String url = start(300);
        assertPdf(post(url, Fixtures.docx("Word text", 3)), "docx", "Word text 3");
        assertPdf(post(url + "?format=pdf", Fixtures.pptx("Slide text")), "pptx", "Slide text");
        assertPdf(post(url + "?engine=ours", Fixtures.xlsx("Cell text")), "xlsx", "Cell text 4");
    }

    @Test
    void refusesAPdfZipPolyglotByMagicAndByName() throws Exception {
        String url = start(300);
        byte[] docx = Fixtures.docx("Word text", 1);
        byte[] pdf = Fixtures.pdf("Parasite text");
        byte[] appended = java.util.Arrays.copyOf(docx, docx.length + pdf.length);
        System.arraycopy(pdf, 0, appended, docx.length, pdf.length);
        HttpResponse<byte[]> r = post(url + "?name=in.docx", appended);
        assertEquals(422, r.statusCode(), () -> new String(r.body()));
        assertEquals("convert", header(r, "X-Error"));
        assertTrue(new String(r.body(), java.nio.charset.StandardCharsets.UTF_8).contains("polyglot"),
                () -> new String(r.body()));
        byte[] prepended = java.util.Arrays.copyOf(pdf, pdf.length + docx.length);
        System.arraycopy(docx, 0, prepended, pdf.length, docx.length);
        HttpResponse<byte[]> front = post(url + "?name=in.docx", prepended);
        assertEquals(200, front.statusCode(), () -> new String(front.body()));
        assertEquals('P', front.body()[0]);
    }

    @Test
    void convertsLegacyExcelAndPowerPointToPdf() throws Exception {
        String url = start(300);
        assertPdf(post(url, Fixtures.xls("Old cell")), "xls", "Old cell 4");
        assertPdf(post(url + "?format=pdf", Fixtures.ppt("Old slide")), "ppt", "Old slide");
    }

    @Test
    void convertsPdfToFlatOpenDocumentXml() throws Exception {
        HttpResponse<byte[]> r = post(start(300) + "?format=xml", Fixtures.pdf("To XML"));
        assertEquals(200, r.statusCode(), () -> new String(r.body()));
        assertEquals("application/xml", header(r, "Content-Type"));
        String xml = new String(r.body(), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(xml.contains("<office:document ") && xml.contains("To XML"), xml);
    }

    @Test
    void convertsMacroEnabledWordWithoutRunningAnything() throws Exception {
        byte[] docm = Fixtures.retype(Fixtures.docx("Macro file", 1), Fixtures.DOCX_MAIN,
                "application/vnd.ms-word.document.macroEnabled.main+xml");
        assertPdf(post(start(300), docm), "docm", "Macro file 1");
    }

    @Test
    void stillConvertsPdfsToOffice() throws Exception {
        HttpResponse<byte[]> r = post(start(300) + "?format=docx", Fixtures.pdf("From a PDF"));
        assertEquals(200, r.statusCode(), () -> new String(r.body()));
        assertEquals("ours", header(r, "X-Engine"));
        assertTrue(header(r, "Content-Type").contains("wordprocessingml"));
        assertEquals('P', r.body()[0]);
    }

    @Test
    void stopsAtThePageLimitAndSaysSo() throws Exception {
        HttpResponse<byte[]> r = post(start(300, 2), Fixtures.docx("A line", 400));
        assertEquals(200, r.statusCode(), () -> new String(r.body()));
        assertEquals("2", header(r, "X-Pages"));
        assertEquals("Converted the first 2 pages: this demo converts up to 2 pages at a time.", header(r, "X-Note"));
    }

    @Test
    void refusesWordDocOutput() throws Exception {
        String url = start(300);
        HttpResponse<byte[]> r = post(url + "?format=doc", Fixtures.pdf("x"));
        assertEquals(422, r.statusCode());
        assertEquals("format", header(r, "X-Error"));
    }

    @Test
    void thePageOffersOnlyFormatsTheServerConverts() throws Exception {
        String page;
        try (java.io.InputStream in = ConvertHandlerTest.class.getResourceAsStream("/app/index.html")) {
            page = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        String block = page.substring(page.indexOf("const FORMATS = ["), page.indexOf("];", page.indexOf("const FORMATS = [")));
        java.util.List<String> ids = java.util.regex.Pattern.compile("\\{ id: '([a-z0-9]+)'").matcher(block).results()
                .map(m -> m.group(1)).toList();
        assertTrue(ids.contains("docx") && ids.contains("csv"), ids::toString);
        assertFalse(ids.contains("doc"), ids::toString);
        String url = start(300);
        for (String id : ids) {
            HttpResponse<byte[]> r = post(url + "?format=" + id, Fixtures.pdf("Offered"));
            assertEquals(200, r.statusCode(), () -> id + ": " + new String(r.body()));
        }
    }

    @Test
    void refusesTheWrongDirection() throws Exception {
        String url = start(300);
        HttpResponse<byte[]> office = post(url + "?format=docx", Fixtures.docx("x", 1));
        assertEquals(422, office.statusCode());
        assertEquals("format", header(office, "X-Error"));
        HttpResponse<byte[]> pdf = post(url + "?format=pdf", Fixtures.pdf("x"));
        assertEquals(422, pdf.statusCode());
        assertTrue(new String(pdf.body()).startsWith("This file is a PDF already"));
    }

    @Test
    void convertsTextAndCsvUploadsNamedAsSuch() throws Exception {
        String url = start(300);
        assertPdf(post(url + "?name=notes.TXT", "Plain upload text".getBytes()), "txt", "Plain upload text");
        HttpResponse<byte[]> csv = post(url + "?name=" + java.net.URLEncoder.encode("Team list.csv",
                java.nio.charset.StandardCharsets.UTF_8), "who,role\nAnn,lead\n".getBytes());
        assertPdf(csv, "csv", "lead");
        assertFalse(text(csv.body()).contains("Team list"), text(csv.body()));
        HttpResponse<byte[]> other = post(url + "?name=notes.rst", "Plain upload text".getBytes());
        assertEquals(415, other.statusCode());
        assertPdf(post(url + "?name=notes.md", "# Markdown upload\n\n- item".getBytes()), "md", "Markdown upload");
        assertPdf(post(url + "?name=report.txt", Fixtures.docx("Word text", 1)), "docx", "Word text 1");
    }

    @Test
    void refusesFilesItCannotRead() throws Exception {
        String url = start(300);
        HttpResponse<byte[]> random = post(url, "just some text, not a document".getBytes());
        assertEquals(415, random.statusCode());
        assertEquals("type", header(random, "X-Error"));
        byte[] ole = new byte[2048];
        ole[0] = (byte) 0xd0;
        ole[1] = (byte) 0xcf;
        ole[2] = 0x11;
        ole[3] = (byte) 0xe0;
        HttpResponse<byte[]> legacy = post(url, ole);
        assertEquals(415, legacy.statusCode());
        assertTrue(new String(legacy.body()).contains("97-2003"));
        byte[] corrupt = new byte[4096];
        System.arraycopy(new byte[] {'P', 'K', 3, 4}, 0, corrupt, 0, 4);
        HttpResponse<byte[]> damaged = post(url, corrupt);
        assertEquals(422, damaged.statusCode());
        assertEquals("damaged", header(damaged, "X-Error"));
    }

    @Test
    void aDocumentTheConverterRefusesIsAPlainError() throws Exception {
        byte[] hostile = Fixtures.zip("[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/"
                + "content-types\"><Override PartName=\"/word/document.xml\" ContentType=\"" + Fixtures.DOCX_MAIN
                + "\"/></Types>", "word/document.xml", "<!DOCTYPE d [<!ENTITY e SYSTEM \"http://127.0.0.1:9/x\">]><d>&e;</d>");
        HttpResponse<byte[]> r = post(start(300), hostile);
        assertEquals(422, r.statusCode(), () -> new String(r.body()));
        assertEquals("convert", header(r, "X-Error"));
        assertTrue(new String(r.body()).contains("DOCTYPE"), () -> new String(r.body()));
    }

    @Test
    void libreOfficeIsRefusedWhenItIsNotInstalled() throws Exception {
        HttpResponse<byte[]> r = post(start(300) + "?engine=libreoffice", Fixtures.docx("x", 1));
        assertEquals(422, r.statusCode());
        assertEquals("engine", header(r, "X-Error"));
    }

    @Test
    void errorMessagesLeaveOutClassNamesAndStackLines() {
        assertEquals("Malformed XML: The document is damaged: the part /word/document.xml cannot be read",
                ConvertHandler.plain("Malformed XML: stirling.software.officeconvert.topdf.io.OfficeZip$DamagedPart: The document"
                        + " is damaged: the part /word/document.xml cannot be read\n\tat somewhere"));
        assertEquals("This document could not be converted.", ConvertHandler.plain(null));
    }

    @Test
    void aNameWithAControlCharacterIsABadRequest() throws Exception {
        String url = start(300);
        for (String name : new String[] {"a.do%00cx", "notes%00.txt", "a%0A.csv"}) {
            HttpResponse<byte[]> r = post(url + "?name=" + name, "Plain upload text".getBytes());
            assertEquals(400, r.statusCode(), name);
            assertEquals("name", header(r, "X-Error"));
        }
        assertPdf(post(url + "?name=notes.txt", "Plain upload text".getBytes()), "txt", "Plain upload text");
    }

    @Test
    void aLongDocumentTimesOut() throws Exception {
        HttpResponse<byte[]> r = post(start(1), Fixtures.longDocx(300_000));
        assertEquals(504, r.statusCode(), () -> r.statusCode() + " " + header(r, "X-Pages"));
        assertEquals("timeout", header(r, "X-Error"));
        assertTrue(new String(r.body()).startsWith("This document took longer than the 1 seconds"));
    }

    @Test
    void picturesAreReadInAnyCase() throws Exception {
        String url = start(300);
        for (String value : new String[] {"Lossless", "COMPACT", "%20lossless%20"}) {
            HttpResponse<byte[]> r = post(url + "?format=docx&pictures=" + value, Fixtures.pdf("Pictures"));
            assertEquals(200, r.statusCode(), () -> value + ": " + new String(r.body()));
        }
        HttpResponse<byte[]> bad = post(url + "?format=docx&pictures=huge", Fixtures.pdf("Pictures"));
        assertEquals(422, bad.statusCode());
        assertEquals("pictures", header(bad, "X-Error"));
    }

    @Test
    void pageRangesTakeAsManyDigitsAsTheCli() throws Exception {
        String url = start(300);
        HttpResponse<byte[]> r = post(url + "?format=txt&pages=1-123456789", Fixtures.pdf("Long range"));
        assertEquals(200, r.statusCode(), () -> new String(r.body()));
        assertTrue(new String(r.body(), java.nio.charset.StandardCharsets.UTF_8).contains("Long range"));
        HttpResponse<byte[]> tooLong = post(url + "?format=txt&pages=1-1234567890", Fixtures.pdf("Long range"));
        assertEquals(422, tooLong.statusCode());
        assertEquals("pages", header(tooLong, "X-Error"));
    }

    @Test
    void convertsToEveryFormatTheCliWrites() throws Exception {
        String url = start(300);
        String[][] formats = {{"fodt", "office:document"}, {"rtf", "{\\rtf"}, {"html", "<html"}, {"json", "{"},
            {"md", "Every format"}, {"epub", "PK"}, {"azw3", "BOOKMOBI"}, {"ppt", null}};
        for (String[] f : formats) {
            HttpResponse<byte[]> r = post(url + "?format=" + f[0], Fixtures.pdf("Every format"));
            assertEquals(200, r.statusCode(), () -> f[0] + ": " + new String(r.body()));
            assertEquals("attachment; filename=\"converted." + f[0] + "\"", header(r, "Content-Disposition"));
            String body = new String(r.body(), java.nio.charset.StandardCharsets.ISO_8859_1);
            if (f[1] != null) {
                assertTrue(body.contains(f[1]), () -> f[0] + " lacks " + f[1]);
            }
        }
    }

    @Test
    void formatsAreReadInAnyCaseWithOrWithoutADot() throws Exception {
        String url = start(300);
        for (String format : new String[] {"DOCX", ".docx", ".Xlsx"}) {
            HttpResponse<byte[]> r = post(url + "?format=" + format, Fixtures.pdf("Any case"));
            assertEquals(200, r.statusCode(), () -> format + ": " + new String(r.body()));
            assertEquals('P', r.body()[0]);
        }
        HttpResponse<byte[]> pdf = post(url + "?format=PDF", Fixtures.pdf("x"));
        assertEquals(422, pdf.statusCode());
        assertTrue(new String(pdf.body()).startsWith("This file is a PDF already"));
    }

    @Test
    void sheetsChoosesHowPagesSplitIntoWorksheets() throws Exception {
        String url = start(300);
        assertEquals(3, sheets(post(url + "?format=xlsx", Fixtures.pdf("Sheet text", 3))));
        assertEquals(1, sheets(post(url + "?format=xlsx&sheets=Single", Fixtures.pdf("Sheet text", 3))));
        HttpResponse<byte[]> bad = post(url + "?format=xlsx&sheets=many", Fixtures.pdf("Sheet text"));
        assertEquals(422, bad.statusCode());
        assertEquals("sheets", header(bad, "X-Error"));
    }

    private static int sheets(HttpResponse<byte[]> r) throws IOException {
        assertEquals(200, r.statusCode(), () -> new String(r.body()));
        try (var book = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(r.body()))) {
            return book.getNumberOfSheets();
        }
    }
}
