package stirling.software.officeconvert.sink;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToEpub;
import stirling.software.officeconvert.PdfToOdt;
import stirling.software.officeconvert.PdfToPptx;

/**
 * Pin the per-part compression strategy of {@link ZipParts}: already-compressed pictures and tiny
 * parts are stored, everything else (XML, SVG, BMP, fonts) is deflated. Entry order and
 * uncompressed part bytes never change; only the zip entry method does.
 */
class ZipLevelsTest {

    @TempDir Path dir;

    private record Part(String name, int method, byte[] bytes) {}

    private static byte[] noisy(int length, long seed) {
        byte[] bytes = new byte[length];
        new Random(seed).nextBytes(bytes);
        return bytes;
    }

    private static byte[] xml(int length) {
        String unit = "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/"
                + "2006/relationships/officeDocument\" Target=\"word/document.xml\"/>";
        StringBuilder sb = new StringBuilder(length + unit.length());
        while (sb.length() < length) {
            sb.append(unit);
        }
        return sb.toString().substring(0, length).getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    private List<Part> read(Path zip) throws IOException {
        List<Part> parts = new ArrayList<>();
        try (ZipFile file = new ZipFile(zip.toFile())) {
            Enumeration<? extends ZipEntry> entries = file.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                try (InputStream in = file.getInputStream(entry)) {
                    parts.add(new Part(entry.getName(), entry.getMethod(), in.readAllBytes()));
                }
            }
        }
        return parts;
    }

    private static Part find(List<Part> parts, String name) {
        return parts.stream().filter(p -> p.name().equals(name)).findFirst()
                .orElseThrow(() -> new AssertionError("missing entry " + name + " in " + parts));
    }

    private static byte[] maskTimestamps(byte[] bytes) {
        // core and meta parts carry the conversion time; nothing else in a part may change.
        String text = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        return text.replaceAll("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z?", "TS")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test
    void compressedPicturesAreStoredAndTextPartsDeflatedWithIdenticalBytes() throws IOException {
        byte[] jpeg = noisy(64_000, 11);
        byte[] png = noisy(40_000, 12);
        byte[] gif = noisy(30_000, 13);
        byte[] webp = noisy(20_000, 14);
        byte[] jpg = noisy(50_000, 15);
        byte[] svg = xml(5_000);
        byte[] bmp = noisy(50_000, 16);
        byte[] document = xml(9_000);

        Path zipPath = dir.resolve("parts.zip");
        try (OutputStream file = Files.newOutputStream(zipPath);
                ZipOutputStream zip = ZipParts.open(file)) {
            zip.setLevel(6);
            ZipParts.picture(zip, "word/media/image1.jpeg", jpeg);
            ZipParts.picture(zip, "word/media/image2.png", png);
            ZipParts.picture(zip, "OEBPS/images/p1.jpg", jpg);
            ZipParts.picture(zip, "OEBPS/images/p2.gif", gif);
            ZipParts.picture(zip, "OEBPS/images/p3.webp", webp);
            ZipParts.picture(zip, "OEBPS/images/p4.JPG", noisy(1_000, 17));
            ZipParts.picture(zip, "word/media/image3.svg", svg);
            ZipParts.picture(zip, "word/media/image4.bmp", bmp);
            ZipParts.part(zip, "word/document.xml", document);
            zip.finish();
        }

        List<Part> parts = read(zipPath);
        assertEquals(
                List.of("word/media/image1.jpeg", "word/media/image2.png", "OEBPS/images/p1.jpg",
                        "OEBPS/images/p2.gif", "OEBPS/images/p3.webp", "OEBPS/images/p4.JPG",
                        "word/media/image3.svg", "word/media/image4.bmp", "word/document.xml"),
                parts.stream().map(Part::name).toList(), "zip entry order must be preserved");
        for (String name : List.of("word/media/image1.jpeg", "word/media/image2.png", "OEBPS/images/p1.jpg",
                "OEBPS/images/p2.gif", "OEBPS/images/p3.webp", "OEBPS/images/p4.JPG")) {
            assertEquals(ZipEntry.STORED, find(parts, name).method(), name + " must be stored");
        }
        for (String name : List.of("word/media/image3.svg", "word/media/image4.bmp", "word/document.xml")) {
            assertEquals(ZipEntry.DEFLATED, find(parts, name).method(), name + " must be deflated");
        }
        assertArrayEquals(jpeg, find(parts, "word/media/image1.jpeg").bytes());
        assertArrayEquals(png, find(parts, "word/media/image2.png").bytes());
        assertArrayEquals(jpg, find(parts, "OEBPS/images/p1.jpg").bytes());
        assertArrayEquals(gif, find(parts, "OEBPS/images/p2.gif").bytes());
        assertArrayEquals(webp, find(parts, "OEBPS/images/p3.webp").bytes());
        assertArrayEquals(svg, find(parts, "word/media/image3.svg").bytes());
        assertArrayEquals(bmp, find(parts, "word/media/image4.bmp").bytes());
        assertArrayEquals(document, find(parts, "word/document.xml").bytes());
    }

    @Test
    void tinyPartsAreStoredAtTheEdge() throws IOException {
        byte[] tiny = xml(20);
        byte[] atLimit = xml(ZipParts.TINY_PART);
        byte[] overLimit = xml(ZipParts.TINY_PART + 1);
        assertEquals(ZipParts.TINY_PART, atLimit.length);
        assertEquals(ZipParts.TINY_PART + 1, overLimit.length);

        Path zipPath = dir.resolve("tiny.zip");
        try (OutputStream file = Files.newOutputStream(zipPath);
                ZipOutputStream zip = ZipParts.open(file)) {
            zip.setLevel(6);
            ZipParts.part(zip, "docProps/tiny.xml", tiny);
            ZipParts.part(zip, "docProps/at.xml", atLimit);
            ZipParts.part(zip, "docProps/over.xml", overLimit);
            ZipParts.part(zip, "docProps/empty.xml", new byte[0]);
            zip.finish();
        }

        List<Part> parts = read(zipPath);
        assertEquals(ZipEntry.STORED, find(parts, "docProps/tiny.xml").method(), "20-byte part must be stored");
        assertEquals(ZipEntry.STORED, find(parts, "docProps/at.xml").method(), "part at the limit must be stored");
        assertEquals(ZipEntry.DEFLATED, find(parts, "docProps/over.xml").method(),
                "part over the limit must be deflated");
        assertEquals(ZipEntry.STORED, find(parts, "docProps/empty.xml").method(), "empty part must be stored");
        assertArrayEquals(tiny, find(parts, "docProps/tiny.xml").bytes());
        assertArrayEquals(atLimit, find(parts, "docProps/at.xml").bytes());
        assertArrayEquals(overLimit, find(parts, "docProps/over.xml").bytes());
        assertEquals(0, find(parts, "docProps/empty.xml").bytes().length);
    }

    private Path synthInput() throws IOException {
        Path input = dir.resolve("input.pdf");
        try (InputStream in = getClass().getResourceAsStream("/synth/zip-levels/input.pdf")) {
            assertNotNull(in, "synth fixture input.pdf must be on the test classpath");
            Files.copy(in, input);
        }
        return input;
    }

    private Path fixtureOutput() throws IOException {
        Path output = dir.resolve("expected.docx");
        try (InputStream in = getClass().getResourceAsStream("/synth/zip-levels/output.docx")) {
            assertNotNull(in, "synth fixture output.docx must be on the test classpath");
            Files.copy(in, output);
        }
        return output;
    }

    @Test
    void synthDocxMatchesFixtureOrderMethodsAndPartBytes() throws IOException {
        Path input = synthInput();
        Path converted = dir.resolve("converted.docx");
        PdfToDocx.convert(input, converted, PdfToDocx.Options.defaults());

        List<Part> actual = read(converted);
        List<Part> expected = read(fixtureOutput());
        assertEquals(expected.stream().map(Part::name).toList(), actual.stream().map(Part::name).toList(),
                "zip entry order must match the fixture");
        assertEquals(expected.stream().map(Part::method).toList(), actual.stream().map(Part::method).toList(),
                "zip entry methods must match the fixture");
        for (Part part : expected) {
            assertArrayEquals(maskTimestamps(part.bytes()), maskTimestamps(find(actual, part.name()).bytes()),
                    "uncompressed bytes of " + part.name() + " must match the fixture");
        }

        Part media = find(actual, "word/media/image1.jpeg");
        assertEquals(ZipEntry.STORED, media.method(), "JPEG media must be stored, not deflated");
        assertTrue(media.bytes().length > 100_000, "fixture media must be a large JPEG, was " + media.bytes().length);
        for (Part part : actual) {
            if (part.name().endsWith(".xml")) {
                assertEquals(ZipEntry.DEFLATED, part.method(), part.name() + " must stay deflated in this fixture");
            }
        }
    }

    @Test
    void synthWritersStoreJpegMediaAndDeflateXml() throws IOException {
        Path input = synthInput();
        byte[] docxMedia = null;

        Path docx = dir.resolve("out.docx");
        PdfToDocx.convert(input, docx, PdfToDocx.Options.defaults());
        docxMedia = find(read(docx), "word/media/image1.jpeg").bytes();

        Path pptx = dir.resolve("out.pptx");
        PdfToPptx.convert(input, pptx, PdfToPptx.Options.defaults());
        List<Part> pptxParts = read(pptx);
        Part pptxMedia = find(pptxParts, "ppt/media/image1.jpeg");
        assertEquals(ZipEntry.STORED, pptxMedia.method(), "PPTX JPEG media must be stored");
        assertArrayEquals(docxMedia, pptxMedia.bytes(), "PPTX media bytes must equal the DOCX media bytes");
        assertEquals(ZipEntry.DEFLATED, find(pptxParts, "ppt/slides/slide1.xml").method());
        assertEquals(ZipEntry.DEFLATED, find(pptxParts, "[Content_Types].xml").method());

        Path epub = dir.resolve("out.epub");
        PdfToEpub.convert(input, epub, PdfToDocx.Options.defaults());
        List<Part> epubParts = read(epub);
        Part epubMedia = find(epubParts, "OEBPS/images/p1.jpg");
        assertEquals(ZipEntry.STORED, epubMedia.method(), "EPUB JPEG media must be stored");
        assertArrayEquals(docxMedia, epubMedia.bytes(), "EPUB media bytes must equal the DOCX media bytes");
        assertEquals(ZipEntry.STORED, find(epubParts, "OEBPS/images/cover.jpg").method(),
                "EPUB cover JPEG must be stored");
        assertEquals(ZipEntry.DEFLATED, epubParts.stream()
                .filter(p -> p.name().startsWith("OEBPS/text/")).findFirst().orElseThrow().method());
        assertEquals(ZipEntry.DEFLATED, find(epubParts, "META-INF/container.xml").method());

        Path odt = dir.resolve("out.odt");
        PdfToOdt.convert(input, odt, PdfToDocx.Options.defaults());
        List<Part> odtParts = read(odt);
        Part odtMedia = find(odtParts, "Pictures/image1.jpeg");
        assertEquals(ZipEntry.STORED, odtMedia.method(), "ODT JPEG media must be stored");
        assertArrayEquals(docxMedia, odtMedia.bytes(), "ODT media bytes must equal the DOCX media bytes");
        assertEquals(ZipEntry.DEFLATED, find(odtParts, "content.xml").method());
        assertEquals(ZipEntry.DEFLATED, find(odtParts, "META-INF/manifest.xml").method());

        // XLSX has no media in this fixture and no part at or under the tiny limit, so the
        // strategy must leave every entry deflated and byte-identical in size to a plain
        // level-6 package: pin that the smallest part stays deflated rather than stored.
        Path xlsx = dir.resolve("out.xlsx");
        stirling.software.officeconvert.PdfToXlsx.convert(input, xlsx,
                stirling.software.officeconvert.PdfToXlsx.Options.defaults());
        List<Part> xlsxParts = read(xlsx);
        assertTrue(xlsxParts.stream().allMatch(p -> p.method() == ZipEntry.DEFLATED),
                "XLSX parts over the tiny limit must stay deflated: " + xlsxParts);
        assertTrue(xlsxParts.stream().allMatch(p -> p.bytes().length > ZipParts.TINY_PART),
                "fixture XLSX parts must all exceed the tiny limit for that assertion to mean anything");
    }

    @Test
    void inMemoryPartsRoundTripThroughZipPartsOpen() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = ZipParts.open(bytes)) {
            zip.setLevel(6);
            ZipParts.part(zip, "a/b.jpeg", noisy(2_000, 21));
            ZipParts.part(zip, "a/b.xml", xml(2_000));
            zip.finish();
        }
        Path zipPath = dir.resolve("memory.zip");
        Files.write(zipPath, bytes.toByteArray());
        List<Part> parts = read(zipPath);
        assertEquals(ZipEntry.STORED, find(parts, "a/b.jpeg").method());
        assertEquals(ZipEntry.DEFLATED, find(parts, "a/b.xml").method());
        assertTrue(Arrays.equals(xml(2_000), find(parts, "a/b.xml").bytes()));
    }
}
