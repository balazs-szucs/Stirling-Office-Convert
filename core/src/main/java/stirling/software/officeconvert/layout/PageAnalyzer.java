package stirling.software.officeconvert.layout;

import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import stirling.software.officeconvert.extract.Glyph;
import stirling.software.officeconvert.extract.PageData;
import stirling.software.officeconvert.extract.PageGraphics.Fill;
import stirling.software.officeconvert.extract.PageGraphics.ImageDraw;
import stirling.software.officeconvert.extract.PageGraphics.Rule;
import stirling.software.officeconvert.extract.PageGraphics;
import stirling.software.officeconvert.model.Table;
import stirling.software.officeconvert.table.TableDetection;

public final class PageAnalyzer {

    private static final int OUTLINED_LETTERS = 80;
    private static final float PROSE_OVER_DRAWING = 0.3f;
    private static final float OUTLINED_SHARE = 0.6f;
    private static final Pattern AMOUNT = Pattern.compile("[-+(]?\\$?\\d[\\d.,]*%?\\)?");

    private final DocStats stats;
    private final ParagraphBuilder paragraphs;
    private final PlacedText placed;
    private final TextBoxFinder textBoxFinder;
    private final TableFinder tableFinder;
    private final boolean detectTables;
    private final boolean forms;
    private final boolean tabLeaders;
    private final boolean boxColumns;
    private int noteCounter;

    private record Notes(List<PageLayout.Note> notes, List<ParaDraft> continuation) {}

    public PageAnalyzer(DocStats stats, boolean detectTables) {
        this(stats, detectTables, false, false);
    }

    public PageAnalyzer(DocStats stats, boolean detectTables, boolean forms, boolean tabLeaders) {
        this(stats, detectTables, forms, tabLeaders, false);
    }

    public PageAnalyzer(DocStats stats, boolean detectTables, boolean forms, boolean tabLeaders, boolean boxColumns) {
        this.stats = stats;
        this.boxColumns = boxColumns;
        this.forms = forms;
        this.tabLeaders = tabLeaders;
        this.paragraphs = new ParagraphBuilder(stats);
        this.placed = new PlacedText(paragraphs);
        this.textBoxFinder = new TextBoxFinder(paragraphs);
        this.tableFinder = new TableFinder(stats, paragraphs);
        this.detectTables = detectTables;
    }

    public PageLayout analyze(PageData page) throws InterruptedIOException {
        try {
            return analyzePage(page);
        } catch (Polls.Stopped s) {
            throw s.stop();
        }
    }

    private PageLayout analyzePage(PageData page) {
        Polls.check();
        boolean ocr = OcrText.dominates(page);
        List<Glyph> glyphs = OcrText.pageGlyphs(page);
        PageGraphics gfx = page.graphics();
        List<PageGraphics.VectorMark> unslanted = gfx.marks().stream().filter(m -> !gfx.slanted(m)).toList();
        FormulaLines.Rebuilt formulas = ocr ? new FormulaLines.Rebuilt(glyphs, Set.of())
                : FormulaLines.rebuild(glyphs, gfx.rules(), gfx.fills(), unslanted);
        glyphs = foldDropCaps(formulas.glyphs(), page.links());
        if (glyphs.isEmpty() && page.rotated().isEmpty() && outlinedText(gfx)) {
            return FallbackPage.of(page);
        }
        Set<Object> usedMarks = Collections.newSetFromMap(new IdentityHashMap<>());
        boolean poster = forms && !boxColumns && poster(page) && ruledTables(page, glyphs).isEmpty();
        List<Glyph> bullets = new ArrayList<>();
        if (!poster) {
            bullets.addAll(VectorBullets.synthesize(glyphs, unslanted, gfx.fills(), usedMarks));
            bullets.addAll(OutlinedWords.synthesize(glyphs, gfx, usedMarks, page.width() * page.height()));
        }
        if (!bullets.isEmpty()) {
            glyphs = new ArrayList<>(glyphs);
            glyphs.addAll(bullets);
        }
        LinkMarker.mark(glyphs, page.links());
        List<Line> segments = new ArrayList<>(LineBuilder.build(glyphs));
        List<Line> running = segments.stream().filter(s -> stats.headerFooter.match(page, s) != null).toList();
        segments.removeAll(running);
        List<Line> furnitureLines = new ArrayList<>(stats.headerFooter.furniture(page, segments));
        float flowBottom = stats.frame(page.width(), page.height()).flowBottom(page.height());
        furnitureLines.addAll(PlacedText.belowFlow(segments, furnitureLines, flowBottom));
        segments.removeAll(furnitureLines);

        List<Rule> rules = new ArrayList<>(gfx.rules());
        List<Fill> fills = new ArrayList<>(gfx.fills());
        rules.removeIf(formulas.consumed()::contains);
        fills.removeIf(formulas.consumed()::contains);
        fills.removeIf(usedMarks::contains);
        Polls.check();
        Decorations.underlines(segments, rules);
        Decorations.highlights(segments, fills);
        Decorations.pills(segments, gfx.marks(), usedMarks);
        Decorations.pills(furnitureLines, gfx.marks(), usedMarks);
        Set<Object> textPaint = Collections.newSetFromMap(new IdentityHashMap<>());
        textPaint.addAll(gfx.rules());
        textPaint.addAll(gfx.fills());
        rules.forEach(textPaint::remove);
        fills.forEach(textPaint::remove);
        List<float[]> panels = boxColumns || poster
                ? List.of()
                : ColumnFinder.boxedPanelSpans(segments, rules, stats.bodySize);
        boolean panelGrid = panels.size() >= MIN_PANEL_PAIRS && !tableBesidePanels(page, glyphs, panels);
        if (forms && (poster || panelGrid || FormPage.looksLikeForm(page, segments, rules))) {
            return formPage(page, ocr, concat(segments, furnitureLines), rules, fills, textPaint, panelGrid, poster,
                    formulas.consumed());
        }

        Polls.check();
        boolean tinted = tinted(page, gfx);
        Veils.Split veiled = Veils.split(gfx.marks(), gfx);
        List<PageGraphics.VectorMark> art = veiled.art();
        List<TextBoxFinder.Container> containers =
                TextBoxFinder.containers(outsideNotes(unused(art, usedMarks), page.widgets()), segments, tinted);
        for (TextBoxFinder.Container c : containers) {
            usedMarks.add(c.mark());
        }
        PageFrame frame = stats.frame(page.width(), page.height());
        TextBoxFinder.Result boxes = textBoxFinder.find(fills, containers, segments, frame.textLeft(), frame.textRight());
        for (PageLayout.TextBoxItem tb : boxes.boxes()) {
            fills.removeIf(f -> Math.abs(f.x() - tb.box().x()) < 0.5f && Math.abs(f.top() - tb.box().top()) < 0.5f
                    && Math.abs(f.right() - tb.box().right()) < 0.5f);
        }
        List<Box> shaped = new ArrayList<>();
        containers.removeIf(c -> {
            if (boxes.claimed().contains(c) || c.mark().boxy()) {
                return false;
            }
            if (labelsOnly(c.box(), segments)) {
                usedMarks.remove(c.mark());
            } else {
                shaped.add(c.box());
            }
            return true;
        });

        List<PageGraphics.VectorMark> papers = new ArrayList<>();
        for (PageGraphics.VectorMark m : unused(art, usedMarks)) {
            if (panel(m, page, segments)) {
                usedMarks.add(m);
                papers.add(m);
            }
        }
        Polls.check();
        List<Box> strong = new ArrayList<>(MathFinder.displayMath(segments, stats.bodySize));
        List<PageGraphics.VectorMark> unusedArt = unused(art, usedMarks);
        List<Box> rowOutlines = unusedArt.stream().filter(m -> outlinesALine(m, segments))
                .map(m -> new Box(m.x(), m.top(), m.right(), m.bottom())).toList();
        List<PageGraphics.VectorMark> loose = unusedArt.stream()
                .filter(m -> !Regions.insideAny(new Box(m.x(), m.top(), m.right(), m.bottom()), rowOutlines, 1f)).toList();
        for (Box b : FigureFinder.strongRegions(loose, page.width(), page.height())) {
            if (!FigureFinder.isProse(b, segments)) {
                strong.add(b);
            }
        }
        List<Box> drawings = new ArrayList<>();
        List<Box> drawnBehind = new ArrayList<>();
        for (PageGraphics.Area a : gfx.pastBudget()) {
            Box b = new Box(a.x(), a.top(), a.right(), a.bottom());
            if (b.width() >= FigureFinder.MIN_SIDE && b.height() >= FigureFinder.MIN_SIDE) {
                (FigureFinder.runningShare(b, segments) >= PROSE_OVER_DRAWING ? drawnBehind : drawings).add(b);
            }
        }
        for (PageGraphics.Area a : gfx.masked()) {
            drawnBehind.add(new Box(a.x(), a.top(), a.right(), a.bottom()));
        }
        strong.addAll(drawings);

        ImageDraw scanned = ocr ? fullPageImage(page, gfx.images()) : null;
        if (scanned != null) {
            rules.addAll(ScanRules.find(scanned));
        }
        List<Box> codes = CodeMarks.regions(rules, fills);
        if (!codes.isEmpty()) {
            rules.removeIf(r -> Regions.insideAny(Regions.of(r), codes, 1f));
            fills.removeIf(f -> Regions.insideAny(Regions.of(f), codes, 1f));
            strong.addAll(codes);
        }
        Polls.check();
        List<TableDetection.Found> tables = detectTables
                ? tableFinder.find(page, frame.textLeft(), frame.textRight(), segments, rules, fills, strong)
                : new ArrayList<>();
        tables.removeIf(t -> TableShaper.looksLikeList(t, TableShaper.assign(t, TableFinder.wordsInside(segments, t))));
        List<Line> nearTables = concat(concat(segments, furnitureLines), running);
        tables.replaceAll(t -> t.ruled() ? t
                : TableShaper.foldHeaderColumns(TableShaper.settledUnder(t, segments, nearTables), segments));
        if (detectTables) {
            addKeyValueTables(tables, segments, frame);
        }
        if (boxColumns) {
            tables.removeIf(PageAnalyzer::framedText);
        }
        List<Box> tableBoxes = tables.stream().map(TableFinder::boxOf).toList();
        List<Rule> freeRules = new ArrayList<>(rules.stream()
                .filter(r -> !Regions.insideAny(Regions.of(r), tableBoxes, 2f) && !bordersCell(r, tables)).toList());
        List<Fill> freeFills = new ArrayList<>(fills.stream().filter(f -> !Regions.insideAny(Regions.of(f), tableBoxes, 2f)).toList());
        List<Box> figures = new ArrayList<>();
        List<Box> backdrops = new ArrayList<>(FigureFinder.cluster(concat(shaped, drawnBehind), 1f));
        List<PageGraphics.VectorMark> marks = unused(art, usedMarks);
        Polls.check();
        List<Box> choiceFields = choiceFields(page.widgets(), tableBoxes);
        List<Box> framedChoices = new ArrayList<>();
        for (Box f : FigureFinder.figures(strong, freeFills, freeRules, segments, marks, page.width(), page.height())) {
            if (!Regions.overlapsMostly(f, tableBoxes) || cellArt(f, tableBoxes)) {
                boolean backdrop = Backdrops.isBackdrop(f, segments);
                Box field = backdrop ? null : framedChoice(f, choiceFields);
                if (field != null && !framedChoices.contains(field)) {
                    framedChoices.add(field);
                }
                (backdrop || field != null ? backdrops : figures).add(f);
            }
        }
        List<Box> wholeDrawings = new ArrayList<>();
        if (!drawings.isEmpty()) {
            figures.addAll(drawings);
            figures = new ArrayList<>(FigureFinder.cluster(figures, 1f));
            wholeDrawings.addAll(figures.stream().filter(f -> drawings.stream().anyMatch(d -> f.overlapArea(d) > 0)).toList());
            backdrops.removeIf(b -> Regions.insideAny(b, wholeDrawings, 2f));
            furnitureLines.removeIf(l -> Regions.insideAny(l.centre(), Regions.wordY(l), wholeDrawings, 0.5f));
        }
        List<RotatedText.Block> turned = RotatedText.blocks(page.rotated(), page.width(), page.height());
        figures = new ArrayList<>(FigureLabels.grow(figures, labels(segments, turned, tableBoxes), stats.bodySize));
        figures.addAll(Pictograms.find(segments, stats));
        if (ocr) {
            ImageDraw scan = fullPageImage(page, gfx.images());
            if (scan != null) {
                figures.addAll(ScanRegions.find(scan, segments, page.width(), page.height()));
            }
        }

        List<PageLayout.Item> blocks = new ArrayList<>(boxes.boxes());
        blocks.removeIf(b -> Regions.insideAny(new Box(b.x(), b.top(), b.right(), b.bottom()), wholeDrawings, 2f));
        choiceText(framedChoices, figures, segments, blocks);
        diagrams(figures, backdrops, gfx, segments, blocks, page.width());
        List<Box> pictured = figures;
        blocks.removeIf(b -> b instanceof PageLayout.TextBoxItem tb && boxes.boxes().contains(tb) && labels(tb)
                && Regions.insideAny(tb.box(), pictured, 2f));
        figures.addAll(Decorations.overCap(freeFills, freeRules, concat(figures, backdrops), tableBoxes, tinted, segments,
                turned.stream().map(RotatedText.Block::onPage).toList()));
        List<Box> drawn = concat(figures, backdrops);
        addImages(page, gfx.images(), drawn, ocr, segments, blocks);
        for (Box f : figures) {
            blocks.add(new PageLayout.FigureItem(f, false));
        }
        for (Box b : backdrops) {
            blocks.add(new PageLayout.FigureItem(b, true));
        }
        PageGraphics.VectorMark paper = paintedPaper(page, art);
        if (paper != null) {
            papers.addFirst(paper);
        }
        for (PageGraphics.VectorMark p : papers) {
            Box on = new Box(Math.max(0, p.x()), Math.max(0, p.top()), Math.min(page.width(), p.right()),
                    Math.min(page.height(), p.bottom()));
            blocks.add(new PageLayout.FigureItem(on, true, true, gfx.order(p)));
        }
        Polls.check();
        List<Line> flow = claimWords(segments, tables, figures, blocks);
        Notes notes = footnotes(flow, freeRules, frame, page);
        List<Line> sideNotes = new ArrayList<>();
        List<PageLayout.Band> bands = bands(page, flow, blocks, frame, ocr, sideNotes);

        Polls.check();
        List<PageGraphics.VectorMark> dots = marks.stream().filter(PageGraphics.VectorMark::round).toList();
        List<PageLayout.Decoration> decorations =
                new ArrayList<>(Decorations.leftovers(withoutCellShading(freeFills, tables), freeRules, dots, drawn, tableBoxes,
                        tinted, gfx::order));
        for (TextBoxFinder.Container c : containers) {
            if (!boxes.claimed().contains(c) && (c.line() >= 0 || c.fill() >= 0) && !Regions.insideAny(c.box(), wholeDrawings, 2f)) {
                decorations.add(new PageLayout.Decoration(c.box(), c.fill(), c.line(), c.lineWidth(), c.rounded(), false,
                        gfx.order(c.mark())));
            }
        }
        for (PageGraphics.VectorMark m : marks) {
            Box b = new Box(m.x(), m.top(), m.right(), m.bottom());
            if (badge(m, segments) && !Regions.insideAny(b, drawn, 1f) && !Regions.insideAny(b, tableBoxes, 2f)) {
                decorations.add(new PageLayout.Decoration(b, m.rgb(), -1, 0, m.curved(), false, gfx.order(m)));
            }
        }
        unfillHolders(bands, boxes, decorations, gfx);
        List<PageLayout.TextBoxItem> furniture = placed.rows(concat(furnitureLines, sideNotes), page.width());
        for (RotatedText.Block b : turned) {
            if (!Regions.insideAny(b.onPage().centreX(), b.onPage().centreY(), figures, 0.5f)) {
                furniture.add(placed.turned(b, page.width(), page.height()));
            }
        }
        groundTextBoxes(bands, furniture, decorations, gfx);
        return new PageLayout(page, bands, ocr, decorations, notes.notes(), notes.continuation(), furniture,
                veiled.veils(), textPaint, formulas.consumed());
    }

    private PageLayout formPage(PageData page, boolean ocr, List<Line> lines, List<Rule> rules, List<Fill> fills,
            Set<Object> textPaint, boolean panelGrid, boolean poster, Set<Object> formulaBars) {
        PageGraphics gfx = page.graphics();
        List<Box> codes = concat(CodeMarks.regions(rules, fills), CodeMarks.strips(rules, fills));
        rules.removeIf(r -> Regions.insideAny(Regions.of(r), codes, 1f));
        fills.removeIf(f -> Regions.insideAny(Regions.of(f), codes, 1f));
        List<PageLayout.TextBoxItem> boxes = new ArrayList<>();
        Polls.check();
        List<Line> pieces = FormPage.pieces(lines, rules, fills, tabLeaders);
        for (List<Line> block : FormPage.blocks(pieces, rules)) {
            boxes.add(placed.form(block, FormPage.room(block, pieces, rules, page.width()), page.width()));
        }
        for (RotatedText.Block b : RotatedText.blocks(page.rotated(), page.width(), page.height())) {
            boxes.add(placed.turned(b, page.width(), page.height()));
        }
        List<PageLayout.Item> pictures = new ArrayList<>();
        if (poster) {
            pictures.add(new PageLayout.FloatItem(
                    new PageLayout.FigureItem(new Box(0, 0, page.width(), page.height()), true), 0f, true));
        }
        for (ImageDraw img : poster ? List.<ImageDraw>of() : gfx.images()) {
            if (img.clipRight() - img.clipX() >= 3 && img.clipBottom() - img.clipTop() >= 3) {
                pictures.add(new PageLayout.FloatItem(new PageLayout.ImageItem(img, true), 0f, true));
            }
        }
        List<Box> drawn = new ArrayList<>(poster ? List.of() : codes);
        for (PageGraphics.VectorMark m : poster ? List.<PageGraphics.VectorMark>of() : gfx.marks()) {
            Box b = new Box(Math.max(0, m.x()), Math.max(0, m.top()), Math.min(page.width(), m.right()),
                    Math.min(page.height(), m.bottom()));
            if (b.width() > 0.5f && b.height() > 0.5f) {
                drawn.add(b.grow(STROKE_MARGIN));
            }
        }
        if (panelGrid) {
            for (PageGraphics.Area a : gfx.masked()) {
                drawn.add(new Box(a.x(), a.top(), a.right(), a.bottom()));
            }
        }
        for (Box b : panelGrid ? FigureFinder.cluster(drawn, 1f) : drawn) {
            pictures.add(new PageLayout.FloatItem(new PageLayout.FigureItem(b, true), 0f, true));
        }
        List<PageLayout.Band> bands = pictures.isEmpty()
                ? List.of()
                : List.of(new PageLayout.Band(0, page.height(), List.of(new PageLayout.Column(0, page.width(), pictures))));
        return new PageLayout(page, bands, ocr, poster ? List.of() : FormPage.shapes(rules, fills, gfx), List.of(),
                List.of(), boxes, List.of(), textPaint, formulaBars);
    }

    private static List<Box> choiceFields(List<PageData.Widget> widgets, List<Box> tableBoxes) {
        List<Box> out = new ArrayList<>();
        for (PageData.Widget w : widgets) {
            Box field = new Box(w.x(), w.top(), w.right(), w.bottom());
            if ((w.choice() || w.note()) && field.area() > 0 && Float.isFinite(field.area()) && !Regions.overlapsMostly(field, tableBoxes)) {
                out.add(field);
                if (out.size() > MAX_CHOICE_FIELDS) {
                    return List.of();
                }
            }
        }
        return out;
    }

    private static List<PageGraphics.VectorMark> outsideNotes(List<PageGraphics.VectorMark> marks,
            List<PageData.Widget> widgets) {
        List<Box> notes = new ArrayList<>();
        for (PageData.Widget w : widgets) {
            if (w.note()) {
                notes.add(new Box(w.x(), w.top(), w.right(), w.bottom()));
            }
        }
        if (notes.isEmpty()) {
            return marks;
        }
        List<PageGraphics.VectorMark> out = new ArrayList<>();
        for (PageGraphics.VectorMark m : marks) {
            if (!Regions.insideAny(new Box(m.x(), m.top(), m.right(), m.bottom()), notes, FIELD_FRAME)) {
                out.add(m);
            }
        }
        return out;
    }

    private static Box framedChoice(Box figure, List<Box> fields) {
        for (Box field : fields) {
            if (Regions.insideAny(figure, List.of(field), FIELD_FRAME) && field.area() >= 0.5f * figure.area()) {
                return field;
            }
        }
        return null;
    }

    private void choiceText(List<Box> fields, List<Box> figures, List<Line> segments, List<PageLayout.Item> blocks) {
        for (Box field : fields) {
            if (Regions.insideAny(field, figures, 0.5f)) {
                continue;
            }
            List<Box> inside = List.of(field);
            List<Line> options = new ArrayList<>();
            for (ListIterator<Line> it = segments.listIterator(); it.hasNext(); ) {
                Line seg = it.next();
                float cy = Regions.wordY(seg);
                if (cy < field.top() || cy > field.bottom()) {
                    continue;
                }
                List<Word> in = new ArrayList<>();
                List<Word> out = new ArrayList<>();
                for (Word w : seg.words) {
                    (Regions.insideAny(Regions.wordX(w), cy, inside, 0f) ? in : out).add(w);
                }
                if (in.isEmpty()) {
                    continue;
                }
                options.add(out.isEmpty() ? seg : LineGroups.fromWords(in));
                if (out.isEmpty()) {
                    it.remove();
                } else {
                    it.set(LineGroups.fromWords(out));
                }
            }
            if (!options.isEmpty()) {
                options.sort(Comparator.comparingDouble((Line l) -> l.baseline));
                blocks.add(placed.framed(options, field));
            }
        }
    }

    private static final int MAX_CHOICE_FIELDS = 500;

    private static final float FIELD_FRAME = 3f;

    private static List<FigureLabels.Label> labels(List<Line> segments, List<RotatedText.Block> turned, List<Box> tables) {
        List<FigureLabels.Label> out = new ArrayList<>();
        for (Line l : segments) {
            if (!Regions.insideAny(l.centre(), Regions.wordY(l), tables, 0.5f)) {
                out.add(FigureLabels.of(l));
            }
        }
        for (RotatedText.Block b : turned) {
            out.add(new FigureLabels.Label(b.onPage(), b.size(), b.text()));
        }
        return out;
    }

    private static boolean outlinesALine(PageGraphics.VectorMark m, List<Line> segments) {
        if (!m.boxy() || m.filled() || !m.stroked()) {
            return false;
        }
        float from = Float.MAX_VALUE;
        float to = -Float.MAX_VALUE;
        int figures = 0;
        for (Line l : segments) {
            if (l.x >= m.x() - 1 && l.right <= m.right() + 1 && l.top >= m.top() - 2 && l.bottom <= m.bottom() + 2) {
                from = Math.min(from, l.x);
                to = Math.max(to, l.right);
                for (Word w : l.words) {
                    figures += AMOUNT.matcher(w.text).matches() ? 1 : 0;
                }
            }
        }
        return figures >= 2 && to - from >= m.width() * OUTLINED_SHARE;
    }

    private static List<PageGraphics.VectorMark> unused(List<PageGraphics.VectorMark> marks, Set<Object> used) {
        List<PageGraphics.VectorMark> out = new ArrayList<>(marks);
        out.removeIf(used::contains);
        return out;
    }

    private static ImageDraw fullPageImage(PageData page, List<ImageDraw> images) {
        for (ImageDraw img : images) {
            Box b = new Box(img.clipX(), img.clipTop(), img.clipRight(), img.clipBottom());
            if (b.area() > page.width() * page.height() * 0.6f) {
                return img;
            }
        }
        return null;
    }

    private static boolean cellArt(Box f, List<Box> tableBoxes) {
        for (Box t : tableBoxes) {
            if (f.overlapArea(t) >= 0.5f * f.area()) {
                return f.width() < CELL_ART * t.width();
            }
        }
        return false;
    }

    private static final float CELL_ART = 0.4f;

    private static final float BORDER_OVERSHOOT = 6f;

    private static boolean bordersCell(Rule r, List<TableDetection.Found> tables) {
        if (!r.horizontal()) {
            return false;
        }
        for (TableDetection.Found t : tables) {
            float overshoot = Math.max(BORDER_OVERSHOOT, 0.05f * (t.right() - t.left()));
            if (r.start() < t.left() - overshoot || r.end() > t.right() + overshoot) {
                continue;
            }
            for (TableDetection.FoundCell c : t.cells()) {
                float mid = (c.left() + c.right()) / 2f;
                boolean edge = c.borderTop() && Math.abs(r.pos() - c.top()) < Table.BORDER_REACH
                        || c.borderBottom() && Math.abs(r.pos() - c.bottom()) < Table.BORDER_REACH;
                if (edge && r.start() <= mid && r.end() >= mid) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void addKeyValueTables(List<TableDetection.Found> tables, List<Line> segments, PageFrame frame) {
        for (TableDetection.Found kv : KeyValueTables.find(segments, frame.textLeft(), frame.textRight())) {
            Box box = TableFinder.boxOf(kv);
            if (tables.stream().anyMatch(t -> t.ruled() && Regions.overlapsMostly(TableFinder.boxOf(t), List.of(box)))) {
                continue;
            }
            tables.removeIf(t -> intersects(TableFinder.boxOf(t), box));
            tables.add(kv);
        }
    }

    private static boolean intersects(Box a, Box b) {
        return a.x() < b.right() && b.x() < a.right() && a.top() < b.bottom() && b.top() < a.bottom();
    }

    private static void addImages(PageData page, List<ImageDraw> images, List<Box> figures, boolean ocr,
            List<Line> segments, List<PageLayout.Item> blocks) {
        for (ImageDraw img : images) {
            Box b = new Box(img.clipX(), img.clipTop(), img.clipRight(), img.clipBottom());
            if (b.width() < 3 || b.height() < 3 || Regions.insideAny(b, figures, 2f)) {
                continue;
            }
            boolean fullPage = b.area() > page.width() * page.height() * 0.6f;
            if (fullPage && ocr) {
                continue;
            }
            boolean behind = fullPage ? !segments.isEmpty() : Backdrops.isBackdrop(b, segments);
            blocks.add(new PageLayout.ImageItem(img, behind));
        }
    }

    private List<Line> claimWords(
            List<Line> segments, List<TableDetection.Found> tables, List<Box> figures, List<PageLayout.Item> blocks) {
        List<Line> flow = new ArrayList<>();
        Map<TableDetection.Found, List<Word>> tableWords = new IdentityHashMap<>();
        for (TableDetection.Found t : tables) {
            tableWords.put(t, new ArrayList<>());
        }
        for (Line seg : segments) {
            List<Word> keep = new ArrayList<>();
            Map<Box, Integer> insideByFigure = new IdentityHashMap<>();
            int total = 0;
            for (Word w : seg.words) {
                total += w.text.length();
            }
            for (Word w : seg.words) {
                float cx = Regions.wordX(w);
                float cy = Regions.wordY(seg);
                TableDetection.Found owner = tables.stream().filter(t -> TableFinder.contains(t, cx, cy)).findFirst().orElse(null);
                if (owner != null) {
                    tableWords.get(owner).add(w);
                } else if (!figureClaims(seg, cx, cy, figures, insideByFigure, total)) {
                    keep.add(w);
                }
            }
            if (keep.size() == seg.words.size()) {
                flow.add(seg);
            } else if (!keep.isEmpty()) {
                flow.add(LineGroups.fromWords(keep));
            }
        }
        for (TableDetection.Found t : tables) {
            blocks.add(tableFinder.item(t, tableWords.get(t)));
        }
        return flow;
    }

    // A figure claims a word only when most of its line is inside the figure and the line does not run on past both.
    private static boolean figureClaims(Line seg, float cx, float cy, List<Box> figures,
            Map<Box, Integer> insideByFigure, int total) {
        for (Box fig : figures) {
            if (!Regions.insideAny(cx, cy, List.of(fig), 0.5f)) {
                continue;
            }
            if (seg.x < fig.x() - 0.5f && seg.right > fig.right() + 0.5f) {
                continue;
            }
            int inside = insideByFigure.computeIfAbsent(fig, f -> {
                int n = 0;
                for (Word w : seg.words) {
                    if (Regions.insideAny(Regions.wordX(w), Regions.wordY(seg), List.of(f), 0.5f)) {
                        n += w.text.length();
                    }
                }
                return n;
            });
            if (total > 0 && inside * 2 > total) {
                return true;
            }
        }
        return false;
    }

    private Notes footnotes(List<Line> flow, List<Rule> rules, PageFrame frame, PageData page) {
        List<PageLayout.Note> notes = new ArrayList<>();
        Footnotes.Found fn = Footnotes.detect(flow, rules, frame.textLeft(), frame.textRight(), page.height(), stats.bodySize);
        if (fn == null) {
            return new Notes(notes, List.of());
        }
        List<ParaDraft> continuation = List.of();
        if (!fn.continuation().isEmpty()) {
            continuation = paragraphs.build(LineGroups.joinRows(new ArrayList<>(fn.continuation())), frame.textLeft(), frame.textRight());
        }
        for (Footnotes.Note n : fn.notes()) {
            int id = ++noteCounter;
            for (Glyph g : n.reference()) {
                g.footnote = id;
            }
            notes.add(new PageLayout.Note(id, n.marker(),
                    paragraphs.build(LineGroups.joinRows(new ArrayList<>(n.lines())), frame.textLeft(), frame.textRight())));
        }
        return new Notes(notes, continuation);
    }

    private static final int MIN_PANEL_PAIRS = 2;

    private static final int POSTER_GRID = 24;

    private static final float POSTER_COVER = 0.6f;

    private static final float BACKGROUND_SHARE = 0.5f;

    private boolean tableBesidePanels(PageData page, List<Glyph> glyphs, List<float[]> panels) {
        for (Box t : ruledTables(page, glyphs)) {
            boolean inside = false;
            for (float[] p : panels) {
                inside |= t.top() < p[1] && t.bottom() > p[0];
            }
            if (!inside) {
                return true;
            }
        }
        return false;
    }

    private List<Box> ruledTables(PageData page, List<Glyph> glyphs) {
        if (!detectTables) {
            return List.of();
        }
        PageFrame frame = stats.frame(page.width(), page.height());
        List<Line> lines = new ArrayList<>(LineBuilder.build(glyphs));
        return tableFinder.find(page, frame.textLeft(), frame.textRight(), lines, new ArrayList<>(page.graphics().rules()),
                new ArrayList<>(page.graphics().fills()), new ArrayList<>()).stream()
                .filter(TableDetection.Found::ruled).map(TableFinder::boxOf).toList();
    }

    static boolean poster(PageData page) {
        float w = page.width();
        float h = page.height();
        float[] xs = new float[POSTER_GRID];
        float[] ys = new float[POSTER_GRID];
        for (int i = 0; i < POSTER_GRID; i++) {
            xs[i] = (i + 0.5f) * w / POSTER_GRID;
            ys[i] = (i + 0.5f) * h / POSTER_GRID;
        }
        int[][] corners = new int[POSTER_GRID + 1][POSTER_GRID + 1];
        float background = BACKGROUND_SHARE * w * h;
        for (ImageDraw img : page.graphics().images()) {
            cover(corners, xs, ys, background, new Box(img.clipX(), img.clipTop(), img.clipRight(), img.clipBottom()));
        }
        for (PageGraphics.VectorMark m : page.graphics().marks()) {
            cover(corners, xs, ys, background, new Box(m.x(), m.top(), m.right(), m.bottom()));
        }
        int covered = 0;
        for (int i = 0; i < POSTER_GRID; i++) {
            for (int j = 0; j < POSTER_GRID; j++) {
                if (i > 0) {
                    corners[i][j] += corners[i - 1][j];
                }
                if (j > 0) {
                    corners[i][j] += corners[i][j - 1];
                }
                if (i > 0 && j > 0) {
                    corners[i][j] -= corners[i - 1][j - 1];
                }
                if (corners[i][j] > 0) {
                    covered++;
                }
            }
        }
        return covered >= POSTER_COVER * POSTER_GRID * POSTER_GRID;
    }

    private static void cover(int[][] corners, float[] xs, float[] ys, float background, Box b) {
        if (b.area() >= background) {
            return;
        }
        int[] across = within(xs, b.x(), b.right());
        int[] down = within(ys, b.top(), b.bottom());
        if (across == null || down == null) {
            return;
        }
        corners[across[0]][down[0]]++;
        corners[across[1]][down[0]]--;
        corners[across[0]][down[1]]--;
        corners[across[1]][down[1]]++;
    }

    private static int[] within(float[] centres, float lo, float hi) {
        int first = -1;
        int last = -1;
        for (int i = 0; i < centres.length; i++) {
            if (centres[i] >= lo && centres[i] <= hi) {
                first = first < 0 ? i : first;
                last = i;
            }
        }
        return first < 0 ? null : new int[] {first, last + 1};
    }

    private static boolean framedText(TableDetection.Found t) {
        if (t.ruled()) {
            return false;
        }
        Integer background = t.cells().isEmpty() ? null : t.cells().getFirst().fill();
        boolean top = false;
        boolean bottom = false;
        boolean left = false;
        boolean right = false;
        for (TableDetection.FoundCell c : t.cells()) {
            boolean innerRight = c.borderRight() && c.col() + c.colSpan() < t.cols();
            boolean innerBottom = c.borderBottom() && c.row() + c.rowSpan() < t.rows();
            if (!Objects.equals(c.fill(), background) || innerRight || innerBottom) {
                return false;
            }
            top |= c.borderTop() && c.row() == 0;
            bottom |= c.borderBottom();
            left |= c.borderLeft() && c.col() == 0;
            right |= c.borderRight();
        }
        int sides = (top ? 1 : 0) + (bottom ? 1 : 0) + (left ? 1 : 0) + (right ? 1 : 0);
        return sides > 0 && sides < 4;
    }

    private static <T> List<T> concat(List<T> a, List<T> b) {
        List<T> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }

    private List<PageLayout.Band> bands(
            PageData page, List<Line> flow, List<PageLayout.Item> blocks, PageFrame frame, boolean ocr,
            List<Line> sideNotes) {
        List<ColumnFinder.Item> items = new ArrayList<>();
        for (Line l : flow) {
            items.add(new ColumnFinder.Item(l.x, l.top, l.right, l.bottom, l.baseline, true, l.chars));
        }
        for (PageLayout.Item b : blocks) {
            if (!b.behindText() && !PictureArranger.isMark(b)) {
                boolean picture = b instanceof PageLayout.FigureItem || b instanceof PageLayout.ImageItem
                        || b instanceof PageLayout.PictureRow;
                items.add(new ColumnFinder.Item(b.x(), b.top(), b.right(), b.bottom(), b.bottom(), false, 0, picture));
            }
        }
        List<Rule> edges = boxColumns ? page.graphics().rules() : List.of();
        List<ColumnFinder.Band> found =
                ColumnFinder.find(items, edges, frame.textLeft(), frame.textRight(), page.height(), stats.bodySize);
        boolean pinPictures = ocr || PictureArranger.pictureDominated(blocks, page);
        List<PageLayout.Band> bands = new ArrayList<>();
        for (ColumnFinder.Band band : found) {
            boolean last = band == found.getLast();
            List<List<Line>> colLines = new ArrayList<>();
            List<List<PageLayout.Item>> colBlocks = new ArrayList<>();
            for (int i = 0; i < band.columns().size(); i++) {
                colLines.add(new ArrayList<>());
                colBlocks.add(new ArrayList<>());
            }
            for (Line l : flow) {
                if (inBand(band, l.baseline, last)) {
                    colLines.get(band.columnAt(l.centre())).add(l);
                }
            }
            for (PageLayout.Item b : blocks) {
                if (inBand(band, (b.top() + b.bottom()) / 2f, last)) {
                    colBlocks.get(band.columnAt((b.x() + b.right()) / 2f)).add(b);
                }
            }
            SideNotes.Result margin = band.columns().size() == 1 ? SideNotes.extract(colLines.getFirst()) : SideNotes.Result.NONE;
            sideNotes.addAll(margin.notes());
            List<PageLayout.Column> columns = new ArrayList<>();
            for (int i = 0; i < band.columns().size(); i++) {
                columns.add(column(band.columns().get(i), colLines.get(i), colBlocks.get(i), pinPictures, margin.textLeft(),
                        new Box(0, 0, page.width(), page.height())));
            }
            bands.add(new PageLayout.Band(band.top(), band.bottom(), columns));
        }
        return bands;
    }

    private static final float STROKE_MARGIN = 1f;
    private static final float MOSTLY_TABLE = 0.6f;

    // A fill a table cell already carries as its shading would be drawn twice; padding puts it outside a table cut to its text.
    static List<Fill> withoutCellShading(List<Fill> fills, List<TableDetection.Found> tables) {
        List<Fill> out = new ArrayList<>(fills.size());
        for (Fill f : fills) {
            boolean shading = false;
            Box area = Regions.of(f);
            for (TableDetection.Found t : tables) {
                if (TableFinder.boxOf(t).overlapArea(area) < MOSTLY_TABLE * area.area()) {
                    continue;
                }
                for (TableDetection.FoundCell c : t.cells()) {
                    float cx = (c.left() + c.right()) / 2f;
                    float cy = (c.top() + c.bottom()) / 2f;
                    shading |= c.fill() != null && c.fill() == f.rgb() && cx >= f.x() && cx <= f.right() && cy >= f.top()
                            && cy <= f.bottom();
                }
            }
            if (!shading) {
                out.add(f);
            }
        }
        return out;
    }

    static List<Glyph> foldDropCaps(List<Glyph> glyphs, List<PageData.Link> links) {
        List<Glyph> folded = DropCaps.fold(glyphs);
        if (folded == glyphs || links.isEmpty()) {
            return folded;
        }
        List<Glyph> caps = new ArrayList<>();
        List<Glyph> moved = new ArrayList<>();
        for (int i = 0; i < glyphs.size(); i++) {
            if (folded.get(i) != glyphs.get(i)) {
                caps.add(glyphs.get(i));
                moved.add(folded.get(i));
            }
        }
        LinkMarker.mark(caps, links);
        for (int i = 0; i < caps.size(); i++) {
            moved.get(i).link = caps.get(i).link;
        }
        return folded;
    }

    // A filled box with words on it that nothing else claimed (an inline badge) stays as a shape behind its text.
    private static boolean badge(PageGraphics.VectorMark m, List<Line> segments) {
        if (!m.filled() || m.shading() || !m.boxy() || m.sparse() || m.width() > 200f || m.bottom() - m.top() > 40f) {
            return false;
        }
        for (Line l : segments) {
            float cy = l.baseline - 0.3f * l.size;
            if (cy >= m.top() && cy <= m.bottom() && l.x < m.right() && l.right > m.x()) {
                return true;
            }
        }
        return false;
    }

    private void diagrams(List<Box> figures, List<Box> backdrops, PageGraphics gfx, List<Line> segments,
            List<PageLayout.Item> blocks, float pageWidth) {
        for (Iterator<Box> it = figures.iterator(); it.hasNext(); ) {
            Box f = it.next();
            List<BoxDiagrams.Label> labels = BoxDiagrams.text(f, gfx.fills(), segments);
            if (labels.isEmpty()) {
                continue;
            }
            it.remove();
            backdrops.add(f.grow(STROKE_MARGIN));
            for (BoxDiagrams.Label label : labels) {
                PageLayout.TextBoxItem tb = label.frame() == null
                        ? placed.box(label.lines(), pageWidth)
                        : placed.framed(label.lines(), label.frame());
                blocks.add(tb);
                segments.removeAll(label.lines());
            }
        }
    }

    private static void unfillHolders(List<PageLayout.Band> bands, TextBoxFinder.Result found,
            List<PageLayout.Decoration> decorations, PageGraphics gfx) {
        List<Box> inner = new ArrayList<>(decorations.stream().map(PageLayout.Decoration::box).toList());
        for (PageLayout.Band band : bands) {
            for (PageLayout.Column c : band.columns()) {
                for (PageLayout.Item it : c.items()) {
                    if (!(it instanceof PageLayout.TextBoxItem) && !(it instanceof PageLayout.ParaItem)
                            && !(it instanceof PageLayout.TableItem)) {
                        inner.add(new Box(it.x(), it.top(), it.right(), it.bottom()));
                    }
                }
            }
        }
        Set<PageLayout.Item> laidOut = Collections.newSetFromMap(new IdentityHashMap<>());
        for (PageLayout.Band band : bands) {
            for (PageLayout.Column c : band.columns()) {
                laidOut.addAll(c.items());
            }
        }
        Map<PageLayout.Item, PageLayout.Item> swap = new IdentityHashMap<>();
        for (int i = 0; i < found.boxes().size(); i++) {
            PageLayout.TextBoxItem tb = found.boxes().get(i);
            if (tb.fillRgb() < 0 && tb.lineRgb() < 0 || tb.turn() != null || !laidOut.contains(tb)) {
                continue;
            }
            List<Box> holder = List.of(tb.box());
            if (!tb.rounded() && inner.stream().noneMatch(b -> b.area() < 0.9f * tb.box().area() && Regions.insideAny(b, holder, 1f))) {
                continue;
            }
            decorations.add(new PageLayout.Decoration(tb.box(), tb.fillRgb(), tb.lineRgb(), tb.lineWidth(), tb.rounded(), false,
                    paintOrder(found.claimed().get(i), gfx)));
            swap.put(tb, new PageLayout.TextBoxItem(tb.box(), -1, tb.textLeft(), tb.textRight(), tb.paras(), tb.gap(), -1, 0,
                    false, tb.overlay()));
        }
        if (!swap.isEmpty()) {
            for (PageLayout.Band band : bands) {
                for (PageLayout.Column c : band.columns()) {
                    c.items().replaceAll(it -> swap.getOrDefault(it, it));
                }
            }
        }
    }

    private static void groundTextBoxes(List<PageLayout.Band> bands, List<PageLayout.TextBoxItem> furniture,
            List<PageLayout.Decoration> decorations, PageGraphics gfx) {
        List<Box> painted = new ArrayList<>();
        for (PageLayout.Decoration d : decorations) {
            if (d.rgb() >= 0) {
                painted.add(d.box());
            }
        }
        for (PageLayout.Band band : bands) {
            for (PageLayout.Column c : band.columns()) {
                for (PageLayout.Item it : c.items()) {
                    if (it instanceof PageLayout.FigureItem || it instanceof PageLayout.ImageItem || it instanceof PageLayout.PictureRow
                            || it instanceof PageLayout.FloatItem) {
                        painted.add(new Box(it.x(), it.top(), it.right(), it.bottom()));
                    }
                }
            }
        }
        if (painted.isEmpty()) {
            return;
        }
        for (PageLayout.Band band : bands) {
            for (PageLayout.Column c : band.columns()) {
                c.items().replaceAll(it -> it instanceof PageLayout.TextBoxItem tb && tb.fillRgb() < 0 ? grounded(tb, painted, gfx) : it);
            }
        }
        furniture.replaceAll(tb -> tb.fillRgb() < 0 ? grounded(tb, painted, gfx) : tb);
    }

    private static PageLayout.TextBoxItem grounded(PageLayout.TextBoxItem tb, List<Box> painted, PageGraphics gfx) {
        Box on = tb.turn() == null ? tb.box() : tb.turn().onPage();
        if (paintedShare(on, painted) < MOSTLY) {
            return tb;
        }
        LabelGround.Ground g = LabelGround.ground(on, gfx);
        return tb.withGround(g != null && g.paint() != null ? g.rgb() : readsOn(tb));
    }

    private static final float MOSTLY = 0.5f;

    private static float paintedShare(Box b, List<Box> painted) {
        int over = 0;
        for (int i = 0; i < 5; i++) {
            for (int j = 0; j < 5; j++) {
                float x = b.x() + b.width() * (i + 0.5f) / 5;
                float y = b.top() + b.height() * (j + 0.5f) / 5;
                over += Regions.insideAny(x, y, painted, 0f) ? 1 : 0;
            }
        }
        return over / 25f;
    }

    private static int readsOn(PageLayout.TextBoxItem tb) {
        double sum = 0;
        int chars = 0;
        for (ParaDraft d : tb.paras()) {
            for (Line l : d.lines) {
                int rgb = Math.max(0, l.rgb);
                sum += l.chars * (0.299 * ((rgb >> 16) & 0xFF) + 0.587 * ((rgb >> 8) & 0xFF) + 0.114 * (rgb & 0xFF)) / 255;
                chars += l.chars;
            }
        }
        return chars > 0 && sum / chars > 0.6 ? 0x000000 : 0xFFFFFF;
    }

    private static int paintOrder(TextBoxFinder.Container c, PageGraphics gfx) {
        if (c.mark() != null) {
            return gfx.order(c.mark());
        }
        for (Fill f : gfx.fills()) {
            if (Regions.of(f).equals(c.box())) {
                return gfx.order(f);
            }
        }
        return Integer.MAX_VALUE;
    }

    private static PageGraphics.VectorMark paintedPaper(PageData page, List<PageGraphics.VectorMark> marks) {
        for (PageGraphics.VectorMark m : marks) {
            if (m.shading() && m.width() >= page.width() * 0.9f && m.height() >= page.height() * 0.9f) {
                return m;
            }
        }
        return null;
    }

    private static boolean panel(PageGraphics.VectorMark m, PageData page, List<Line> segments) {
        if (!m.shading() || !m.filled() || m.curved() || m.diagonal() || m.segments() > PANEL_SEGMENTS
                || m.width() < PANEL_WIDTH * page.width() || m.height() < PANEL_HEIGHT * page.height()
                || m.width() >= 0.9f * page.width() && m.height() >= 0.9f * page.height()) {
            return false;
        }
        Box b = new Box(m.x(), m.top(), m.right(), m.bottom());
        return segments.stream().anyMatch(l -> b.contains(l.centre(), Regions.wordY(l)));
    }

    private static final int PANEL_SEGMENTS = 5;
    private static final float PANEL_WIDTH = 0.4f;
    private static final float PANEL_HEIGHT = 0.1f;

    private static boolean labels(PageLayout.TextBoxItem tb) {
        int chars = 0;
        for (ParaDraft p : tb.paras()) {
            for (Line l : p.lines) {
                chars += l.chars;
            }
        }
        return chars < LABEL_CHARS;
    }

    private static final int LABEL_CHARS = 120;

    private static boolean labelsOnly(Box box, List<Line> segments) {
        int n = 0;
        for (Line l : segments) {
            if (box.contains(l.centre(), (l.top + l.bottom) / 2f) && (++n > 2 || l.right - l.x > box.width() / 2)) {
                return false;
            }
        }
        return true;
    }

    private static boolean outlinedText(PageGraphics gfx) {
        int letters = 0;
        for (PageGraphics.VectorMark m : gfx.marks()) {
            if (m.filled() && m.height() >= 3 && m.height() <= 40 && m.width() <= 60 && ++letters >= OUTLINED_LETTERS) {
                return true;
            }
        }
        return false;
    }

    private static boolean tinted(PageData page, PageGraphics gfx) {
        float most = 0.6f * page.width() * page.height();
        for (ImageDraw img : gfx.images()) {
            if ((img.right() - img.x()) * (img.bottom() - img.top()) >= most) {
                return true;
            }
        }
        for (Fill f : gfx.fills()) {
            if (!Decorations.isWhite(f.rgb()) && f.width() * f.height() >= most) {
                return true;
            }
        }
        return false;
    }

    private static boolean inBand(ColumnFinder.Band band, float y, boolean last) {
        return y >= band.top() && y < band.bottom() || last && y >= band.bottom();
    }

    private PageLayout.Column column(
            float[] c, List<Line> colLines, List<PageLayout.Item> colBlocks, boolean pinPictures, float marginEdge,
            Box sheet) {
        List<Line> lines = LineGroups.alignedTabs(LineGroups.joinRows(colLines));
        List<PageLayout.Item> colItems = new ArrayList<>();
        List<ParagraphBuilder.Obstacle> obstacles = new ArrayList<>();
        PictureArranger.arrange(colBlocks, lines, colItems, obstacles, pinPictures, marginEdge, sheet, c);
        List<ParaDraft> paras = paragraphs.build(lines, c[0], c[1], obstacles);
        Set<ParaDraft> beside = SideBySide.fragments(paras);
        for (ParaDraft p : paras) {
            colItems.add(beside.contains(p) ? placed.box(p.lines, sheet.right()) : new PageLayout.ParaItem(p));
        }
        colItems.sort(Comparator.comparingDouble(PageLayout.Item::top));
        return new PageLayout.Column(c[0], c[1], colItems);
    }
}
