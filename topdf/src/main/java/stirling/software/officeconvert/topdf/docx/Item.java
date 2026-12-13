package stirling.software.officeconvert.topdf.docx;

import stirling.software.officeconvert.topdf.font.ColorEmoji;
import stirling.software.officeconvert.topdf.font.FontFace;
import stirling.software.officeconvert.topdf.font.GlyphRun;
import stirling.software.officeconvert.topdf.pdf.TextStyle;

final class Item {

    enum Kind {
        TEXT,
        TAB,
        BREAK,
        OBJECT,
        ANCHOR,
        BOOKMARK,
        NOTE
    }

    final Kind kind;

    String text = "";

    Look look;

    Drawing drawing;

    String breakType;

    String bookmark;

    Inline.NoteRef note;

    Inline.PTab ptab;

    Inline.Link link;

    String field;

    boolean label;

    String lang;

    boolean rtl;

    boolean shaped;

    ColorEmoji emoji;

    float emojiAdvance;

    boolean emojiBox;

    int level = -1;

    int start;

    float objectWidth;

    float objectHeight;

    float lineHeight;

    float extra;

    private float fullWidth = -1;

    // Code points actually scanned by width(): a prefix build scans each code point once, a direct
    // (shaped or oversize) measurement scans its whole range. Tests read this to prove that repeated
    // fit attempts over the same words do not rescan them. It never affects layout, so concurrent
    // conversions losing interior increments is harmless.
    static long scannedCodePoints;

    // Prefix sums over this item's text, built lazily up to the furthest range ever asked for:
    // prefixUnits[i] is the advance (plus kerning with the previous kept code point) of all kept code
    // points before char i, in font units, exactly as TextStyle.width sums them for 0..i. A range
    // width is then a subtraction, so the word, trailing-space, trimmed-line and long-word-split
    // probes in LineBreaker all answer in O(1) after one pass over the item. Items past the cap, and
    // shaped or emoji items whose widths are not per-code-point sums, keep the direct measurement.
    private static final int MAX_PREFIX_CHARS = 262144;

    private long[] prefixUnits;

    // Glyph and space counts before each char, packed into one long; only built when a spacing applies
    private long[] prefixCounts;

    // Chars before this index are filled in the prefix arrays; the rest is built on first demand
    private int prefixBuilt;

    // The last kept code point before prefixBuilt, for kerning while the prefix extends; -1 when none
    private int builtPrevCp = -1;

    // Style scalars copied at allocation, so a prefix query is arithmetic on fields; an item's look
    // never changes once it is placed, as the full-width cache already assumes of text and look alike
    private FontFace prefixFace;

    private float prefixSize;

    private int prefixUpm;

    private float prefixScale;

    private float prefixCharSpacing;

    private float prefixWordSpacing;

    private boolean prefixKern;

    Item(Kind kind) {
        this.kind = kind;
    }

    // The part from..to of a text item, with its look and links; notes stay on the first part, spacing on the last
    Item piece(int from, int to) {
        Item p = new Item(kind);
        p.text = text.substring(from, to);
        p.look = look;
        p.link = link;
        p.field = field;
        p.label = label;
        p.lang = lang;
        p.rtl = rtl;
        p.shaped = shaped;
        p.emoji = emoji;
        p.emojiAdvance = emojiAdvance;
        p.emojiBox = emojiBox;
        p.level = level;
        p.start = start + from;
        p.note = from == 0 ? note : null;
        p.extra = to == text.length() ? extra : 0;
        return p;
    }

    int length() {
        return text.length();
    }

    int end() {
        return start + text.length();
    }

    float width(int from, int to) {
        if (kind == Kind.OBJECT) {
            return from == to ? 0 : objectWidth;
        }
        if (kind != Kind.TEXT || from >= to) {
            return 0;
        }
        float tail = to == text.length() ? extra : 0;
        if (prefixable() && aligned(from) && aligned(to)) {
            return prefixWidth(from, to) + tail;
        }
        if (from == 0 && to == text.length()) {
            if (fullWidth < 0) {
                fullWidth = measure(text);
            }
            return fullWidth + tail;
        }
        if (shaped) {
            return measure(text.substring(from, to)) + tail;
        }
        scannedCodePoints += to - from;
        return look.style().width(text, from, to) + tail;
    }

    private boolean prefixable() {
        return !shaped && emoji == null && !emojiBox && look != null && text.length() <= MAX_PREFIX_CHARS;
    }

    // A range edge the prefix arrays index by char; an edge inside a surrogate pair is not one
    private boolean aligned(int pos) {
        return pos <= 0 || pos >= text.length() || !Character.isLowSurrogate(text.charAt(pos));
    }

    private float prefixWidth(int from, int to) {
        if (prefixUnits == null || to > prefixBuilt) {
            ensurePrefix(to);
        }
        if (to > prefixBuilt) {
            // The range ends inside a code point the prefix cannot index; measure it directly
            scannedCodePoints += to - from;
            return look.style().width(text, from, to);
        }
        long units = prefixUnits[to] - prefixUnits[from];
        if (prefixKern) {
            units -= kernBefore(from, to, prefixFace);
        }
        long glyphs = 0;
        long spaces = 0;
        if (prefixCounts != null) {
            long hi = prefixCounts[to];
            long lo = prefixCounts[from];
            glyphs = (hi >>> 32) - (lo >>> 32);
            spaces = (hi & 0xFFFF_FFFFL) - (lo & 0xFFFF_FFFFL);
        }
        return units * prefixSize / prefixUpm * prefixScale
                + glyphs * prefixCharSpacing + spaces * prefixWordSpacing;
    }

    // The kerning TextStyle.width would not add for the first kept code point of from..to, because
    // its partner sits before from; the prefix sum up to to includes it, so it comes back out here.
    // Scanning back crosses only skipped code points (soft hyphens and controls), normally none.
    private long kernBefore(int from, int to, FontFace face) {
        int firstCp = -1;
        for (int j = from; j < to;) {
            int cp = text.codePointAt(j);
            if (!skipped(cp, face)) {
                firstCp = cp;
                from = j;
                break;
            }
            j += Character.charCount(cp);
        }
        if (firstCp < 0) {
            return 0;
        }
        for (int j = from; j > 0;) {
            int cp = text.codePointBefore(j);
            if (!skipped(cp, face)) {
                return face.kerning(cp, firstCp);
            }
            j -= Character.charCount(cp);
        }
        return 0;
    }

    private static boolean skipped(int cp, FontFace face) {
        return (cp == FontFace.SOFT_HYPHEN || Character.isISOControl(cp)) && !face.symbolCode(cp);
    }

    private void ensurePrefix(int to) {
        if (prefixUnits == null) {
            prefixUnits = new long[text.length() + 1];
            TextStyle style = look.style();
            prefixFace = style.face();
            prefixSize = style.size();
            prefixUpm = prefixFace.unitsPerEm();
            prefixScale = style.horizontalScale() / 100f;
            prefixCharSpacing = style.charSpacing();
            prefixWordSpacing = style.wordSpacing();
            prefixKern = style.kerning();
            if (prefixCharSpacing != 0 || prefixWordSpacing != 0) {
                prefixCounts = new long[text.length() + 1];
            }
        }
        int i = prefixBuilt;
        if (to <= i) {
            return;
        }
        // The scan mirrors TextStyle.width code point by code point, so a built prefix is the same
        // sums that function would produce for every range; ranges inside a surrogate pair are never
        // read from it (aligned() sends those to the direct measurement), so only code point
        // boundaries are filled.
        TextStyle style = look.style();
        FontFace face = style.face();
        boolean kern = style.kerning();
        boolean counts = prefixCounts != null;
        long units = prefixUnits[i];
        long glyphs = 0;
        long spaces = 0;
        int prevCp = builtPrevCp;
        long scanned = 0;
        if (counts) {
            long packed = prefixCounts[i];
            glyphs = packed >>> 32;
            spaces = packed & 0xFFFF_FFFFL;
        }
        while (i < to) {
            char c = text.charAt(i);
            int cp = c;
            int next = i + 1;
            if (Character.isHighSurrogate(c) && i + 1 < to && Character.isLowSurrogate(text.charAt(i + 1))) {
                cp = Character.toCodePoint(c, text.charAt(i + 1));
                next = i + 2;
            }
            if (next > to) {
                break;
            }
            boolean skip = cp >= 0x20 && cp < 0x7F ? false
                    : (cp == FontFace.SOFT_HYPHEN || Character.isISOControl(cp)) && !face.symbolCode(cp);
            if (!skip) {
                long add = face.advance(cp);
                if (kern && prevCp >= 0) {
                    add += face.kerning(prevCp, cp);
                }
                units += add;
                prevCp = cp;
                if (counts) {
                    glyphs++;
                    if (cp == ' ') {
                        spaces++;
                    }
                }
            }
            scanned++;
            prefixUnits[next] = units;
            if (counts) {
                prefixCounts[next] = (glyphs << 32) | spaces;
            }
            i = next;
        }
        builtPrevCp = prevCp;
        prefixBuilt = i;
        scannedCodePoints += scanned;
    }

    private float measure(String s) {
        scannedCodePoints += s.length();
        if (emojiBox) {
            return ColorEmoji.clusters(s) * emojiAdvance * look.size() * look.style().horizontalScale() / 100f
                    + look.style().charSpacing() * s.codePointCount(0, s.length());
        }
        if (emoji != null) {
            return emoji.advance(s, emojiAdvance) * look.size() * look.style().horizontalScale() / 100f
                    + look.style().charSpacing() * s.codePointCount(0, s.length());
        }
        if (shaped) {
            GlyphRun run = look.face().shape(s, rtl);
            return run.width(look.size()) * look.style().horizontalScale() / 100f
                    + look.style().charSpacing() * s.codePointCount(0, s.length());
        }
        return look.style().width(s);
    }

    float width() {
        return width(0, text.length());
    }
}
