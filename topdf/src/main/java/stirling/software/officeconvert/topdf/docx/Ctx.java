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
import stirling.software.officeconvert.topdf.pdf.PdfOutput;
import stirling.software.officeconvert.topdf.pdf.StructNode;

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

    private int noteScope = -1;

    int headerDepth;

    // The body's document grid pitch for the section being laid out
    float gridPitch;

    float charGrid;

    boolean bodyTotals;

    int knownPages;

    Map<Integer, Integer> knownSectionPages = Map.of();

    int depth;

    private final Map<Para, StructNode> paraStructs = new IdentityHashMap<>();

    private final Map<Drawing, StructNode> figureStructs = new IdentityHashMap<>();

    private final Map<Para, Map<Inline.Link, StructNode>> linkStructs = new IdentityHashMap<>();

    boolean structsActive;

    private boolean structsPrepared;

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
            return endnoteNumbers.computeIfAbsent(ref.id(), k -> NumberFormat.format(nextEndnote++,
                    settings.endnoteFormat));
        }
        String restart = noteRestart != null ? noteRestart : settings.footnoteRestart;
        int scope = "eachPage".equals(restart) ? notePage : "eachSect".equals(restart) ? noteSection : -1;
        if (scope != noteScope && !footnoteNumbers.containsKey(ref.id())) {
            if (noteScope >= 0 || scope >= 0) {
                nextFootnote = settings.footnoteStart;
            }
            noteScope = scope;
        }
        return footnoteNumbers.computeIfAbsent(ref.id(), k -> NumberFormat.format(nextFootnote++,
                settings.footnoteFormat));
    }

    void resetNotes() {
        footnoteNumbers.clear();
        endnoteNumbers.clear();
        nextFootnote = settings.footnoteStart;
        nextEndnote = settings.endnoteStart;
        noteScope = -1;
    }

    float bodyGrid() {
        return headerDepth > 0 ? 0 : gridPitch;
    }

    float charGrid() {
        return headerDepth > 0 ? 0 : charGrid;
    }

    boolean structuring() {
        return job.options().structuring();
    }

    // Top-level paragraphs only; idempotent.
    void prepareStructs() {
        if (structsPrepared) {
            return;
        }
        structsPrepared = true;
        if (!structuring()) {
            return;
        }
        PdfOutput output = job.output();
        boolean any = false;
        int prevHeadingOrig = -1;
        int prevHeadingLevel = 1;
        for (Section section : pkg.sections) {
            for (Block block : section.blocks()) {
                if (block instanceof Para para && structisable(para)) {
                    int headingLevel = 0;
                    if (para.heading != null) {
                        int orig = Math.min(6, Math.max(1, para.heading.level()));
                        headingLevel = normalizeHeading(orig, prevHeadingOrig, prevHeadingLevel);
                        prevHeadingOrig = orig;
                        prevHeadingLevel = headingLevel;
                    }
                    register(output, para, headingLevel);
                    any = true;
                }
            }
        }
        structsActive = any;
        if (!any) {
            paraStructs.clear();
            figureStructs.clear();
            linkStructs.clear();
            output.structuring(false);
        }
    }

    // PDF/UA 7.4.2: first heading is H1 and a descending sequence never skips a level.
    // Authored levels (HTML h3-first, h1->h3) are renumbered onto the nearest valid
    // sequence preserving relative depth; the outline/bookmarks keep authored levels.
    private static int normalizeHeading(int orig, int prevOrig, int prevLevel) {
        if (prevOrig < 0) {
            return 1;
        }
        if (orig == prevOrig) {
            return prevLevel;
        }
        if (orig > prevOrig) {
            return Math.min(6, prevLevel + 1);
        }
        return Math.max(1, prevLevel - (prevOrig - orig));
    }

    private void register(PdfOutput output, Para para, int headingLevel) {
        String type = headingLevel > 0 ? "H" + headingLevel : "P";
        StructNode node = output.newStruct(type, null);
        paraStructs.put(para, node);
        Map<Inline.Link, StructNode> links = null;
        for (Inline item : para.items) {
            Inline.Link link = switch (item) {
                case Inline.Text t -> t.link();
                case Inline.Tab t -> t.link();
                case Inline.Field f -> f.link();
                case Inline.Obj o -> o.link();
                default -> null;
            };
            StructNode parent = node;
            if (link != null) {
                if (links == null) {
                    links = new HashMap<>();
                    linkStructs.put(para, links);
                }
                parent = links.computeIfAbsent(link, l -> output.newStructChild(node, "Link", null));
            }
            if (item instanceof Inline.Obj obj && obj.drawing() != null && obj.drawing().inline
                    && obj.drawing().graphic instanceof Drawing.Picture && obj.drawing().alt != null) {
                figureStructs.put(obj.drawing(), output.newStructChild(parent, "Figure", obj.drawing().alt));
            }
        }
    }

    // True if the paragraph paints content.
    private static boolean structisable(Para para) {
        if (para.sectionMark()) {
            return false;
        }
        for (Inline item : para.items) {
            switch (item) {
                case Inline.Text t -> {
                    if (!t.rp().hidden() && !t.text().isBlank()) {
                        return true;
                    }
                }
                case Inline.Field f -> {
                    if (!f.rp().hidden() && f.cached() != null && !f.cached().isBlank()) {
                        return true;
                    }
                }
                case Inline.Obj o -> {
                    if (o.drawing() != null && o.drawing().graphic != null) {
                        return true;
                    }
                }
                case Inline.NoteRef n -> {
                    return true;
                }
                default -> {
                }
            }
        }
        return para.label != null && !para.label.isBlank();
    }

    StructNode structFor(Para para) {
        return structsActive ? paraStructs.get(para) : null;
    }

    StructNode figureFor(Drawing drawing) {
        return structsActive ? figureStructs.get(drawing) : null;
    }

    StructNode linkFor(Para para, Inline.Link link) {
        if (!structsActive || para == null || link == null) {
            return null;
        }
        Map<Inline.Link, StructNode> links = linkStructs.get(para);
        return links == null ? null : links.get(link);
    }
}
