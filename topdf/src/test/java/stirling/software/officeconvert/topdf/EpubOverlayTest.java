package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * EPUB 3 media overlays (SMIL) in a static PDF rendition. Overlays only synchronize existing
 * content-document fragments with audio, so the text must survive exactly once, the transient
 * narration highlight (the {@code media:active-class} styling) must not be painted, and pars
 * must not drive pagination — fixed-layout geometry stays with the FXL handling.
 */
class EpubOverlayTest {

    @TempDir
    Path dir;

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private Path epub(String name, Map<String, byte[]> entries) throws IOException {
        Path file = dir.resolve(name);
        try (OutputStream os = Files.newOutputStream(file); ZipOutputStream zip = new ZipOutputStream(os)) {
            byte[] mimetype = utf8("application/epub+zip");
            ZipEntry first = new ZipEntry("mimetype");
            first.setMethod(ZipEntry.STORED);
            first.setSize(mimetype.length);
            CRC32 crc = new CRC32();
            crc.update(mimetype);
            first.setCrc(crc.getValue());
            zip.putNextEntry(first);
            zip.write(mimetype);
            zip.closeEntry();
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue());
                zip.closeEntry();
            }
        }
        return file;
    }

    private static String chapter(String head, String body) {
        return "<?xml version='1.0' encoding='utf-8'?>\n<!DOCTYPE html>\n"
                + "<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\">"
                + "<head><title>t</title>" + head + "</head><body>" + body + "</body></html>";
    }

    private static String smil(String pars) {
        return "<?xml version='1.0' encoding='utf-8'?>\n"
                + "<smil xmlns=\"http://www.w3.org/ns/SMIL\" xmlns:epub=\"http://www.idpf.org/2007/ops\" "
                + "version=\"3.0\"><body>" + pars + "</body></smil>";
    }

    private static String par(String id, String text, int begin, int end) {
        return "<par id=\"" + id + "\"><text src=\"" + text + "\"/>"
                + "<audio src=\"../audio/narr.mp3\" clipBegin=\"" + begin + "s\" clipEnd=\"" + end + "s\"/></par>";
    }

    private Map<String, byte[]> overlayBook(String extraMeta, String manifest, String spine) {
        Map<String, byte[]> e = new LinkedHashMap<>();
        e.put("META-INF/container.xml", utf8("<?xml version=\"1.0\"?><container version=\"1.0\" "
                + "xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles>"
                + "<rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/>"
                + "</rootfiles></container>"));
        e.put("OEBPS/content.opf", utf8("<?xml version=\"1.0\"?><package xmlns=\"http://www.idpf.org/2007/opf\" "
                + "version=\"3.0\" unique-identifier=\"uid\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                + "<dc:identifier id=\"uid\">urn:uuid:eb15-0000-4000-8000-000000000015</dc:identifier>"
                + "<dc:title>Overlay Test</dc:title><dc:language>en</dc:language>"
                + "<meta property=\"media:active-class\">-epub-overlay-active</meta>" + extraMeta
                + "</metadata><manifest>" + manifest
                + "<item id=\"mp3\" href=\"audio/narr.mp3\" media-type=\"audio/mpeg\"/>"
                + "<item id=\"css\" href=\"styles/book.css\" media-type=\"text/css\"/>"
                + "</manifest><spine>" + spine + "</spine></package>"));
        // The converter never plays audio; the clip's bytes only need to exist in the package.
        e.put("OEBPS/audio/narr.mp3", new byte[] {0x49, 0x44, 0x33, 0, 0, 0, 0, 0, 0, 0});
        e.put("OEBPS/styles/book.css", utf8(
                ".-epub-overlay-active { background-color: rgb(255,255,0); color: rgb(0,0,0) }\n"
                        + "html.-epub-overlay-playing * { color: rgb(128,128,128) }"));
        return e;
    }

    private String converted(String name, Map<String, byte[]> book) throws IOException {
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(epub(name + ".epub", book), out,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            return new PDFTextStripper().getText(doc);
        }
    }

    private static int yellowPixels(Path pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDFRenderer renderer = new PDFRenderer(doc);
            int yellow = 0;
            for (int p = 0; p < doc.getNumberOfPages(); p++) {
                BufferedImage img = renderer.renderImage(p, 1f);
                for (int y = 0; y < img.getHeight(); y++) {
                    for (int x = 0; x < img.getWidth(); x++) {
                        int rgb = img.getRGB(x, y);
                        if ((rgb >> 16 & 0xFF) > 240 && (rgb >> 8 & 0xFF) > 240 && (rgb & 0xFF) < 60) {
                            yellow++;
                        }
                    }
                }
            }
            return yellow;
        }
    }

    @Test
    void narratedTextSurvivesOnceAndNoHighlightIsPainted() throws IOException {
        Map<String, byte[]> book = overlayBook("<meta property=\"media:duration\">0:00:09</meta>",
                "<item id=\"c1\" href=\"text/one.xhtml\" media-type=\"application/xhtml+xml\" media-overlay=\"ov1\"/>"
                        + "<item id=\"c2\" href=\"text/two.xhtml\" media-type=\"application/xhtml+xml\" media-overlay=\"ov2\"/>"
                        + "<item id=\"ov1\" href=\"smil/one.smil\" media-type=\"application/smil+xml\"/>"
                        + "<item id=\"ov2\" href=\"smil/two.smil\" media-type=\"application/smil+xml\"/>",
                "<itemref idref=\"c1\"/><itemref idref=\"c2\"/>");
        String link = "<link rel=\"stylesheet\" href=\"../styles/book.css\"/>";
        book.put("OEBPS/text/one.xhtml", utf8(chapter(link, "<h1>Chapter One</h1><p>"
                + "<span id=\"s1\">Alpha narration begins here.</span> "
                + "<span id=\"s2\">Beta follows on the same line.</span> "
                + "<span id=\"s3\">Gamma closes the first chapter.</span></p>"
                + "<p>Unnarrated tail text stays visible.</p>")));
        book.put("OEBPS/text/two.xhtml", utf8(chapter(link, "<h1>Chapter Two</h1><p>"
                + "<span id=\"w1\">Word</span> <span id=\"w2\">by</span> <span id=\"w3\">word</span> "
                + "<span id=\"w4\">granularity</span> <span id=\"w5\">wins.</span></p>")));
        book.put("OEBPS/smil/one.smil", utf8(smil(par("p1", "../text/one.xhtml#s1", 0, 3)
                + par("p2", "../text/one.xhtml#s2", 3, 6) + par("p3", "../text/one.xhtml#s3", 6, 9))));
        book.put("OEBPS/smil/two.smil", utf8(smil(par("p1", "../text/two.xhtml#w1", 0, 2)
                + par("p2", "../text/two.xhtml#w3", 2, 4))));

        Path pdf = dir.resolve("reflow.pdf");
        OfficeToPdf.convert(epub("reflow.epub", book), pdf,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        String text;
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            text = new PDFTextStripper().getText(doc);
        }
        for (String kept : new String[] {"Alpha narration begins here.", "Beta follows on the same line.",
                "Gamma closes the first chapter.", "Unnarrated tail text stays visible.",
                "Word by word granularity wins."}) {
            assertTrue(text.contains(kept), "missing: " + kept + " in " + text);
            assertEquals(text.indexOf(kept), text.lastIndexOf(kept), "duplicated: " + kept);
        }
        // The active-class highlight is transient playback styling; a static page must not paint it.
        assertEquals(0, yellowPixels(pdf));
    }

    @Test
    void overlayEdgesKeepPagebreakCaptionTextOnlyAndMediaFallbackText() throws IOException {
        Map<String, byte[]> book = overlayBook("",
                "<item id=\"c1\" href=\"text/one.xhtml\" media-type=\"application/xhtml+xml\" media-overlay=\"ov1\"/>"
                        + "<item id=\"ov1\" href=\"smil/one.smil\" media-type=\"application/smil+xml\"/>",
                "<itemref idref=\"c1\"/>");
        String link = "<link rel=\"stylesheet\" href=\"../styles/book.css\"/>";
        book.put("OEBPS/text/one.xhtml", utf8(chapter(link, "<h1>Edge Chapter</h1><p>"
                + "<span id=\"e1\">Edge opening sentence.</span> "
                + "<span id=\"pg1\" epub:type=\"pagebreak\" role=\"doc-pagebreak\" aria-label=\"12\"> 12</span> "
                + "<span id=\"e2\">Sentence after the page break.</span></p>"
                + "<figure id=\"fig1\"><figcaption id=\"cap1\">Figure caption is narrated too.</figcaption></figure>"
                + "<p id=\"tts1\">Text-only par sentence for speech.</p>"
                + "<audio controls=\"controls\" src=\"../audio/narr.mp3\">"
                + "<p>Embedded audio transcript fallback text.</p></audio>")));
        book.put("OEBPS/smil/one.smil", utf8(smil(
                "<seq id=\"chap\" epub:textref=\"../text/one.xhtml#e1\" epub:type=\"chapter\">"
                        + par("p1", "../text/one.xhtml#e1", 0, 2)
                        + "<par id=\"p2\" epub:type=\"pagebreak\"><text src=\"../text/one.xhtml#pg1\"/>"
                        + "<audio src=\"../audio/narr.mp3\" clipBegin=\"2s\" clipEnd=\"3s\"/></par>"
                        + par("p3", "../text/one.xhtml#e2", 3, 5)
                        + "<seq id=\"fig\" epub:textref=\"../text/one.xhtml#fig1\">"
                        + par("p4", "../text/one.xhtml#cap1", 5, 7) + "</seq>"
                        + "<par id=\"p5\"><text src=\"../text/one.xhtml#tts1\"/></par>"
                        + "</seq>")));

        String text = converted("edges", book);
        for (String kept : new String[] {"Edge opening sentence.", "Sentence after the page break.",
                "Figure caption is narrated too.", "Text-only par sentence for speech.",
                "Embedded audio transcript fallback text."}) {
            assertTrue(text.contains(kept), "missing: " + kept + " in " + text);
        }
    }

    @Test
    void fixedLayoutOverlayBooksKeepEveryPagesNarratedText() throws IOException {
        // Geometry (one 450x600pt page per spine itemref) is the fixed-layout handling's job;
        // here we only pin that SMIL pars neither drop nor duplicate a fixed page's text.
        Map<String, byte[]> book = overlayBook(
                "<meta property=\"media:duration\">0:00:12</meta>"
                        + "<meta property=\"rendition:layout\">pre-paginated</meta>"
                        + "<meta property=\"rendition:spread\">none</meta>",
                "<item id=\"pg1\" href=\"text/p1.xhtml\" media-type=\"application/xhtml+xml\" media-overlay=\"s1\"/>"
                        + "<item id=\"pg2\" href=\"text/p2.xhtml\" media-type=\"application/xhtml+xml\" media-overlay=\"s2\"/>"
                        + "<item id=\"s1\" href=\"smil/p1.smil\" media-type=\"application/smil+xml\"/>"
                        + "<item id=\"s2\" href=\"smil/p2.smil\" media-type=\"application/smil+xml\"/>",
                "<itemref idref=\"pg1\"/><itemref idref=\"pg2\"/>");
        String head = "<meta name=\"viewport\" content=\"width=600, height=800\"/>"
                + "<link rel=\"stylesheet\" href=\"../styles/book.css\"/>";
        book.put("OEBPS/text/p1.xhtml", utf8(chapter(head,
                "<p><span id=\"f1\">Fixed page one first sentence.</span></p>"
                        + "<p><span id=\"f2\">Fixed page one second sentence.</span></p>")));
        book.put("OEBPS/text/p2.xhtml", utf8(chapter(head,
                "<p><span id=\"f1\">Fixed page two narration line.</span></p>"
                        + "<p><span id=\"f2\">Fixed page two closing line.</span></p>")));
        book.put("OEBPS/smil/p1.smil", utf8(smil(par("p1", "../text/p1.xhtml#f1", 0, 3)
                + par("p2", "../text/p1.xhtml#f2", 3, 6))));
        book.put("OEBPS/smil/p2.smil", utf8(smil(par("p1", "../text/p2.xhtml#f1", 0, 3)
                + par("p2", "../text/p2.xhtml#f2", 3, 6))));

        String text = converted("fxl", book);
        for (String kept : new String[] {"Fixed page one first sentence.", "Fixed page one second sentence.",
                "Fixed page two narration line.", "Fixed page two closing line."}) {
            assertTrue(text.contains(kept), "missing: " + kept + " in " + text);
            assertEquals(text.indexOf(kept), text.lastIndexOf(kept), "duplicated: " + kept);
        }
    }
}
