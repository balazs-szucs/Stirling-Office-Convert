package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// The hashes are those captured from the converter before decoded-image caching (see
// synth/image-cache/output.txt); the second conversion of each format runs with a warm cache.
class ImageCacheFixtureTest {

    private static final String DOCX_MEDIA_SHA256 =
            "b2aa92c518694224344c1fb7e66cdf2bec6cb13f17a40b3879f5887829f12f35";

    private static final String SVG_PAGES_1_TO_4_SHA256 =
            "b3297264588bfc2533ba270e238ff9de83929fb433fdb5c85bcdefb2d4033f60";

    @TempDir Path dir;

    @Test
    void sharedImagesConvertIdenticallyWithAWarmCache() throws Exception {
        Path pdf = dir.resolve("input.pdf");
        try (InputStream in = getClass().getResourceAsStream("/synth/image-cache/input.pdf")) {
            assertNotNull(in, "synth/image-cache/input.pdf");
            Files.copy(in, pdf);
        }

        List<byte[]> first = docxMedia(pdf, "first.docx");
        List<byte[]> second = docxMedia(pdf, "second.docx");
        assertEquals(1, first.size());
        assertEquals(first.size(), second.size());
        for (int i = 0; i < first.size(); i++) {
            assertArrayEquals(first.get(i), second.get(i), "media part " + i);
        }
        assertEquals(DOCX_MEDIA_SHA256, sha256(first));

        List<Path> firstSvg = svgPages(pdf, "first", 4);
        List<Path> secondSvg = svgPages(pdf, "second", 4);
        assertEquals(4, firstSvg.size());
        for (int i = 0; i < firstSvg.size(); i++) {
            assertArrayEquals(Files.readAllBytes(firstSvg.get(i)), Files.readAllBytes(secondSvg.get(i)),
                    "page " + (i + 1));
        }
        assertEquals(SVG_PAGES_1_TO_4_SHA256, sha256(firstSvg.stream().map(p -> readBytes(p)).toList()));
    }

    private List<byte[]> docxMedia(Path pdf, String name) throws IOException {
        Path docx = dir.resolve(name);
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        List<String> names = new ArrayList<>();
        List<byte[]> out = new ArrayList<>();
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            for (ZipEntry entry : Collections.list(zip.entries())) {
                if (entry.getName().startsWith("word/media/")) {
                    names.add(entry.getName());
                }
            }
            Collections.sort(names);
            for (String media : names) {
                out.add(zip.getInputStream(zip.getEntry(media)).readAllBytes());
            }
        }
        return out;
    }

    private List<Path> svgPages(Path pdf, String stem, int pages) throws IOException {
        Path target = dir.resolve(stem + ".svg");
        PdfToSvg.convert(pdf, target, PdfToSvg.Options.defaults().pages(1, pages));
        List<Path> out = new ArrayList<>();
        for (int i = 1; i <= pages; i++) {
            out.add(dir.resolve(stem + "-" + i + ".svg"));
        }
        out.sort(Comparator.comparingInt(p -> {
            String name = p.getFileName().toString();
            return Integer.parseInt(name.substring(name.lastIndexOf('-') + 1, name.indexOf('.')));
        }));
        return out;
    }

    private static byte[] readBytes(Path path) {
        try {
            return Files.readAllBytes(path);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String sha256(List<byte[]> parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (byte[] part : parts) {
                digest.update(part);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is part of every Java runtime", e);
        }
    }
}
