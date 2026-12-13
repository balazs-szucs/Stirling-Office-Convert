package stirling.software.officeconvert.topdf.docx;

import java.awt.Color;
import java.text.Bidi;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import stirling.software.officeconvert.topdf.font.BidiRuns;
import stirling.software.officeconvert.topdf.font.CloudFonts;
import stirling.software.officeconvert.topdf.font.ColorEmoji;
import stirling.software.officeconvert.topdf.font.FontFace;
import stirling.software.officeconvert.topdf.font.FontLibrary;
import stirling.software.officeconvert.topdf.html.HtmlDocument;

final class ParaItems {

    final Para para;

    final List<Item> items = new ArrayList<>();

    final Look markLook;

    String text = "";

    boolean[] breaks;

    int labelStart;

    private final Ctx ctx;

    private final Color background;

    private final StringBuilder all = new StringBuilder();

    private final boolean charGrid;

    ParaItems(Ctx ctx, Para para, Color background) {
        this(ctx, para, background, false);
    }

    ParaItems(Ctx ctx, Para para, Color background, boolean paginated) {
        this(ctx, para, background, paginated, paginated);
    }

    ParaItems(Ctx ctx, Para para, Color background, boolean paginated, boolean charGrid) {
        this.ctx = ctx;
        this.charGrid = charGrid;
        this.para = para;
        this.background = background;
        this.markLook = look(para.mark, primaryFace(para.mark, ""), null, para.mark.fontSize());
        build(paginated);
    }

    private Color fallbackColor() {
        return Colors.dark(background) ? Color.WHITE : Color.BLACK;
    }

    private void build(boolean paginated) {
        int lead = paginated ? leadingBreaks() : 0;
        for (int i = 0; i < lead; i++) {
            addInline(para.items.get(i));
        }
        labelStart = items.size();
        // A paragraph that holds only a page or column break shows no number
        if (lead == 0 || !blank(lead)) {
            addLabel();
        }
        for (int i = lead; i < para.items.size(); i++) {
            addInline(para.items.get(i));
        }
        text = all.toString();
        levels();
        breaks = Breaks.compute(text);
        autoSpace();
    }

    // Word treats a page or column break that opens a paragraph as a break before it: the number follows it
    private int leadingBreaks() {
        int lead = 0;
        for (int i = 0; i < para.items.size(); i++) {
            Inline in = para.items.get(i);
            if (in instanceof Inline.Break b && !b.rp().hidden()
                    && ("page".equals(b.type()) || "column".equals(b.type()))) {
                lead = i + 1;
            } else if (!empty(in)) {
                break;
            }
        }
        return lead;
    }

    private boolean blank(int from) {
        for (int i = from; i < para.items.size(); i++) {
            if (!empty(para.items.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean empty(Inline in) {
        return in instanceof Inline.Bookmark || in instanceof Inline.Text t && (t.text().isEmpty() || t.rp().hidden());
    }

    private void addLabel() {
        if (para.label != null && !para.label.isEmpty() && para.level != null) {
            int before = items.size();
            addText(para.label, para.labelProps, null, true);
            for (int i = before; i < items.size(); i++) {
                items.get(i).label = true;
            }
            String suffix = para.level.suffix;
            if ("tab".equals(suffix)) {
                Item tab = new Item(Item.Kind.TAB);
                tab.text = "\t";
                tab.look = look(para.labelProps, primaryFace(para.labelProps, " "), null,
                        para.labelProps.fontSize());
                tab.label = true;
                add(tab);
            } else if ("space".equals(suffix)) {
                int b = items.size();
                addText(" ", para.labelProps, null);
                for (int i = b; i < items.size(); i++) {
                    items.get(i).label = true;
                }
            }
        }
    }

    private void addInline(Inline in) {
        switch (in) {
            case Inline.Text t -> {
                if (!t.rp().hidden()) {
                    addText(t.text(), t.rp(), t.link());
                }
            }
            case Inline.Tab t -> {
                if (!t.rp().hidden()) {
                    Item tab = new Item(Item.Kind.TAB);
                    tab.text = "\t";
                    tab.look = look(t.rp(), primaryFace(t.rp(), " "), t.link(), t.rp().fontSize());
                    tab.link = t.link();
                    add(tab);
                }
            }
            case Inline.PTab t -> {
                Item tab = new Item(Item.Kind.TAB);
                tab.text = "\t";
                tab.look = look(t.rp(), primaryFace(t.rp(), " "), null, t.rp().fontSize());
                tab.ptab = t;
                add(tab);
            }
            case Inline.Break b -> {
                if (b.rp().hidden()) {
                    return;
                }
                Item br = new Item(Item.Kind.BREAK);
                br.text = "\n";
                br.breakType = b.type();
                br.look = look(b.rp(), primaryFace(b.rp(), " "), null, b.rp().fontSize());
                add(br);
            }
            case Inline.Field f -> {
                if (!f.rp().hidden()) {
                    if (ctx.headerDepth == 0 && (f.name().equals("NUMPAGES") || f.name().equals("SECTIONPAGES"))) {
                        ctx.bodyTotals = true;
                    }
                    String value = switch (f.name()) {
                        case "PAGE" -> f.format() == null ? ctx.numbers.page()
                                : NumberFormat.format(ctx.numbers.pageNumber(), f.format());
                        case "NUMPAGES" -> formatted(ctx.numbers.pages(), f.format());
                        case "SECTIONPAGES" -> formatted(ctx.numbers.sectionPages(), f.format());
                        case "OCSTRING" -> {
                            String running = f.argument() == null ? null : ctx.numbers.running(f.argument());
                            yield running != null ? running : f.cached();
                        }
                        default -> f.cached();
                    };
                    int b = items.size();
                    addText(value, f.rp(), f.link());
                    for (int i = b; i < items.size(); i++) {
                        items.get(i).field = f.name();
                    }
                }
            }
            case Inline.NoteRef n -> {
                String mark = n.customMark() != null ? n.customMark() : ctx.noteNumber(n);
                int b = items.size();
                if (!mark.isEmpty()) {
                    addText(mark, n.rp(), null);
                }
                if (b < items.size()) {
                    items.get(b).note = n;
                } else {
                    Item z = new Item(Item.Kind.NOTE);
                    z.note = n;
                    z.look = markLook;
                    add(z);
                }
            }
            case Inline.NoteMark m -> {
                String mark = ctx.currentNoteMark;
                if (mark != null && !mark.isEmpty()) {
                    addText(mark, m.rp(), null);
                }
            }
            case Inline.Obj o -> {
                Drawing d = o.drawing();
                if (d.inline) {
                    DrawingPainter.fitText(d, ctx);
                    Item obj = new Item(Item.Kind.OBJECT);
                    obj.text = "\uFFFC";
                    obj.drawing = d;
                    obj.objectWidth = Math.max(0, d.width + d.effL + d.effR);
                    obj.objectHeight = Math.max(0, d.height + d.effT + d.effB);
                    obj.look = look(o.rp(), primaryFace(o.rp(), " "), o.link(), o.rp().fontSize());
                    obj.link = o.link();
                    add(obj);
                } else {
                    Item a = new Item(Item.Kind.ANCHOR);
                    a.drawing = d;
                    a.look = markLook;
                    add(a);
                }
            }
            case Inline.Bookmark b -> {
                Item bm = new Item(Item.Kind.BOOKMARK);
                bm.bookmark = b.name();
                bm.look = markLook;
                add(bm);
            }
        }
    }

    // One bidi pass over the paragraph: text items are cut where the level changes and set in that level's direction
    private void levels() {
        boolean rtlPara = Boolean.TRUE.equals(para.pp.bidi);
        if (text.isEmpty() || !rtlPara && !BidiRuns.needed(text)) {
            return;
        }
        Bidi bidi = new Bidi(text, rtlPara ? Bidi.DIRECTION_RIGHT_TO_LEFT : Bidi.DIRECTION_LEFT_TO_RIGHT);
        List<Item> out = new ArrayList<>(items.size());
        for (Item it : items) {
            if (it.start >= text.length()) {
                it.level = rtlPara ? 1 : 0;
                out.add(it);
                continue;
            }
            it.level = bidi.getLevelAt(it.start);
            if (it.kind != Item.Kind.TEXT || it.text.isEmpty()) {
                out.add(it);
                continue;
            }
            int n = it.text.length();
            int from = 0;
            for (int k = 1; k <= n; k++) {
                if (k < n && (bidi.getLevelAt(it.start + k) == bidi.getLevelAt(it.start + from)
                        || Character.isLowSurrogate(it.text.charAt(k)))) {
                    continue;
                }
                Item part = from == 0 && k == n ? it : it.piece(from, k);
                part.level = bidi.getLevelAt(part.start);
                part.rtl = (part.level & 1) == 1;
                part.shaped = part.emoji != null || part.look.face().shapeable()
                        && (FontFace.needsShaping(part.text) || part.rtl && !part.text.isBlank());
                out.add(part);
                from = k;
            }
        }
        items.clear();
        items.addAll(out);
    }

    private void autoSpace() {
        boolean letters = !Boolean.FALSE.equals(para.pp.autoSpaceDE);
        boolean digits = !Boolean.FALSE.equals(para.pp.autoSpaceDN);
        if (!letters && !digits) {
            return;
        }
        float share = para.pp.autoSpaceEm != null ? para.pp.autoSpaceEm : 0.25f;
        for (int i = 0; i + 1 < items.size(); i++) {
            Item a = items.get(i);
            Item b = items.get(i + 1);
            if (a.kind != Item.Kind.TEXT || b.kind != Item.Kind.TEXT || a.text.isEmpty() || b.text.isEmpty()) {
                continue;
            }
            int last = a.text.codePointBefore(a.text.length());
            int first = b.text.codePointAt(0);
            Item asian = null;
            if (ideograph(last) && latin(first, letters, digits)) {
                asian = a;
            } else if (latin(last, letters, digits) && ideograph(first)) {
                asian = b;
            }
            if (asian != null) {
                a.extra += asian.look.size() * share;
            }
        }
    }

    private static boolean ideograph(int cp) {
        if (!Fonts.eastAsian(cp)) {
            return false;
        }
        int t = Character.getType(cp);
        return t == Character.OTHER_LETTER || t == Character.MODIFIER_LETTER || t == Character.LETTER_NUMBER;
    }

    private static boolean latin(int cp, boolean letters, boolean digits) {
        if (cp < 0x30 || cp > 0x24F) {
            return false;
        }
        if (Character.isDigit(cp)) {
            return digits;
        }
        return letters && Character.isLetter(cp);
    }

    private void add(Item item) {
        item.start = all.length();
        all.append(item.text);
        items.add(item);
    }

    private void addText(String raw, RunProps rp, Inline.Link link) {
        addText(raw, rp, link, false);
    }

    private void addText(String raw, RunProps rp, Inline.Link link, boolean label) {
        if (raw.indexOf('\t') >= 0) {
            int from = 0;
            for (int i = 0; i <= raw.length(); i++) {
                if (i < raw.length() && raw.charAt(i) != '\t') {
                    continue;
                }
                addTextRun(raw.substring(from, i), rp, link, label);
                if (i < raw.length()) {
                    Item tab = new Item(Item.Kind.TAB);
                    tab.text = "\t";
                    tab.look = look(rp, primaryFace(rp, " "), link, rp.fontSize());
                    tab.link = link;
                    tab.label = label;
                    add(tab);
                }
                from = i + 1;
            }
            return;
        }
        addTextRun(raw, rp, link, label);
    }

    private void addTextRun(String raw, RunProps rp, Inline.Link link, boolean label) {
        if (raw.isEmpty()) {
            return;
        }
        String s = raw;
        if (Boolean.TRUE.equals(rp.caps)) {
            s = s.toUpperCase(Locale.ROOT);
        }
        boolean small = Boolean.TRUE.equals(rp.smallCaps) && !Boolean.TRUE.equals(rp.caps);
        boolean gridded = charGrid && ctx.charGrid() > 0;
        ColorEmoji colour = ctx.fonts.colorEmoji();
        int i = 0;
        int n = s.length();
        while (i < n) {
            int cp = s.codePointAt(i);
            Fonts.Slot slot = slot(cp, rp);
            boolean lower = small && Character.isLowerCase(cp);
            int j = Math.max(i + Character.charCount(cp), emojiEnd(colour, s, i));
            while (j < n) {
                int c2 = s.codePointAt(j);
                int emoji = emojiEnd(colour, s, j);
                if (emoji > j && slot(c2, rp) == slot) {
                    j = emoji;
                    continue;
                }
                if (slot(c2, rp) != slot && !(neutral(c2) && slot != Fonts.Slot.COMPLEX && !gridded)) {
                    break;
                }
                if (small && Character.isLowerCase(c2) != lower && !neutral(c2)) {
                    break;
                }
                j += Character.charCount(c2);
            }
            String piece = s.substring(i, j);
            float nominal = slot == Fonts.Slot.COMPLEX ? rp.fontSizeCs() : rp.fontSize();
            float full = nominal;
            if (lower) {
                piece = piece.toUpperCase(Locale.ROOT);
                // Word sets small capitals at 80 % of the size, rounded to the nearest half point
                nominal = Math.max(0.5f, Math.round(nominal * 1.6f) / 2f);
            }
            FontFace face = slot == Fonts.Slot.COMPLEX && web() ? webComplex(rp, piece) : face(rp, slot);
            piece = SymbolChars.remap(piece, face, label, c -> covers(faceFor(face, c), c));
            addCovered(piece, face, rp, nominal, full, link, slot == Fonts.Slot.COMPLEX, gridSpacing(rp, slot, nominal));
            i = j;
        }
    }

    private Fonts.Slot slot(int cp, RunProps rp) {
        Fonts.Slot slot = Fonts.slot(cp, rp);
        if (slot == Fonts.Slot.COMPLEX && cp >= 0xF020 && cp <= 0xF0FF
                && !SymbolChars.symbolFont(ctx.fonts.family(rp, slot))
                && SymbolChars.symbolFont(ctx.fonts.family(rp, Fonts.Slot.ASCII))) {
            return Fonts.Slot.ASCII;
        }
        return slot;
    }

    private static boolean neutral(int cp) {
        return cp == ' ' || cp == 0x00A0;
    }

    private float gridSpacing(RunProps rp, Fonts.Slot slot, float nominal) {
        float unit = ctx.charGrid();
        if (!charGrid || unit <= 0 || slot != Fonts.Slot.EAST_ASIA || Boolean.FALSE.equals(para.pp.snapToGrid)
                || Boolean.FALSE.equals(rp.snapToGrid)) {
            return 0;
        }
        float cells = Math.max(1, (float) Math.ceil(nominal / unit - 0.02f));
        return cells * unit - nominal;
    }

    private void addCovered(String piece, FontFace face, RunProps rp, float nominal, float full, Inline.Link link,
            boolean ownSpaces, float grid) {
        ColorEmoji colour = ctx.fonts.colorEmoji();
        int i = 0;
        int n = piece.length();
        while (i < n) {
            int cp = piece.codePointAt(i);
            int emoji = ColorEmoji.unitEnd(colour, piece, i, face);
            boolean box = emoji > i && (colour == null || colour.run(piece, i) <= i);
            if (emoji > i && !box && !ctx.emojiAllowed(colour, piece.substring(i, emoji))) {
                emoji = i;
            }
            FontFace f = emoji > i ? face : faceFor(face, cp);
            int j = emoji > i ? emoji : i + Character.charCount(cp);
            while (j < n && emoji <= i) {
                int c2 = piece.codePointAt(j);
                if (!faceFor(face, c2).equals(f) && !(covers(f, c2) && neutral(c2) && !ownSpaces)
                        || ColorEmoji.unitEnd(colour, piece, j, face) > j) {
                    break;
                }
                j += Character.charCount(c2);
            }
            Item it = new Item(Item.Kind.TEXT);
            it.text = piece.substring(i, j);
            it.emoji = emoji > i && !box ? colour : null;
            it.emojiBox = box;
            it.look = f == face ? look(rp, f, link, nominal) : fallbackLook(rp, f, face, link, nominal, cp);
            if (it.emoji != null || box) {
                it.look = it.look.withLineOf(emojiLine(rp, face, link, nominal, it.emoji));
                it.emojiAdvance = web() && !box ? 0 : ColorEmoji.OFFICE_ADVANCE;
            }
            if (full > nominal) {
                // Small capitals keep the line height of the full size
                it.look = it.look.scaledMetrics(full / nominal);
            }
            it.look = it.look.spaced(grid);
            it.link = link;
            it.lang = rp.lang;
            it.lineHeight = rp.lineHeight == null ? 0 : Math.max(0, Math.min(1584, rp.lineHeight));
            it.shaped = it.emoji != null || box || FontFace.needsShaping(it.text) && f.shapeable();
            it.rtl = BidiRuns.needed(it.text) && BidiRuns.baseRightToLeft(it.text);
            add(it);
            i = j;
        }
    }

    private static int emojiEnd(ColorEmoji colour, String s, int i) {
        int run = colour == null ? i : colour.run(s, i);
        int end = ColorEmoji.clusterEnd(s, i);
        return run > i ? run : end > i && ColorEmoji.sequence(s, i, end) ? end : i;
    }

    private FontFace faceFor(FontFace face, int cp) {
        return covers(face, cp) ? face : ctx.fonts.fallback(cp, face);
    }

    private static boolean covers(FontFace f, int cp) {
        return f.covers(cp) || cp == ' ' || cp == 0x00AD || cp == 0x200B || Character.getType(cp) == Character.FORMAT
                || cp == 0x2011 && f.covers('-');
    }

    FontFace face(RunProps rp, Fonts.Slot slot) {
        boolean cs = slot == Fonts.Slot.COMPLEX;
        boolean bold = cs ? Boolean.TRUE.equals(rp.boldCs != null ? rp.boldCs : rp.bold) : rp.isBold();
        boolean italic = cs ? Boolean.TRUE.equals(rp.italicCs != null ? rp.italicCs : rp.italic) : rp.isItalic();
        return ctx.fonts.face(ctx.fonts.family(rp, slot), bold, italic);
    }

    private FontFace webComplex(RunProps rp, String piece) {
        FontFace complex = face(rp, Fonts.Slot.COMPLEX);
        String family = ctx.fonts.family(rp, Fonts.Slot.ASCII);
        if (family.equals(ctx.fonts.family(rp, Fonts.Slot.COMPLEX))) {
            return complex;
        }
        FontFace own = ctx.fonts.face(family, Boolean.TRUE.equals(rp.boldCs != null ? rp.boldCs : rp.bold),
                Boolean.TRUE.equals(rp.italicCs != null ? rp.italicCs : rp.italic));
        for (int i = 0; i < piece.length(); ) {
            int cp = piece.codePointAt(i);
            if (Fonts.complexScript(cp) && !own.covers(cp)) {
                return complex;
            }
            i += Character.charCount(cp);
        }
        return own;
    }

    private FontFace primaryFace(RunProps rp, String sample) {
        int cp = sample.isEmpty() ? 'x' : sample.codePointAt(0);
        return face(rp, Fonts.slot(cp, rp));
    }

    private Look emojiLine(RunProps rp, FontFace face, Inline.Link link, float nominal, ColorEmoji colour) {
        float[] vertical = web() && colour != null ? new float[] {colour.ascent(), colour.descent()}
                : ColorEmoji.officeLine();
        return Look.of(face, rp, nominal, link, null, new CloudFonts.Emulation(face, 100, vertical, null, null));
    }

    private boolean web() {
        return ctx.job.memo(HtmlDocument.class) != null;
    }

    private Look look(RunProps rp, FontFace face, Inline.Link link, float nominal) {
        Color bg = rp.shadingColor() != null ? rp.shadingColor() : rp.highlightColor();
        Color fallback = bg != null ? (Colors.dark(bg) ? Color.WHITE : Color.BLACK) : fallbackColor();
        Look look = Look.of(face, rp, nominal, link, fallback, ctx.fonts.emulation(face));
        return web() ? look.pixelRounded() : look;
    }

    // A character the stand-in for a missing font lacks still takes that font's line height
    private Look fallbackLook(RunProps rp, FontFace f, FontFace requested, Inline.Link link, float nominal, int cp) {
        CloudFonts.Emulation own = ctx.fonts.emulation(f);
        boolean ownLine = false;
        if (own == null) {
            CloudFonts.Emulation wanted = ctx.fonts.emulation(requested);
            boolean usable = wanted != null && wanted.vertical() != null && wanted.scale() == 100;
            boolean eastAsianLine = !web() && Fonts.eastAsian(cp) && Look.eastAsianGlyphs(f);
            if (usable && (!Look.eastAsianGlyphs(f) || Fonts.withEastAsianExtra(wanted)
                    || eastAsianLine && requested.eastAsian())) {
                own = wanted;
            } else if (eastAsianLine) {
                own = Fonts.officeEastAsianLine(f);
            } else {
                ownLine = FontLibrary.drawsScript(requested.requestedFamily(), cp);
            }
        }
        Color bg = rp.shadingColor() != null ? rp.shadingColor() : rp.highlightColor();
        Color fallback = bg != null ? (Colors.dark(bg) ? Color.WHITE : Color.BLACK) : fallbackColor();
        Look look = Look.of(f, rp, nominal, link, fallback, own);
        if (web()) {
            look = look.pixelRounded();
        }
        return ownLine ? look.withLineOf(look(rp, requested, link, nominal)) : look;
    }

    // A right or centred list label ends or centres on the number position instead of starting there
    float labelShift() {
        String jc = para.level == null ? null : para.level.jc;
        if (jc == null || jc.equals("left") || jc.equals("start")) {
            return 0;
        }
        float w = 0;
        for (Item it : items) {
            if (!it.label) {
                break;
            }
            if (it.kind == Item.Kind.TEXT) {
                w += it.width();
            }
        }
        return jc.equals("center") ? w / 2 : jc.equals("right") || jc.equals("end") ? w : 0;
    }

    private static String formatted(String number, String format) {
        if (format == null) {
            return number;
        }
        try {
            return NumberFormat.format(Integer.parseInt(number.strip()), format);
        } catch (NumberFormatException e) {
            return number;
        }
    }

    boolean breakBefore(int pos) {
        return pos >= breaks.length || breaks[pos];
    }
}
