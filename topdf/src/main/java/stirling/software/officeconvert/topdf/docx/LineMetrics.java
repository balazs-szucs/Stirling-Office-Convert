package stirling.software.officeconvert.topdf.docx;

import stirling.software.officeconvert.topdf.font.FontFace;

final class LineMetrics {

    private static final float LEADER_ROOM = 1f;

    private LineMetrics() {}

    static void measure(Line line, ParaItems pi, ParaProps pp, float gridPitch, boolean bodyGrid) {
        float asc = 0;
        float desc = 0;
        float textAsc = 0;
        float textDesc = 0;
        float labelAsc = 0;
        float lead = 0;
        boolean any = false;
        boolean content = false;
        float breakAsc = 0;
        float breakDesc = 0;
        boolean objects = false;
        float soloAsc = 0;
        float soloTextAsc = 0;
        float soloDesc = 0;
        float baseAsc = 0;
        float baseDesc = 0;
        float runAsc = 0;
        float runDesc = 0;
        float runLine = 0;
        int last = lastVisible(line);
        for (int k = 0; k < line.slices.size(); k++) {
            Line.Slice s = line.slices.get(k);
            Item it = s.item;
            Look look = it.look;
            switch (it.kind) {
                case TEXT -> {
                    if (s.to <= s.from) {
                        continue;
                    }
                    any = true;
                    if (k > last || !visible(s)) {
                        continue;
                    }
                    if (it.label) {
                        labelAsc = Math.max(labelAsc, look.ascent() + look.leading());
                    } else {
                        textAsc = Math.max(textAsc, look.ascent() + look.leading());
                        textDesc = Math.max(textDesc, look.descent());
                        float[] ink = markInk(look, s.text());
                        if (ink != null) {
                            textAsc = Math.max(textAsc, ink[0] + look.rise() + look.leading());
                            textDesc = Math.max(textDesc, ink[1] - look.rise());
                        }
                        runLine = Math.max(runLine, it.lineHeight);
                        content = true;
                    }
                }
                case OBJECT -> {
                    float d = look == null ? 0 : look.descent();
                    float rise = look == null ? 0 : look.rise();
                    float lift = rise;
                    if (it.drawing != null && it.drawing.baselineDepth >= 0) {
                        // An inline equation hangs its own depth below the baseline
                        soloDesc = Math.max(soloDesc, d);
                        d = it.drawing.baselineDepth;
                        lift = rise - d;
                    }
                    soloAsc = Math.max(soloAsc, it.objectHeight - d);
                    if (look != null) {
                        soloTextAsc = Math.max(soloTextAsc, look.ascent() + look.leading());
                    }
                    soloDesc = Math.max(soloDesc, d);
                    baseAsc = Math.max(baseAsc, it.objectHeight + lift);
                    baseDesc = Math.max(baseDesc, -lift);
                    if (look != null) {
                        runAsc = Math.max(runAsc, look.ascent() - rise + look.leading());
                        runDesc = Math.max(runDesc, look.descent() + rise);
                    }
                    objects = true;
                    any = true;
                }
                case TAB, BREAK -> {
                    any = true;
                    // A line break sizes only a line that holds nothing else
                    if (it.kind == Item.Kind.BREAK && !it.label) {
                        if (look != null && k <= last) {
                            breakAsc = Math.max(breakAsc, look.ascent() + look.leading());
                            breakDesc = Math.max(breakDesc, look.descent());
                        }
                        continue;
                    }
                    // A plain tab takes no part in the line height; only its leader, if any, is text
                    boolean sized = it.kind == Item.Kind.BREAK
                            || s.tab != null && s.tab.leader() != 0 && s.w > LEADER_ROOM || look != null && inked(look);
                    if (look != null && k <= last && sized) {
                        if (it.label) {
                            labelAsc = Math.max(labelAsc, look.ascent() + look.leading());
                        } else {
                            textAsc = Math.max(textAsc, look.ascent() + look.leading());
                            textDesc = Math.max(textDesc, look.descent());
                            content = true;
                        }
                    }
                }
                default -> {
                }
            }
        }
        line.objectsOnBaseline = objects && content;
        float objectExtent = !objects ? 0 : content ? baseAsc + baseDesc : soloAsc + soloDesc;
        if (objects && content) {
            // Beside text an inline object stands on the baseline; its run's font still sizes the line
            asc = Math.max(asc, baseAsc);
            desc = Math.max(desc, baseDesc);
            textAsc = Math.max(textAsc, runAsc);
            textDesc = Math.max(textDesc, runDesc);
        } else if (objects) {
            asc = Math.max(asc, soloAsc);
            textAsc = Math.max(textAsc, soloTextAsc);
            textDesc = Math.max(textDesc, soloDesc);
            content = true;
        }
        if (!content && (breakAsc > 0 || breakDesc > 0)) {
            textAsc = Math.max(textAsc, breakAsc);
            textDesc = Math.max(textDesc, breakDesc);
            content = true;
        }
        if (!any || last < 0) {
            // Spaces and plain tabs do not size a line; a line of nothing else takes the paragraph mark
            Look m = pi.markLook;
            textAsc = Math.max(any ? 0 : Math.max(textAsc, labelAsc), m.ascent() + m.leading());
            textDesc = Math.max(any ? 0 : textDesc, m.descent());
            labelAsc = 0;
        } else if (!content) {
            // A line holding only a list label also takes the paragraph mark, as an empty numbered paragraph does
            Look m = pi.markLook;
            textAsc = Math.max(textAsc, m.ascent() + m.leading());
            textDesc = Math.max(textDesc, m.descent());
        }
        float plainAsc = Math.max(asc, textAsc);
        asc = Math.max(plainAsc, labelAsc);
        desc = Math.max(desc, textDesc);
        line.ascent = asc;
        line.descent = desc;
        line.leading = lead;
        float natural = asc + desc + lead;
        float h;
        ParaProps.Rule rule = pp.lineRule == null ? ParaProps.Rule.AUTO : pp.lineRule;
        float value = pp.line == null ? 1 : pp.line;
        boolean css = rule == ParaProps.Rule.AT_LEAST && pp.halfLeading && !objects && content;
        switch (rule) {
            case EXACT -> h = value;
            case AT_LEAST -> {
                float pitch = bodyGrid ? gridPitch : 0;
                h = css ? value : pp.halfLeading && !objects && labelAsc == 0 && runLine <= value
                        && withinStrut(pi.markLook, textAsc, textDesc)
                        ? snap(value, pitch, pp, 1e-4f)
                        : Math.max(snap(natural, pitch, pp, 0.05f), snap(Math.max(value, objectExtent), pitch, pp, 1e-4f));
            }
            default -> {
                // A list label's height is not multiplied with the text's
                h = snap(multiple(natural, textAsc > 0 ? textAsc + textDesc : labelAsc + textDesc, value), gridPitch, pp);
            }
        }
        boolean runLeading = runLine > h && rule != ParaProps.Rule.EXACT;
        if (runLeading) {
            h = runLine;
        }
        line.height = Math.max(0.5f, h);
        boolean grid = gridPitch > 0 && !Boolean.FALSE.equals(pp.snapToGrid);
        line.slack = rule == ParaProps.Rule.AUTO && value > 1 && !grid && !runLeading ? Math.max(0, h - natural) : 0;
        if (rule == ParaProps.Rule.EXACT) {
            line.baseline = h * 0.8f;
        } else if (runLeading) {
            line.baseline = (h - natural) / 2 + lead + asc;
        } else if (grid && (rule == ParaProps.Rule.AUTO || bodyGrid)) {
            line.baseline = (h - natural) / 2 + lead + asc;
        } else if (rule == ParaProps.Rule.AUTO && value >= 1) {
            line.baseline = asc + lead;
        } else if (rule == ParaProps.Rule.AT_LEAST && pp.halfLeading) {
            line.baseline = (h - natural) / 2 + lead + asc;
        } else {
            line.baseline = h - desc;
        }
    }

    // {height above the baseline, depth below it} of the marks in this text, in points, or null when it
    // holds no mark with a known outline. A Thai tone stacked over its vowel sign, or a Tamil sign over
    // its conjunct, can reach past the ascent and descent the font's metrics promise; the line grows to
    // the ink instead of letting the mark crowd the line above or below.
    private static float[] markInk(Look look, String text) {
        FontFace face = look.face();
        float upm = face.unitsPerEm();
        if (upm <= 0) {
            return null;
        }
        float scale = look.nominalSize() / upm;
        float top = 0;
        float bottom = 0;
        boolean any = false;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            int type = Character.getType(cp);
            if (type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK
                    || type == Character.COMBINING_SPACING_MARK) {
                float[] box = face.inkBox(cp);
                if (box != null) {
                    any = true;
                    top = Math.max(top, box[3] * scale);
                    bottom = Math.max(bottom, -box[1] * scale);
                }
            }
        }
        return any ? new float[] {top, bottom} : null;
    }

    private static boolean withinStrut(Look mark, float asc, float desc) {
        return mark != null && asc <= mark.ascent() + mark.leading() + 0.01f && desc <= mark.descent() + 0.01f;
    }

    private static float snap(float h, float gridPitch, ParaProps pp) {
        return snap(h, gridPitch, pp, 0.05f);
    }

    private static float snap(float h, float gridPitch, ParaProps pp, float tolerance) {
        if (gridPitch <= 0 || Boolean.FALSE.equals(pp.snapToGrid)) {
            return h;
        }
        return Math.max(1, (float) Math.ceil(h / gridPitch - tolerance)) * gridPitch;
    }

    private static int lastVisible(Line line) {
        for (int k = line.slices.size() - 1; k >= 0; k--) {
            Line.Slice s = line.slices.get(k);
            Item it = s.item;
            boolean visible = switch (it.kind) {
                case TEXT -> visible(s);
                case TAB -> s.tab != null && s.tab.leader() != 0 || it.look != null && inked(it.look);
                case OBJECT, BREAK -> true;
                default -> false;
            };
            if (visible) {
                return k;
            }
        }
        return -1;
    }

    private static boolean visible(Line.Slice s) {
        Item it = s.item;
        return s.to > s.from && (it.label || !s.text().isBlank() || inked(it.look));
    }

    private static boolean inked(Look look) {
        return look.underline() != null || look.strike() || look.highlight() != null || look.shading() != null;
    }

    // Word widens a line by the multiple of its text height only; an inline picture taller than the text keeps its size
    static float multiple(float natural, float text, float value) {
        if (value > 1 && text > 0 && text < natural) {
            return natural + (value - 1) * text;
        }
        return natural * value;
    }
}
