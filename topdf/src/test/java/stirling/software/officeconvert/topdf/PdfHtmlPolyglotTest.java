package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.OfficeConvert;
import stirling.software.officeconvert.PdfToHtml;
import stirling.software.officeconvert.UnsupportedFormatException;
import stirling.software.officeconvert.html.FixedHtml;

/** PDF/HTML polyglots: a strong %PDF- signature at the head must not be read as HTML (the ZIP/OLE2 rule in
 * {@link HtmlInput}), BOM/UTF-16 HTML must still be sniffed as HTML, and PDF text and links must never reach
 * HTML or EPUB output unescaped. */
class PdfHtmlPolyglotTest {

    @TempDir
    Path dir;

    private static byte[] pdfBytes() throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 14);
                cs.newLineAtOffset(50, 750);
                cs.showText("PDFTEXT-PG06 visible page");
                cs.newLineAtOffset(0, -20);
                cs.showText("<script>alert(1)</script>");
                cs.newLineAtOffset(0, -20);
                cs.showText("</title><script>alert(4)</script> normal end");
                cs.endText();
            }
            for (String uri : new String[] {"javascript:alert(3)", "JaVaScRiPt:alert(33)",
                    "https://example.com/?q=\"><script>alert(7)</script>",
                    "data:text/html,<script>alert(8)</script>"}) {
                PDAnnotationLink link = new PDAnnotationLink();
                link.setRectangle(new PDRectangle(50, 700, 300, 720));
                PDActionURI action = new PDActionURI();
                action.setURI(uri);
                link.setAction(action);
                page.getAnnotations().add(link);
            }
            doc.getDocumentInformation().setTitle("</title><script>alert(5)</script>");
            doc.getDocumentInformation().setAuthor("\" onload=\"alert(6)");
            doc.save(out);
            return out.toByteArray();
        }
    }

    private String text(Path pdf) throws IOException {
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            return new PDFTextStripper().getText(d);
        }
    }

    private String convertToPdfText(String name, byte[] data) throws IOException {
        Path in = Files.write(dir.resolve(name), data);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out);
        return text(out);
    }

    @Test
    void pdfWithHtmlAfterEofNamedHtmlIsRefusedAsPdf() throws IOException {
        byte[] data = concat(pdfBytes(),
                "\n<html><body><p>HTMLTAIL-PG06</p><script>alert('PG06A')</script></body></html>"
                        .getBytes(StandardCharsets.UTF_8));
        Path in = Files.write(dir.resolve("polyglot.html"), data);
        UnsupportedFormatException e = assertThrows(UnsupportedFormatException.class,
                () -> OfficeToPdf.convert(in, dir.resolve("out.pdf")));
        assertTrue(e.getMessage().contains("PDF"), e.getMessage());
    }

    @Test
    void pdfWithHtmlAfterEofNamedMarkdownIsRefusedAsPdf() throws IOException {
        byte[] data = concat(pdfBytes(),
                "\n<html><body><p>HTMLTAIL-PG06</p></body></html>".getBytes(StandardCharsets.UTF_8));
        Path in = Files.write(dir.resolve("polyglot.md"), data);
        UnsupportedFormatException e = assertThrows(UnsupportedFormatException.class,
                () -> OfficeToPdf.convert(in, dir.resolve("out.pdf")));
        assertTrue(e.getMessage().contains("PDF"), e.getMessage());
    }

    @Test
    void pdfCommentHidingHtmlNamedHtmlIsRefusedAsPdf() throws IOException {
        byte[] body = pdfBytes();
        int nl = indexOf(body, (byte) '\n');
        int nl2 = indexOf(body, (byte) '\n', nl + 1);
        byte[] rest = java.util.Arrays.copyOfRange(body, nl2 + 1, body.length);
        byte[] data = concat(("%PDF-1.4\n%<html><body><p>HTMLCOMMENT-PG06</p>\n"
                + "<script>alert('PG06C')</script></body></html>\n").getBytes(StandardCharsets.ISO_8859_1), rest);
        Path in = Files.write(dir.resolve("comment.html"), data);
        UnsupportedFormatException e = assertThrows(UnsupportedFormatException.class,
                () -> OfficeToPdf.convert(in, dir.resolve("out.pdf")));
        assertTrue(e.getMessage().contains("PDF"), e.getMessage());
    }

    @Test
    void bomHtmlUnderDocxNameStillConvertsAsHtml() throws IOException {
        byte[] html = ("<!DOCTYPE html><html><body><p>BOM8-PG06 caf\u00e9 \u20ac</p></body></html>")
                .getBytes(StandardCharsets.UTF_8);
        byte[] data = concat(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}, html);
        assertTrue(convertToPdfText("page.docx", data).contains("BOM8-PG06"));
    }

    @Test
    void utf16LeBomHtmlUnderDocxNameStillConvertsAsHtml() throws IOException {
        byte[] body = ("<!DOCTYPE html><html><body><p>U16LEB-PG06 caf\u00e9</p></body></html>")
                .getBytes(StandardCharsets.UTF_16LE);
        byte[] data = concat(new byte[] {(byte) 0xFF, (byte) 0xFE}, body);
        assertTrue(convertToPdfText("page.docx", data).contains("U16LEB-PG06"));
    }

    @Test
    void utf16LeHtmlWithoutBomUnderDocxNameStillConvertsAsHtml() throws IOException {
        byte[] data = ("<html><body><p>U16LE-PG06</p></body></html>").getBytes(StandardCharsets.UTF_16LE);
        assertTrue(convertToPdfText("page.docx", data).contains("U16LE-PG06"));
    }

    @Test
    void scriptyPdfToHtmlEscapesTextTitleAndAuthor() throws IOException {
        Path in = Files.write(dir.resolve("scripty.pdf"), pdfBytes());
        Path out = dir.resolve("scripty.html");
        OfficeConvert.convert(in, out, OfficeConvert.Format.HTML, OfficeConvert.Settings.defaults());
        String html = Files.readString(out, StandardCharsets.UTF_8);
        assertTrue(html.contains("PDFTEXT-PG06"), html);
        assertTrue(html.contains("&lt;script&gt;alert(1)"), html);
        assertTrue(html.contains("&lt;/title&gt;&lt;script&gt;alert(5)"), html);
        assertFalse(html.contains("<script"), html);
        assertFalse(html.toLowerCase(java.util.Locale.ROOT).contains("javascript:"), html);
        assertFalse(html.contains("onload=\"alert(6)"), html);
    }

    @Test
    void scriptyPdfToFixedHtmlDropsScriptLinks() throws IOException {
        Path in = Files.write(dir.resolve("scripty.pdf"), pdfBytes());
        Path out = dir.resolve("scripty-fixed.html");
        PdfToHtml.convertFixed(in, out, FixedHtml.Options.defaults());
        String html = Files.readString(out, StandardCharsets.UTF_8);
        assertTrue(html.contains("&lt;script&gt;alert(1)"), html);
        assertFalse(html.contains("<script"), html);
        assertFalse(html.toLowerCase(java.util.Locale.ROOT).contains("javascript:"), html);
        assertFalse(html.contains("data:text/html"), html);
    }

    @Test
    void htmlFirstPolyglotNamedPdfConvertsAsPdfNotHtml() throws IOException {
        byte[] data = concat(("<!DOCTYPE html>\n<!-- %PDF-1.4 hidden header -->\n<html><body>"
                + "<p>HTMLHEAD-PG06</p><script>alert('PG06B')</script></body></html>\n")
                .getBytes(StandardCharsets.UTF_8), pdfBytes());
        Path in = Files.write(dir.resolve("polyglot.pdf"), data);
        Path out = dir.resolve("polyglot.html");
        OfficeConvert.convert(in, out, OfficeConvert.Format.HTML, OfficeConvert.Settings.defaults());
        String html = Files.readString(out, StandardCharsets.UTF_8);
        assertTrue(html.contains("PDFTEXT-PG06"), html);
        assertFalse(html.contains("HTMLHEAD-PG06"), html);
        assertFalse(html.contains("<script"), html);
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] r = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    private static int indexOf(byte[] b, byte v) {
        return indexOf(b, v, 0);
    }

    private static int indexOf(byte[] b, byte v, int from) {
        for (int i = from; i < b.length; i++) {
            if (b[i] == v) {
                return i;
            }
        }
        return -1;
    }
}
