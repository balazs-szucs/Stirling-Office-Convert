package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

class JustifyFd408Test {

    private static final Pattern JC = Pattern.compile("<w:jc w:val=\"(\\w+)\"/>");
    private static final Pattern ALIGN = Pattern.compile("text-align:(\\w+)");
    private static final Pattern PARA = Pattern.compile("<w:p[ >].*?</w:p>", Pattern.DOTALL);
    private static final Pattern BLOCK = Pattern.compile("<(p|h\\d)[^>]*>(.*?)</\\1>", Pattern.DOTALL);

    private static Map<String, String[]> expected() throws IOException {
        Map<String, String[]> out = new LinkedHashMap<>();
        try (InputStream in = JustifyFd408Test.class.getResourceAsStream("/synth/fd408-justify/output.txt")) {
            assertNotNull(in, "synth/fd408-justify/output.txt");
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList()) {
                if (line.isBlank()) {
                    continue;
                }
                String t = line.trim();
                int epubAt = t.indexOf(" epub=");
                int docxAt = t.indexOf(" docx=");
                String marker = t.substring(0, epubAt).trim();
                String epub = t.substring(epubAt + 6, docxAt).trim();
                String docx = t.substring(docxAt + 6).trim();
                out.put(marker, new String[] {epub, docx});
            }
        }
        return out;
    }

    private static byte[] pdf() throws IOException {
        try (InputStream in = JustifyFd408Test.class.getResourceAsStream("/synth/fd408-justify/input.pdf")) {
            assertNotNull(in, "synth/fd408-justify/input.pdf");
            return in.readAllBytes();
        }
    }

    private static byte[] convert(OfficeConvert.Format format) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf())) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            OfficeConvert.convert(doc, out, format, OfficeConvert.Settings.defaults());
            return out.toByteArray();
        }
    }

    private static Map<String, String> zipParts(byte[] zip) throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null;) {
                if (e.getName().endsWith(".xhtml") || e.getName().endsWith(".xml")) {
                    out.put(e.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
        return out;
    }

    private static String epubAlign(Map<String, String> parts, String marker) {
        for (String body : parts.values()) {
            Matcher blocks = BLOCK.matcher(body);
            while (blocks.find()) {
                String text = blocks.group(2).replaceAll("<[^>]+>", "");
                if (text.contains(marker)) {
                    Matcher a = ALIGN.matcher(blocks.group(0));
                    return a.find() ? a.group(1) : "left";
                }
            }
        }
        return null;
    }

    private static String docxAlign(Map<String, String> parts, String marker) {
        String xml = parts.get("word/document.xml");
        assertNotNull(xml, parts.keySet().toString());
        Matcher paras = PARA.matcher(xml);
        while (paras.find()) {
            String text = paras.group().replaceAll("<[^>]+>", "");
            if (text.contains(marker)) {
                Matcher jc = JC.matcher(paras.group());
                return jc.find() ? jc.group(1) : "left";
            }
        }
        return null;
    }

    @Test
    void synthBookKeepsDetectedAlignmentInEpubAndDocx() throws IOException {
        Map<String, String[]> want = expected();
        Map<String, String> epub = zipParts(convert(OfficeConvert.Format.EPUB));
        Map<String, String> docx = zipParts(convert(OfficeConvert.Format.DOCX));
        for (var e : want.entrySet()) {
            String gotEpub = epubAlign(epub, e.getKey());
            String gotDocx = docxAlign(docx, e.getKey());
            assertNotNull(gotEpub, "epub missing " + e.getKey());
            assertNotNull(gotDocx, "docx missing " + e.getKey());
            assertEquals(e.getValue()[0], gotEpub, "epub align for " + e.getKey());
            assertEquals(e.getValue()[1], gotDocx, "docx align for " + e.getKey());
        }
        assertTrue(want.containsKey("RIGHTFD408"));
    }
}
