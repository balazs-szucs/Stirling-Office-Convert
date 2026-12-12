package stirling.software.officeconvert.topdf.io;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.CRC32;

import javax.imageio.ImageIO;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.color.PDICCBased;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.topdf.testing.Fixtures;
import stirling.software.officeconvert.topdf.testing.NoNetwork;

class PictureDecoderTest {

    @Test
    void decodesPngIntoAnImage() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            DecodedPicture p = PictureDecoder.decode(doc, Fixtures.png(96, 48, Color.GREEN));
            assertEquals(PictureDecoder.Kind.PNG, p.kind());
            assertFalse(p.vector());
            assertEquals(96, p.pixelWidth());
            assertEquals(72f, p.naturalWidth(), 0.01f);
            assertEquals(36f, p.naturalHeight(), 0.01f);
        }
    }

    @Test
    void refusesHugePicturesFromTheirHeader() throws Exception {
        byte[] png = pngHeader(20_000, 20_000);
        assertEquals(PictureDecoder.Kind.PNG, PictureDecoder.sniff(png));
        assertEquals(20_000, PictureDecoder.pixelSize(png).width);
        try (PDDocument doc = new PDDocument()) {
            IOException e = assertThrows(IOException.class, () -> PictureDecoder.decode(doc, png));
            assertTrue(e.getMessage().contains("too large"), e.getMessage());
        }
    }

    @Test
    void neverRendersSvg() throws Exception {
        try (NoNetwork net = NoNetwork.start(); PDDocument doc = new PDDocument()) {
            byte[] svg = ("<?xml version=\"1.0\"?><svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\">"
                    + "<image xlink:href=\"" + net.url("x.png") + "\"/></svg>").getBytes(StandardCharsets.UTF_8);
            assertEquals(PictureDecoder.Kind.SVG, PictureDecoder.sniff(svg));
            assertThrows(IOException.class, () -> PictureDecoder.decode(doc, svg));
            assertThrows(IOException.class, () -> PictureDecoder.pixelSize(svg));
            SafeImageRenderer r = new SafeImageRenderer();
            assertTrue(r.canRender("image/svg+xml"));
            assertThrows(IOException.class, () -> r.loadImage(svg, "image/svg+xml"));
            assertEquals(PictureDecoder.Kind.SVG, r.kind());
            assertFalse(r.drawImage(null, null));
            assertThrows(IOException.class, () -> r.loadImage(svg, "image/png"));
            assertThrows(IOException.class, () -> r.loadImage("just text".getBytes(StandardCharsets.UTF_8), "image/png"));
            net.assertNothingConnected();
        }
    }

    @Test
    void refusesUnknownData() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            assertThrows(IOException.class, () -> PictureDecoder.decode(doc, "just text".getBytes(StandardCharsets.UTF_8)));
            assertThrows(IOException.class, () -> PictureDecoder.decode(doc, new byte[0]));
        }
    }

    @Test
    void refusesMarkupHiddenInMetafiles() {
        assertTrue(MetafileGuard.markup("  <svg/>".getBytes(StandardCharsets.UTF_8)));
        assertTrue(MetafileGuard.markup("﻿<?xml version=\"1.0\"?><svg/>".getBytes(StandardCharsets.UTF_8)));
        assertTrue(MetafileGuard.markup("<svg/>".getBytes(StandardCharsets.UTF_16)));
        assertFalse(MetafileGuard.markup(Fixtures.png(2, 2, Color.RED)));
    }

    @Test
    void safeRendererDecodesBitmapsWithinTheBudget() throws Exception {
        SafeImageRenderer r = new SafeImageRenderer();
        r.loadImage(Fixtures.png(10, 20, Color.RED), "image/png");
        assertEquals(PictureDecoder.Kind.PNG, r.kind());
        assertEquals(10, r.getImage().getWidth());
        assertThrows(IOException.class, () -> r.loadImage(pngHeader(20_000, 20_000), "image/png"));
    }

    @Test
    void jpegApp2IccIsKeptAsIccBased() throws Exception {
        byte[] profile = ICC_Profile.getInstance(ColorSpace.CS_sRGB).getData();
        byte[] jpeg = jpegWithIcc(profile, true);
        assertArrayEquals(profile, PictureDecoder.iccProfile(jpeg, 3));
        try (PDDocument doc = new PDDocument()) {
            DecodedPicture p = PictureDecoder.decode(doc, jpeg);
            assertTrue(p.image().getColorSpace() instanceof PDICCBased, "APP2 profile kept as ICCBased");
            PDICCBased icc = (PDICCBased) p.image().getColorSpace();
            assertEquals(3, icc.getPDStream().getCOSObject().getInt(org.apache.pdfbox.cos.COSName.N, -1));
            assertEquals(PDDeviceRGB.INSTANCE, icc.getAlternateColorSpace());
        }
    }

    @Test
    void jpegWithoutUsableIccStaysDeviceRgb() throws Exception {
        byte[] plain = jpegWithIcc(null, false);
        assertNull(PictureDecoder.iccProfile(plain, 3));
        byte[] bogus = jpegWithIcc(new byte[200], false);
        assertNull(PictureDecoder.iccProfile(bogus, 3));
        byte[] grayOnColour = jpegWithIcc(ICC_Profile.getInstance(ColorSpace.CS_GRAY).getData(), false);
        assertNull(PictureDecoder.iccProfile(grayOnColour, 3));
        try (PDDocument doc = new PDDocument()) {
            DecodedPicture p = PictureDecoder.decode(doc, plain);
            assertEquals(PDDeviceRGB.INSTANCE, p.image().getColorSpace());
        }
    }

    // A baseline JPEG with its profile spliced in as two APP2 chunks, second chunk first
    private static byte[] jpegWithIcc(byte[] profile, boolean outOfOrder) throws Exception {
        BufferedImage img = new BufferedImage(24, 16, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 24; x++) {
                img.setRGB(x, y, 0x406080 + x);
            }
        }
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        ImageIO.write(img, "jpeg", buf);
        byte[] j = buf.toByteArray();
        if (profile == null) {
            return j;
        }
        int half = profile.length / 2;
        byte[][] parts = {Arrays.copyOfRange(profile, 0, half), Arrays.copyOfRange(profile, half, profile.length)};
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(j, 0, 2);
        int first = outOfOrder ? 1 : 0;
        for (int k = 0; k < 2; k++) {
            int seq = first == 0 ? k + 1 : 2 - k;
            byte[] data = parts[first == 0 ? k : 1 - k];
            byte[] head = ("ICC_PROFILE\0" + (char) seq + (char) 2).getBytes(StandardCharsets.ISO_8859_1);
            int len = head.length + data.length + 2;
            out.write(new byte[] {(byte) 0xFF, (byte) 0xE2, (byte) (len >>> 8), (byte) len});
            out.write(head);
            out.write(data);
        }
        out.write(j, 2, j.length - 2);
        return out.toByteArray();
    }

    static byte[] pngHeader(int width, int height) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10});
        ByteBuffer ihdr = ByteBuffer.allocate(13).putInt(width).putInt(height).put((byte) 8).put((byte) 2)
                .put((byte) 0).put((byte) 0).put((byte) 0);
        chunk(out, "IHDR", ihdr.array());
        chunk(out, "IDAT", new byte[] {0x78, (byte) 0x9C, 0x03, 0x00, 0x00, 0x00, 0x00, 0x01});
        chunk(out, "IEND", new byte[0]);
        return out.toByteArray();
    }

    private static void chunk(ByteArrayOutputStream out, String type, byte[] data) throws IOException {
        out.write(ByteBuffer.allocate(4).putInt(data.length).array());
        byte[] t = type.getBytes(StandardCharsets.US_ASCII);
        out.write(t);
        out.write(data);
        CRC32 crc = new CRC32();
        crc.update(t);
        crc.update(data);
        out.write(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
    }
}
