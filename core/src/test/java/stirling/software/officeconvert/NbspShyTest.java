package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A source NBSP must not collapse to a space and a source soft hyphen must not vanish. */
class NbspShyTest {

    @TempDir static Path dir;

    static Path input;

    @BeforeAll
    static void fixture() throws IOException {
        input = dir.resolve("input.pdf");
        try (InputStream in = NbspShyTest.class.getResourceAsStream("/synth/nbsp-shy/input.pdf")) {
            assertNotNull(in, "synth/nbsp-shy/input.pdf fixture");
            Files.copy(in, input);
        }
    }

    private static Map<String, String> zip(Path file) throws IOException {
        Map<String, String> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(Files.readAllBytes(file)))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                parts.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return parts;
    }

    private static String epubText(Path epub) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> part : zip(epub).entrySet()) {
            if (part.getKey().endsWith(".xhtml")) {
                sb.append(part.getValue());
            }
        }
        return sb.toString();
    }

    @Test
    void theFixtureReallyCarriesOneNbspAndOneSoftHyphen() throws IOException {
        String source;
        try (var doc = Loader.loadPDF(input.toFile())) {
            source = new PDFTextStripper().getText(doc);
        }
        assertTrue(source.contains("Alpha\u00A0beta"), source);
        assertTrue(source.contains("exam\u00ADple"), source);
    }

    @Test
    void epubKeepsBothCharactersLiteral() throws IOException {
        Path epub = dir.resolve("out.epub");
        OfficeConvert.convert(input, epub);
        String text = epubText(epub);
        assertTrue(text.contains("Alpha\u00A0beta"), text);
        assertTrue(text.contains("exam\u00ADple"), text);
        assertFalse(text.contains("Alpha beta"), "NBSP collapsed to a plain space: " + text);
    }

    @Test
    void theCommittedEpubSnapshotKeepsBothCharacters() throws IOException {
        Path epub = dir.resolve("snapshot.epub");
        try (InputStream in = NbspShyTest.class.getResourceAsStream("/synth/nbsp-shy/output.epub")) {
            assertNotNull(in, "synth/nbsp-shy/output.epub fixture");
            Files.copy(in, epub);
        }
        String text = epubText(epub);
        assertTrue(text.contains("Alpha\u00A0beta"), text);
        assertTrue(text.contains("exam\u00ADple"), text);
    }

    @Test
    void txtKeepsBothCharactersLiteral() throws IOException {
        Path txt = dir.resolve("out.txt");
        OfficeConvert.convert(input, txt);
        String text = Files.readString(txt, StandardCharsets.UTF_8);
        assertTrue(text.contains("Alpha\u00A0beta"), text);
        assertTrue(text.contains("exam\u00ADple"), text);
        assertFalse(text.contains("Alpha beta"), "NBSP collapsed to a plain space: " + text);
    }

    @Test
    void docxKeepsNbspLiteralAndSoftHyphenAsAnElement() throws IOException {
        Path docx = dir.resolve("out.docx");
        OfficeConvert.convert(input, docx);
        String xml = zip(docx).get("word/document.xml");
        assertNotNull(xml);
        assertTrue(xml.contains("Alpha\u00A0beta"), xml);
        assertTrue(xml.contains("<w:softHyphen/>"), xml);
        assertFalse(xml.contains("Alpha beta"), "NBSP collapsed to a plain space: " + xml);
    }
}
