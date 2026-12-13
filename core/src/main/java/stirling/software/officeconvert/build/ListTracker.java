package stirling.software.officeconvert.build;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import stirling.software.officeconvert.layout.Marker;
import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.RunStyle;

final class ListTracker {

    record Slot(int numId, int level) {}

    private static final float LEVEL_TOLERANCE = 3f;

    private Numbering.Instance current;
    private final List<Float> levelX = new ArrayList<>();
    private final List<Float> levelTextX = new ArrayList<>();
    private final List<Marker.Kind> levelKind = new ArrayList<>();
    private final List<String> levelBullet = new ArrayList<>();
    private final List<Integer> levelValue = new ArrayList<>();

    Slot place(Marker m, float markerX, Numbering numbering, RunStyle markerStyle, float textX, float unused) {
        int level = current == null ? -1 : levelFor(markerX, textX);
        if (level < 0 && current != null && levelX.size() < 9
                && (markerX > levelX.getLast() + LEVEL_TOLERANCE
                        || textX > levelTextX.getLast() + LEVEL_TOLERANCE)) {
            level = levelX.size();
        }
        if (current == null || level < 0) {
            start(numbering);
            level = 0;
        }
        Marker.Kind kind = m.kind();
        int value = m.value();
        Marker effective = m;
        if (level < levelKind.size()) {
            Marker.Kind defined = levelKind.get(level);
            if (defined != kind) {
                Marker re = reinterpret(m, defined);
                if (re == null) {
                    return restartAt(m, level, markerX, numbering, markerStyle, textX);
                }
                effective = re;
                kind = re.kind();
                value = re.value();
            }
            if (kind == Marker.Kind.BULLET) {
                if (!levelBullet.get(level).equals(m.text())) {
                    return restartAt(m, level, markerX, numbering, markerStyle, textX);
                }
            } else {
                int last = levelValue.get(level);
                int expected = last == 0 ? current.starts[level] : last + 1;
                if (value != expected || last == 0 && !sameAffixes(level, m)) {
                    return restartAt(effective, level, markerX, numbering, markerStyle, textX);
                }
            }
        } else {
            Marker fresh = firstOfLevel(m);
            kind = fresh.kind();
            value = fresh.value();
            define(level, fresh, markerX, markerStyle, textX);
        }
        levelValue.set(level, value);
        for (int l = level + 1; l < levelValue.size(); l++) {
            levelValue.set(l, 0);
        }
        return new Slot(current.numId, level);
    }

    void body(float x, boolean heading) {
        if (current == null) {
            return;
        }
        if (heading || x <= levelX.getFirst() + LEVEL_TOLERANCE) {
            current = null;
        }
    }

    private boolean sameAffixes(int level, Marker m) {
        Numbering.Level def = current.definition.levels[level];
        return def == null || def.text().equals(m.prefix() + "%" + (level + 1) + m.suffix());
    }

    // A sibling sublist that restarts at a new start value or format is a new
    // numbering instance at the same level, not a new top-level list. Ancestor
    // levels are copied with their next values so the DOCX counters continue
    // the parent sequence while the restarted level starts fresh.
    private Slot restartAt(Marker m, int level, float markerX, Numbering numbering, RunStyle style, float textX) {
        List<Float> oldX = new ArrayList<>(levelX);
        List<Float> oldTextX = new ArrayList<>(levelTextX);
        List<Marker.Kind> oldKind = new ArrayList<>(levelKind);
        List<String> oldBullet = new ArrayList<>(levelBullet);
        List<Integer> oldValue = new ArrayList<>(levelValue);
        int[] oldStarts = current.starts.clone();
        Numbering.Level[] oldDefs = current.definition.levels.clone();
        start(numbering);
        for (int l = 0; l < level; l++) {
            levelX.add(oldX.get(l));
            levelTextX.add(oldTextX.get(l));
            levelKind.add(oldKind.get(l));
            levelBullet.add(oldBullet.get(l));
            levelValue.add(oldValue.get(l));
            current.definition.levels[l] = oldDefs[l];
            int last = oldValue.get(l);
            current.starts[l] = last == 0 ? oldStarts[l] : last + 1;
        }
        Marker fresh = firstOfLevel(m);
        define(level, fresh, markerX, style, textX);
        levelValue.set(level, fresh.value());
        return new Slot(current.numId, level);
    }

    private void start(Numbering numbering) {
        current = numbering.create();
        levelX.clear();
        levelTextX.clear();
        levelKind.clear();
        levelBullet.clear();
        levelValue.clear();
    }

    private void define(int level, Marker m, float markerX, RunStyle style, float textX) {
        while (levelX.size() <= level) {
            levelX.add(markerX);
            levelTextX.add(textX);
            levelKind.add(m.kind());
            levelBullet.add(m.text());
            levelValue.add(0);
        }
        levelX.set(level, markerX);
        levelTextX.set(level, textX);
        levelKind.set(level, m.kind());
        levelBullet.set(level, m.text());
        String format = m.wordFormat();
        String text = m.kind() == Marker.Kind.BULLET ? m.text() : m.prefix() + "%" + (level + 1) + m.suffix();
        if (m.kind() != Marker.Kind.BULLET && level > 0) {
            current.starts[level] = m.value();
        }
        if (level == 0 && m.kind() != Marker.Kind.BULLET) {
            current.starts[0] = m.value();
        }
        current.definition.levels[level] =
                new Numbering.Level(format, text, style, textX, Math.max(0, textX - markerX));
    }

    // Right-aligned numbers shift markerX by a digit width (10. vs 1.) while
    // the text column stays fixed, so match the text column when the marker
    // column does not identify a known level.
    private int levelFor(float markerX, float textX) {
        for (int i = 0; i < levelX.size(); i++) {
            if (Math.abs(levelX.get(i) - markerX) <= LEVEL_TOLERANCE) {
                return i;
            }
        }
        for (int i = 0; i < levelTextX.size(); i++) {
            if (Math.abs(levelTextX.get(i) - textX) <= LEVEL_TOLERANCE) {
                return i;
            }
        }
        return -1;
    }

    private static Marker firstOfLevel(Marker m) {
        if ((m.kind() == Marker.Kind.LOWER_ROMAN || m.kind() == Marker.Kind.UPPER_ROMAN)
                && letterBody(m).length() == 1 && !letterBody(m).equalsIgnoreCase("i")) {
            char c = letterBody(m).charAt(0);
            boolean lower = Character.isLowerCase(c);
            return new Marker(lower ? Marker.Kind.LOWER_LETTER : Marker.Kind.UPPER_LETTER, m.text(),
                    Character.toLowerCase(c) - 'a' + 1, m.prefix(), m.suffix());
        }
        return m;
    }

    private static Marker reinterpret(Marker m, Marker.Kind wanted) {
        String body = letterBody(m);
        if (wanted == Marker.Kind.ARABIC_ABJAD || wanted == Marker.Kind.ARABIC_ALPHA) {
            int v = Marker.arabicValue(body, wanted);
            return v > 0 ? new Marker(wanted, m.text(), v, m.prefix(), m.suffix()) : null;
        }
        boolean lower = !body.isEmpty() && Character.isLowerCase(body.charAt(0));
        if ((wanted == Marker.Kind.LOWER_LETTER || wanted == Marker.Kind.UPPER_LETTER) && body.length() == 1) {
            boolean wantLower = wanted == Marker.Kind.LOWER_LETTER;
            if (lower != wantLower) {
                return null;
            }
            return new Marker(wanted, m.text(), Character.toLowerCase(body.charAt(0)) - 'a' + 1, m.prefix(), m.suffix());
        }
        if (wanted == Marker.Kind.LOWER_ROMAN || wanted == Marker.Kind.UPPER_ROMAN) {
            boolean wantLower = wanted == Marker.Kind.LOWER_ROMAN;
            int v = Marker.parse(m.prefix() + body.toLowerCase(Locale.ROOT) + m.suffix()) != null
                    ? romanValue(body) : 0;
            if (v > 0 && lower == wantLower) {
                return new Marker(wanted, m.text(), v, m.prefix(), m.suffix());
            }
        }
        return null;
    }

    private static int romanValue(String body) {
        Marker p = Marker.parse(body.toLowerCase(Locale.ROOT) + ".");
        return p != null && p.kind() == Marker.Kind.LOWER_ROMAN ? p.value() : body.equalsIgnoreCase("i") ? 1 : 0;
    }

    private static String letterBody(Marker m) {
        String t = m.text();
        return t.substring(m.prefix().length(), t.length() - m.suffix().length());
    }
}
