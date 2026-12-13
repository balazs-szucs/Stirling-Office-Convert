package stirling.software.officeconvert.topdf.font;

public record FontMetrics(int unitsPerEm, int hheaAscender, int hheaDescender, int hheaLineGap, int typoAscender,
        int typoDescender, int typoLineGap, boolean useTypoMetrics, int winAscent, int winDescent, int capHeight,
        int xHeight, int underlinePosition, int underlineThickness, int strikeoutPosition, int strikeoutSize,
        float italicAngle, boolean fixedPitch, int xMin, int yMin, int xMax, int yMax) {

    public float points(int units, float size) {
        return units * size / unitsPerEm;
    }

    public float winLineHeight(float size) {
        return points(winAscent + winDescent, size);
    }

    public int externalLeading() {
        return Math.max(0, hheaLineGap - (winAscent + winDescent - (hheaAscender - hheaDescender)));
    }

    public float gdiLineHeight(float size) {
        return points(winAscent + winDescent + externalLeading(), size);
    }

    public float hheaLineHeight(float size) {
        return points(hheaAscender - hheaDescender + hheaLineGap, size);
    }

    public float typoLineHeight(float size) {
        return points(typoAscender - typoDescender + typoLineGap, size);
    }

    // A declared ascent or descent magnitude a real font can carry: positive, and at most four ems.
    // OS/2 win metrics are unsigned in the file, so a negative value written there reads back near 65535.
    private boolean sane(int units) {
        return units > 0 && units <= 4 * unitsPerEm;
    }

    /**
     * The ascent to lay out with, in font units: the claimed ascent when it is sane, otherwise the top of the
     * font bounding box (the head table's yMax), otherwise four fifths of an em. Sane claims are honoured
     * exactly, however far they sit from the bounding box, so ordinary fonts keep Word's line height.
     */
    public int layoutAscent(int claimed) {
        if (sane(claimed)) {
            return claimed;
        }
        if (sane(yMax)) {
            return yMax;
        }
        return unitsPerEm > 0 ? Math.round(0.8f * unitsPerEm) : 0;
    }

    /** The descent magnitude to lay out with, in font units; the mirror of {@link #layoutAscent(int)}. */
    public int layoutDescent(int claimed) {
        if (sane(claimed)) {
            return claimed;
        }
        int box = -yMin;
        if (sane(box)) {
            return box;
        }
        return unitsPerEm > 0 ? Math.round(0.2f * unitsPerEm) : 0;
    }
}
