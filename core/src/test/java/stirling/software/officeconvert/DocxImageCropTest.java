package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocxImageCropTest {

    @TempDir Path dir;

    // One entry per page of synth/docx-imagecrop/input.pdf: srcRect percentages (100000 = 100%),
    // display extent in EMU (12700 per point), rotation in 60000ths of a degree, and flipH.
    private static final Set<String> EXPECTED = Set.of(
            "l=20000 t=20000 r=25000 b=30000 cx=1397000 cy=635000 rot=0 flip=false",
            "l=10000 t=0 r=0 b=0 cx=2286000 cy=1270000 rot=0 flip=false",
            "l=25000 t=20000 r=25000 b=40000 cx=1270000 cy=508000 rot=16200000 flip=false",
            "l=25000 t=40000 r=25000 b=20000 cx=1270000 cy=508000 rot=5400000 flip=false",
            "l=25000 t=30000 r=20000 b=20000 cx=1397000 cy=635000 rot=10800000 flip=false",
            "l=25000 t=20000 r=20000 b=30000 cx=1397000 cy=635000 rot=0 flip=true",
            "l=20000 t=30000 r=25000 b=20000 cx=1397000 cy=635000 rot=10800000 flip=true");

    private static final Pattern PIC = Pattern.compile("<pic:pic>.*?</pic:pic>", Pattern.DOTALL);
    private static final Pattern SRC_RECT = Pattern.compile("<a:srcRect l=\"(\\d+)\" t=\"(\\d+)\" r=\"(\\d+)\" b=\"(\\d+)\"/>");
    private static final Pattern EXT = Pattern.compile("<a:ext cx=\"(\\d+)\" cy=\"(\\d+)\"/>");
    private static final Pattern WP_EXTENT = Pattern.compile("<wp:extent cx=\"(\\d+)\" cy=\"(\\d+)\"/>");
    private static final Pattern ROT = Pattern.compile("rot=\"(\\d+)\"");

    @Test
    void clippedImagesEmitSrcRectsAndClipFrames() throws Exception {
        Path pdf = copyResource("/synth/docx-imagecrop/input.pdf", dir.resolve("input.pdf"));
        Path docx = dir.resolve("cropped.docx");
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        assertEquals(EXPECTED, drawings(docx));
        assertMediaGeometry(docx);
    }

    @Test
    void trioOutputKeepsSrcRectsAndFullSourceImages() throws Exception {
        Path docx = copyResource("/synth/docx-imagecrop/output.docx", dir.resolve("trio.docx"));
        assertEquals(EXPECTED, drawings(docx));
        assertMediaGeometry(docx);
    }

    private static Set<String> drawings(Path docx) throws Exception {
        String xml;
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            xml = new String(zip.getInputStream(zip.getEntry("word/document.xml")).readAllBytes(), StandardCharsets.UTF_8);
        }
        List<String> extents = new ArrayList<>();
        Matcher wp = WP_EXTENT.matcher(xml);
        while (wp.find()) {
            extents.add(wp.group(1) + "x" + wp.group(2));
        }
        Set<String> out = new LinkedHashSet<>();
        List<String> picExtents = new ArrayList<>();
        Matcher pics = PIC.matcher(xml);
        while (pics.find()) {
            String pic = pics.group();
            Matcher src = SRC_RECT.matcher(pic);
            assertTrue(src.find(), "every clipped picture carries a:srcRect: " + pic);
            Matcher ext = EXT.matcher(pic);
            assertTrue(ext.find(), "picture carries a:ext: " + pic);
            picExtents.add(ext.group(1) + "x" + ext.group(2));
            Matcher rot = ROT.matcher(pic);
            String rotVal = rot.find() ? rot.group(1) : "0";
            out.add("l=" + src.group(1) + " t=" + src.group(2) + " r=" + src.group(3) + " b=" + src.group(4)
                    + " cx=" + ext.group(1) + " cy=" + ext.group(2)
                    + " rot=" + rotVal + " flip=" + pic.contains("flipH=\"1\""));
        }
        assertEquals(extents, picExtents, "wp:extent carries the same clip frame as a:ext");
        assertEquals(EXPECTED.size(), out.size(), "one distinct drawing per synth page");
        return out;
    }

    private static void assertMediaGeometry(Path docx) throws Exception {
        List<String> images = new ArrayList<>();
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            for (ZipEntry e : Collections.list(zip.entries())) {
                if (e.getName().startsWith("word/media/")) {
                    BufferedImage img = ImageIO.read(zip.getInputStream(e));
                    assertNotNull(img, e.getName());
                    images.add(e.getName() + " " + img.getWidth() + "x" + img.getHeight());
                }
            }
        }
        assertEquals(7, images.size(), "one full source image per page: " + images);
        for (String image : images) {
            assertTrue(image.endsWith(" 400x200"), "DOCX keeps the full 400x200 source; crop is srcRect only: " + image);
        }
    }

    private Path copyResource(String resource, Path target) throws Exception {
        try (InputStream in = getClass().getResourceAsStream(resource)) {
            assertNotNull(in, "missing test resource " + resource);
            Files.copy(in, target);
        }
        return target;
    }
}
