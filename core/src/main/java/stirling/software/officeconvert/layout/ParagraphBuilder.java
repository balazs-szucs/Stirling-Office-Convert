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
        float hangDelta = hangingDelta(room, lines, pitch);
        ParaDraft para = null;
        for (Line line : lines) {
            line.narrowed = room.narrowed(line);
            if (para == null || breaksBefore(room, para, line, pitch, hangDelta)) {
                para = new ParaDraft(colLeft, colRight);
                out.add(para);
            } else if (isHardBreak(room, para.last(), line)) {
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

    private boolean breaksBefore(LineRoom room, ParaDraft para, Line cur, float ownPitch, float hangDelta) {
        Line prev = para.last();
        float size = Math.max(prev.size, cur.size);

        float pitch = cur.baseline - prev.baseline;
        float expected = para.lines.size() >= 2 ? para.medianPitch() : ownPitch > 0 ? ownPitch : stats.pitchFor(prev.size);
        if (pitch > expected * 1.28f + 0.8f || pitch < prev.size * 0.5f) {
            return true;
        }
        boolean hyphenated = endsWithHyphen(prev);
        boolean centred = !room.narrowed(prev) && !room.narrowed(cur) && room.centred(prev) && room.centred(cur);
        boolean rtl = rtl(prev) && rtl(cur);
        float prevRel = startRel(room, prev, rtl);
        float curRel = startRel(room, cur, rtl);
        float bodyRel = para.lines.size() >= 2 ? startRel(room, para.lines.get(1), rtl) : prevRel;
        boolean hangContinuation = hangDelta > 0 && !centred && !rtl
                && (para.lines.size() >= 2 ? Math.abs(curRel - bodyRel) <= EDGE
                        : Math.abs(curRel - prevRel - hangDelta) <= EDGE);
        if (lookBreaks(prev, cur, size, hangContinuation) || startsListItem(cur) || isFillLine(cur) || isFillLine(prev)
                || continuesNumbering(para.lines.getFirst(), cur) || continuesLineNumbers(prev, cur)) {
            return true;
        }

        if (para.lines.size() >= 2) {
            if (curRel > bodyRel + 0.6f * size && !centred) {
                return true;
            }
            if (curRel < bodyRel - EDGE && !centred) {
                return true;
            }
        } else if (hangDelta > 0 && !centred && !rtl && !prev.hasTabs() && !startsListItem(prev)) {
            // Hanging style: an indented next line continues this paragraph however
            // short this line is; a line back at the column edge starts a new entry
            // however full this (single) line is.
            float delta = curRel - prevRel;
            if (Math.abs(delta - hangDelta) <= EDGE) {
                return false;
            }
            if (delta <= EDGE && !hyphenated) {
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

    private static boolean lookBreaks(Line prev, Line cur, float size, boolean hangContinuation) {
        if (Math.abs(cur.size - prev.size) > 0.12f * size) {
            return true;
        }
        boolean prevAllBold = allBold(prev);
        boolean curAllBold = allBold(cur);
        if (prevAllBold != curAllBold && (prevAllBold ? noneBold(cur) : noneBold(prev))) {
            return true;
        }
        // A mono-majority continuation line (e.g. a typewriter URL fragment) must not
        // split the paragraph it continues; a genuine prose-to-code switch still breaks.
        return prev.font.mono() != cur.font.mono() && !hangContinuation && !monoContinuation(prev, cur);
    }

    private static boolean monoContinuation(Line prev, Line cur) {
        if (LineTraits.urlContinuation(prev, cur)) {
            return true;
        }
        return LineTraits.hasMonoWord(prev) && !cur.words.isEmpty() && cur.words.getFirst().first().font.mono();
    }

    // Hanging indent (bibliographies): first lines at the column edge, continuations
    // indented by a constant delta. Detected from repeated full-line -> indented-line
    // pairs at normal pitch; returns the delta, or 0 when no such style is present.
    private float hangingDelta(LineRoom room, List<Line> lines, float ownPitch) {
        List<Float> deltas = new ArrayList<>();
        List<Boolean> strong = new ArrayList<>();
        float minRel = Float.MAX_VALUE;
        for (Line l : lines) {
            minRel = Math.min(minRel, room.rel(l));
        }
        for (int i = 0; i + 1 < lines.size(); i++) {
            Line a = lines.get(i);
            Line b = lines.get(i + 1);
            float size = Math.max(a.size, b.size);
            if (Math.abs(b.size - a.size) > 0.12f * size) {
                continue;
            }
            float pitch = b.baseline - a.baseline;
            float expected = ownPitch > 0 ? ownPitch : stats.pitchFor(a.size);
            if (pitch <= a.size * 0.5f || pitch > expected * 1.28f + 0.8f) {
                continue;
            }
            float delta = room.rel(b) - room.rel(a);
            if (Math.abs(room.rel(a) - minRel) > EDGE || delta <= EDGE || delta > 4f * size) {
                continue;
            }
            float avail = room.wrap(a) - room.left(a);
            if (avail <= 0 || a.width() < 0.85f * avail) {
                continue;
            }
            boolean isStrong = false;
            if (i + 2 < lines.size()) {
                Line c = lines.get(i + 2);
                float p2 = c.baseline - b.baseline;
                isStrong = Math.abs(room.rel(c) - room.rel(b)) <= EDGE && p2 > b.size * 0.5f
                        && p2 <= expected * 1.28f + 0.8f;
            }
            deltas.add(delta);
            strong.add(isStrong);
        }
        float best = 0;
        int bestWeak = 0;
        int bestStrong = 0;
        for (int i = 0; i < deltas.size(); i++) {
            int weak = 0;
            int str = 0;
            for (int j = 0; j < deltas.size(); j++) {
                if (Math.abs(deltas.get(j) - deltas.get(i)) <= EDGE) {
                    weak++;
                    if (strong.get(j)) {
                        str++;
                    }
                }
            }
            if (weak > bestWeak) {
                bestWeak = weak;
                bestStrong = str;
                best = deltas.get(i);
            }
        }
        return bestWeak >= 4 || bestStrong >= 2 ? best : 0;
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

    private static boolean isHardBreak(LineRoom room, Line prev, Line cur) {
        if (room.narrowed(prev) || !room.centred(prev) || !room.centred(cur)) {
            return false;
        }
        float width = room.colRight - room.colLeft;
        return prev.width() + spaceWidth(prev) + cur.words.getFirst().width() < width - 2 * EDGE;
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
