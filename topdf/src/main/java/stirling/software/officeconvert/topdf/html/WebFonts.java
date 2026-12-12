package stirling.software.officeconvert.topdf.html;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

import org.brotli.dec.BrotliInputStream;

import stirling.software.officeconvert.extract.PdfFiles;
import stirling.software.officeconvert.topdf.font.FontLibrary;

final class WebFonts {

    static final int MAX_FACES = 32;

    private static final int MAX_TABLES = 256;

    private static final int MAX_FAMILY_CHARS = 63;

    record Face(Map<String, String> declarations, String base) {}

    record Loaded(List<byte[]> fonts, Set<String> families) {
        static final Loaded NONE = new Loaded(List.of(), Set.of());
    }

    private WebFonts() {}

    static Loaded load(List<Face> faces, Linked linked, List<String> warnings) throws IOException {
        if (faces.isEmpty()) {
            return Loaded.NONE;
        }
        List<byte[]> fonts = new ArrayList<>();
        Set<String> families = new LinkedHashSet<>();
        long total = 0;
        boolean missed = false;
        for (Face face : faces) {
            PdfFiles.stopIfInterrupted();
            String family = family(face.declarations().get("font-family"));
            String src = face.declarations().get("src");
            if (family == null || src == null) {
                continue;
            }
            boolean bold = bold(face.declarations().get("font-weight"));
            String style = face.declarations().getOrDefault("font-style", "normal").toLowerCase(Locale.ROOT);
            boolean italic = style.startsWith("italic") || style.startsWith("oblique");
            byte[] renamed = null;
            for (String part : Css.splitTopLevel(src, ',')) {
                PdfFiles.stopIfInterrupted();
                byte[] font = source(part.strip(), face.base(), linked, family);
                renamed = font == null ? null : renamed(font, family, bold, italic);
                if (renamed != null && usable(renamed, family, bold, italic)) {
                    break;
                }
                renamed = null;
            }
            if (renamed == null || total + renamed.length > 4L * FontLibrary.MAX_DOCUMENT_FONT_BYTES) {
                missed = true;
                continue;
            }
            total += renamed.length;
            fonts.add(renamed);
            families.add(family);
        }
        PdfFiles.stopIfInterrupted();
        if (missed) {
            warnings.add("Some web fonts (@font-face) could not be used: only TrueType, and WOFF/WOFF2 holding"
                    + " TrueType, and TrueType collections (first or named face), from data: URIs or files the"
                    + " page may read are drawn; other text uses an installed font");
        }
        return fonts.isEmpty() ? Loaded.NONE : new Loaded(List.copyOf(fonts), Set.copyOf(families));
    }

    private static boolean usable(byte[] font, String family, boolean bold, boolean italic) {
        try {
            FontLibrary bundled = FontLibrary.of(List.of());
            var face = bundled.withFonts(List.of(font)).exact(family, bold, italic);
            return face != null && !face.sameProgram(bundled.exact(family, bold, italic));
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    static String family(String value) {
        if (value == null) {
            return null;
        }
        String f = value.strip();
        if (Css.splitTopLevel(f, ',').size() != 1) {
            return null;
        }
        if (!f.isEmpty() && (f.charAt(0) == '"' || f.charAt(0) == '\'')) {
            if (f.length() < 2 || f.charAt(f.length() - 1) != f.charAt(0)) {
                return null;
            }
        }
        if (f.length() >= 2 && (f.charAt(0) == '"' || f.charAt(0) == '\'') && f.charAt(f.length() - 1) == f.charAt(0)) {
            f = f.substring(1, f.length() - 1);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < f.length() && sb.length() < MAX_FAMILY_CHARS; i++) {
            char c = f.charAt(i);
            if (c >= 0x20 && c < 0x7F && c != '"' && c != '\'' && c != ';') {
                sb.append(c);
            }
        }
        String out = sb.toString().strip();
        return out.isEmpty() ? null : out;
    }

    private static boolean bold(String weight) {
        if (weight == null) {
            return false;
        }
        String w = weight.strip().toLowerCase(Locale.ROOT);
        if (w.equals("bold") || w.equals("bolder")) {
            return true;
        }
        try {
            return Float.parseFloat(w.split("\\s+")[0]) >= 600;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static byte[] source(String part, String base, Linked linked, String family) {
        String lower = part.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("url(")) {
            return null;
        }
        if (lower.contains("format(") && !(lower.contains("truetype") || lower.contains("opentype")
                || lower.contains("\"woff\"") || lower.contains("'woff'") || lower.contains("(woff)")
                || lower.contains("\"woff2\"") || lower.contains("'woff2'") || lower.contains("(woff2)")
                || lower.contains("collection"))) {
            return null;
        }
        String url = Css.firstUrl(part);
        if (url == null) {
            return null;
        }
        byte[] data;
        if (url.regionMatches(true, 0, "data:", 0, 5)) {
            int comma = url.indexOf(',');
            if (comma < 0 || !url.substring(5, comma).toLowerCase(Locale.ROOT).endsWith(";base64")) {
                return null;
            }
            try {
                data = Base64.getMimeDecoder().decode(url.substring(comma + 1));
            } catch (IllegalArgumentException e) {
                return null;
            }
        } else {
            data = linked.read(linked.resolve(base, url));
        }
        return data == null ? null : sfnt(data, family);
    }

    static byte[] sfnt(byte[] data) {
        return sfnt(data, null);
    }

    static byte[] sfnt(byte[] data, String namedFace) {
        if (data.length < 12 || data.length > FontLibrary.MAX_DOCUMENT_FONT_BYTES) {
            return null;
        }
        int tag = ByteBuffer.wrap(data).getInt(0);
        if (tag == 0x00010000 || tag == 0x74727565) {
            return data;
        }
        if (tag == 0x774F4646) {
            return woff(data);
        }
        if (tag == 0x774F4632) {
            return woff2(data);
        }
        return tag == 0x74746366 ? ttc(data, namedFace) : null;
    }

    static byte[] ttc(byte[] data, String namedFace) {
        try {
            ByteBuffer b = ByteBuffer.wrap(data);
            int version = b.getInt(4);
            if (version != 0x00010000 && version != 0x00020000 || data.length < 12) {
                return null;
            }
            long count = b.getInt(8) & 0xFFFFFFFFL;
            if (count == 0 || count > MAX_TABLES || 12 + 4 * count > data.length) {
                return null;
            }
            String wanted = normalized(namedFace);
            TreeMap<String, byte[]> first = null;
            int firstFlavor = 0;
            for (int i = 0; i < count; i++) {
                long at = b.getInt(12 + 4 * i) & 0xFFFFFFFFL;
                if (at < 12 || at + 12 > data.length) {
                    continue;
                }
                TreeMap<String, byte[]> face = tables(data, (int) at);
                if (face == null) {
                    continue;
                }
                int flavor = b.getInt((int) at);
                if (first == null) {
                    first = face;
                    firstFlavor = flavor;
                }
                if (wanted != null && names(face.get("name"), wanted)) {
                    return assemble(flavor, face);
                }
            }
            return first == null ? null : assemble(firstFlavor, first);
        } catch (IndexOutOfBoundsException e) {
            return null;
        }
    }

    private static String normalized(String value) {
        if (value == null) {
            return null;
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = Character.toLowerCase(value.charAt(i));
            if (c >= 'a' && c <= 'z' || c >= '0' && c <= '9') {
                out.append(c);
            }
        }
        return out.isEmpty() ? null : out.toString();
    }

    private static boolean names(byte[] name, String wanted) {
        if (name == null || name.length < 6) {
            return false;
        }
        try {
            ByteBuffer b = ByteBuffer.wrap(name);
            int count = b.getShort(2) & 0xFFFF;
            int stringsAt = b.getShort(4) & 0xFFFF;
            for (int i = 0; i < count; i++) {
                int at = 6 + 12 * i;
                if (at + 12 > name.length) {
                    return false;
                }
                int platform = b.getShort(at) & 0xFFFF;
                int id = b.getShort(at + 6) & 0xFFFF;
                if (id != 1 && id != 4 && id != 6) {
                    continue;
                }
                int length = b.getShort(at + 8) & 0xFFFF;
                int offset = b.getShort(at + 10) & 0xFFFF;
                long from = (long) stringsAt + offset;
                if (from < 0 || from + length > name.length) {
                    continue;
                }
                String text = new String(name, (int) from, length,
                        platform == 3 ? StandardCharsets.UTF_16BE : StandardCharsets.ISO_8859_1);
                if (wanted.equals(normalized(text))) {
                    return true;
                }
            }
            return false;
        } catch (IndexOutOfBoundsException e) {
            return false;
        }
    }

    static byte[] woff(byte[] data) {
        try {
            ByteBuffer b = ByteBuffer.wrap(data);
            int flavor = b.getInt(4);
            int numTables = b.getShort(12) & 0xFFFF;
            long total = b.getInt(16) & 0xFFFFFFFFL;
            if (flavor != 0x00010000 && flavor != 0x74727565 || numTables == 0 || numTables > MAX_TABLES
                    || total > FontLibrary.MAX_DOCUMENT_FONT_BYTES || data.length < 44 + 20 * numTables) {
                return null;
            }
            TreeMap<String, byte[]> tables = new TreeMap<>();
            long expanded = 12L + 16L * numTables;
            for (int i = 0; i < numTables; i++) {
                int at = 44 + 20 * i;
                String tag = new String(data, at, 4, StandardCharsets.ISO_8859_1);
                long offset = b.getInt(at + 4) & 0xFFFFFFFFL;
                long compLength = b.getInt(at + 8) & 0xFFFFFFFFL;
                long origLength = b.getInt(at + 12) & 0xFFFFFFFFL;
                expanded += (origLength + 3) & ~3L;
                if (offset + compLength > data.length || origLength > total || compLength > origLength
                        || expanded > total || expanded > FontLibrary.MAX_DOCUMENT_FONT_BYTES) {
                    return null;
                }
                byte[] table;
                if (compLength == origLength) {
                    table = new byte[(int) origLength];
                    System.arraycopy(data, (int) offset, table, 0, (int) origLength);
                } else {
                    table = inflate(data, (int) offset, (int) compLength, (int) origLength);
                    if (table == null) {
                        return null;
                    }
                }
                tables.put(tag, table);
            }
            return assemble(flavor, tables);
        } catch (IndexOutOfBoundsException e) {
            return null;
        }
    }

    private static byte[] inflate(byte[] data, int offset, int length, int expected) {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(data, offset, length);
            byte[] out = new byte[expected];
            int n = 0;
            while (n < expected && !inflater.finished()) {
                int got = inflater.inflate(out, n, expected - n);
                if (got == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    return null;
                }
                n += got;
            }
            return n == expected && inflater.finished() ? out : null;
        } catch (DataFormatException e) {
            return null;
        } finally {
            inflater.end();
        }
    }

    private static final String[] KNOWN_TAGS = {
        "cmap", "head", "hhea", "hmtx", "maxp", "name", "OS/2", "post", "cvt ", "fpgm", "glyf", "loca",
        "prep", "CFF ", "VORG", "EBDT", "EBLC", "gasp", "hdmx", "kern", "LTSH", "PCLT", "VDMX", "vhea",
        "vmtx", "BASE", "GDEF", "GPOS", "GSUB", "EBSC", "JSTF", "MATH", "CBDT", "CBLC", "COLR", "CPAL",
        "SVG ", "sbix", "acnt", "avar", "bdat", "bloc", "bsln", "cvar", "fdsc", "feat", "fmtx", "fvar",
        "gvar", "hsty", "just", "lcar", "mort", "morx", "opbd", "prop", "trak", "Zapf", "Silf", "Glat",
        "Gloc", "Feat", "Sill"};

    private record WoffEntry(String tag, int version, long slice) {}

    private record GlyfOut(byte[] data, int[] xMin, int[] offsets, int indexFormat) {}

    static byte[] woff2(byte[] data) {
        try {
            PdfFiles.stopIfInterrupted();
            if (data.length < 48) {
                return null;
            }
            ByteBuffer b = ByteBuffer.wrap(data);
            int flavor = b.getInt(4);
            long length = b.getInt(8) & 0xFFFFFFFFL;
            int numTables = b.getShort(12) & 0xFFFF;
            long totalSfnt = b.getInt(16) & 0xFFFFFFFFL;
            long totalCompressed = b.getInt(20) & 0xFFFFFFFFL;
            if (flavor != 0x00010000 && flavor != 0x74727565) {
                return null;
            }
            if (length != data.length || numTables == 0 || numTables > MAX_TABLES
                    || totalSfnt > FontLibrary.MAX_DOCUMENT_FONT_BYTES) {
                return null;
            }
            int[] at = {48};
            List<WoffEntry> entries = new ArrayList<>();
            Set<String> tags = new LinkedHashSet<>();
            long decompressed = 0;
            for (int i = 0; i < numTables; i++) {
                int flags = baseByte(data, at);
                int version = flags >> 6;
                int index = flags & 0x3F;
                String tag = index == 63 ? baseTag(data, at) : KNOWN_TAGS[index];
                if (!tags.add(tag)) {
                    return null;
                }
                long orig = base128(data, at);
                boolean pair = tag.equals("glyf") || tag.equals("loca");
                boolean transformed = pair ? version != 3 : version != 0;
                long slice = orig;
                if (transformed) {
                    if (pair && version != 0 || !pair && !tag.equals("hmtx")) {
                        return null;
                    }
                    slice = base128(data, at);
                    if (tag.equals("loca") && slice != 0) {
                        return null;
                    }
                }
                decompressed += slice;
                if (decompressed > FontLibrary.MAX_DOCUMENT_FONT_BYTES) {
                    return null;
                }
                entries.add(new WoffEntry(tag, version, slice));
            }
            if (totalCompressed > data.length - at[0]) {
                return null;
            }
            byte[] raw = brotli(data, at[0], (int) totalCompressed, (int) decompressed);
            if (raw == null) {
                return null;
            }
            Map<String, byte[]> slices = new TreeMap<>();
            Map<String, WoffEntry> byTag = new TreeMap<>();
            int pos = 0;
            for (WoffEntry e : entries) {
                slices.put(e.tag(), Arrays.copyOfRange(raw, pos, pos + (int) e.slice()));
                byTag.put(e.tag(), e);
                pos += (int) e.slice();
            }
            return assembleWoff2(flavor, slices, byTag);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static byte[] assembleWoff2(int flavor, Map<String, byte[]> slices, Map<String, WoffEntry> byTag) {
        TreeMap<String, byte[]> tables = new TreeMap<>();
        WoffEntry glyf = byTag.get("glyf");
        WoffEntry loca = byTag.get("loca");
        boolean glyfTransformed = glyf != null && glyf.version() == 0;
        boolean locaTransformed = loca != null && loca.version() == 0;
        if (locaTransformed && !glyfTransformed) {
            return null;
        }
        GlyfOut rebuilt = null;
        if (glyfTransformed) {
            if (!locaTransformed) {
                return null;
            }
            rebuilt = reconstructGlyf(slices.get("glyf"));
            if (rebuilt == null) {
                return null;
            }
            tables.put("glyf", rebuilt.data());
            int format = rebuilt.indexFormat();
            if (format == 0 && rebuilt.offsets()[rebuilt.offsets().length - 1] >= 0x20000) {
                format = 1;
            }
            tables.put("loca", locaBytes(rebuilt.offsets(), format));
            byte[] head = slices.get("head");
            if (head != null && head.length >= 52) {
                head = head.clone();
                head[50] = (byte) (format >> 8);
                head[51] = (byte) format;
                tables.put("head", head);
            }
        }
        int[] xMin = rebuilt != null ? rebuilt.xMin() : null;
        for (Map.Entry<String, byte[]> e : slices.entrySet()) {
            String tag = e.getKey();
            WoffEntry entry = byTag.get(tag);
            if (tag.equals("head") && rebuilt != null && tables.containsKey("head")) {
                continue;
            }
            if (tag.equals("glyf") || tag.equals("loca")) {
                if (!glyfTransformed) {
                    tables.put(tag, e.getValue());
                }
                continue;
            }
            if (entry.version() != 0 && tag.equals("hmtx")) {
                if (xMin == null) {
                    xMin = plainXMin(slices.get("glyf"), slices.get("loca"), slices.get("head"));
                }
                byte[] hmtx = reconstructedHmtx(e.getValue(), xMin, slices.get("hhea"));
                if (hmtx == null) {
                    return null;
                }
                tables.put(tag, hmtx);
                continue;
            }
            tables.put(tag, e.getValue());
        }
        return assemble(flavor, tables);
    }

    private static byte[] locaBytes(int[] offsets, int format) {
        ByteBuffer out = ByteBuffer.allocate(4 * offsets.length);
        for (int offset : offsets) {
            if (format == 0) {
                out.putShort((short) (offset / 2));
            } else {
                out.putInt(offset);
            }
        }
        byte[] bytes = out.array();
        return Arrays.copyOf(bytes, format == 0 ? 2 * offsets.length : bytes.length);
    }

    private static byte[] brotli(byte[] data, int offset, int length, int expected) {
        try (InputStream in = new BrotliInputStream(new ByteArrayInputStream(data, offset, length))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(expected, 1 << 20));
            byte[] buf = new byte[1 << 16];
            long total = 0;
            int got;
            while ((got = in.read(buf)) >= 0) {
                total += got;
                if (total > expected) {
                    return null;
                }
                out.write(buf, 0, got);
            }
            return total == expected ? out.toByteArray() : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static int baseByte(byte[] data, int[] at) {
        if (at[0] >= data.length) {
            throw new IllegalArgumentException("directory past end");
        }
        return data[at[0]++] & 0xFF;
    }

    private static String baseTag(byte[] data, int[] at) {
        if (data.length - at[0] < 4) {
            throw new IllegalArgumentException("directory past end");
        }
        String tag = new String(data, at[0], 4, StandardCharsets.ISO_8859_1);
        at[0] += 4;
        return tag;
    }

    private static long base128(byte[] data, int[] at) {
        long value = 0;
        for (int i = 0; i < 5; i++) {
            int b = baseByte(data, at);
            if (i == 0 && b == 0x80 || (value & 0xFE000000L) != 0) {
                throw new IllegalArgumentException("bad base128");
            }
            value = value << 7 | (b & 0x7F);
            if ((b & 0x80) == 0) {
                return value;
            }
        }
        throw new IllegalArgumentException("base128 too long");
    }

    private static final class Src {
        private final byte[] data;
        private int at;
        private final int end;

        Src(byte[] data, int from, int to) {
            this.data = data;
            this.at = from;
            this.end = to;
        }

        int u8() {
            require(1);
            return data[at++] & 0xFF;
        }

        int u16() {
            return u8() << 8 | u8();
        }

        int i16() {
            int v = u16();
            return v >= 0x8000 ? v - 0x10000 : v;
        }

        int i8() {
            int v = u8();
            return v >= 0x80 ? v - 0x100 : v;
        }

        byte[] bytes(int n) {
            if (n < 0 || n > end - at) {
                throw new IllegalArgumentException("stream past end");
            }
            byte[] out = Arrays.copyOfRange(data, at, at + n);
            at += n;
            return out;
        }

        int u255() {
            int code = u8();
            if (code == 253) {
                return u16();
            }
            if (code == 254) {
                return u8() + 506;
            }
            return code == 255 ? u8() + 253 : code;
        }

        void require(int n) {
            if (n > end - at) {
                throw new IllegalArgumentException("stream past end");
            }
        }

        int remaining() {
            return end - at;
        }
    }

    private record Component(int flags, int gid, int a1, int a2, boolean xy, int[] scales) {}

    private static GlyfOut reconstructGlyf(byte[] t) {
        try {
            if (t.length < 36) {
                return null;
            }
            ByteBuffer b = ByteBuffer.wrap(t);
            int version = b.getShort(0) & 0xFFFF;
            int option = b.getShort(2) & 0xFFFF;
            int numGlyphs = b.getShort(4) & 0xFFFF;
            int indexFormat = b.getShort(6) & 0xFFFF;
            if (version != 0 || (option & ~1) != 0 || numGlyphs == 0
                    || indexFormat != 0 && indexFormat != 1) {
                return null;
            }
            long[] sizes = new long[7];
            long total = 36;
            for (int i = 0; i < 7; i++) {
                sizes[i] = b.getInt(8 + 4 * i) & 0xFFFFFFFFL;
                total += sizes[i];
                if (total > t.length) {
                    return null;
                }
            }
            int overlapSize = (option & 1) != 0 ? (numGlyphs + 7) / 8 : 0;
            if (total + overlapSize != t.length || sizes[0] != 2L * numGlyphs) {
                return null;
            }
            int at = 36;
            Src contours = new Src(t, at, at + (int) sizes[0]);
            at += (int) sizes[0];
            Src points = new Src(t, at, at + (int) sizes[1]);
            at += (int) sizes[1];
            Src flagsSrc = new Src(t, at, at + (int) sizes[2]);
            at += (int) sizes[2];
            Src glyphSrc = new Src(t, at, at + (int) sizes[3]);
            at += (int) sizes[3];
            Src compSrc = new Src(t, at, at + (int) sizes[4]);
            at += (int) sizes[4];
            Src bboxSrc = new Src(t, at, at + (int) sizes[5]);
            at += (int) sizes[5];
            Src instrSrc = new Src(t, at, at + (int) sizes[6]);
            at += (int) sizes[6];
            byte[] overlap = (option & 1) != 0 ? Arrays.copyOfRange(t, at, at + overlapSize) : null;
            int bitmapSize = ((numGlyphs + 31) >> 5) << 2;
            if (sizes[5] < bitmapSize) {
                return null;
            }
            byte[] bitmap = bboxSrc.bytes(bitmapSize);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            int[] offsets = new int[numGlyphs + 1];
            int[] xMin = new int[numGlyphs];
            for (int gi = 0; gi < numGlyphs; gi++) {
                offsets[gi] = out.size();
                boolean haveBbox = (bitmap[gi >> 3] & (0x80 >> (gi & 7))) != 0;
                int nc = contours.i16();
                if (nc == 0) {
                    if (haveBbox) {
                        return null;
                    }
                    continue;
                }
                if (nc > 0) {
                    byte[] glyph = simpleGlyph(nc, points, flagsSrc, glyphSrc, instrSrc, bboxSrc,
                            haveBbox, overlap != null && gi < numGlyphs
                                    && (overlap[gi >> 3] & (0x80 >> (gi & 7))) != 0, xMin, gi);
                    if (glyph == null) {
                        return null;
                    }
                    out.writeBytes(glyph);
                } else {
                    byte[] glyph = compositeGlyph(compSrc, glyphSrc, instrSrc, bboxSrc, haveBbox,
                            nc, xMin, gi);
                    if (glyph == null) {
                        return null;
                    }
                    out.writeBytes(glyph);
                }
                while (out.size() % 4 != 0) {
                    out.write(0);
                }
            }
            if (contours.remaining() != 0 || points.remaining() != 0 || flagsSrc.remaining() != 0
                    || glyphSrc.remaining() != 0 || compSrc.remaining() != 0 || bboxSrc.remaining() != 0
                    || instrSrc.remaining() != 0) {
                return null;
            }
            offsets[numGlyphs] = out.size();
            return new GlyfOut(out.toByteArray(), xMin, offsets, indexFormat);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static int signed(boolean positive, int magnitude) {
        return positive ? magnitude : -magnitude;
    }

    private static byte[] simpleGlyph(int nc, Src points, Src flagsSrc, Src glyphSrc, Src instrSrc,
            Src bboxSrc, boolean haveBbox, boolean overlap, int[] xMin, int gi) {
        int[] endPts = new int[nc];
        int end = -1;
        for (int i = 0; i < nc; i++) {
            end += points.u255();
            if (end > 0xFFFF) {
                throw new IllegalArgumentException("too many points");
            }
            endPts[i] = end;
        }
        int n = end + 1;
        int[] flagBytes = new int[n];
        for (int i = 0; i < n; i++) {
            flagBytes[i] = flagsSrc.u8();
        }
        int[] xs = new int[n];
        int[] ys = new int[n];
        boolean[] on = new boolean[n];
        int x = 0;
        int y = 0;
        for (int i = 0; i < n; i++) {
            int flag = flagBytes[i];
            on[i] = (flag & 0x80) == 0;
            int f = flag & 0x7F;
            int dx;
            int dy;
            if (f < 10) {
                dx = 0;
                dy = signed((f & 1) != 0, ((f & 14) << 7) + glyphSrc.u8());
            } else if (f < 20) {
                dx = signed((f & 1) != 0, (((f - 10) & 14) << 7) + glyphSrc.u8());
                dy = 0;
            } else if (f < 84) {
                int b0 = f - 20;
                int b1 = glyphSrc.u8();
                dx = signed((f & 1) != 0, 1 + (b0 & 0x30) + (b1 >> 4));
                dy = signed((f & 2) != 0, 1 + ((b0 & 0x0C) << 2) + (b1 & 0x0F));
            } else if (f < 120) {
                int b0 = f - 84;
                dx = signed((f & 1) != 0, 1 + ((b0 / 12) << 8) + glyphSrc.u8());
                dy = signed((f & 2) != 0, 1 + (((b0 % 12) >> 2) << 8) + glyphSrc.u8());
            } else if (f < 124) {
                int b1 = glyphSrc.u8();
                int b2 = glyphSrc.u8();
                int b3 = glyphSrc.u8();
                dx = signed((f & 1) != 0, (b1 << 4) + (b2 >> 4));
                dy = signed((f & 2) != 0, ((b2 & 0x0F) << 8) + b3);
            } else {
                dx = signed((f & 1) != 0, glyphSrc.u16());
                dy = signed((f & 2) != 0, glyphSrc.u16());
            }
            x += dx;
            y += dy;
            xs[i] = x;
            ys[i] = y;
        }
        int instrLen = glyphSrc.u255();
        byte[] instructions = instrSrc.bytes(instrLen);
        int xMinV;
        int yMin;
        int xMax;
        int yMax;
        if (haveBbox) {
            xMinV = bboxSrc.i16();
            yMin = bboxSrc.i16();
            xMax = bboxSrc.i16();
            yMax = bboxSrc.i16();
        } else {
            xMinV = n == 0 ? 0 : Arrays.stream(xs).min().orElse(0);
            yMin = n == 0 ? 0 : Arrays.stream(ys).min().orElse(0);
            xMax = n == 0 ? 0 : Arrays.stream(xs).max().orElse(0);
            yMax = n == 0 ? 0 : Arrays.stream(ys).max().orElse(0);
        }
        xMin[gi] = xMinV;
        ByteArrayOutputStream g = new ByteArrayOutputStream();
        putShort(g, nc);
        putShort(g, xMinV);
        putShort(g, yMin);
        putShort(g, xMax);
        putShort(g, yMax);
        for (int e : endPts) {
            putShort(g, e);
        }
        putShort(g, instructions.length);
        g.writeBytes(instructions);
        int[] flagOut = new int[n];
        for (int i = 0; i < n; i++) {
            int f = on[i] ? 1 : 0;
            int dx = xs[i] - (i == 0 ? 0 : xs[i - 1]);
            int dy = ys[i] - (i == 0 ? 0 : ys[i - 1]);
            if (dx == 0) {
                f |= 0x10;
            } else if (dx >= 0 && dx <= 255) {
                f |= 0x12;
            } else if (dx < 0 && dx >= -255) {
                f |= 0x02;
            }
            if (dy == 0) {
                f |= 0x20;
            } else if (dy >= 0 && dy <= 255) {
                f |= 0x24;
            } else if (dy < 0 && dy >= -255) {
                f |= 0x04;
            }
            if (i == 0 && overlap) {
                f |= 0x40;
            }
            flagOut[i] = f;
        }
        for (int i = 0; i < n; ) {
            int run = 1;
            while (i + run < n && flagOut[i + run] == flagOut[i] && run < 255) {
                run++;
            }
            g.write(run > 1 ? flagOut[i] | 0x08 : flagOut[i]);
            if (run > 1) {
                g.write(run - 1);
            }
            i += run;
        }
        for (int i = 0; i < n; i++) {
            int dx = xs[i] - (i == 0 ? 0 : xs[i - 1]);
            if ((flagOut[i] & 0x02) != 0) {
                g.write(dx >= 0 ? dx : -dx);
            } else if ((flagOut[i] & 0x10) == 0) {
                putShort(g, dx);
            }
        }
        for (int i = 0; i < n; i++) {
            int dy = ys[i] - (i == 0 ? 0 : ys[i - 1]);
            if ((flagOut[i] & 0x04) != 0) {
                g.write(dy >= 0 ? dy : -dy);
            } else if ((flagOut[i] & 0x20) == 0) {
                putShort(g, dy);
            }
        }
        return g.toByteArray();
    }

    private static byte[] compositeGlyph(Src compSrc, Src glyphSrc, Src instrSrc, Src bboxSrc,
            boolean haveBbox, int nc, int[] xMin, int gi) {
        if (!haveBbox) {
            throw new IllegalArgumentException("composite without bbox");
        }
        List<Component> components = new ArrayList<>();
        boolean more = true;
        boolean haveInstructions = false;
        while (more) {
            int flags = compSrc.u16();
            int gid = compSrc.u16();
            boolean words = (flags & 0x0001) != 0;
            boolean xy = (flags & 0x0002) != 0;
            int a1;
            int a2;
            if (words) {
                a1 = xy ? compSrc.i16() : compSrc.u16();
                a2 = xy ? compSrc.i16() : compSrc.u16();
            } else {
                a1 = xy ? compSrc.i8() : compSrc.u8();
                a2 = xy ? compSrc.i8() : compSrc.u8();
            }
            int[] scales;
            if ((flags & 0x0008) != 0) {
                scales = new int[] {compSrc.i16()};
            } else if ((flags & 0x0040) != 0) {
                scales = new int[] {compSrc.i16(), compSrc.i16()};
            } else if ((flags & 0x0080) != 0) {
                scales = new int[] {compSrc.i16(), compSrc.i16(), compSrc.i16(), compSrc.i16()};
            } else {
                scales = new int[0];
            }
            int preserved = flags & (0x0004 | 0x0010 | 0x0200 | 0x0400 | 0x0800 | 0x1000);
            components.add(new Component(preserved, gid, a1, a2, xy, scales));
            more = (flags & 0x0020) != 0;
            haveInstructions |= (flags & 0x0100) != 0;
            if (components.size() > 1024) {
                throw new IllegalArgumentException("too many components");
            }
        }
        byte[] instructions = haveInstructions ? instrSrc.bytes(glyphSrc.u255()) : new byte[0];
        int xMinV = bboxSrc.i16();
        int yMin = bboxSrc.i16();
        int xMax = bboxSrc.i16();
        int yMax = bboxSrc.i16();
        xMin[gi] = xMinV;
        ByteArrayOutputStream g = new ByteArrayOutputStream();
        putShort(g, nc);
        putShort(g, xMinV);
        putShort(g, yMin);
        putShort(g, xMax);
        putShort(g, yMax);
        for (int i = 0; i < components.size(); i++) {
            Component c = components.get(i);
            int flags = c.flags();
            if (i + 1 < components.size()) {
                flags |= 0x0020;
            }
            if (i + 1 == components.size() && haveInstructions) {
                flags |= 0x0100;
            }
            boolean words;
            if (c.xy()) {
                flags |= 0x0002;
                words = c.a1() < -128 || c.a1() > 127 || c.a2() < -128 || c.a2() > 127;
            } else {
                words = c.a1() < 0 || c.a1() > 255 || c.a2() < 0 || c.a2() > 255;
            }
            if (words) {
                flags |= 0x0001;
            }
            if (c.scales().length == 1) {
                flags |= 0x0008;
            } else if (c.scales().length == 2) {
                flags |= 0x0040;
            } else if (c.scales().length == 4) {
                flags |= 0x0080;
            }
            putShort(g, flags);
            putShort(g, c.gid());
            if (words) {
                putShort(g, c.a1());
                putShort(g, c.a2());
            } else {
                g.write(c.a1());
                g.write(c.a2());
            }
            for (int s : c.scales()) {
                putShort(g, s);
            }
        }
        if (haveInstructions) {
            putShort(g, instructions.length);
            g.writeBytes(instructions);
        }
        return g.toByteArray();
    }

    private static void putShort(ByteArrayOutputStream out, int value) {
        out.write(value >> 8 & 0xFF);
        out.write(value & 0xFF);
    }

    private static int[] plainXMin(byte[] glyf, byte[] loca, byte[] head) {
        if (glyf == null || loca == null || head == null || head.length < 52) {
            return null;
        }
        try {
            ByteBuffer h = ByteBuffer.wrap(head);
            int format = h.getShort(50);
            if (format != 0 && format != 1) {
                return null;
            }
            int entries = format == 0 ? loca.length / 2 : loca.length / 4;
            if (entries < 1) {
                return null;
            }
            int[] xMin = new int[entries - 1];
            ByteBuffer l = ByteBuffer.wrap(loca);
            ByteBuffer g = ByteBuffer.wrap(glyf);
            for (int i = 0; i < xMin.length; i++) {
                int from = format == 0 ? l.getShort(2 * i) * 2 : l.getInt(4 * i);
                int to = format == 0 ? l.getShort(2 * i + 2) * 2 : l.getInt(4 * i + 4);
                xMin[i] = to > from && from + 6 <= glyf.length ? g.getShort(from + 4) : 0;
            }
            return xMin;
        } catch (IndexOutOfBoundsException e) {
            return null;
        }
    }

    private static byte[] reconstructedHmtx(byte[] slice, int[] xMin, byte[] hhea) {
        if (slice == null || xMin == null || hhea == null || hhea.length < 36 || slice.length < 1) {
            return null;
        }
        try {
            int flags = slice[0] & 0xFF;
            if ((flags & 0xFC) != 0 || (flags & 3) == 0) {
                return null;
            }
            int numH = Math.min(ByteBuffer.wrap(hhea).getShort(34) & 0xFFFF, xMin.length);
            if (numH == 0) {
                return null;
            }
            Src in = new Src(slice, 1, slice.length);
            int[] advance = new int[numH];
            for (int i = 0; i < numH; i++) {
                advance[i] = in.u16();
            }
            boolean hasLsb = (flags & 1) == 0;
            boolean hasSide = (flags & 2) == 0;
            int[] lsb = new int[numH];
            for (int i = 0; i < numH; i++) {
                lsb[i] = hasLsb ? in.i16() : xMin[i];
            }
            int rest = xMin.length - numH;
            int[] side = new int[rest];
            for (int i = 0; i < rest; i++) {
                side[i] = hasSide ? in.i16() : xMin[numH + i];
            }
            if (in.remaining() != 0) {
                return null;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (int i = 0; i < numH; i++) {
                putShort(out, advance[i]);
                putShort(out, lsb[i]);
            }
            for (int s : side) {
                putShort(out, s);
            }
            return out.toByteArray();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static byte[] renamed(byte[] sfnt, String family, boolean bold, boolean italic) {
        TreeMap<String, byte[]> tables = tables(sfnt);
        if (tables == null || !tables.containsKey("glyf") || !tables.containsKey("head")) {
            return null;
        }
        String sub = bold ? italic ? "Bold Italic" : "Bold" : italic ? "Italic" : "Regular";
        String ps = family.replaceAll("[^A-Za-z0-9]", "") + "-" + sub.replace(" ", "");
        ps = ps.substring(0, Math.min(63, ps.length()));
        tables.put("name", name(family, sub, family + " " + sub, ps));
        byte[] head = tables.get("head").clone();
        if (head.length >= 46) {
            int mac = (head[44] & 0xFF) << 8 | head[45] & 0xFF;
            mac = mac & ~3 | (bold ? 1 : 0) | (italic ? 2 : 0);
            head[44] = (byte) (mac >> 8);
            head[45] = (byte) mac;
        }
        if (head.length >= 12) {
            head[8] = head[9] = head[10] = head[11] = 0;
        }
        tables.put("head", head);
        byte[] os2 = tables.get("OS/2");
        if (os2 != null && os2.length >= 64) {
            os2 = os2.clone();
            int weight = bold ? 700 : 400;
            os2[4] = (byte) (weight >> 8);
            os2[5] = (byte) weight;
            int sel = (os2[62] & 0xFF) << 8 | os2[63] & 0xFF;
            sel &= ~(0x01 | 0x20 | 0x40 | 0x200);
            sel |= bold ? 0x20 : 0;
            sel |= italic ? 0x01 : 0;
            sel |= !bold && !italic ? 0x40 : 0;
            os2[62] = (byte) (sel >> 8);
            os2[63] = (byte) sel;
            tables.put("OS/2", os2);
        }
        int flavor = ByteBuffer.wrap(sfnt).getInt(0);
        byte[] out = assemble(flavor, tables);
        if (out == null) {
            return null;
        }
        int adjust = (int) (0xB1B0AFBAL - checksum(out, 0, out.length));
        int headAt = tableOffset(out, "head");
        if (headAt >= 0) {
            ByteBuffer.wrap(out).putInt(headAt + 8, adjust);
        }
        return out;
    }

    private static TreeMap<String, byte[]> tables(byte[] sfnt) {
        return tables(sfnt, 0);
    }

    private static TreeMap<String, byte[]> tables(byte[] sfnt, int dirAt) {
        try {
            ByteBuffer b = ByteBuffer.wrap(sfnt);
            int n = b.getShort(dirAt + 4) & 0xFFFF;
            if (n == 0 || n > MAX_TABLES || dirAt < 0 || sfnt.length - dirAt < 12 + 16 * n) {
                return null;
            }
            TreeMap<String, byte[]> tables = new TreeMap<>();
            long expanded = 12L + 16L * n;
            for (int i = 0; i < n; i++) {
                int at = dirAt + 12 + 16 * i;
                String tag = new String(sfnt, at, 4, StandardCharsets.ISO_8859_1);
                long offset = b.getInt(at + 8) & 0xFFFFFFFFL;
                long length = b.getInt(at + 12) & 0xFFFFFFFFL;
                expanded += (length + 3) & ~3L;
                if (offset + length > sfnt.length || expanded > FontLibrary.MAX_DOCUMENT_FONT_BYTES) {
                    return null;
                }
                byte[] t = new byte[(int) length];
                System.arraycopy(sfnt, (int) offset, t, 0, (int) length);
                tables.put(tag, t);
            }
            return tables;
        } catch (IndexOutOfBoundsException e) {
            return null;
        }
    }

    private static byte[] assemble(int flavor, TreeMap<String, byte[]> tables) {
        int n = tables.size();
        long size = 12L + 16L * n;
        for (byte[] t : tables.values()) {
            size += (t.length + 3L) & ~3L;
            if (size > FontLibrary.MAX_DOCUMENT_FONT_BYTES) {
                return null;
            }
        }
        ByteBuffer out = ByteBuffer.allocate((int) size);
        int entrySelector = 31 - Integer.numberOfLeadingZeros(n);
        int searchRange = 16 << entrySelector;
        out.putInt(flavor).putShort((short) n).putShort((short) searchRange).putShort((short) entrySelector)
                .putShort((short) (n * 16 - searchRange));
        int offset = 12 + 16 * n;
        byte[] array = out.array();
        for (Map.Entry<String, byte[]> e : tables.entrySet()) {
            byte[] t = e.getValue();
            out.put(e.getKey().getBytes(StandardCharsets.ISO_8859_1));
            out.putInt((int) checksum(t, 0, t.length));
            out.putInt(offset);
            out.putInt(t.length);
            System.arraycopy(t, 0, array, offset, t.length);
            offset += (t.length + 3) & ~3;
        }
        return array;
    }

    private static int tableOffset(byte[] sfnt, String tag) {
        ByteBuffer b = ByteBuffer.wrap(sfnt);
        int n = b.getShort(4) & 0xFFFF;
        for (int i = 0; i < n; i++) {
            int at = 12 + 16 * i;
            if (new String(sfnt, at, 4, StandardCharsets.ISO_8859_1).equals(tag)) {
                return b.getInt(at + 8);
            }
        }
        return -1;
    }

    private static long checksum(byte[] b, int from, int length) {
        long sum = 0;
        for (int i = 0; i < length; i += 4) {
            long word = 0;
            for (int k = 0; k < 4; k++) {
                word = word << 8 | (i + k < length ? b[from + i + k] & 0xFF : 0);
            }
            sum = (sum + word) & 0xFFFFFFFFL;
        }
        return sum;
    }

    private static byte[] name(String family, String sub, String full, String ps) {
        String[][] records = {{"1", family}, {"2", sub}, {"4", full}, {"6", ps}};
        ByteArrayOutputStream strings = new ByteArrayOutputStream();
        ByteBuffer head = ByteBuffer.allocate(6 + 12 * records.length * 2);
        head.putShort((short) 0).putShort((short) (records.length * 2)).putShort((short) (6 + 12 * records.length * 2));
        int[][] platforms = {{1, 0, 0}, {3, 1, 0x409}};
        for (int[] p : platforms) {
            for (String[] r : records) {
                byte[] bytes = p[0] == 3 ? r[1].getBytes(StandardCharsets.UTF_16BE)
                        : r[1].getBytes(StandardCharsets.ISO_8859_1);
                head.putShort((short) p[0]).putShort((short) p[1]).putShort((short) p[2])
                        .putShort((short) Integer.parseInt(r[0])).putShort((short) bytes.length)
                        .putShort((short) strings.size());
                strings.writeBytes(bytes);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(head.array());
        out.writeBytes(strings.toByteArray());
        return out.toByteArray();
    }
}
