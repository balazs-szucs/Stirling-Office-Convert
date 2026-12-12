package stirling.software.officeconvert.layout;

import static stirling.software.officeconvert.layout.LineTraits.EDGE;
import static stirling.software.officeconvert.layout.LineTraits.allBold;
import static stirling.software.officeconvert.layout.LineTraits.continuesLineNumbers;
import static stirling.software.officeconvert.layout.LineTraits.continuesNumbering;
import static stirling.software.officeconvert.layout.LineTraits.endsWithHyphen;
import static stirling.software.officeconvert.layout.LineTraits.isFillLine;
import static stirling.software.officeconvert.layout.LineTraits.noneBold;
import static stirling.software.officeconvert.layout.LineTraits.rtl;
import static stirling.software.officeconvert.layout.LineTraits.spaceWidth;
import static stirling.software.officeconvert.layout.LineTraits.startsListItem;

import java.util.ArrayList;
import java.util.List;

import stirling.software.officeconvert.extract.Glyph;

public final class ParagraphBuilder {

    public record Obstacle(Box box, float gapLeft, float gapRight) {}

    private final DocStats stats;
    private final ParagraphMeasure measure;

    public ParagraphBuilder(DocStats stats) {
        this.stats = stats;
        this.measure = new ParagraphMeasure(stats);
    }

    public List<ParaDraft> build(List<Line> lines, float colLeft, float colRight) {
        return build(lines, colLeft, colRight, List.of());
    }

    public List<ParaDraft> build(List<Line> lines, float colLeft, float colRight, List<Obstacle> obstacles) {
        return build(lines, colLeft, colRight, obstacles, 0);
    }

    public List<ParaDraft> build(List<Line> lines, float colLeft, float colRight, List<Obstacle> obstacles, float pitch) {
        List<ParaDraft> out = new ArrayList<>();
        if (lines.isEmpty()) {
            return out;
        }
        LineRoom room = new LineRoom(lines, colLeft, colRight, obstacles);
        boolean spaced = spaced(lines);
        ParaDraft para = null;
        for (Line line : lines) {
            line.narrowed = room.narrowed(line);
            boolean hard = para != null && isHardBreak(room, para, line, pitch, spaced);
            if (para == null || !hard && breaksBefore(room, para, line, pitch)) {
                para = new ParaDraft(colLeft, colRight);
                out.add(para);
            } else if (hard) {
                para.hardBreaks.set(para.lines.size());
            }
            para.lines.add(line);
        }
        for (ParaDraft p : out) {
            if (block(p)) {
                p.hardBreaks.clear();
            }
            measure.measure(room, p);
        }
        ParagraphMeasure.alignRtlStarts(room, out);
        return out;
    }

    private boolean breaksBefore(LineRoom room, ParaDraft para, Line cur, float ownPitch) {
        Line prev = para.last();
        float size = Math.max(prev.size, cur.size);

        float pitch = cur.baseline - prev.baseline;
        float expected = para.lines.size() >= 2 ? para.medianPitch() : ownPitch > 0 ? ownPitch : stats.pitchFor(prev.size);
        if (pitch > expected * 1.28f + 0.8f || pitch < prev.size * 0.5f) {
            return true;
        }
        if (changesLook(prev, cur, size) || startsListItem(cur) || isFillLine(cur) || isFillLine(prev)
                || continuesNumbering(para.lines.getFirst(), cur) || continuesLineNumbers(prev, cur)) {
            return true;
        }

        boolean hyphenated = endsWithHyphen(prev);
        boolean centred = !room.narrowed(prev) && !room.narrowed(cur) && room.centred(prev) && room.centred(cur);
        boolean rtl = rtl(prev) && rtl(cur);
        float prevRel = startRel(room, prev, rtl);
        float curRel = startRel(room, cur, rtl);
        float bodyRel = para.lines.size() >= 2 ? startRel(room, para.lines.get(1), rtl) : prevRel;

        if (para.lines.size() >= 2) {
            if (curRel > bodyRel + 0.6f * size && !centred) {
                return true;
            }
            if (curRel < bodyRel - EDGE && !centred) {
                return true;
            }
        } else if (curRel > prevRel + EDGE && !centred && !prev.hasTabs() && !startsListItem(prev)) {
            if (rtl) {
                if (prev.x - spaceWidth(prev) - cur.words.getLast().width() > room.left(prev) + EDGE) {
                    return true;
                }
            } else {
                float wrap = Math.max(room.wrap(prev), Math.min(prev.right, cur.right));
                if (prev.right + spaceWidth(prev) + cur.words.getFirst().width() < wrap - EDGE && !hyphenated) {
                    return true;
                }
            }
        }
        if (centred || hyphenated) {
            return false;
        }
        if (rtl(prev) && rtl(cur)) {
            return rtlBreak(room, prev, cur);
        }
        float right = room.narrowed(prev) ? room.wrap(prev) : Math.max(room.wrap(prev), Math.max(prev.right, cur.right));
        Word firstWord = cur.words.getFirst();
        if (LineTraits.ideographic(cur)) {
            return ParagraphMeasure.textRight(prev) + leadingUnit(firstWord) < right - EDGE;
        }
        float unit = LineTraits.unspaced(cur) ? BreakUnits.first(firstWord) : firstWord.width();
        if (prev.right + spaceWidth(prev) + unit < right - EDGE) {
            return true;
        }
        return prev.hasTabs() != cur.hasTabs() && prev.hasTabs();
    }

    private static boolean changesLook(Line prev, Line cur, float size) {
        if (Math.abs(cur.size - prev.size) > 0.12f * size) {
            return true;
        }
        boolean prevAllBold = allBold(prev);
        boolean curAllBold = allBold(cur);
        if (prevAllBold != curAllBold && (prevAllBold ? noneBold(cur) : noneBold(prev))) {
            return true;
        }
        return prev.font.mono() != cur.font.mono();
    }

    private static float leadingUnit(Word w) {
        int n = w.glyphs.size() > 1 && ParagraphMeasure.HANGING.indexOf(w.glyphs.get(1).text.charAt(0)) >= 0 ? 2 : 1;
        return w.glyphs.get(n - 1).right() - w.first().x;
    }

    private static float startRel(LineRoom room, Line l, boolean rtl) {
        return rtl ? room.right(l) - l.right : room.rel(l);
    }

    private static boolean rtlBreak(LineRoom room, Line prev, Line cur) {
        if (startsListItem(cur)) {
            return true;
        }
        return prev.x - spaceWidth(prev) - cur.words.getLast().width() > room.left(prev) + EDGE;
    }

    private boolean isHardBreak(LineRoom room, ParaDraft para, Line cur, float ownPitch, boolean spaced) {
        Line prev = para.last();
        float size = Math.max(prev.size, cur.size);
        float pitch = cur.baseline - prev.baseline;
        float expected = para.lines.size() >= 2 ? para.medianPitch() : ownPitch > 0 ? ownPitch : stats.pitchFor(prev.size);
        if (pitch < prev.size * 0.5f || pitch > expected * 1.28f + 0.8f || room.narrowed(prev)
                || changesLook(prev, cur, size) || startsListItem(cur) || isFillLine(prev) || isFillLine(cur)
                || continuesNumbering(para.lines.getFirst(), cur) || continuesLineNumbers(prev, cur)
                || endsWithHyphen(prev) || LineTraits.ideographic(cur) || LineTraits.unspaced(prev)
                || LineTraits.unspaced(cur)) {
            return false;
        }
        boolean centred = room.centred(prev) && room.centred(cur);
        boolean rtl = rtl(prev) && rtl(cur);
        float prevRel = startRel(room, prev, rtl);
        float curRel = startRel(room, cur, rtl);
        boolean aligned = Math.abs(curRel - prevRel) <= EDGE
                || para.lines.size() >= 2 && Math.abs(curRel - startRel(room, para.lines.get(1), rtl)) <= EDGE
                || startsListItem(prev) && curRel > prevRel;
        if (!centred && (!aligned || !spaced)) {
            return false;
        }
        Word firstWord = cur.words.getFirst();
        float unit = LineTraits.ideographic(cur) ? leadingUnit(firstWord) : firstWord.width();
        float right = room.narrowed(prev) ? room.wrap(prev) : Math.max(room.right(prev), Math.max(prev.right, cur.right));
        boolean shortPrev = prev.right + spaceWidth(prev) + unit < right - EDGE;
        return centred ? shortPrev : shortPrev && prev.right < room.wrap(prev) - EDGE;
    }

    // Paragraphs in this passage are parted by a pitch wider than the line pitch, so a
    // short line at the ordinary pitch is a forced break inside one paragraph, not the
    // end of one: gapless passages keep the old reading, where it ends a paragraph.
    private boolean spaced(List<Line> lines) {
        for (int i = 1; i < lines.size(); i++) {
            Line a = lines.get(i - 1);
            Line b = lines.get(i);
            float size = Math.max(a.size, b.size);
            float pitch = b.baseline - a.baseline;
            if (Math.abs(b.size - a.size) <= 0.12f * size && pitch > stats.pitchFor(a.size) * 1.28f + 0.8f
                    && pitch < a.size * 3.2f) {
                return true;
            }
        }
        return false;
    }

    private static boolean block(ParaDraft p) {
        List<Line> lines = p.lines;
        if (p.hardBreaks.isEmpty() || lines.size() < 3) {
            return false;
        }
        for (int i = 1; i < lines.size(); i++) {
            Line a = lines.get(i - 1);
            Line b = lines.get(i);
            if (i + 1 < lines.size() ? !sameBlock(a, b) : Math.abs(a.x - b.x) > EDGE) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameBlock(Line a, Line b) {
        return Math.abs(a.x - b.x) <= EDGE && Math.abs(a.right - b.right) <= EDGE;
    }
}
