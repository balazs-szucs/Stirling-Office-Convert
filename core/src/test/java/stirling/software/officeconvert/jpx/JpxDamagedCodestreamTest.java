package stirling.software.officeconvert.jpx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PageDrawer;
import org.apache.pdfbox.rendering.PageDrawerParameters;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.GuardedRenderer;
import stirling.software.officeconvert.extract.Warnings;

/** Damaged codestreams (synth resources, see synth/jpx-damaged/README.txt) are refused, and a page drawing one is reported partial instead of aborting. */
class JpxDamagedCodestreamTest {

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = JpxDamagedCodestreamTest.class.getResourceAsStream("/synth/jpx-damaged/" + name)) {
            if (in == null) {
                throw new IOException("missing synth resource " + name);
            }
            return in.readAllBytes();
        }
    }

    private static int marker(byte[] data, int code) {
        for (int i = 0; i + 1 < data.length; i++) {
            if ((data[i] & 0xFF) == 0xFF && (data[i + 1] & 0xFF) == code) {
                return i;
            }
        }
        throw new AssertionError("marker not found");
    }

    @Test
    void validCodestreamsDecode() throws IOException {
        assertEquals(128, JpxDecoder.decode(resource("valid.j2k")).raster().width());
        assertEquals(96, JpxDecoder.decode(resource("valid.j2k")).raster().height());
        assertEquals(128, JpxDecoder.decode(resource("valid-ml.j2k")).raster().width());
    }

    @Test
    void truncatedCodestreamIsRefused() throws IOException {
        byte[] valid = resource("valid.j2k");
        byte[] cut = Arrays.copyOf(valid, valid.length * 55 / 100);
        JpxException e = assertThrows(JpxException.class, () -> JpxDecoder.decode(cut));
        assertTrue(e.getMessage().contains("truncated"), e::getMessage);
    }

    @Test
    void missingTileIsRefused() throws IOException {
        byte[] valid = resource("valid-mt.j2k");
        int tile = marker(valid, 0x90);
        int last = tile;
        while (tile + 10 <= valid.length && (valid[tile] & 0xFF) == 0xFF && valid[tile + 1] == (byte) 0x90) {
            last = tile;
            long psot = ((valid[tile + 6] & 0xFFL) << 24) | ((valid[tile + 7] & 0xFFL) << 16)
                    | ((valid[tile + 8] & 0xFFL) << 8) | valid[tile + 9] & 0xFFL;
            if (psot == 0) {
                break;
            }
            tile += (int) psot;
        }
        byte[] cut = Arrays.copyOf(valid, last + 2);
        cut[cut.length - 2] = (byte) 0xFF;
        cut[cut.length - 1] = (byte) 0xD9;
        JpxException e = assertThrows(JpxException.class, () -> JpxDecoder.decode(cut));
        assertTrue(e.getMessage().contains("missing"), e::getMessage);
    }

    @Test
    void subsamplingLieUnderColourTransformIsRefused() throws IOException {
        byte[] lie = resource("valid.j2k");
        int siz = marker(lie, 0x51);
        lie[siz + 40 + 3 + 1] = 2;
        JpxException e = assertThrows(JpxException.class, () -> JpxDecoder.decode(lie));
        assertTrue(e.getMessage().contains("colour transform"), e::getMessage);
    }

    @Test
    void cocLevelsLieDecodesWithoutRefusal() throws IOException {
        byte[] valid = resource("valid.j2k");
        int cod = marker(valid, 0x52);
        int codEnd = cod + 2 + ((valid[cod + 2] & 0xFF) << 8 | valid[cod + 3] & 0xFF);
        byte[] coc = {(byte) 0xFF, 0x53, 0, 9, 1, 0, 0, 4, 4, 0, 1};
        byte[] lie = new byte[valid.length + coc.length];
        System.arraycopy(valid, 0, lie, 0, codEnd);
        System.arraycopy(coc, 0, lie, codEnd, coc.length);
        System.arraycopy(valid, codEnd, lie, codEnd + coc.length, valid.length - codEnd);
        assertEquals(128, JpxDecoder.decode(lie).raster().width());
    }

    @Test
    void progressionOrderLieOnMultiLayerFileDecodes() throws IOException {
        byte[] lie = resource("valid-ml.j2k");
        int cod = marker(lie, 0x52);
        lie[cod + 5] = 1;
        assertEquals(128, JpxDecoder.decode(lie).raster().width());
    }

    @Test
    void aCodestreamWithoutAnEndMarkerDecodes() throws IOException {
        byte[] valid = resource("valid.j2k");
        byte[] noEoc = Arrays.copyOf(valid, valid.length - 2);
        assertEquals(128, JpxDecoder.decode(noEoc).raster().width());
    }

    @Test
    void progressionOrderChangeOnSingleLayerFileIsHarmless() throws IOException {
        byte[] lie = resource("valid.j2k");
        int cod = marker(lie, 0x52);
        byte[] valid = lie.clone();
        lie[cod + 5] = 1;
        JpxRaster a = JpxDecoder.decode(valid).raster();
        JpxRaster b = JpxDecoder.decode(lie).raster();
        for (int y = 0; y < a.height(); y++) {
            for (int x = 0; x < a.width(); x++) {
                int expected = a.sample(0, x, y);
                assertEquals(expected, b.sample(0, x, y), "sample at " + x + "," + y);
            }
        }
    }

    @Test
    void aPageWithATruncatedJpxImageIsLeftOutAndReportedPartial() throws IOException {
        JpxImageIO.install();
        Watched renderer;
        try (PDDocument doc = Loader.loadPDF(resource("input.pdf"))) {
            renderer = new Watched(doc);
            try (Warnings.Sink sink = Warnings.open()) {
                BufferedImage image = renderer.draw(0, 1f, ImageType.RGB);
                assertTrue(renderer.drawer.leftOut());
                assertTrue(sink.partial(), () -> sink.messages().toString());
                assertTrue(sink.messages().stream().anyMatch(m -> m.contains("could not be decoded")),
                        () -> sink.messages().toString());
                assertEquals(0xFF0000, image.getRGB(430, 47) & 0xFFFFFF);
                assertEquals(0xFFFFFF, image.getRGB(200, 300) & 0xFFFFFF);
            }
        }
    }

    private static final class Watched extends GuardedRenderer {

        private Drawer drawer;

        Watched(PDDocument doc) throws IOException {
            super(doc, "a test");
        }

        @Override
        protected PageDrawer createPageDrawer(PageDrawerParameters parameters) throws IOException {
            drawer = new Drawer(parameters, "a test");
            return drawer;
        }
    }

}
