package stirling.software.officeconvert.layout;

import static stirling.software.officeconvert.layout.LineTraits.EDGE;
import static stirling.software.officeconvert.layout.LineTraits.allBold;
import static stirling.software.officeconvert.layout.LineTraits.continuesLineNumbers;
import static stirling.software.officeconvert.layout.LineTraits.continuesNumbering;
import static stirling.software.officeconvert.layout.LineTraits.endsWithHyphen;
import static stirling.software.officeconvert.layout.LineTraits.isFillLine;
import static stirling.software.officeconvert.layout.LineTraits.spaceWidth;

import java.util.ArrayList;
import java.util.Arrays;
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
        ParaDraft para = null;
        Traits prevTraits = null;
        Traits openingTraits = null;
        float[] sortedPitches = new float[4];
        int pitchCount = 0;
        for (Line line : lines) {
            line.narrowed = room.narrowed(line);
            Traits curTraits = new Traits(line);
            if (para == null
                    || breaksBefore(room, para, prevTraits, curTraits, openingTraits,
                            para.lines.size() >= 2 ? sortedPitches[pitchCount / 2] : 0f, pitch)) {
                para = new ParaDraft(colLeft, colRight);
                out.add(para);
                openingTraits = curTraits;
                pitchCount = 0;
            } else {
                if (isHardBreak(room, para.last(), line)) {
                    para.hardBreaks.set(para.lines.size());
                }
                sortedPitches = insertPitch(sortedPitches, pitchCount, line.baseline - para.last().baseline);
                pitchCount++;
            }
            para.lines.add(line);
            prevTraits = curTraits;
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

    private boolean breaksBefore(LineRoom room, ParaDraft para, Traits prevTraits, Traits curTraits,
            Traits openingTraits, float medianPitch, float ownPitch) {
        Line prev = para.last();
        Line cur = curTraits.line;
        float size = Math.max(prev.size, cur.size);

        float pitch = cur.baseline - prev.baseline;
        float expected = para.lines.size() >= 2 ? medianPitch : ownPitch > 0 ? ownPitch : stats.pitchFor(prev.size);
        if (pitch > expected * 1.28f + 0.8f || pitch < prev.size * 0.5f) {
            return true;
        }
        if (changesLook(prev, cur, size, prevTraits, curTraits) || curTraits.startsList() || curTraits.fill()
                || prevTraits.fill() || continuesNumbering(openingTraits.marker(), curTraits.marker())
                || continuesLineNumbers(prev, cur)) {
            return true;
        }

        boolean hyphenated = endsWithHyphen(prev);
        boolean centred = !prev.narrowed && !cur.narrowed && room.centred(prev) && room.centred(cur);
        boolean rtl = prevTraits.rtl() && curTraits.rtl();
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
        } else if (curRel > prevRel + EDGE && !centred && !prev.hasTabs() && !prevTraits.startsList()) {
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
        if (rtl) {
            return rtlBreak(room, prev, cur, curTraits.startsList());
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

    private static boolean changesLook(Line prev, Line cur, float size, Traits prevTraits, Traits curTraits) {
        if (Math.abs(cur.size - prev.size) > 0.12f * size) {
            return true;
        }
        if (prevTraits.allBold() != curTraits.allBold()
                && (prevTraits.allBold() ? curTraits.noneBold() : prevTraits.noneBold())) {
            return true;
        }
        return prev.font.mono() != cur.font.mono();
    }

    private static float[] insertPitch(float[] sorted, int count, float pitch) {
        if (count == sorted.length) {
            sorted = Arrays.copyOf(sorted, count == 0 ? 1 : count * 2);
        }
        int lo = 0;
        int hi = count;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (Float.compare(sorted[mid], pitch) < 0) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        System.arraycopy(sorted, lo, sorted, lo + 1, count - lo);
        sorted[lo] = pitch;
        return sorted;
    }

    private static final class Traits {

        final Line line;
        boolean rtlBase;
        boolean rtlDone;
        int startIndex = -1;
        Marker marker;
        boolean markerDone;
        Boolean startsList;
        Boolean allBold;
        Boolean fill;
        Boolean noneBold;

        Traits(Line line) {
            this.line = line;
        }

        boolean rtl() {
            if (!rtlDone) {
                rtlBase = LineTraits.rtl(line);
                rtlDone = true;
            }
            return rtlBase;
        }

        int startIndex() {
            if (startIndex < 0) {
                startIndex = Marker.startIndex(line, rtl());
            }
            return startIndex;
        }

        Marker marker() {
            if (!markerDone) {
                marker = Marker.leading(line, startIndex());
                markerDone = true;
            }
            return marker;
        }

        boolean startsList() {
            if (startsList == null) {
                startsList = LineTraits.startsListItem(line, marker(), startIndex());
            }
            return startsList;
        }

        boolean allBold() {
            if (allBold == null) {
                allBold = LineTraits.allBold(line);
            }
            return allBold;
        }

        boolean fill() {
            if (fill == null) {
                fill = LineTraits.isFillLine(line);
            }
            return fill;
        }

        boolean noneBold() {
            if (noneBold == null) {
                noneBold = LineTraits.noneBold(line);
            }
            return noneBold;
        }
    }

    private static float leadingUnit(Word w) {
        int n = w.glyphs.size() > 1 && ParagraphMeasure.HANGING.indexOf(w.glyphs.get(1).text.charAt(0)) >= 0 ? 2 : 1;
        return w.glyphs.get(n - 1).right() - w.first().x;
    }

    private static float startRel(LineRoom room, Line l, boolean rtl) {
        return rtl ? room.right(l) - l.right : room.rel(l);
    }

    private static boolean rtlBreak(LineRoom room, Line prev, Line cur, boolean curStartsList) {
        if (curStartsList) {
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
