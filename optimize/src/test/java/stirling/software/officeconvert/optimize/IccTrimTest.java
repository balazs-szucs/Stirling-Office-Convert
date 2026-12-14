package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class IccTrimTest {

    @TempDir
    Path dir;

    private static final PdfOptimizer.Options REWRITE = PdfOptimizer.Options.defaults().alwaysRewrite(true);

    private record Found(int components, String alternate, byte[] data, Map<String, byte[]> tags,
            Map<String, int[]> ranges) {}

    private static Path resource(String name) throws Exception {
        URL url = IccTrimTest.class.getResource("/synth/icc-trim/" + name);
        assertNotNull(url, name);
        return Path.of(url.toURI());
    }

    @Test
    void synthTrioIsTrimmedWhereAllowedAndRendersTheSame() throws Exception {
        Path in = resource("input.pdf");
        Path trio = resource("output.pdf");
        Path out = dir.resolve("out.pdf");
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults());

        assertTrue(Files.size(out) < Files.size(in),
                Files.size(out) + " should be under the input size " + Files.size(in));
        Pages.assertSameRendering(in, out);
        Pages.assertSameRendering(in, trio);
        assertTrioShape(in, out);
        assertTrioShape(in, trio);
    }

    private static void assertTrioShape(Path in, Path pdf) throws Exception {
        List<Found> before = profiles(in);
        List<Found> after = profiles(pdf);
        List<Found> lutsBefore = before.stream().filter(p -> p.components() == 4).toList();
        assertEquals(2, lutsBefore.size());
        Found lutBefore = lutsBefore.get(0);
        assertFalse(Arrays.equals(lutsBefore.get(0).data(), lutsBefore.get(1).data()),
                "the copies differ before trimming, in desc/cprt filler and the dropped tags");
        assertArrayEquals(lutsBefore.get(0).tags().get("A2B0"), lutsBefore.get(1).tags().get("A2B0"));
        Found matrixBefore = before.stream().filter(p -> p.components() == 3).findFirst().orElseThrow();
        assertEquals(Set.of("desc", "cprt", "wtpt", "A2B0", "targ", "XXXX", "ZZZZ"), lutBefore.tags().keySet());

        List<Found> luts = after.stream().filter(p -> p.components() == 4).toList();
        assertEquals(2, luts.size(),
                "the OutputIntent copy is skipped entirely and the other keeps its distinct desc/cprt, so no merge");
        Found untrimmed = luts.stream().filter(p -> p.tags().containsKey("targ")).findFirst().orElseThrow();
        assertArrayEquals(lutsBefore.get(0).data(), untrimmed.data(),
                "the OutputIntent DestOutputProfile (stream 5) is left exactly as it was");
        Found lut = luts.stream().filter(p -> !p.tags().containsKey("targ")).findFirst().orElseThrow();
        Found trimmedBefore = lutsBefore.get(1);
        assertEquals(Set.of("desc", "cprt", "wtpt", "A2B0"), lut.tags().keySet());
        assertArrayEquals(trimmedBefore.tags().get("A2B0"), lut.tags().get("A2B0"),
                "the rendering table is byte-identical");
        assertArrayEquals(trimmedBefore.tags().get("wtpt"), lut.tags().get("wtpt"));
        assertArrayEquals(trimmedBefore.tags().get("desc"), lut.tags().get("desc"),
                "desc is kept byte for byte");
        assertArrayEquals(trimmedBefore.tags().get("cprt"), lut.tags().get("cprt"),
                "cprt is kept byte for byte");
        assertTrue(lut.data().length < trimmedBefore.data().length,
                lut.data().length + " vs " + trimmedBefore.data().length);
        assertEquals(lut.data().length, ByteBuffer.wrap(lut.data()).getInt(0), "declared size matches");

        List<Found> matrices = after.stream().filter(p -> p.components() == 3).toList();
        assertEquals(1, matrices.size());
        assertArrayEquals(matrixBefore.data(), matrices.get(0).data(),
                "a profile with no LUT tag is left exactly as it was");
        assertTrue(matrices.get(0).tags().containsKey("desc"));
    }

    @Test
    void keptProfilesAndPrivateDataAreLeftAlone() throws Exception {
        Path in = resource("input.pdf");
        Path out = dir.resolve("kept.pdf");
        PdfOptimizer.optimize(in, out, REWRITE.keepPrivateData(true));
        List<Found> before = profiles(in).stream().filter(p -> p.components() == 4).toList();
        List<Found> after = profiles(out).stream().filter(p -> p.components() == 4).toList();
        assertEquals(before.size(), after.size());
        for (Found profile : after) {
            assertTrue(before.stream().anyMatch(b -> Arrays.equals(b.data(), profile.data())),
                    "with private data kept, every bloated profile is unchanged");
        }
    }

    @Test
    void profilesWithoutLutOrMalformedAreNotTrimmed() throws Exception {
        byte[] bloated = "x".repeat(4000).getBytes(StandardCharsets.US_ASCII);
        byte[] matrix = profile("RGB ", tags("desc", desc(bloated), "cprt", text(bloated), "wtpt", xyz(),
                "rTRC", curve()), false);
        byte[] lut = profile("CMYK", tags("desc", desc(bloated), "wtpt", xyz(), "A2B0", lutTable(),
                "targ", text(bloated)), false);
        byte[] malformed = profile("CMYK", tags("desc", desc(bloated), "wtpt", xyz(), "A2B0", lutTable()),
                true);
        assertArrayEquals(matrix, optimizeOnly(matrix, "/N 3/Alternate/DeviceRGB"));
        assertArrayEquals(malformed, optimizeOnly(malformed, "/N 4/Alternate/DeviceCMYK"));
        byte[] trimmed = IccTrim.trim(lut);
        assertTrue(trimmed.length < lut.length, "the targ tag is stripped");
        assertTrue(tagPayloads(trimmed).containsKey("desc"), "desc is kept");
        assertFalse(tagPayloads(trimmed).containsKey("targ"), "targ is dropped");
    }

    @Test
    void identicalProfilesWithDifferentAlternateStaySeparate() throws Exception {
        byte[] bloated = "y".repeat(4000).getBytes(StandardCharsets.US_ASCII);
        byte[] lut = profile("CMYK", tags("desc", desc(bloated), "wtpt", xyz(), "A2B0", lutTable()), false);
        RawPdf r = RawPdf.page("", "1 0 0 rg 10 10 80 80 re f");
        r.set(1, "<</Type/Catalog/Pages 2 0 R/OutputIntents[6 0 R 7 0 R]>>");
        r.add(RawPdf.stream("/N 4/Alternate/DeviceCMYK", lut));
        r.add("<</Type/OutputIntent/S/GTS_PDFX/OutputConditionIdentifier(a)/DestOutputProfile 5 0 R>>");
        r.add(RawPdf.stream("/N 4", lut));
        r.add("<</Type/OutputIntent/S/GTS_PDFX/OutputConditionIdentifier(b)/DestOutputProfile 7 0 R>>");
        Path in = r.write(dir, "alternate");
        Path out = dir.resolve("alternate-out.pdf");
        PdfOptimizer.optimize(in, out, REWRITE);
        List<Found> profiles = profiles(out).stream().filter(p -> p.components() == 4).toList();
        assertEquals(2, profiles.size(), "a different /Alternate is rendering information, so no merge");
        // Both streams are OutputIntent DestOutputProfiles, so neither is trimmed at all.
        assertArrayEquals(lut, profiles.get(0).data(), "OutputIntent profiles are skipped entirely");
        assertArrayEquals(lut, profiles.get(1).data(), "OutputIntent profiles are skipped entirely");
        assertEquals(Set.of("desc", "wtpt", "A2B0"), profiles.get(0).tags().keySet());
        Pages.assertSameRendering(in, out);
    }

    @Test
    void trimKeepsSharedTransformPayloadsShared() throws Exception {
        byte[] shared = curve();
        byte[] built = profile("RGB ",
                tags("desc", desc("z".repeat(2000).getBytes(StandardCharsets.US_ASCII)), "A2B0", lutTable(),
                        "rTRC", shared, "gTRC", shared, "XXXX", text("custom".getBytes(StandardCharsets.US_ASCII))),
                false);
        byte[] trimmed = IccTrim.trim(built);
        assertNotNull(trimmed);
        Map<String, byte[]> payloads = tagPayloads(trimmed);
        assertEquals(Set.of("A2B0", "rTRC", "gTRC", "desc"), payloads.keySet());
        assertArrayEquals(tagPayloads(built).get("desc"), payloads.get("desc"), "desc is kept byte for byte");
        assertArrayEquals(lutTable(), payloads.get("A2B0"));
        Map<String, int[]> ranges = tagRanges(trimmed);
        assertArrayEquals(ranges.get("rTRC"), ranges.get("gTRC"), "tags that shared data still share");
        assertTrue(Arrays.equals(new byte[16], Arrays.copyOfRange(trimmed, 84, 100)),
                "the stale profile ID is zeroed");
        assertNull(IccTrim.trim(trimmed), "an already trimmed profile does not change again");
        byte[] matrix = profile("RGB ", tags("desc", desc("m".repeat(2000).getBytes(StandardCharsets.US_ASCII)),
                "rTRC", curve()), false);
        assertNull(IccTrim.trim(matrix), "no LUT tag, no trim");
    }

    private byte[] optimizeOnly(byte[] profile, String dict) throws Exception {
        RawPdf r = RawPdf.page("", "1 0 0 rg 10 10 80 80 re f");
        r.set(1, "<</Type/Catalog/Pages 2 0 R/OutputIntents[6 0 R]>>");
        r.add(RawPdf.stream(dict, profile));
        r.add("<</Type/OutputIntent/S/GTS_PDFX/OutputConditionIdentifier(x)/DestOutputProfile 5 0 R>>");
        Path in = r.write(dir, "only" + profile.length + dict.length());
        Path out = dir.resolve("only-out" + in.hashCode() + ".pdf");
        PdfOptimizer.optimize(in, out, REWRITE);
        List<Found> profiles = profiles(out);
        assertEquals(1, profiles.size());
        return profiles.get(0).data();
    }

    private static List<Found> profiles(Path pdf) throws Exception {
        List<Found> found = new ArrayList<>();
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            for (var key : d.getDocument().getXrefTable().keySet()) {
                COSBase b = d.getDocument().getObjectFromPool(key) instanceof COSObject o
                        ? o.getObject() : null;
                if (b instanceof COSStream s && s.containsKey(COSName.N)) {
                    byte[] data;
                    try (InputStream is = s.createInputStream()) {
                        data = is.readAllBytes();
                    }
                    if (data.length < 132 || !"acsp".equals(new String(data, 36, 4, StandardCharsets.US_ASCII))) {
                        continue;
                    }
                    COSName alternate = s.getCOSName(COSName.ALTERNATE);
                    found.add(new Found(s.getInt(COSName.N, -1),
                            alternate == null ? null : alternate.getName(), data, tagPayloads(data),
                            tagRanges(data)));
                }
            }
        }
        return found;
    }

    private static Map<String, byte[]> tagPayloads(byte[] profile) {
        Map<String, byte[]> payloads = new LinkedHashMap<>();
        tagRanges(profile).forEach((sig, range) -> payloads.put(sig,
                Arrays.copyOfRange(profile, range[0], range[0] + range[1])));
        return payloads;
    }

    private static Map<String, int[]> tagRanges(byte[] profile) {
        Map<String, int[]> ranges = new LinkedHashMap<>();
        ByteBuffer buf = ByteBuffer.wrap(profile);
        int count = buf.getInt(128);
        for (int k = 0; k < count; k++) {
            int at = 132 + k * 12;
            ranges.put(new String(profile, at, 4, StandardCharsets.US_ASCII),
                    new int[] {buf.getInt(at + 4), buf.getInt(at + 8)});
        }
        return ranges;
    }

    private static Map<String, byte[]> tags(Object... sigsAndPayloads) {
        Map<String, byte[]> tags = new LinkedHashMap<>();
        for (int i = 0; i < sigsAndPayloads.length; i += 2) {
            tags.put((String) sigsAndPayloads[i], (byte[]) sigsAndPayloads[i + 1]);
        }
        return tags;
    }

    private static byte[] profile(String space, Map<String, byte[]> tags, boolean corruptSize) {
        int table = 4 + 12 * tags.size();
        int offset = 128 + table;
        ByteBuffer head = ByteBuffer.allocate(128 + table);
        head.putInt(8, 0x02100000);
        System.arraycopy("mntr".getBytes(StandardCharsets.US_ASCII), 0, head.array(), 12, 4);
        System.arraycopy(space.getBytes(StandardCharsets.US_ASCII), 0, head.array(), 16, 4);
        System.arraycopy("XYZ ".getBytes(StandardCharsets.US_ASCII), 0, head.array(), 20, 4);
        head.putShort(24, (short) 2026);
        head.putShort(26, (short) 1);
        head.putShort(28, (short) 1);
        System.arraycopy("acsp".getBytes(StandardCharsets.US_ASCII), 0, head.array(), 36, 4);
        head.putInt(68, 0xF6D6);
        head.putInt(72, 0x10000);
        head.putInt(76, 0xD32D);
        Arrays.fill(head.array(), 84, 100, (byte) 0x5A);
        head.putInt(128, tags.size());
        byte[][] body = new byte[tags.size()][];
        int at = 132;
        int index = 0;
        int end = offset;
        List<int[]> placed = new ArrayList<>();
        for (Map.Entry<String, byte[]> tag : tags.entrySet()) {
            int[] shared = null;
            for (int p = 0; p < placed.size(); p++) {
                if (body[p] == tag.getValue()) {
                    shared = placed.get(p);
                }
            }
            int tagOffset = shared == null ? end : shared[0];
            if (shared == null) {
                placed.add(new int[] {tagOffset, tag.getValue().length});
                body[index] = tag.getValue();
                end += tag.getValue().length;
                end += (4 - tag.getValue().length % 4) % 4;
            }
            System.arraycopy(tag.getKey().getBytes(StandardCharsets.US_ASCII), 0, head.array(), at, 4);
            head.putInt(at + 4, tagOffset);
            head.putInt(at + 8, tag.getValue().length);
            at += 12;
            index++;
        }
        int total = corruptSize ? end + 999 : end;
        head.putInt(0, total);
        byte[] out = Arrays.copyOf(head.array(), end);
        int put = offset;
        for (byte[] payload : body) {
            if (payload == null) {
                continue;
            }
            System.arraycopy(payload, 0, out, put, payload.length);
            put += payload.length + (4 - payload.length % 4) % 4;
        }
        return out;
    }

    private static byte[] desc(byte[] text) {
        ByteBuffer b = ByteBuffer.allocate(12 + text.length + 1 + 16);
        b.put("desc".getBytes(StandardCharsets.US_ASCII));
        b.putInt(0);
        b.putInt(text.length + 1);
        b.put(text);
        b.put((byte) 0);
        return b.array();
    }

    private static byte[] text(byte[] text) {
        ByteBuffer b = ByteBuffer.allocate(8 + text.length + 1);
        b.put("text".getBytes(StandardCharsets.US_ASCII));
        b.putInt(0);
        b.put(text);
        b.put((byte) 0);
        return b.array();
    }

    private static byte[] xyz() {
        ByteBuffer b = ByteBuffer.allocate(20);
        b.put("XYZ ".getBytes(StandardCharsets.US_ASCII));
        b.putInt(0);
        b.putInt(0xF6D6);
        b.putInt(0x10000);
        b.putInt(0xD32D);
        return b.array();
    }

    private static byte[] curve() {
        ByteBuffer b = ByteBuffer.allocate(12 + 512);
        b.put("curv".getBytes(StandardCharsets.US_ASCII));
        b.putInt(0);
        b.putInt(256);
        for (int i = 0; i < 256; i++) {
            b.putShort((short) (i * 257));
        }
        return b.array();
    }

    private static byte[] lutTable() {
        ByteBuffer b = ByteBuffer.allocate(8 + 64);
        b.put("mft2".getBytes(StandardCharsets.US_ASCII));
        for (int i = 12; i < 72; i++) {
            b.put((byte) (i * 31));
        }
        return b.array();
    }
}
