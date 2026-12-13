package stirling.software.officeconvert.layout;

import java.util.ArrayList;
import java.util.List;

import stirling.software.officeconvert.extract.Glyph;

/**
 * Endnotes collected under an "Endnotes" heading on the same page as their references.
 * Every line below the heading must belong to a note, the markers must run in sequence,
 * and each marker must match a superscript reference above the heading; anything less
 * leaves the flow untouched. References on earlier pages cannot be rewritten in the
 * streaming build, so a notes section whose references sit on previous pages stays as
 * ordinary paragraphs.
 */
final class Endnotes {

    record Found(List<Footnotes.Note> notes) {}

    private Endnotes() {}

    static Found detect(List<Line> flow, float colLeft, float colRight, float bodySize) {
        List<Line> ordered = new ArrayList<>(flow);
        ordered.sort((a, b) -> {
            int byTop = Float.compare(a.top, b.top);
            return byTop != 0 ? byTop : Float.compare(a.x, b.x);
        });
        Line heading = null;
        for (Line l : ordered) {
            if (isHeading(l)) {
                heading = l;
                break;
            }
        }
        if (heading == null || heading.x < colLeft - 4) {
            return null;
        }
        List<Line> above = new ArrayList<>();
        List<Line> below = new ArrayList<>();
        for (Line l : ordered) {
            if (l == heading) {
                continue;
            }
            if (l.bottom <= heading.top + 1) {
                above.add(l);
            } else if (l.top >= heading.bottom - 1) {
                below.add(l);
            } else {
                return null;
            }
        }
        if (below.isEmpty() || above.isEmpty()) {
            return null;
        }
        float prevBottom = heading.bottom;
        for (int i = 0; i < below.size(); i++) {
            Line l = below.get(i);
            if (l.x < heading.x - 4 || l.x > heading.x + 4 * bodySize || l.right > colRight + 4
                    || l.size > bodySize * 1.05f) {
                return null;
            }
            float gapLimit = (i == 0 ? 3.5f : 2.5f) * l.size + 2f;
            if (l.top - prevBottom > gapLimit) {
                return null;
            }
            prevBottom = Math.max(prevBottom, l.bottom);
        }
        List<Line> rows = Footnotes.raisedMarkers(LineGroups.joinRows(new ArrayList<>(below)));
        List<String> markers = new ArrayList<>();
        List<List<Line>> bodies = new ArrayList<>();
        for (Line l : rows) {
            if (l.size > bodySize * 1.05f) {
                return null;
            }
            String marker = Footnotes.leadingMarker(l);
            if (marker != null) {
                markers.add(marker.endsWith(".") ? marker.substring(0, marker.length() - 1) : marker);
                List<Line> body = new ArrayList<>();
                Line rest = Footnotes.withoutMarker(l, marker);
                if (rest != null) {
                    body.add(rest);
                }
                bodies.add(body);
            } else if (!bodies.isEmpty()) {
                bodies.getLast().add(l);
            } else {
                return null;
            }
        }
        if (markers.isEmpty() || !sequence(markers)) {
            return null;
        }
        List<Footnotes.Note> notes = new ArrayList<>();
        List<Glyph> taken = new ArrayList<>();
        for (int i = 0; i < markers.size(); i++) {
            List<Glyph> ref = Footnotes.findReference(above, markers.get(i), taken);
            if (ref == null) {
                return null;
            }
            taken.addAll(ref);
            notes.add(new Footnotes.Note(markers.get(i), bodies.get(i), ref));
        }
        flow.removeAll(below);
        return new Found(notes);
    }

    private static boolean sequence(List<String> markers) {
        Integer prev = null;
        for (String m : markers) {
            Integer n = number(m);
            if (n == null) {
                return prev == null && markers.stream().distinct().count() == markers.size();
            }
            if (prev != null && n != prev + 1) {
                return false;
            }
            prev = n;
        }
        return prev != null;
    }

    private static Integer number(String marker) {
        if (marker.isEmpty() || !marker.chars().allMatch(Character::isDigit)) {
            return null;
        }
        try {
            return Integer.valueOf(marker);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean isHeading(Line l) {
        if (l.words.size() > 2) {
            return false;
        }
        StringBuilder sb = new StringBuilder();
        for (Word w : l.words) {
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append(w.text);
        }
        String text = sb.toString().trim();
        if (text.endsWith(":")) {
            text = text.substring(0, text.length() - 1).trim();
        }
        return text.equalsIgnoreCase("Endnotes") || text.equalsIgnoreCase("End notes");
    }
}
