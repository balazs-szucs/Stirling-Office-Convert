package stirling.software.officeconvert.docx;

import java.util.HashMap;
import java.util.Map;

import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.StyleSheet;

final class NumberingPart {

    private static final String[] DEFAULT_TEXT = {"%1.", "%2.", "%3.", "%4.", "%5.", "%6.", "%7.", "%8.", "%9."};

    private NumberingPart() {}

    static String xml(Numbering numbering, StyleSheet styles) {
        StringBuilder sb = new StringBuilder(4096);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
                .append("<w:numbering xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">");
        // One abstractNum per distinct rendered definition. Lists that repeat a
        // format (including its start values, which are baked into the levels
        // below) share the first matching abstractNum; every list keeps its own
        // w:num, so each still restarts and counts independently in Word.
        Map<String, Integer> abstractBySignature = new HashMap<>();
        StringBuilder sig = new StringBuilder(256);
        int[] abstractOf = new int[numbering.instances.size()];
        for (int i = 0; i < numbering.instances.size(); i++) {
            Numbering.Instance inst = numbering.instances.get(i);
            String signature = signature(inst, styles, sig);
            Integer id = abstractBySignature.get(signature);
            if (id == null) {
                id = abstractBySignature.size();
                abstractBySignature.put(signature, id);
                appendAbstract(sb, id, inst, styles);
            }
            abstractOf[i] = id;
        }
        int[] sharing = new int[abstractBySignature.size()];
        for (int id : abstractOf) {
            sharing[id]++;
        }
        for (int i = 0; i < numbering.instances.size(); i++) {
            Numbering.Instance inst = numbering.instances.get(i);
            sb.append("<w:num w:numId=\"").append(inst.numId).append("\"><w:abstractNumId w:val=\"")
                    .append(abstractOf[i]).append("\"/>");
            if (sharing[abstractOf[i]] > 1) {
                // Every w:num that shares its abstractNum carries a startOverride per level
                // (1 for a list that restarts at 1), so each instance restarts at its own
                // start instead of continuing the numbering of the instance before it
                for (int lvl = 0; lvl < 9; lvl++) {
                    sb.append("<w:lvlOverride w:ilvl=\"").append(lvl)
                            .append("\"><w:startOverride w:val=\"").append(Math.max(0, inst.starts[lvl]))
                            .append("\"/></w:lvlOverride>");
                }
            }
            sb.append("</w:num>");
        }
        sb.append("</w:numbering>");
        return sb.toString();
    }

    private static void appendAbstract(StringBuilder sb, int id, Numbering.Instance inst, StyleSheet styles) {
        Numbering.AbstractList def = inst.definition;
        sb.append("<w:abstractNum w:abstractNumId=\"").append(id).append("\">")
                .append("<w:multiLevelType w:val=\"hybridMultilevel\"/>");
        for (int lvl = 0; lvl < 9; lvl++) {
            Numbering.Level l = def.levels[lvl];
            String format = l != null ? l.format() : "decimal";
            String text = l != null ? l.text() : DEFAULT_TEXT[lvl];
            float left = l != null ? l.indentLeft() : 36f * (lvl + 1);
            float hanging = l != null ? l.hanging() : 18f;
            sb.append("<w:lvl w:ilvl=\"").append(lvl).append("\">")
                    .append("<w:start w:val=\"").append(Math.max(0, inst.starts[lvl])).append("\"/>")
                    .append("<w:numFmt w:val=\"").append(format).append("\"/>")
                    .append("<w:lvlText w:val=\"").append(Xml.esc(text)).append("\"/>")
                    .append("<w:lvlJc w:val=\"left\"/>")
                    .append("<w:pPr><w:ind w:left=\"").append(Xml.twips(left)).append("\" w:hanging=\"")
                    .append(Xml.twips(hanging)).append("\"/></w:pPr>");
            if (l != null && l.markerStyle() != null) {
                RunStyle m = l.markerStyle();
                sb.append("<w:rPr>");
                String font = markerFont(m, format, styles);
                if (font != null) {
                    String f = Xml.esc(font);
                    sb.append("<w:rFonts w:ascii=\"").append(f).append("\" w:hAnsi=\"").append(f)
                            .append("\" w:eastAsia=\"").append(f).append("\" w:cs=\"").append(f)
                            .append("\" w:hint=\"default\"/>");
                }
                sb.append(m.bold() ? "<w:b/>" : "<w:b w:val=\"0\"/>");
                sb.append(m.italic() ? "<w:i/>" : "<w:i w:val=\"0\"/>");
                if (m.rgb() != 0) {
                    sb.append("<w:color w:val=\"").append(Xml.hex(m.rgb())).append("\"/>");
                }
                int hp = Xml.halfPoints(m.size());
                sb.append("<w:sz w:val=\"").append(hp).append("\"/><w:szCs w:val=\"").append(hp).append("\"/>");
                sb.append("</w:rPr>");
            }
            sb.append("</w:lvl>");
        }
        sb.append("</w:abstractNum>");
    }

    // Exactly the values appendAbstract renders for one instance: per-level
    // format, text, start, twips-rounded indents and the rendered marker run
    // properties. Marker fields the rendering never emits are excluded, so
    // sharing an abstractNum cannot change the rendered numbering.
    private static String signature(Numbering.Instance inst, StyleSheet styles, StringBuilder sig) {
        sig.setLength(0);
        Numbering.AbstractList def = inst.definition;
        for (int lvl = 0; lvl < 9; lvl++) {
            Numbering.Level l = def.levels[lvl];
            if (l == null) {
                // Default decimal level: format, text and indents are fixed per
                // level (720 twips per level in, 360 hanging); only start varies.
                sig.append('N').append(Math.max(0, inst.starts[lvl])).append("|-");
                continue;
            }
            String format = l.format();
            appendField(sig, format);
            appendField(sig, l.text());
            sig.append(Math.max(0, inst.starts[lvl])).append(';')
                    .append(Xml.twips(l.indentLeft())).append(';')
                    .append(Xml.twips(l.hanging())).append(';');
            if (l.markerStyle() != null) {
                RunStyle m = l.markerStyle();
                sig.append('M');
                appendField(sig, markerFont(m, format, styles));
                sig.append(m.bold() ? 1 : 0).append(m.italic() ? 1 : 0).append(';')
                        .append(m.rgb()).append(';')
                        .append(Xml.halfPoints(m.size())).append(';');
            } else {
                sig.append('-');
            }
            sig.append('|');
        }
        return sig.toString();
    }

    private static String markerFont(RunStyle m, String format, StyleSheet styles) {
        return m.font() != null && ("bullet".equals(format) || !m.font().equals(styles.normal.font()))
                ? m.font() : null;
    }

    private static void appendField(StringBuilder sig, String value) {
        if (value == null) {
            sig.append("-1:;");
        } else {
            sig.append(value.length()).append(':').append(value).append(';');
        }
    }
}
