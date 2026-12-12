package stirling.software.officeconvert.topdf.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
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

    // A baseline JPEG with optional APP2 segments inserted after SOI; each payload follows its 2-byte length
    private static byte[] jpegWithApp2(byte[]... payloads) throws Exception {
        BufferedImage img = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.RED);
        g.fillRect(0, 0, 8, 8);
        g.dispose();
        ByteArrayOutputStream jpg = new ByteArrayOutputStream();
        ImageIO.write(img, "jpeg", jpg);
        byte[] j = jpg.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(j, 0, 2);
        for (byte[] payload : payloads) {
            int len = payload.length + 2;
            out.write(new byte[] {(byte) 0xFF, (byte) 0xE2, (byte) (len >>> 8), (byte) len});
            out.write(payload);
        }
        out.write(j, 2, j.length - 2);
        return out.toByteArray();
    }

    private static byte[] iccPayload(byte[] profile, int seq, int count, int from, int to) throws Exception {
        byte[] head = "ICC_PROFILE\0".getBytes(StandardCharsets.US_ASCII);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(head, 0, head.length);
        out.write(new byte[] {(byte) seq, (byte) count});
        out.write(profile, from, to - from);
        return out.toByteArray();
    }

    @Test
    void jpegApp2IccIsKeptAsIccBased() throws Exception {
        byte[] profile = ICC_Profile.getInstance(ColorSpace.CS_sRGB).getData();
        // split across two chunks, deliberately out of order, to exercise reassembly
        int half = profile.length / 2;
        byte[] jpeg = jpegWithApp2(iccPayload(profile, 2, 2, half, profile.length), iccPayload(profile, 1, 2, 0, half));
        try (PDDocument doc = new PDDocument()) {
            DecodedPicture p = PictureDecoder.decode(doc, jpeg);
            assertInstanceOf(PDICCBased.class, p.image().getColorSpace());
            PDICCBased based = (PDICCBased) p.image().getColorSpace();
            assertEquals(3, based.getNumberOfComponents());
            assertEquals(PDDeviceRGB.INSTANCE, based.getAlternateColorSpace());
            byte[] embedded;
            try (InputStream in = based.getPDStream().createInputStream()) {
                embedded = in.readAllBytes();
            }
            assertTrue(Arrays.equals(profile, embedded), "embedded profile bytes differ");
        }
    }

    @Test
    void jpegWithoutUsableIccStaysDeviceRgb() throws Exception {
        // plain JPEG: no APP2 at all
        try (PDDocument doc = new PDDocument()) {
            DecodedPicture p = PictureDecoder.decode(doc, jpegWithApp2());
            assertEquals(PDDeviceRGB.INSTANCE, p.image().getColorSpace());
        }
        // APP2 present but the profile bytes are not an ICC profile
        byte[] bogus = iccPayload(new byte[200], 1, 1, 0, 200);
        try (PDDocument doc = new PDDocument()) {
            DecodedPicture p = PictureDecoder.decode(doc, jpegWithApp2(bogus));
            assertEquals(PDDeviceRGB.INSTANCE, p.image().getColorSpace());
        }
        // a gray profile on a colour frame must not be attached
        byte[] gray = ICC_Profile.getInstance(ColorSpace.CS_GRAY).getData();
        try (PDDocument doc = new PDDocument()) {
            DecodedPicture p = PictureDecoder.decode(doc, jpegWithApp2(iccPayload(gray, 1, 1, 0, gray.length)));
            assertEquals(PDDeviceRGB.INSTANCE, p.image().getColorSpace());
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
