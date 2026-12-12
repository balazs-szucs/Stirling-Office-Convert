package stirling.software.officeconvert.topdf.docx;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import stirling.software.officeconvert.topdf.RenderJob;
import stirling.software.officeconvert.topdf.font.ColorEmoji;
import stirling.software.officeconvert.topdf.io.DecodedPicture;
import stirling.software.officeconvert.topdf.io.PictureDecoder;

final class Ctx {

    interface PageNumbers {
        String page();

        default int pageNumber() {
            return 1;
        }

        String pages();

        String sectionPages();

        default String running(String name) {
            return null;
        }
    }

    private static final int MAX_EMOJI = 1_000;

    static final PageNumbers NO_NUMBERS = new PageNumbers() {
        @Override
        public String page() {
            return "1";
        }

        @Override
        public String pages() {
            return "1";
        }

        @Override
        public String sectionPages() {
            return "1";
        }
    };

    final DocxPackage pkg;

    final RenderJob job;

    final Fonts fonts;

    final Settings settings;

    private final Map<String, DecodedPicture> pictures = new HashMap<>();

    // Drawn once per chart and size, keyed by identity: a chart record hashes every value it holds
    private final Map<Chart, Map<Long, List<Op>>> charts = new IdentityHashMap<>();

    private final Map<String, Boolean> failedPictures = new HashMap<>();

    private final Map<Integer, DecodedPicture> emoji = new HashMap<>();

    private final Map<Integer, String> footnoteNumbers = new HashMap<>();

    private final Map<Integer, String> endnoteNumbers = new HashMap<>();

    private int nextFootnote;

    private int nextEndnote;

    PageNumbers numbers = NO_NUMBERS;

    String currentNoteMark;

    int notePage;

    int noteSection;

    String noteRestart;

    String noteFormat;

    Integer noteStart;

    private int noteScope = -1;

    private int endnoteScope = -1;

    private int noteStartSection = -1;

    int headerDepth;

    // The body's document grid pitch for the section being laid out
    float gridPitch;

    float charGrid;

    boolean bodyTotals;

    int knownPages;

    Map<Integer, Integer> knownSectionPages = Map.of();

    int depth;

    Ctx(DocxPackage pkg) {
        this.pkg = pkg;
        this.job = pkg.job;
        this.fonts = new Fonts(pkg.job, pkg.theme, pkg.settings.eastAsiaLang).bidi(pkg.settings.bidiLang)
                .alternatives(pkg.altFonts);
        this.settings = pkg.settings;
        this.nextFootnote = pkg.settings.footnoteStart;
        this.nextEndnote = pkg.settings.endnoteStart;
    }

    List<Op> chart(Chart chart, float w, float h) {
        long size = (long) Float.floatToIntBits(w) << 32 | Float.floatToIntBits(h) & 0xFFFFFFFFL;
        return charts.computeIfAbsent(chart, c -> new HashMap<>()).computeIfAbsent(size, k -> {
            List<Op> ops = new ArrayList<>();
            ChartPainter.paint(chart, 0, 0, w, h, ops, fonts, pkg.theme);
            return List.copyOf(ops);
        });
    }

    DecodedPicture picture(String part) {
        if (part == null || failedPictures.containsKey(part)) {
            return null;
        }
        DecodedPicture p = pictures.get(part);
        if (p != null) {
            return p;
        }
        try {
            job.checkpoint();
            byte[] data = pkg.zip.read(part);
            p = PictureDecoder.decode(job.document(), data);
            pictures.put(part, p);
            return p;
        } catch (IOException | RuntimeException e) {
            if (e instanceof RenderJob.PageLimitReached r) {
                throw r;
            }
            failedPictures.put(part, true);
            job.warn("A picture could not be drawn (" + part + "): " + e.getMessage());
            return null;
        }
    }

    boolean emojiAllowed(ColorEmoji colour, String text) {
        for (int i = 0; i < text.length(); ) {
            int end = ColorEmoji.clusterEnd(text, i);
            int[] glyphs = end <= i ? null : colour.glyphs(text.substring(i, end));
            if (glyphs == null) {
                return false;
            }
            for (int g : glyphs) {
                if (!emoji.containsKey(g)) {
                    if (emoji.size() >= MAX_EMOJI) {
                        return false;
                    }
                    emoji.put(g, null);
                }
            }
            i = end;
        }
        return true;
    }

    DecodedPicture emoji(ColorEmoji.Bitmap bitmap) {
        DecodedPicture p = emoji.get(bitmap.glyph());
        if (p != null || !emoji.containsKey(bitmap.glyph())) {
            return p;
        }
        try {
            p = PictureDecoder.decode(job.document(), bitmap.png());
        } catch (IOException | RuntimeException e) {
            if (e instanceof RenderJob.PageLimitReached r) {
                throw r;
            }
            emoji.remove(bitmap.glyph());
            return null;
        }
        emoji.put(bitmap.glyph(), p);
        return p;
    }

    String noteNumber(Inline.NoteRef ref) {
        if (ref.endnote()) {
            int scope = "eachPage".equals(settings.endnoteRestart) ? notePage
                    : "eachSect".equals(settings.endnoteRestart) ? noteSection : -1;
            if (scope != endnoteScope && !endnoteNumbers.containsKey(ref.id())) {
                if (endnoteScope >= 0 || scope >= 0) {
                    nextEndnote = settings.endnoteStart;
                }
                endnoteScope = scope;
            }
            return endnoteNumbers.computeIfAbsent(ref.id(), k -> NumberFormat.format(nextEndnote++,
                    settings.endnoteFormat));
        }
        String restart = noteRestart != null ? noteRestart : settings.footnoteRestart;
        int scope = "eachPage".equals(restart) ? notePage : "eachSect".equals(restart) ? noteSection : -1;
        int start = noteStart != null ? noteStart : settings.footnoteStart;
        if (noteStart != null && noteSection != noteStartSection
                && !footnoteNumbers.containsKey(ref.id())) {
            nextFootnote = start;
            noteStartSection = noteSection;
        }
        if (scope != noteScope && !footnoteNumbers.containsKey(ref.id())) {
            if (noteScope >= 0 || scope >= 0) {
                nextFootnote = start;
            }
            noteScope = scope;
        }
        String format = noteFormat != null ? noteFormat : settings.footnoteFormat;
        return footnoteNumbers.computeIfAbsent(ref.id(), k -> NumberFormat.format(nextFootnote++, format));
    }

    void resetNotes() {
        footnoteNumbers.clear();
        endnoteNumbers.clear();
        nextFootnote = settings.footnoteStart;
        nextEndnote = settings.endnoteStart;
        noteScope = -1;
        endnoteScope = -1;
        noteStartSection = -1;
    }

    float bodyGrid() {
        return headerDepth > 0 ? 0 : gridPitch;
    }

    float charGrid() {
        return headerDepth > 0 ? 0 : charGrid;
    }
}
