package stirling.software.officeconvert.svg;

import java.awt.geom.GeneralPath;
import java.awt.geom.Rectangle2D;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicLong;

import org.apache.fontbox.ttf.CmapLookup;
import org.apache.fontbox.ttf.GlyphData;
import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TTFSubsetter;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
import org.apache.pdfbox.pdmodel.font.PDVectorFont;

import stirling.software.officeconvert.html.FixedHtml;

final class SvgFonts {

    static final int MAX_FONT_BYTES = 4 << 20;

    static final long MAX_FONTS_BYTES = 64L << 20;

    static final int MAX_FONTS = 512;

    static final int MAX_CHECKED_GLYPHS = 65_536;

    static final AtomicLong SUBSET_COMPUTATIONS = new AtomicLong();

    static final AtomicLong PROGRAM_COMPUTATIONS = new AtomicLong();

    static final int MAX_CACHED_SUBSETS = 64;

    static final long MAX_CACHED_SUBSET_BYTES = 32L << 20;

    private static final List<String> KEEP_TABLES =
            List.of("head", "hhea", "loca", "maxp", "cvt ", "prep", "glyf", "hmtx", "fpgm", "name", "OS/2", "post", "cmap");

    private final FixedHtml.FontSource source;
    private final Map<Object, Face> faces = new HashMap<>();
    private final Map<ProgramKey, Loaded> programs = new HashMap<>();
    private final Map<SubsetKey, CachedSubset> subsets = new HashMap<>();
    private long bytes;
    private long cachedSubsetBytes;
    private int checked;
    private int nextProgram;

    private record SubsetKey(int program, Set<Integer> used) {}

    private static final class ProgramKey {
        private final byte[] bytes;
        private final int hash;

        ProgramKey(byte[] bytes) {
            this.bytes = bytes;
            this.hash = Arrays.hashCode(bytes);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof ProgramKey key && Arrays.equals(bytes, key.bytes);
        }
    }

    private record Loaded(TrueTypeFont font, CmapLookup cmap, float scale, int id) {}

    private static final class CachedSubset {
        private final byte[] bytes;
        private String base64;

        CachedSubset(byte[] bytes) {
            this.bytes = bytes;
        }

        String base64() {
            if (base64 == null) {
                base64 = Base64.getEncoder().encodeToString(bytes);
            }
            return base64;
        }
    }

    SvgFonts(FixedHtml.FontSource source) {
        this.source = source;
    }

    final class Face {
        final String family;
        final String fallback;
        final boolean bold;
        final boolean italic;
        final boolean embedded;
        final PDFont font;
        private final TrueTypeFont web;
        private final byte[] program;
        private final CmapLookup cmap;
        private final float scale;
        private final int programId;
        private final Map<Long, Boolean> glyphs = new HashMap<>();
        final Set<Integer> used = new TreeSet<>();

        Face(PDFont font, String family, TrueTypeFont web, byte[] program, CmapLookup cmap, float scale) {
            this(font, family, web, program, cmap, scale, -1);
        }

        Face(PDFont font, String family, TrueTypeFont web, byte[] program, CmapLookup cmap, float scale,
                int programId) {
            this.font = font;
            this.family = family;
            this.web = web;
            this.program = program;
            this.cmap = cmap;
            this.scale = scale;
            this.programId = programId;
            this.embedded = font.isEmbedded();
            this.fallback = FixedHtml.family(name(font)).replace("\"", "");
            String raw = name(font).toLowerCase(Locale.ROOT);
            PDFontDescriptor fd = font.getFontDescriptor();
            this.bold = raw.contains("bold") || raw.contains("black") || raw.contains("heavy");
            this.italic = raw.contains("italic") || raw.contains("oblique")
                    || fd != null && (fd.isItalic() || fd.getItalicAngle() < -1);
        }

        boolean web() {
            return web != null;
        }

        boolean text(int code, int codePoint) {
            if (!embedded) {
                return !(font instanceof PDType3Font);
            }
            if (web == null || shaped(codePoint)) {
                return false;
            }
            long key = ((long) code << 32) | (codePoint & 0xFFFFFFFFL);
            Boolean known = glyphs.get(key);
            if (known != null) {
                return known;
            }
            if (checked >= MAX_CHECKED_GLYPHS) {
                return false;
            }
            checked++;
            boolean ok = same(code, codePoint);
            glyphs.put(key, ok);
            return ok;
        }

        private boolean same(int code, int codePoint) {
            try {
                int gid = cmap.getGlyphId(codePoint);
                if (gid <= 0 || !(font instanceof PDVectorFont vector)) {
                    return false;
                }
                GeneralPath own = vector.getNormalizedPath(code);
                GlyphData data = web.getGlyph().getGlyph(gid);
                Rectangle2D a = own == null ? new Rectangle2D.Double() : own.getBounds2D();
                var fm = font.getFontMatrix();
                if (own != null && fm != null && Math.abs(fm.getScaleX() * 1000 - 1) > 1e-3) {
                    a = new java.awt.geom.AffineTransform(fm.getScaleX() * 1000, fm.getShearY() * 1000,
                            fm.getShearX() * 1000, fm.getScaleY() * 1000, 0, 0).createTransformedShape(a).getBounds2D();
                }
                Rectangle2D b = data == null ? new Rectangle2D.Double() : data.getPath().getBounds2D();
                b = new Rectangle2D.Double(b.getX() * scale, b.getY() * scale, b.getWidth() * scale, b.getHeight() * scale);
                boolean emptyA = a.getWidth() <= 0 && a.getHeight() <= 0;
                boolean emptyB = b.getWidth() <= 0 && b.getHeight() <= 0;
                if (emptyA || emptyB) {
                    return emptyA == emptyB;
                }
                double tol = Math.max(12, 0.04 * Math.max(Math.max(a.getWidth(), a.getHeight()),
                        Math.max(b.getWidth(), b.getHeight())));
                return Math.abs(a.getMinX() - b.getMinX()) <= tol && Math.abs(a.getMaxX() - b.getMaxX()) <= tol
                        && Math.abs(a.getMinY() - b.getMinY()) <= tol && Math.abs(a.getMaxY() - b.getMaxY()) <= tol;
            } catch (IOException | RuntimeException e) {
                return false;
            }
        }

        byte[] subset() {
            CachedSubset cached = subsetEntry();
            return cached == null ? null : cached.bytes;
        }

        CachedSubset subsetEntry() {
            if (used.isEmpty()) {
                return null;
            }
            SubsetKey key = programId < 0 ? null : new SubsetKey(programId, new TreeSet<>(used));
            if (key != null) {
                CachedSubset known = subsets.get(key);
                if (known != null) {
                    return known;
                }
            }
            SUBSET_COMPUTATIONS.incrementAndGet();
            byte[] computed = computeSubset();
            if (computed == null) {
                return null;
            }
            CachedSubset created = new CachedSubset(computed);
            long charged = computed.length + ((computed.length + 2L) / 3) * 4;
            if (key != null && subsets.size() < MAX_CACHED_SUBSETS
                    && cachedSubsetBytes + charged <= MAX_CACHED_SUBSET_BYTES) {
                subsets.put(key, created);
                cachedSubsetBytes += charged;
            }
            return created;
        }

        private byte[] computeSubset() {
            try {
                TTFSubsetter subsetter = new TTFSubsetter(web, KEEP_TABLES);
                subsetter.addAll(used);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                subsetter.writeToStream(out);
                byte[] b = out.toByteArray();
                return b.length > 0 && b.length < program.length ? b : program;
            } catch (IOException | RuntimeException e) {
                return program;
            }
        }
    }

    static boolean shaped(int cp) {
        int type = Character.getType(cp);
        return type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK
                || type == Character.COMBINING_SPACING_MARK || type == Character.FORMAT;
    }

    Face face(PDFont font) {
        Object key = font.getCOSObject();
        Face face = faces.get(key);
        if (face != null) {
            return face;
        }
        if (faces.size() >= MAX_FONTS) {
            return new Face(font, "f0", null, null, null, 1);
        }
        face = load(font);
        faces.put(key, face);
        return face;
    }

    private Face load(PDFont font) {
        String family = "f" + (faces.size() + 1);
        if (source == null || !font.isEmbedded() || font instanceof PDType3Font || bytes >= MAX_FONTS_BYTES) {
            return new Face(font, family, null, null, null, 1);
        }
        try {
            byte[] ttf = source.webFont(font);
            if (ttf == null || ttf.length == 0 || ttf.length > MAX_FONT_BYTES || bytes + ttf.length > MAX_FONTS_BYTES) {
                return new Face(font, family, null, null, null, 1);
            }
            ProgramKey programKey = new ProgramKey(ttf);
            Loaded loaded = programs.get(programKey);
            if (loaded == null) {
                PROGRAM_COMPUTATIONS.incrementAndGet();
                TrueTypeFont parsed = new TTFParser(true).parse(new RandomAccessReadBuffer(ttf));
                CmapLookup cmap = parsed.getUnicodeCmapLookup(false);
                if (cmap == null) {
                    parsed.close();
                    return new Face(font, family, null, null, null, 1);
                }
                int upem = parsed.getUnitsPerEm();
                loaded = new Loaded(parsed, cmap, upem > 0 ? 1000f / upem : 1, nextProgram++);
                programs.put(programKey, loaded);
            }
            bytes += ttf.length;
            return new Face(font, family, loaded.font(), ttf, loaded.cmap(), loaded.scale(), loaded.id());
        } catch (IOException | RuntimeException e) {
            return new Face(font, family, null, null, null, 1);
        }
    }

    static String css(List<Face> used) {
        StringBuilder sb = new StringBuilder();
        Map<String, Boolean> seen = new LinkedHashMap<>();
        long total = 0;
        for (Face f : used) {
            if (!f.web() || seen.put(f.family, true) != null) {
                continue;
            }
            CachedSubset cached = f.subsetEntry();
            if (cached == null || total + cached.bytes.length > MAX_FONTS_BYTES) {
                continue;
            }
            total += cached.bytes.length;
            sb.append("@font-face{font-family:'").append(f.family).append("';src:url(data:font/ttf;base64,")
                    .append(cached.base64()).append(") format('truetype')")
                    .append(f.bold ? ";font-weight:bold" : "").append(f.italic ? ";font-style:italic" : "").append("}\n");
        }
        return sb.toString();
    }

    void clearUsed() {
        for (Face f : faces.values()) {
            f.used.clear();
        }
    }

    void close() {
        Set<TrueTypeFont> closed = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Face f : faces.values()) {
            if (f.web != null && closed.add(f.web)) {
                try {
                    f.web.close();
                } catch (IOException ignored) {
                    continue;
                }
            }
        }
        faces.clear();
        programs.clear();
        subsets.clear();
        cachedSubsetBytes = 0;
    }

    static String name(PDFont font) {
        String name = font.getName() == null ? "" : font.getName();
        int plus = name.indexOf('+');
        return plus == 6 ? name.substring(7) : name;
    }
}
