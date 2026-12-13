package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EpubFontStackSynthTest {

    @TempDir Path dir;

    private static Map<String, byte[]> parts(Path epub) throws Exception {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(Files.readAllBytes(epub)))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                out.put(e.getName(), zip.readAllBytes());
            }
        }
        return out;
    }

    private static Map<String, byte[]> zipParts(byte[] bytes) throws Exception {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                out.put(e.getName(), zip.readAllBytes());
            }
        }
        return out;
    }

    private static byte[] resource(String name) throws Exception {
        try (InputStream in = EpubFontStackSynthTest.class.getResourceAsStream("/synth/epub-fontstack/" + name)) {
            assertNotNull(in, name);
            return in.readAllBytes();
        }
    }

    @Test
    void reconversionCarriesTheFixtureFontStack() throws Exception {
        Path pdf = dir.resolve("input.pdf");
        Files.write(pdf, resource("input.pdf"));
        Path epub = dir.resolve("actual.epub");
        PdfToEpub.convert(pdf, epub, PdfToDocx.Options.defaults());
        Map<String, byte[]> actual = parts(epub);
        Map<String, byte[]> expected = zipParts(resource("output.epub"));
        for (int i = 1; i <= 4; i++) {
            String font = "OEBPS/fonts/font" + i + ".ttf";
            assertArrayEquals(expected.get(font), actual.get(font), font);
        }
        assertArrayEquals(expected.get("OEBPS/styles/book.css"), actual.get("OEBPS/styles/book.css"));
        String opf = new String(actual.get("OEBPS/content.opf"), StandardCharsets.UTF_8);
        assertTrue(opf.contains("<item id=\"font4\" href=\"fonts/font4.ttf\" media-type=\"font/ttf\"/>"), opf);
        assertTrue(new String(actual.get("OEBPS/text/ch1.xhtml"), StandardCharsets.UTF_8)
                .contains("BoldItalic Georgia quarter revenue grew"));
    }
}
