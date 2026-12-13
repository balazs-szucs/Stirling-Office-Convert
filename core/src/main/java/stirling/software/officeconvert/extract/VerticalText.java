package stirling.software.officeconvert.extract;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

final class VerticalText {

    private static final int MIN_COLUMN = 3;

    private static final float MAX_RUN_EM = 3.5f;

    private VerticalText() {}

    static void lift(List<Glyph> glyphs, List<Glyph> rotated) {
        List<Column> columns = columns(tokens(glyphs));
        List<Glyph> lifted = new ArrayList<>();
        Set<Glyph> gone = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Glyph> previous = null;
        for (Column column : columns) {
            boolean kept = column.ideographs.size() >= MIN_COLUMN
                    || previous != null && nextColumn(previous, column.ideographs);
            if (!kept) {
                previous = null;
                continue;
            }
            previous = column.ideographs;
            Glyph anchor = null;
            for (Part part : column.parts) {
                if (part.ideograph() != null) {
                    anchor = part.ideograph();
                    gone.add(anchor);
                    lifted.add(turned(anchor));
                } else {
                    gone.addAll(part.run());
                    lifted.add(turnedRun(part.run(), anchor != null ? anchor : column.ideographs.getFirst()));
                }
            }
        }
        if (lifted.isEmpty()) {
            return;
        }
        glyphs.removeIf(gone::contains);
        rotated.addAll(lifted);
    }

    private enum Kind {
        FRAGMENT,
        RUN,
        OTHER
    }

    private record Token(Kind kind, List<Glyph> glyphs) {}

    private record Part(Glyph ideograph, List<Glyph> run) {}

    private static final class Column {

        final List<Part> parts = new ArrayList<>();

        final List<Glyph> ideographs = new ArrayList<>();
    }

    private static List<Token> tokens(List<Glyph> glyphs) {
        List<Token> out = new ArrayList<>();
        int i = 0;
        while (i < glyphs.size()) {
            Glyph g = glyphs.get(i);
            if (ideograph(g)) {
                List<Glyph> fragment = new ArrayList<>();
                fragment.add(g);
                i++;
                while (i < glyphs.size() && follows(fragment.getLast(), glyphs.get(i))) {
                    fragment.add(glyphs.get(i));
                    i++;
                }
                out.add(new Token(Kind.FRAGMENT, fragment));
            } else if (horizontalInVertical(g)) {
                List<Glyph> run = new ArrayList<>();
                run.add(g);
                i++;
                while (i < glyphs.size() && horizontalInVertical(glyphs.get(i))
                        && advances(run.getLast(), glyphs.get(i))) {
                    run.add(glyphs.get(i));
                    i++;
                }
                out.add(new Token(Kind.RUN, run));
            } else {
                out.add(new Token(Kind.OTHER, List.of(g)));
                i++;
            }
        }
        return out;
    }

    private static List<Column> columns(List<Token> tokens) {
        List<Column> out = new ArrayList<>();
        Column current = null;
        List<Glyph> pending = null;
        boolean continues = false;
        for (int i = 0; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            if (token.kind() == Kind.FRAGMENT) {
                if (!(continues && current != null)) {
                    current = new Column();
                    if (pending != null) {
                        current.parts.add(new Part(null, pending));
                        pending = null;
                    }
                    out.add(current);
                }
                for (Glyph g : token.glyphs()) {
                    current.parts.add(new Part(g, null));
                    current.ideographs.add(g);
                }
                continues = false;
            } else if (token.kind() == Kind.RUN) {
                List<Glyph> before = fragment(tokens, i - 1);
                List<Glyph> after = fragment(tokens, i + 1);
                if (before != null && after != null && current != null && between(token.glyphs(), before, after)) {
                    current.parts.add(new Part(null, token.glyphs()));
                    continues = true;
                } else if (before != null && current != null && trailing(token.glyphs(), before)) {
                    current.parts.add(new Part(null, token.glyphs()));
                    continues = false;
                } else if (after != null && leading(token.glyphs(), after)) {
                    pending = token.glyphs();
                    continues = false;
                } else {
                    pending = null;
                    continues = false;
                }
            } else {
                pending = null;
                continues = false;
                current = null;
            }
        }
        return out;
    }

    private static List<Glyph> fragment(List<Token> tokens, int index) {
        if (index < 0 || index >= tokens.size() || tokens.get(index).kind() != Kind.FRAGMENT) {
            return null;
        }
        return tokens.get(index).glyphs();
    }

    private static boolean between(List<Glyph> run, List<Glyph> before, List<Glyph> after) {
        Glyph first = before.getLast();
        Glyph next = after.getFirst();
        float size = first.size;
        if (Math.abs(next.x - first.x) > 0.35f * size || Math.abs(next.size - size) > 0.15f * size) {
            return false;
        }
        float base = run.getFirst().baseline;
        return slot(base - first.baseline, size) && slot(next.baseline - base, size) && runFits(run, first, true);
    }

    private static boolean leading(List<Glyph> run, List<Glyph> after) {
        Glyph next = after.getFirst();
        float size = next.size;
        float step = next.baseline - run.getFirst().baseline;
        return codePoints(run) >= 2 && step > 0.5f * size && step < 1.8f * size && runFits(run, next, false);
    }

    private static boolean trailing(List<Glyph> run, List<Glyph> before) {
        Glyph last = before.getLast();
        float size = last.size;
        float step = run.getFirst().baseline - last.baseline;
        return codePoints(run) >= 2 && step > 0.5f * size && step < 1.8f * size && runFits(run, last, false);
    }

    private static boolean slot(float step, float size) {
        return step > 0.5f * size && step < 2f * size;
    }

    private static boolean runFits(List<Glyph> run, Glyph track, boolean flanked) {
        float size = track.size;
        float left = run.getFirst().x;
        float right = run.getLast().right();
        if (right < track.x - 0.6f * size || left > track.right() + 0.6f * size || right - left > MAX_RUN_EM * size) {
            return false;
        }
        float smallest = flanked ? 0.5f : 0.8f;
        for (Glyph g : run) {
            if (g.size < smallest * size || g.size > 1.1f * size) {
                return false;
            }
        }
        return true;
    }

    private static int codePoints(List<Glyph> run) {
        int points = 0;
        for (Glyph g : run) {
            points += g.text.codePointCount(0, g.text.length());
        }
        return points;
    }

    private static boolean advances(Glyph prev, Glyph g) {
        float gap = g.x - prev.right();
        return Math.abs(g.baseline - prev.baseline) <= 0.2f * prev.size
                && Math.abs(g.size - prev.size) <= 0.15f * prev.size
                && g.x > prev.x && gap >= -0.15f * prev.size && gap <= 0.4f * prev.size;
    }

    private static boolean horizontalInVertical(Glyph g) {
        if (g.vertAlign != 0 || g.isSpace() || g.icon != null || g.math != null || g.footnote >= 0
                || g.text.isEmpty()) {
            return false;
        }
        for (int i = 0; i < g.text.length(); ) {
            int cp = g.text.codePointAt(i);
            i += Character.charCount(cp);
            int type = Character.getType(cp);
            if (cp >= 0xFF00 || type == Character.CONTROL || type == Character.FORMAT
                    || type == Character.SURROGATE || type == Character.UNASSIGNED) {
                return false;
            }
            Character.UnicodeScript script = Character.UnicodeScript.of(cp);
            if (script != Character.UnicodeScript.LATIN && script != Character.UnicodeScript.COMMON) {
                return false;
            }
        }
        return true;
    }

    private static boolean follows(Glyph prev, Glyph g) {
        if (!ideograph(g) || g.vertAlign != 0 || Math.abs(g.size - prev.size) > 0.1f * prev.size) {
            return false;
        }
        float step = g.baseline - prev.baseline;
        return Math.abs(g.x - prev.x) < 0.1f * g.size && step > 0.8f * g.size && step < 1.6f * g.size;
    }

    private static boolean nextColumn(List<Glyph> previous, List<Glyph> column) {
        Glyph top = previous.getFirst();
        Glyph first = column.getFirst();
        float shift = Math.abs(first.x - top.x);
        return Math.abs(first.baseline - top.baseline) < 0.6f * top.size && shift > 0.9f * top.size
                && shift < 3f * top.size && Math.abs(first.size - top.size) < 0.1f * top.size;
    }

    private static boolean ideograph(Glyph g) {
        if (g.vertAlign != 0 || g.text.isEmpty() || g.text.codePointCount(0, g.text.length()) != 1) {
            return false;
        }
        int cp = g.text.codePointAt(0);
        if (cp < 0x1100) {
            return false;
        }
        Character.UnicodeScript s = Character.UnicodeScript.of(cp);
        if (s == Character.UnicodeScript.HAN || s == Character.UnicodeScript.HIRAGANA
                || s == Character.UnicodeScript.KATAKANA || s == Character.UnicodeScript.HANGUL) {
            return true;
        }
        Character.UnicodeBlock b = Character.UnicodeBlock.of(cp);
        return b == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION || b == Character.UnicodeBlock.VERTICAL_FORMS
                || b == Character.UnicodeBlock.CJK_COMPATIBILITY_FORMS
                || b == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS && cp < 0xFF61;
    }

    private static Glyph turned(Glyph g) {
        float across = Math.max(0.01f, g.ascent + g.descent);
        Glyph r = new Glyph(g.text, g.x + g.width * g.descent / across, g.size, g.baseline - 0.88f * g.size, g.size,
                g.ascent, g.descent, g.font, g.rgb, g.seq, g.spaceWidth, g.bold, g.italic);
        r.vertAlign = 270;
        r.upright = true;
        r.underline = g.underline;
        r.strike = g.strike;
        r.highlightRgb = g.highlightRgb;
        r.link = g.link;
        r.hscale = g.hscale;
        return r;
    }

    private static Glyph turnedRun(List<Glyph> run, Glyph anchor) {
        Glyph first = run.getFirst();
        StringBuilder text = new StringBuilder();
        for (Glyph g : run) {
            text.append(g.text);
        }
        float across = Math.max(0.01f, anchor.ascent + anchor.descent);
        float width = Math.max(0.01f, run.getLast().right() - first.x);
        Glyph r = new Glyph(text.toString(), anchor.x + anchor.width * anchor.descent / across, width,
                first.baseline - 0.88f * first.size, first.size, first.ascent, first.descent, first.font, first.rgb,
                first.seq, first.spaceWidth, first.bold, first.italic);
        r.vertAlign = 270;
        r.upright = true;
        r.underline = first.underline;
        r.strike = first.strike;
        r.highlightRgb = first.highlightRgb;
        r.link = first.link;
        r.hscale = first.hscale;
        return r;
    }
}
