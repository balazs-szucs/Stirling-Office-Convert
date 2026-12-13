package stirling.software.officeconvert.topdf.docx;

import java.awt.Color;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import stirling.software.officeconvert.topdf.field.EqField;
import stirling.software.officeconvert.topdf.font.FontFace;
import stirling.software.officeconvert.topdf.io.ActiveContent;
import stirling.software.officeconvert.topdf.io.Relationship;
import stirling.software.officeconvert.topdf.pdf.TextStyle;

final class ContentReader {

    record Layer(ParaProps pPr, RunProps rPr, boolean styled) {}

    private static final class FieldState {
        final StringBuilder instr = new StringBuilder();
        boolean separated;
        String name = "";
        Inline.Link link;
        boolean computed;
        RunProps rp;
        final StringBuilder cached = new StringBuilder();
        List<Inline> resultOut;
        int resultSize;
    }

    private final DocxPackage pkg;

    private final String part;

    private final Deque<FieldState> fields = new ArrayDeque<>();

    private final DrawingReader drawings;

    private int depth;

    private int autonum;

    private int displayMath = -1;

    static final int MAX_DEPTH = 40;

    ContentReader(DocxPackage pkg, String part) {
        this.pkg = pkg;
        this.part = part;
        this.drawings = new DrawingReader(pkg, part, this);
    }

    String part() {
        return part;
    }

    List<Block> blocks(XEl container, Layer layer) {
        List<Block> out = new ArrayList<>();
        if (container == null) {
            return out;
        }
        if (++depth > MAX_DEPTH) {
            depth--;
            if (!container.kids.isEmpty() && pkg != null) {
                pkg.leftOut("Content nested more than " + MAX_DEPTH + " levels deep was left out");
            }
            return out;
        }
        try {
            for (XEl k : container.kids) {
                block(k, out, layer);
            }
        } finally {
            depth--;
        }
        return joinMarks(out);
    }

    // A deleted or hidden paragraph mark runs the paragraph into the next one, as Word's final view shows it
    static List<Block> joinMarks(List<Block> blocks) {
        List<Block> out = new ArrayList<>(blocks.size());
        Para pending = null;
        for (Block b : blocks) {
            if (pending != null && b instanceof Para next) {
                List<Inline> items = new ArrayList<>(pending.items);
                items.addAll(next.items);
                Para lead = pending.empty() || ParaFlow.hidden(pending) ? next : pending;
                Para joined = new Para(lead.pp, next.mark, items, lead.styleId, lead.label, lead.labelProps,
                        lead.level);
                joined.section = next.section;
                joined.heading = lead.heading;
                joined.joinsNext = next.joinsNext;
                b = joined;
                pending = null;
            } else if (pending != null) {
                out.add(pending);
                pending = null;
            }
            if (b instanceof Para p && p.joinsNext && p.section == null) {
                pending = p;
            } else {
                out.add(b);
            }
        }
        if (pending != null) {
            out.add(pending);
        }
        return out;
    }

    void block(XEl e, List<Block> out, Layer layer) {
        switch (e.name) {
            case "w:p" -> out.add(paragraph(e, layer));
            case "w:tbl" -> {
                TableBlock t = table(e);
                if (t != null) {
                    out.add(t);
                }
            }
            case "w:sdt" -> {
                XEl content = e.child("w:sdtContent");
                if (content != null) {
                    for (XEl k : content.kids) {
                        block(k, out, layer);
                    }
                }
            }
            case "w:customXml", "w:ins", "w:moveTo", "w:smartTag" -> {
                for (XEl k : e.kids) {
                    block(k, out, layer);
                }
            }
            default -> {
            }
        }
    }

    Para paragraph(XEl p, Layer layer) {
        XEl pPr = p.child("w:pPr");
        ParaProps direct = ParaProps.parse(pPr, pkg.theme);
        Styles styles = pkg.styles;
        String styleId = direct.styleId != null && styles.exists(direct.styleId) ? direct.styleId
                : styles.defaultParagraphStyle();
        ParaProps styled = styles.paragraph(styleId);
        Integer numId = direct.numId != null ? direct.numId : styled.numId;
        Integer ilvl = direct.ilvl != null ? direct.ilvl : styled.ilvl;
        ParaProps pp = new ParaProps();
        pp.mergeFrom(styles.defaultPara);
        if (layer != null) {
            pp.mergeFrom(layer.pPr());
        }
        Numbering.Level level = null;
        if (numId != null && numId > 0) {
            level = pkg.numbering.level(numId, ilvl == null ? 0 : ilvl);
        }
        // Numbering set by a style ranks above that style's ancestors and below the style itself; numbering set on the
        // paragraph ranks above every style
        boolean styleNumbering = direct.numId == null && direct.ilvl == null;
        if (level != null && styleNumbering) {
            ParaProps[] split = styles.paragraphAroundNumbering(styleId);
            pp.mergeFrom(split[0]);
            pp.mergeFrom(level.pPr);
            pp.mergeFrom(split[1]);
        } else {
            pp.mergeFrom(styled);
            if (level != null) {
                pp.mergeFrom(level.pPr);
            }
        }
        pp.mergeFrom(direct);
        pp.styleId = styleId;
        pp.numId = numId;
        pp.ilvl = ilvl;
        RunProps paraRun = baseRun(styleId, layer);
        RunProps mark = paraRun.copy();
        XEl markPr = pPr == null ? null : pPr.child("w:rPr");
        if (markPr != null) {
            RunProps markDirect = RunProps.parse(markPr, pkg.theme);
            if (markDirect.styleId != null) {
                mark.mergeFrom(styles.character(markDirect.styleId));
            }
            mark.mergeFrom(markDirect);
        }
        List<Inline> items = new ArrayList<>();
        int outerMath = displayMath;
        displayMath = MathReader.alone(p.kids) ? 0 : -1;
        try {
            inline(p.kids, items, paraRun, null);
        } finally {
            displayMath = outerMath;
        }
        boolean deleted = markPr != null && (markPr.child("w:del") != null || markPr.child("w:moveFrom") != null);
        String label = null;
        RunProps labelProps = null;
        if (level != null && !(deleted && items.stream().allMatch(i -> i instanceof Inline.Bookmark))) {
            String next = pkg.numbering.next(numId, ilvl == null ? 0 : ilvl);
            labelProps = mark.copy();
            labelProps.underline = null;
            labelProps.mergeFrom(level.rPr);
            if (next != null && !labelProps.hidden()) {
                label = next;
            }
        }
        Para para = new Para(pp, mark, items, styleId, label, labelProps, level);
        para.joinsNext = deleted || mark.hidden();
        if (pkg != null) {
            para.heading = pkg.heading(part, pp.outlineLvl);
        }
        if (pPr != null && pPr.child("w:sectPr") != null && !deleted) {
            para.section = SectionProps.parse(pPr.child("w:sectPr"));
        }
        return para;
    }

    private RunProps baseRun(String styleId, Layer layer) {
        RunProps rp = pkg.styles.defaultRun.copy();
        if (layer != null) {
            rp.mergeFrom(layer.rPr());
        }
        Float tableSize = rp.size;
        rp.mergeFrom(pkg.styles.paragraphRun(styleId));
        // Before Word 2013 a table style's font size wins over the Normal style's inside the table
        if (layer != null && layer.styled() && !pkg.settings.overrideTableStyleFontSize
                && pkg.settings.compatibilityMode < 15
                && Objects.equals(styleId, pkg.styles.defaultParagraphStyle())) {
            rp.size = tableSize;
        }
        rp.styleId = null;
        return rp;
    }

    private RunProps runProps(XEl rPr, RunProps paraRun) {
        if (rPr == null) {
            return paraRun;
        }
        RunProps direct = RunProps.parse(rPr, pkg.theme);
        RunProps rp = paraRun.copy();
        if (direct.styleId != null) {
            rp.mergeFrom(pkg.styles.character(direct.styleId));
        }
        rp.mergeFrom(direct);
        return rp;
    }

    void inline(List<XEl> kids, List<Inline> out, RunProps paraRun, Inline.Link link) {
        for (XEl k : kids) {
            switch (k.name) {
                case "w:r" -> run(k, out, paraRun, link);
                case "w:hyperlink" -> inline(k.kids, out, paraRun, hyperlink(k));
                case "w:fldSimple" -> simpleField(k, out, paraRun, link);
                case "w:ins", "w:moveTo", "w:customXml", "w:smartTag", "w:dir", "w:bdo" ->
                        inline(k.kids, out, paraRun, link);
                case "w:sdt" -> {
                    XEl content = k.child("w:sdtContent");
                    if (content != null) {
                        inline(content.kids, out, paraRun, link);
                    }
                }
                case "w:bookmarkStart" -> {
                    String name = k.attr("name");
                    if (name != null && !name.isEmpty()) {
                        out.add(new Inline.Bookmark(name));
                    }
                }
                case "m:oMathPara", "m:oMath" -> {
                    if (displayMath >= 0 && k.is("m:oMath")) {
                        if (MathReader.display(k, out, paraRun, link, drawings.fonts(), r -> runProps(r, paraRun),
                                displayMath == 0)) {
                            displayMath++;
                            continue;
                        }
                    }
                    if (!MathReader.read(k, out, paraRun, link, drawings.fonts(), r -> runProps(r, paraRun))) {
                        math(k, out, paraRun, link);
                    }
                }
                case "w:br", "w:cr", "w:tab" -> runChild(k, paraRun, out, link);
                case "w:ruby" -> runChild(k, paraRun, out, link);
                default -> {
                }
            }
        }
    }

    // Equations are written in Word's linear form (x+1)/2, y^2, with scripts raised; nothing is evaluated
    private void math(XEl e, List<Inline> out, RunProps paraRun, Inline.Link link) {
        math(e, out, paraRun, null, link);
    }

    private void math(XEl e, List<Inline> out, RunProps paraRun, String script, Inline.Link link) {
        if (e == null) {
            return;
        }
        boolean para = e.is("m:oMathPara");
        boolean firstEquation = true;
        for (XEl k : e.kids) {
            if (para && k.is("m:oMath")) {
                if (!firstEquation) {
                    out.add(new Inline.Break("textWrapping", paraRun));
                }
                firstEquation = false;
            }
            mathNode(k, out, paraRun, script, link);
        }
    }

    private void mathNode(XEl k, List<Inline> out, RunProps paraRun, String script, Inline.Link link) {
        switch (k.name) {
            case "m:r" -> {
                RunProps rp = runProps(k.child("w:rPr"), paraRun);
                if (rp.ascii == null && rp.asciiTheme == null || script != null) {
                    rp = rp.copy();
                    if (rp.ascii == null && rp.asciiTheme == null) {
                        rp.ascii = "Cambria Math";
                        rp.hAnsi = "Cambria Math";
                        rp.asciiTheme = null;
                        rp.hAnsiTheme = null;
                    }
                    if (script != null) {
                        rp.vertAlign = script;
                    }
                }
                for (XEl t : k.children("m:t")) {
                    text(t.text(), rp, out, link);
                }
            }
            case "w:r" -> run(k, out, paraRun, link);
            case "m:f" -> {
                grouped(k.child("m:num"), out, paraRun, script, link);
                mathText("/", out, paraRun, script, link);
                grouped(k.child("m:den"), out, paraRun, script, link);
            }
            case "m:sSup", "m:sSub", "m:sSubSup", "m:limLow", "m:limUpp" -> {
                math(k.child("m:e"), out, paraRun, script, link);
                scripts(k, out, paraRun, link);
            }
            case "m:sPre" -> {
                scripts(k, out, paraRun, link);
                math(k.child("m:e"), out, paraRun, script, link);
            }
            case "m:rad" -> {
                XEl deg = k.child("m:deg");
                if (deg != null && !mathText(deg).isBlank() && !mathFlag(k.child("m:radPr"), "m:degHide")) {
                    math(deg, out, paraRun, "superscript", link);
                }
                mathText("\u221A", out, paraRun, script, link);
                grouped(k.child("m:e"), out, paraRun, script, link);
            }
            case "m:nary" -> {
                XEl pr = k.child("m:naryPr");
                String chr = mathAttr(pr, "m:chr", "\u222B");
                mathText(chr, out, paraRun, script, link);
                if (!mathFlag(pr, "m:subHide")) {
                    math(k.child("m:sub"), out, paraRun, "subscript", link);
                }
                if (!mathFlag(pr, "m:supHide")) {
                    math(k.child("m:sup"), out, paraRun, "superscript", link);
                }
                math(k.child("m:e"), out, paraRun, script, link);
            }
            case "m:d" -> {
                XEl pr = k.child("m:dPr");
                mathText(mathAttr(pr, "m:begChr", "("), out, paraRun, script, link);
                String sep = mathAttr(pr, "m:sepChr", "|");
                boolean first = true;
                for (XEl part : k.children("m:e")) {
                    if (!first) {
                        mathText(sep, out, paraRun, script, link);
                    }
                    first = false;
                    math(part, out, paraRun, script, link);
                }
                mathText(mathAttr(pr, "m:endChr", ")"), out, paraRun, script, link);
            }
            case "m:acc" -> {
                math(k.child("m:e"), out, paraRun, script, link);
                mathText(mathAttr(k.child("m:accPr"), "m:chr", "\u0302"), out, paraRun, script, link);
            }
            case "m:func" -> {
                math(k.child("m:fName"), out, paraRun, script, link);
                mathText(" ", out, paraRun, script, link);
                math(k.child("m:e"), out, paraRun, script, link);
            }
            case "m:m" -> {
                boolean firstRow = true;
                for (XEl row : k.children("m:mr")) {
                    if (!firstRow) {
                        mathText("; ", out, paraRun, script, link);
                    }
                    firstRow = false;
                    boolean firstCell = true;
                    for (XEl cell : row.children("m:e")) {
                        if (!firstCell) {
                            mathText("  ", out, paraRun, script, link);
                        }
                        firstCell = false;
                        math(cell, out, paraRun, script, link);
                    }
                }
            }
            case "m:eqArr" -> {
                boolean first = true;
                for (XEl row : k.children("m:e")) {
                    if (!first) {
                        out.add(new Inline.Break("textWrapping", paraRun));
                    }
                    first = false;
                    math(row, out, paraRun, script, link);
                }
            }
            default -> {
                if (!k.name.endsWith("Pr")) {
                    math(k, out, paraRun, script, link);
                }
            }
        }
    }

    private void scripts(XEl k, List<Inline> out, RunProps paraRun, Inline.Link link) {
        math(k.child("m:sub"), out, paraRun, "subscript", link);
        math(k.child("m:lim"), out, paraRun, k.is("m:limUpp") ? "superscript" : "subscript", link);
        math(k.child("m:sup"), out, paraRun, "superscript", link);
    }

    private void grouped(XEl e, List<Inline> out, RunProps paraRun, String script, Inline.Link link) {
        String text = mathText(e);
        boolean wrap = text.codePoints().count() > 1 && text.codePoints().anyMatch(c -> !Character.isLetterOrDigit(c)
                && c != '.' && c != ',');
        if (wrap) {
            mathText("(", out, paraRun, script, link);
        }
        math(e, out, paraRun, script, link);
        if (wrap) {
            mathText(")", out, paraRun, script, link);
        }
    }

    private void mathText(String text, List<Inline> out, RunProps paraRun, String script, Inline.Link link) {
        if (text.isEmpty()) {
            return;
        }
        RunProps rp = paraRun.copy();
        if (rp.ascii == null && rp.asciiTheme == null) {
            rp.ascii = "Cambria Math";
            rp.hAnsi = "Cambria Math";
            rp.hAnsiTheme = null;
        }
        rp.vertAlign = script;
        text(text, rp, out, link);
    }

    private static String mathText(XEl e) {
        if (e == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (XEl t : e.descendants("m:t")) {
            sb.append(t.text());
        }
        return sb.toString();
    }

    private static String mathAttr(XEl pr, String name, String fallback) {
        XEl c = pr == null ? null : pr.child(name);
        if (c == null) {
            return fallback;
        }
        String v = c.attr("m:val", c.attr("val"));
        return v == null ? fallback : v;
    }

    private static boolean mathFlag(XEl pr, String name) {
        XEl c = pr == null ? null : pr.child(name);
        return c != null && Ooxml.flag(c.attr("m:val", c.attr("val")), true);
    }

    private Inline.Link hyperlink(XEl k) {
        String anchor = k.attr("anchor");
        String id = k.attr("r:id");
        String url = null;
        if (id != null) {
            Relationship r = pkg.relationship(part, id);
            url = r == null ? null : ActiveContent.hyperlink(r);
        }
        if (url == null && anchor == null) {
            return null;
        }
        return new Inline.Link(url, anchor);
    }

    private void simpleField(XEl k, List<Inline> out, RunProps paraRun, Inline.Link link) {
        String instr = k.attr("instr", "");
        String name = ActiveContent.fieldName(instr);
        if (ActiveContent.computedField(instr)) {
            XEl firstRun = k.child("w:r");
            RunProps rp = runProps(firstRun == null ? null : firstRun.child("w:rPr"), paraRun);
            out.add(new Inline.Field(name, rp, collectText(k), link, fieldFormat(instr), fieldArgument(instr)));
            return;
        }
        Inline.Link inner = name.equals("HYPERLINK") ? fieldLink(instr) : null;
        if (k.child("w:r") == null && !inInstruction() && computedParentAllowsOutput()) {
            String value = storedValue(instr);
            if (value != null) {
                text(value, runProps(null, paraRun), out, link);
                return;
            }
        }
        inline(k.kids, out, paraRun, inner != null ? inner : link);
    }

    private void equation(FieldState f, List<Inline> out, Inline.Link link) {
        String omml = EqField.omml(f.instr.toString(), "");
        if (omml == null) {
            return;
        }
        XEl zone;
        try {
            zone = XTree.parse(new java.io.ByteArrayInputStream(omml.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.io.IOException e) {
            return;
        }
        RunProps rp = f.rp;
        MathReader.read(zone, out, rp, link, drawings.fonts(), r -> r == null ? rp : runProps(r, rp));
    }

    private String storedValue(String instr) {
        return pkg == null ? null : pkg.fieldValues().text(tokens(instr));
    }

    // A page field's format switch picks its number format; applying it is formatting, not execution
    static String fieldArgument(String instr) {
        List<String> tokens = tokens(instr);
        return tokens.size() > 1 && !tokens.get(1).startsWith("\\") ? tokens.get(1) : null;
    }

    static String fieldFormat(String instr) {
        List<String> tokens = tokens(instr);
        for (int i = 0; i + 1 < tokens.size(); i++) {
            if (!tokens.get(i).equals("\\*")) {
                continue;
            }
            String f = switch (tokens.get(i + 1)) {
                case "ROMAN" -> "upperRoman";
                case "roman" -> "lowerRoman";
                case "ALPHABETIC" -> "upperLetter";
                case "alphabetic" -> "lowerLetter";
                case "Arabic" -> "decimal";
                case "ArabicDash" -> "numberInDash";
                case "Ordinal", "ordinal" -> "ordinal";
                case "CardText", "cardtext" -> "cardinalText";
                case "OrdText", "ordtext" -> "ordinalText";
                case "Hex", "hex" -> "hex";
                default -> null;
            };
            if (f != null) {
                return f;
            }
        }
        return null;
    }

    private static String collectText(XEl e) {
        StringBuilder sb = new StringBuilder();
        for (XEl t : e.descendants("w:t")) {
            sb.append(t.text());
        }
        return sb.toString();
    }

    static Inline.Link fieldLink(String instr) {
        String rest = instr.strip();
        int sp = rest.indexOf(' ');
        rest = sp < 0 ? "" : rest.substring(sp + 1).strip();
        String url = null;
        String anchor = null;
        List<String> tokens = tokens(rest);
        for (int i = 0; i < tokens.size(); i++) {
            String t = tokens.get(i);
            if (t.equalsIgnoreCase("\\l") && i + 1 < tokens.size()) {
                anchor = tokens.get(++i);
            } else if (t.startsWith("\\")) {
                if (t.length() == 2 && "otm".indexOf(Character.toLowerCase(t.charAt(1))) >= 0 && i + 1 < tokens.size()) {
                    i++;
                }
            } else if (url == null) {
                url = t;
            }
        }
        String safe = url == null ? null : stirling.software.officeconvert.topdf.pdf.SafeLinks.safeUrl(url);
        if (safe == null && anchor == null) {
            return null;
        }
        return new Inline.Link(safe, anchor);
    }

    private static String autonumSeparator(String instr) {
        List<String> t = tokens(instr);
        for (int i = 1; i + 1 < t.size(); i++) {
            if (t.get(i).equalsIgnoreCase("\\s") && !t.get(i + 1).isEmpty()) {
                return t.get(i + 1).substring(0, 1);
            }
        }
        return ".";
    }

    private static List<String> tokens(String s) {
        List<String> out = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '"') {
                int end = s.indexOf('"', i + 1);
                if (end < 0) {
                    end = s.length();
                }
                out.add(s.substring(i + 1, end));
                i = end + 1;
            } else {
                int end = i;
                while (end < s.length() && !Character.isWhitespace(s.charAt(end))) {
                    end++;
                }
                out.add(s.substring(i, end));
                i = end;
            }
        }
        return out;
    }

    private boolean inInstruction() {
        for (FieldState f : fields) {
            if (!f.separated) {
                return true;
            }
        }
        return false;
    }

    private Inline.Link fieldLinkInScope(Inline.Link link) {
        for (FieldState f : fields) {
            if (f.link != null) {
                return f.link;
            }
        }
        return link;
    }

    private void run(XEl r, List<Inline> out, RunProps paraRun, Inline.Link link) {
        RunProps rp = runProps(r.child("w:rPr"), paraRun);
        for (XEl k : r.kids) {
            switch (k.name) {
                case "w:fldChar" -> fieldChar(k, rp, out, link);
                case "w:instrText" -> {
                    if (!fields.isEmpty() && !fields.peek().separated) {
                        FieldState f = fields.peek();
                        if (f.instr.length() < 4096) {
                            f.instr.append(k.text());
                        }
                    }
                }
                default -> runChild(k, rp, out, link);
            }
        }
    }

    private void fieldChar(XEl k, RunProps rp, List<Inline> out, Inline.Link link) {
        String type = k.attr("fldCharType", "");
        switch (type) {
            case "begin" -> {
                if (fields.size() < 32) {
                    FieldState f = new FieldState();
                    f.rp = rp;
                    fields.push(f);
                }
            }
            case "separate" -> {
                if (!fields.isEmpty()) {
                    FieldState f = fields.peek();
                    separate(f);
                    f.resultOut = out;
                    f.resultSize = out.size();
                }
            }
            case "end" -> {
                if (!fields.isEmpty()) {
                    FieldState f = fields.pop();
                    boolean result = f.separated;
                    if (!f.separated) {
                        separate(f);
                    }
                    boolean empty = !result || f.resultOut == out && out.size() == f.resultSize;
                    if (empty && "EQ".equals(f.name) && !inInstruction() && computedParentAllowsOutput()) {
                        equation(f, out, fieldLinkInScope(link));
                    } else if (!result && "AUTONUM".equals(f.name) && !inInstruction() && computedParentAllowsOutput()) {
                        text(++autonum + autonumSeparator(f.instr.toString()), f.rp, out, fieldLinkInScope(link));
                    } else if (!result && !f.computed && !inInstruction() && computedParentAllowsOutput()) {
                        String value = storedValue(f.instr.toString());
                        if (value != null) {
                            text(value, f.rp, out, fieldLinkInScope(link));
                        }
                    }
                    if (f.computed && !inInstruction() && computedParentAllowsOutput()) {
                        out.add(new Inline.Field(f.name, f.rp, f.cached.toString(), fieldLinkInScope(link),
                                fieldFormat(f.instr.toString()), fieldArgument(f.instr.toString())));
                    }
                }
            }
            default -> {
            }
        }
    }

    private boolean computedParentAllowsOutput() {
        for (FieldState f : fields) {
            if (f.computed) {
                return false;
            }
        }
        return true;
    }

    private void separate(FieldState f) {
        f.separated = true;
        String instr = f.instr.toString();
        f.name = ActiveContent.fieldName(instr);
        f.computed = ActiveContent.computedField(instr);
        if (f.name.equals("HYPERLINK")) {
            f.link = fieldLink(instr);
        }
    }

    private boolean suppressed(RunProps rp) {
        if (fields.isEmpty()) {
            return false;
        }
        if (inInstruction()) {
            return true;
        }
        for (FieldState f : fields) {
            if (f.computed) {
                return true;
            }
        }
        return false;
    }

    private void cache(String text, RunProps rp) {
        for (FieldState f : fields) {
            if (f.computed) {
                if (f.cached.length() == 0) {
                    f.rp = rp;
                }
                f.cached.append(text);
                return;
            }
        }
    }

    private void runChild(XEl k, RunProps rp, List<Inline> out, Inline.Link outerLink) {
        Inline.Link link = fieldLinkInScope(outerLink);
        if (suppressed(rp)) {
            if (k.is("w:t") && !inInstruction()) {
                cache(k.text(), rp);
            }
            return;
        }
        switch (k.name) {
            case "w:t" -> text(preserve(k), rp, out, link);
            case "w:tab" -> out.add(new Inline.Tab(rp, link));
            case "w:br" -> {
                String type = k.attr("type", "textWrapping");
                String clear = k.attr("clear");
                if (type.equals("textWrapping") && clear != null && !clear.equals("none")) {
                    type = "clear";
                }
                out.add(new Inline.Break(type, rp));
            }
            case "w:cr" -> out.add(new Inline.Break("textWrapping", rp));
            case "w:noBreakHyphen" -> text("\u2011", rp, out, link);
            case "w:softHyphen" -> text("\u00AD", rp, out, link);
            case "w:sym" -> symbol(k, rp, out, link);
            case "w:footnoteReference", "w:endnoteReference" -> {
                Integer id = Ooxml.integer(k.attr("id"));
                if (id != null) {
                    boolean custom = Ooxml.flag(k.attr("customMarkFollows"), false);
                    out.add(new Inline.NoteRef(k.is("w:endnoteReference"), id, rp, custom ? "" : null));
                }
            }
            case "w:footnoteRef", "w:endnoteRef" -> out.add(new Inline.NoteMark(rp));
            case "w:separator" -> out.add(new Inline.Break("separator", rp));
            case "w:continuationSeparator" -> out.add(new Inline.Break("continuationSeparator", rp));
            case "w:pgNum" -> out.add(new Inline.Field("PAGE", rp, "", link, null));
            case "w:drawing" -> {
                for (XEl d : k.kids) {
                    Drawing dr = drawings.drawingML(d);
                    if (dr != null && !dr.hidden) {
                        out.add(new Inline.Obj(dr, rp, link));
                    }
                }
            }
            case "w:pict", "w:object" -> {
                Drawing dr = drawings.vml(k);
                if (dr != null && !dr.hidden) {
                    out.add(new Inline.Obj(dr, rp, link));
                }
            }
            case "w:ptab" -> out.add(new Inline.PTab(k.attr("alignment", "left"), k.attr("relativeTo", "margin"),
                    TabStop.leader(k.attr("leader")), rp));
            case "w:ruby" -> ruby(k, rp, out, link);
            default -> {
            }
        }
    }

    // Ruby: the annotation (furigana, pinyin) is set smaller above its base text as one cell, sized by
    // rubyPr/w:sz when present and half the base size otherwise; the cell grows its line above the shared
    // baseline, like an inline equation. A base that breaks -- at an explicit w:br/w:cr or because it is
    // wider than the text column -- stacks line by line inside the cell, the annotation sliced across the
    // lines in proportion to the base. A nested ruby is built by the same layout and set into the row
    // that holds it, so neither of its texts is lost. Only the base counts for line breaking, so
    // extraction reads the annotation and its base side by side at the base's place in the paragraph
    // (a null text marks a line break in the base; a nested element defers a nested ruby to layout)
    private record RubySeg(String text, RunProps rp, Float directSize, XEl nested, int depth) {}

    private record RubyPiece(String text, TextStyle style, float ascent,
            float descent, float width, MathBox box) {}

    private record RubyUnit(String text, TextStyle style, MathBox box, float width,
            float ascent, float descent) {}

    private record RubyRow(List<RubyPiece> pieces, float width, float ascent, float descent) {}

    private void ruby(XEl k, RunProps rp, List<Inline> out, Inline.Link link) {
        if (rp.hidden()) {
            return;
        }
        XEl baseEl = k.child("w:rubyBase");
        XEl textEl = k.child("w:rubyText");
        if (textEl == null) {
            textEl = k.child("w:rubytext");
        }
        List<RubySeg> baseSegs = rubySegments(baseEl, rp);
        List<RubySeg> rubySegs = rubySegments(textEl, rp);
        if (!rubyHasText(rubySegs)) {
            if (baseEl != null) {
                inline(baseEl.kids, out, rp, link);
            }
            return;
        }
        Float rubySize = rubyPrSize(k);
        if (!rubyHasText(baseSegs)) {
            RunProps plain = rp.copy();
            plain.size = rubySize != null ? rubySize : halfSize(rp.fontSize());
            plain.sizeCs = plain.size;
            plain.vertAlign = null;
            plain.position = null;
            inline(textEl.kids, out, plain, link);
            return;
        }
        Fonts fonts = drawings.fonts();
        if (fonts != null) {
            try {
                MathBox box = rubyBox(baseSegs, rubySegs, rubyAlign(k), rubySize, fonts, link);
                if (box != null && box.width > 0.1f && Float.isFinite(box.width) && Float.isFinite(box.ascent)
                        && Float.isFinite(box.descent)) {
                    Drawing d = new Drawing();
                    d.inline = true;
                    d.wrap = "inline";
                    d.width = box.width;
                    d.height = Math.max(0.1f, box.ascent + box.descent);
                    d.baselineDepth = Math.max(0, box.descent);
                    d.graphic = new Drawing.MathGraphic(box);
                    out.add(new Inline.Obj(d, rp, link));
                    return;
                }
            } catch (RuntimeException e) {
                // fall through to the inline reading-order fallback below
            }
        }
        rubyFallback(baseEl, textEl, rp, out, link, rubySize);
    }

    private void rubyFallback(XEl baseEl, XEl textEl, RunProps rp, List<Inline> out, Inline.Link link,
            Float rubySize) {
        if (textEl != null) {
            RunProps small = rp.copy();
            small.size = rubySize != null ? rubySize : halfSize(rp.fontSize());
            small.sizeCs = small.size;
            small.vertAlign = "superscript";
            small.position = null;
            inline(textEl.kids, out, small, link);
        }
        if (baseEl != null) {
            inline(baseEl.kids, out, rp, link);
        }
    }

    private static float halfSize(float size) {
        return Math.max(0.5f, Math.round(size * 0.5f * 2) / 2f);
    }

    private static Float rubyPrSize(XEl ruby) {
        XEl pr = ruby.child("w:rubyPr");
        if (pr == null) {
            return null;
        }
        Float s = halfPoints(pr.child("w:sz"));
        if (s == null) {
            XEl rPr = pr.child("w:rPr");
            s = rPr == null ? null : halfPoints(rPr.child("w:sz"));
        }
        return s != null && s > 0 ? Math.min(1638, s) : null;
    }

    private static Float halfPoints(XEl sz) {
        if (sz == null) {
            return null;
        }
        return Ooxml.halfPoints(sz.val());
    }

    private static String rubyAlign(XEl ruby) {
        XEl pr = ruby.child("w:rubyPr");
        XEl align = pr == null ? null : pr.child("w:rubyAlign");
        String v = align == null ? null : align.val();
        if (v == null) {
            return "center";
        }
        v = v.toLowerCase(Locale.ROOT);
        return switch (v) {
            case "left", "center", "distribute", "right" -> v;
            default -> "center";
        };
    }

    private List<RubySeg> rubySegments(XEl container, RunProps rp) {
        return rubySegments(container, rp, 0);
    }

    private List<RubySeg> rubySegments(XEl container, RunProps rp, int depth) {
        List<RubySeg> segs = new ArrayList<>();
        if (container != null) {
            rubyWalk(container.kids, rp, segs, depth);
        }
        return segs;
    }

    private static boolean rubyHasText(List<RubySeg> segs) {
        for (RubySeg s : segs) {
            if (s.nested() != null || s.text() != null && !s.text().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private void rubyWalk(List<XEl> kids, RunProps rp, List<RubySeg> segs, int depth) {
        if (depth > MAX_DEPTH) {
            return;
        }
        for (XEl e : kids) {
            switch (e.name) {
                case "w:r" -> {
                    XEl rPr = e.child("w:rPr");
                    RunProps rrp = runProps(rPr, rp);
                    Float direct = rPr == null ? null : RunProps.parse(rPr, pkg.theme).size;
                    for (XEl c : e.kids) {
                        if (!c.is("w:rPr")) {
                            rubyRunChild(c, rrp, direct, segs, depth);
                        }
                    }
                }
                case "w:ruby" -> {
                    if (depth <= MAX_DEPTH) {
                        segs.add(new RubySeg("", rp, null, e, depth + 1));
                    }
                }
                case "w:sdt" -> {
                    XEl content = e.child("w:sdtContent");
                    if (content != null) {
                        rubyWalk(content.kids, rp, segs, depth + 1);
                    }
                }
                case "w:hyperlink", "w:ins", "w:moveTo", "w:smartTag", "w:customXml", "w:dir", "w:bdo" ->
                        rubyWalk(e.kids, rp, segs, depth + 1);
                default -> {
                }
            }
        }
    }

    private void rubyRunChild(XEl c, RunProps rp, Float direct, List<RubySeg> segs, int depth) {
        if (rp.hidden()) {
            return;
        }
        switch (c.name) {
            case "w:t" -> rubySeg(clean(preserve(c)), rp, direct, segs);
            case "w:br", "w:cr" -> segs.add(new RubySeg(null, rp, direct, null, depth));
            case "w:tab" -> rubySeg(" ", rp, direct, segs);
            case "w:noBreakHyphen" -> rubySeg("\u2011", rp, direct, segs);
            case "w:softHyphen" -> rubySeg("\u00AD", rp, direct, segs);
            case "w:sym" -> {
                String ch = symChar(c);
                if (ch != null) {
                    RunProps sym = rp.copy();
                    String font = c.attr("font");
                    if (font != null) {
                        sym.ascii = font;
                        sym.hAnsi = font;
                        sym.eastAsia = font;
                        sym.cs = font;
                        sym.asciiTheme = null;
                        sym.hAnsiTheme = null;
                        sym.eastAsiaTheme = null;
                        sym.csTheme = null;
                    }
                    rubySeg(ch, sym, direct, segs);
                }
            }
            case "w:ruby" -> {
                if (depth <= MAX_DEPTH) {
                    segs.add(new RubySeg("", rp, null, c, depth + 1));
                }
            }
            default -> {
            }
        }
    }

    private static String symChar(XEl k) {
        String ch = k.attr("char");
        if (ch == null) {
            return null;
        }
        int code;
        try {
            code = Integer.parseInt(ch.trim(), 16);
        } catch (NumberFormatException e) {
            return null;
        }
        return code <= 0 || code > 0xFFFF ? null : String.valueOf((char) code);
    }

    private static void rubySeg(String text, RunProps rp, Float direct, List<RubySeg> segs) {
        if (!text.isEmpty()) {
            segs.add(new RubySeg(text, rp, direct, null, 0));
        }
    }

    private MathBox rubyBox(List<RubySeg> baseSegs, List<RubySeg> rubySegs, String align, Float rubySize,
            Fonts fonts, Inline.Link link) {
        long count = 0;
        for (RubySeg s : baseSegs) {
            count += s.nested() != null ? 1 : s.text() == null ? 0 : s.text().length();
        }
        for (RubySeg s : rubySegs) {
            count += s.nested() != null ? 1 : s.text() == null ? 0 : s.text().length();
        }
        if (count <= 0 || count > 20_000) {
            return null;
        }
        float baseSize = 12;
        for (RubySeg s : baseSegs) {
            if (s.rp() != null) {
                baseSize = s.rp().fontSize();
                break;
            }
        }
        List<RubySeg> sized = new ArrayList<>(rubySegs.size());
        for (RubySeg s : rubySegs) {
            RunProps rp = s.rp().copy();
            rp.vertAlign = null;
            rp.position = null;
            if (s.directSize() == null) {
                rp.size = rubySize != null ? rubySize : halfSize(s.rp().fontSize());
                rp.sizeCs = rp.size;
            }
            sized.add(new RubySeg(s.text(), rp, s.directSize(), s.nested(), s.depth()));
        }
        RubyRow rubyRow = rubyRow(sized, fonts, link);
        if (rubyRow.width <= 0) {
            return null;
        }
        // Base lines: split at explicit breaks, then wrap any line wider than the text column
        List<RubyRow> baseLines = new ArrayList<>();
        List<RubySeg> lineSegs = new ArrayList<>();
        float cap = rubyCap();
        for (RubySeg s : baseSegs) {
            if (s.text() == null) {
                if (rubyHasText(lineSegs)) {
                    baseLines.addAll(rubyWrap(rubyRow(lineSegs, fonts, link), cap));
                }
                lineSegs = new ArrayList<>();
            } else {
                lineSegs.add(s);
            }
        }
        if (rubyHasText(lineSegs)) {
            baseLines.addAll(rubyWrap(rubyRow(lineSegs, fonts, link), cap));
        }
        baseLines.removeIf(r -> r.width <= 0);
        if (baseLines.isEmpty()) {
            return null;
        }
        List<RubyUnit> annUnits = rubyUnits(rubyRow);
        List<List<RubyUnit>> baseUnits = new ArrayList<>(baseLines.size());
        int totalBase = 0;
        for (RubyRow r : baseLines) {
            List<RubyUnit> units = rubyUnits(r);
            baseUnits.add(units);
            totalBase += units.size();
        }
        float gap = Math.max(0.5f, Math.min(4f, baseSize * 0.06f));
        MathBox out = new MathBox();
        float cellW = 0;
        float top = 0;
        float y = 0;
        float prevBottom = 0;
        int baseSeen = 0;
        for (int i = 0; i < baseLines.size(); i++) {
            RubyRow baseRow = baseLines.get(i);
            int baseStart = baseSeen;
            baseSeen += baseUnits.get(i).size();
            int annStart = totalBase <= 0 ? 0
                    : Math.clamp((int) Math.round((double) annUnits.size() * baseStart / totalBase), 0, annUnits.size());
            int annEnd = i == baseLines.size() - 1 ? annUnits.size()
                    : Math.clamp((int) Math.round((double) annUnits.size() * baseSeen / totalBase), annStart,
                            annUnits.size());
            RubyRow annRow = rubyRowOf(annUnits.subList(annStart, annEnd));
            if (i > 0) {
                float annH = annRow.width > 0 ? annRow.ascent() + annRow.descent() : 0;
                y = prevBottom + gap + annH + gap + baseRow.ascent();
            }
            float cell = Math.max(baseRow.width, annRow.width);
            float annY = y;
            if (annRow.width > 0) {
                annY = y - (baseRow.ascent() + gap + annRow.descent());
                boolean distribute = align.equals("distribute") && cell > annRow.width() + 0.01f;
                float annX = distribute ? 0 : switch (align) {
                    case "left" -> 0;
                    case "right" -> cell - annRow.width();
                    default -> (cell - annRow.width()) / 2;
                };
                out.place(rubyPlaced(annRow, annX, distribute ? cell : annRow.width()), 0, annY);
                top = Math.min(top, annY - annRow.ascent());
            }
            float baseX = align.equals("left") ? 0
                    : align.equals("right") ? cell - baseRow.width() : (cell - baseRow.width()) / 2;
            out.place(rubyPlaced(baseRow, baseX, baseRow.width()), 0, y);
            top = Math.min(top, y - baseRow.ascent());
            cellW = Math.max(cellW, cell);
            prevBottom = y + baseRow.descent();
        }
        out.width = cellW;
        out.ascent = -top;
        out.descent = prevBottom;
        return out;
    }

    // The width a ruby cell may use before its base wraps inside the cell: the current section's text
    // column when one is already parsed, else the default section's. Paragraph indents and table cells
    // are only known at layout, so this is the column the cell starts in, not the exact line it lands on
    private float rubyCap() {
        if (pkg != null && !pkg.sections.isEmpty()) {
            return pkg.sections.get(pkg.sections.size() - 1).props().textWidth();
        }
        return new SectionProps().textWidth();
    }

    // A nested ruby set by the same layout as its outer one, sized from the run that holds it: one that
    // is in the annotation row has already been sized by the outer annotation, so its own reading is
    // set smaller still. Null when it has no base or no reading worth a box; the row then flattens it
    private MathBox rubyNestedBox(RubySeg seg, Fonts fonts, Inline.Link link) {
        if (seg.depth() > MAX_DEPTH) {
            return null;
        }
        XEl el = seg.nested();
        XEl baseEl = el.child("w:rubyBase");
        XEl textEl = el.child("w:rubyText");
        if (textEl == null) {
            textEl = el.child("w:rubytext");
        }
        List<RubySeg> baseSegs = rubySegments(baseEl, seg.rp(), seg.depth());
        List<RubySeg> annSegs = rubySegments(textEl, seg.rp(), seg.depth());
        if (!rubyHasText(baseSegs) || !rubyHasText(annSegs)) {
            return null;
        }
        try {
            MathBox box = rubyBox(baseSegs, annSegs, rubyAlign(el), rubyPrSize(el), fonts, link);
            if (box != null && box.width > 0.1f && Float.isFinite(box.width) && Float.isFinite(box.ascent)
                    && Float.isFinite(box.descent)) {
                return box;
            }
        } catch (RuntimeException e) {
            // fall through to the flattened reading of the nested ruby
        }
        return null;
    }

    // The nested ruby's base then its reading, both as plain segments of the holding row, for when no
    // nested box could be built: every text survives, only the stacking is lost
    private List<RubySeg> rubyFlattened(RubySeg seg) {
        XEl el = seg.nested();
        List<RubySeg> flat = new ArrayList<>(rubySegments(el.child("w:rubyBase"), seg.rp(), seg.depth()));
        XEl textEl = el.child("w:rubyText");
        if (textEl == null) {
            textEl = el.child("w:rubytext");
        }
        Float size = rubyPrSize(el);
        for (RubySeg s : rubySegments(textEl, seg.rp(), seg.depth())) {
            RunProps rp = s.rp().copy();
            rp.vertAlign = null;
            rp.position = null;
            if (s.directSize() == null) {
                rp.size = size != null ? size : halfSize(s.rp().fontSize());
                rp.sizeCs = rp.size;
            }
            flat.add(new RubySeg(s.text(), rp, s.directSize(), s.nested(), s.depth()));
        }
        return flat;
    }

    private RubyRow rubyRow(List<RubySeg> segs, Fonts fonts, Inline.Link link) {
        List<RubyPiece> pieces = new ArrayList<>();
        float ascent = 0;
        float descent = 0;
        StringBuilder text = null;
        TextStyle style = null;
        float pieceAsc = 0;
        float pieceDesc = 0;
        for (RubySeg seg : segs) {
            if (seg.nested() != null) {
                if (text != null && text.length() > 0) {
                    String t = text.toString();
                    pieces.add(new RubyPiece(t, style, pieceAsc, pieceDesc, style.width(t), null));
                }
                text = null;
                style = null;
                pieceAsc = 0;
                pieceDesc = 0;
                MathBox nested = rubyNestedBox(seg, fonts, link);
                if (nested != null) {
                    pieces.add(new RubyPiece("", null, nested.ascent, nested.descent, nested.width, nested));
                    ascent = Math.max(ascent, nested.ascent);
                    descent = Math.max(descent, nested.descent);
                } else {
                    RubyRow flat = rubyRow(rubyFlattened(seg), fonts, link);
                    pieces.addAll(flat.pieces());
                    ascent = Math.max(ascent, flat.ascent());
                    descent = Math.max(descent, flat.descent());
                }
                continue;
            }
            // A break seg only reaches a row built from the annotation, where it reads as a space;
            // base rows are split at breaks before they are built
            String s = seg.text() == null ? " " : seg.text();
            if (Boolean.TRUE.equals(seg.rp().caps)) {
                s = s.toUpperCase(Locale.ROOT);
            }
            for (int i = 0; i < s.length();) {
                int cp = s.codePointAt(i);
                int n = Character.charCount(cp);
                Fonts.Slot slot = Fonts.slot(cp, seg.rp());
                boolean cs = slot == Fonts.Slot.COMPLEX;
                boolean bold = cs ? Boolean.TRUE.equals(seg.rp().boldCs != null ? seg.rp().boldCs : seg.rp().bold)
                        : seg.rp().isBold();
                boolean italic = cs
                        ? Boolean.TRUE.equals(seg.rp().italicCs != null ? seg.rp().italicCs : seg.rp().italic)
                        : seg.rp().isItalic();
                FontFace face = fonts.face(fonts.family(seg.rp(), slot),
                        bold, italic);
                boolean neutral = cp == ' ' || cp == 0x00A0 || cp == 0x00AD || cp == 0x200B
                        || Character.getType(cp) == Character.FORMAT;
                if (!neutral && !face.covers(cp)) {
                    face = fonts.fallback(cp, face);
                }
                float nominal = cs ? seg.rp().fontSizeCs() : seg.rp().fontSize();
                RunProps rp = seg.rp().copy();
                rp.vertAlign = null;
                rp.position = null;
                Look look = Look.of(face, rp, nominal, link, Color.BLACK, fonts.emulation(face));
                if (style == null || !style.equals(look.style())) {
                    if (text != null && text.length() > 0) {
                        String t = text.toString();
                        pieces.add(new RubyPiece(t, style, pieceAsc, pieceDesc, style.width(t), null));
                    }
                    text = new StringBuilder();
                    style = look.style();
                    pieceAsc = 0;
                    pieceDesc = 0;
                }
                text.appendCodePoint(cp);
                pieceAsc = Math.max(pieceAsc, look.ascent());
                pieceDesc = Math.max(pieceDesc, look.descent());
                ascent = Math.max(ascent, look.ascent());
                descent = Math.max(descent, look.descent());
                i += n;
            }
        }
        if (text != null && text.length() > 0) {
            String t = text.toString();
            pieces.add(new RubyPiece(t, style, pieceAsc, pieceDesc, style.width(t), null));
        }
        float width = 0;
        for (RubyPiece p : pieces) {
            width += p.width();
        }
        return new RubyRow(pieces, width, ascent, descent);
    }

    private MathBox rubyPlaced(RubyRow row, float x0, float targetWidth) {
        MathBox box = new MathBox();
        box.width = targetWidth;
        box.ascent = row.ascent();
        box.descent = row.descent();
        float x = x0;
        if (targetWidth > row.width() + 0.01f) {
            // distribute: stretch the annotation across the wider base, one glyph cluster at a time so
            // a combining mark or a joined sequence is never separated from its base letter. A single
            // cluster has nothing to spread between, so it is centred over the base instead of
            // sticking to its left edge
            List<RubyUnit> units = rubyUnits(row);
            if (units.size() == 1) {
                RubyUnit u = units.get(0);
                rubyPlaceUnit(box, u, x0 + (targetWidth - u.width()) / 2);
                return box;
            }
            float extra = units.size() > 1 ? (targetWidth - row.width()) / (units.size() - 1) : 0;
            for (RubyUnit u : units) {
                rubyPlaceUnit(box, u, x);
                x += u.width() + extra;
            }
            return box;
        }
        for (RubyPiece p : row.pieces()) {
            if (p.box() != null) {
                box.place(p.box(), x, 0);
            } else {
                box.ops.add(new Op.Text(x, 0, p.text(), p.style()));
            }
            x += p.width();
        }
        return box;
    }

    private static void rubyPlaceUnit(MathBox box, RubyUnit unit, float x) {
        if (unit.box() != null) {
            box.place(unit.box(), x, 0);
        } else {
            box.ops.add(new Op.Text(x, 0, unit.text(), unit.style()));
        }
    }

    // The row as placeable units: one per glyph cluster in text pieces, one per nested box
    private static List<RubyUnit> rubyUnits(RubyRow row) {
        List<RubyUnit> units = new ArrayList<>();
        for (RubyPiece p : row.pieces()) {
            if (p.box() != null) {
                units.add(new RubyUnit("", null, p.box(), p.width(), p.ascent(), p.descent()));
                continue;
            }
            String t = p.text();
            for (int i = 0; i < t.length();) {
                int end = rubyClusterEnd(t, i);
                String cluster = t.substring(i, end);
                units.add(new RubyUnit(cluster, p.style(), null, p.style().width(cluster), p.ascent(), p.descent()));
                i = end;
            }
        }
        return units;
    }

    private static RubyRow rubyRowOf(List<RubyUnit> units) {
        List<RubyPiece> pieces = new ArrayList<>();
        float width = 0;
        float ascent = 0;
        float descent = 0;
        StringBuilder text = null;
        TextStyle style = null;
        float pieceAsc = 0;
        float pieceDesc = 0;
        for (RubyUnit u : units) {
            width += u.width();
            ascent = Math.max(ascent, u.ascent());
            descent = Math.max(descent, u.descent());
            if (u.box() != null) {
                if (text != null && text.length() > 0) {
                    pieces.add(new RubyPiece(text.toString(), style, pieceAsc, pieceDesc,
                            style.width(text.toString()), null));
                    text = null;
                    style = null;
                }
                pieces.add(new RubyPiece("", null, u.ascent(), u.descent(), u.width(), u.box()));
                pieceAsc = 0;
                pieceDesc = 0;
            } else {
                if (style == null || !style.equals(u.style())) {
                    if (text != null && text.length() > 0) {
                        pieces.add(new RubyPiece(text.toString(), style, pieceAsc, pieceDesc,
                                style.width(text.toString()), null));
                    }
                    text = new StringBuilder();
                    style = u.style();
                    pieceAsc = 0;
                    pieceDesc = 0;
                }
                text.append(u.text());
                pieceAsc = Math.max(pieceAsc, u.ascent());
                pieceDesc = Math.max(pieceDesc, u.descent());
            }
        }
        if (text != null && text.length() > 0) {
            pieces.add(new RubyPiece(text.toString(), style, pieceAsc, pieceDesc, style.width(text.toString()), null));
        }
        return new RubyRow(pieces, width, ascent, descent);
    }

    // Wrap a base row at the column width: at spaces and between CJK glyphs where the text allows a
    // break, otherwise hard at the width, so no line of a multi-line base runs past the column. A
    // nested box is one unit and is never split
    private static List<RubyRow> rubyWrap(RubyRow row, float cap) {
        if (row.width <= cap + 0.01f) {
            return List.of(row);
        }
        List<RubyUnit> units = rubyUnits(row);
        List<RubyRow> lines = new ArrayList<>();
        List<RubyUnit> cur = new ArrayList<>();
        float curW = 0;
        for (int i = 0; i < units.size(); i++) {
            RubyUnit u = units.get(i);
            if (!cur.isEmpty() && curW + u.width > cap) {
                int brk = -1;
                for (int k = 1; k < cur.size(); k++) {
                    if (rubyBreakAfter(cur.get(k - 1), cur.get(k))) {
                        brk = k;
                    }
                }
                if (brk > 0 && brk < cur.size()) {
                    lines.add(rubyRowOf(rubyTrimmed(cur.subList(0, brk))));
                    cur = new ArrayList<>(cur.subList(brk, cur.size()));
                    curW = 0;
                    for (RubyUnit rest : cur) {
                        curW += rest.width();
                    }
                } else if (brk == cur.size() && rubyBreakAfter(cur.get(cur.size() - 1), u)) {
                    lines.add(rubyRowOf(rubyTrimmed(cur)));
                    cur = new ArrayList<>();
                    curW = 0;
                } else {
                    lines.add(rubyRowOf(rubyTrimmed(cur)));
                    cur = new ArrayList<>();
                    curW = 0;
                }
            }
            if (cur.isEmpty() && u.box() == null && u.text().isBlank()) {
                continue;
            }
            cur.add(u);
            curW += u.width();
        }
        if (!cur.isEmpty()) {
            lines.add(rubyRowOf(rubyTrimmed(cur)));
        }
        lines.removeIf(r -> r.width <= 0);
        return lines.isEmpty() ? List.of(row) : lines;
    }

    private static List<RubyUnit> rubyTrimmed(List<RubyUnit> units) {
        int end = units.size();
        while (end > 0) {
            RubyUnit u = units.get(end - 1);
            if (u.box() == null && u.text().isBlank()) {
                end--;
            } else {
                break;
            }
        }
        return new ArrayList<>(units.subList(0, end));
    }

    private static boolean rubyBreakAfter(RubyUnit a, RubyUnit b) {
        if (a.box() != null) {
            return true;
        }
        String at = a.text();
        if (at.isEmpty()) {
            return false;
        }
        int last = at.codePointBefore(at.length());
        if (last == ' ' || last == '-' || last == '\u2011') {
            return true;
        }
        if (rubyCjk(last)) {
            return true;
        }
        return b != null && b.box() == null && !b.text().isEmpty() && rubyCjk(b.text().codePointAt(0));
    }

    private static boolean rubyCjk(int cp) {
        return cp >= 0x2E80 && cp <= 0x9FFF || cp >= 0xAC00 && cp <= 0xD7AF
                || cp >= 0xF900 && cp <= 0xFAFF || cp >= 0xFF00 && cp <= 0xFF60;
    }

    // The end of the glyph cluster beginning at i: its base code point plus following combining marks,
    // variation selectors, emoji modifiers and joined (ZWJ) code points, kept together when a
    // distributed annotation spaces its glyphs out
    private static int rubyClusterEnd(String s, int i) {
        int end = i + Character.charCount(s.codePointAt(i));
        int prev = s.codePointBefore(end);
        while (end < s.length()) {
            int cp = s.codePointAt(end);
            int type = Character.getType(cp);
            boolean join = type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK
                    || type == Character.COMBINING_SPACING_MARK || cp == 0x200D || prev == 0x200D
                    || cp >= 0xFE00 && cp <= 0xFE0F || cp >= 0xE0100 && cp <= 0xE01EF
                    || cp >= 0x1F3FB && cp <= 0x1F3FF;
            if (!join) {
                break;
            }
            prev = cp;
            end += Character.charCount(cp);
        }
        return end;
    }

    private static String preserve(XEl t) {
        String s = t.text();
        if ("preserve".equals(t.attr("xml:space"))) {
            return s;
        }
        return s.strip();
    }

    private void text(String s, RunProps rp, List<Inline> out, Inline.Link link) {
        if (s.isEmpty()) {
            return;
        }
        String clean = clean(s);
        if (!clean.isEmpty()) {
            out.add(new Inline.Text(clean, rp, link));
        }
    }

    private static String clean(String s) {
        StringBuilder sb = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            char r = c;
            if (c == '\n' || c == '\r' || c == '\t') {
                r = ' ';
            } else if (c < 0x20 || (c >= 0xFFF0 && c <= 0xFFFF)) {
                r = 0;
            }
            if (r != c && sb == null) {
                sb = new StringBuilder(s.length());
                sb.append(s, 0, i);
            }
            if (sb != null && r != 0) {
                sb.append(r);
            }
        }
        return sb == null ? s : sb.toString();
    }

    private void symbol(XEl k, RunProps rp, List<Inline> out, Inline.Link link) {
        String font = k.attr("font");
        String ch = k.attr("char");
        if (ch == null) {
            return;
        }
        int code;
        try {
            code = Integer.parseInt(ch.trim(), 16);
        } catch (NumberFormatException e) {
            return;
        }
        if (code <= 0 || code > 0xFFFF) {
            return;
        }
        RunProps sym = rp.copy();
        if (font != null) {
            sym.ascii = font;
            sym.hAnsi = font;
            sym.eastAsia = font;
            sym.cs = font;
            sym.asciiTheme = null;
            sym.hAnsiTheme = null;
            sym.eastAsiaTheme = null;
            sym.csTheme = null;
        }
        out.add(new Inline.Text(String.valueOf((char) code), sym, link));
    }

    TableBlock table(XEl tbl) {
        TableProps direct = TableProps.parse(tbl.child("w:tblPr"), pkg.theme);
        TableStyle style = pkg.styles.table(direct.styleId);
        TableProps tp = new TableProps();
        tp.mergeFrom(style.base.tblPr);
        tp.mergeFrom(direct);
        tp.styleId = direct.styleId;
        List<Float> gridCols = new ArrayList<>();
        XEl grid = tbl.child("w:tblGrid");
        if (grid != null) {
            for (XEl g : grid.children("w:gridCol")) {
                gridCols.add(Math.max(0, Ooxml.twips(g.attr("w"), 0)));
            }
        }
        float[] gridArr = new float[gridCols.size()];
        for (int i = 0; i < gridArr.length; i++) {
            gridArr[i] = gridCols.get(i);
        }
        TableBlock t = new TableBlock(tp, gridArr);
        List<XEl> rows = new ArrayList<>();
        collectRows(tbl, rows);
        if (rows.isEmpty()) {
            return null;
        }
        int rowCount = rows.size();
        int rowBand = tp.rowBand == null || tp.rowBand < 1 ? 1 : tp.rowBand;
        int colBand = tp.colBand == null || tp.colBand < 1 ? 1 : tp.colBand;
        int headingRows = Math.max(1, headingRows(rows, style));
        for (int ri = 0; ri < rowCount; ri++) {
            XEl tr = rows.get(ri);
            RowProps rp = new RowProps();
            rp.mergeFrom(style.base.trPr);
            rp.apply(tr.child("w:trPr"));
            TableBlock.Row row = new TableBlock.Row(rp);
            XEl ex = tr.child("w:tblPrEx");
            if (ex != null) {
                row.exceptions = TableProps.parse(ex, pkg.theme);
            }
            List<XEl> cells = new ArrayList<>();
            collectCells(tr, cells);
            int col = rp.gridBefore == null ? 0 : Math.max(0, rp.gridBefore);
            int cellCount = cells.size();
            for (int ci = 0; ci < cellCount; ci++) {
                XEl tc = cells.get(ci);
                CellProps directCell = CellProps.parse(tc.child("w:tcPr"), pkg.theme);
                int span = directCell.gridSpan == null ? 1 : directCell.gridSpan;
                List<String> conds = conditions(tp, ri, rowCount, col, span, gridArr.length, ci, cellCount,
                        rp, rowBand, colBand, headingRows);
                TableStyle.Part merged = new TableStyle.Part();
                merged.mergeFrom(style.base);
                for (String c : TableStyle.ORDER) {
                    if (conds.contains(c)) {
                        TableStyle.Part part = style.conditional.get(c);
                        if (part != null) {
                            merged.mergeFrom(part);
                        }
                    }
                }
                CellProps cp = merged.tcPr.copy();
                cp.mergeFrom(directCell);
                cp.gridSpan = span;
                Layer layer = new Layer(merged.pPr, merged.rPr, direct.styleId != null);
                if ("continue".equals(directCell.hMerge) && !row.cells.isEmpty()) {
                    TableBlock.Cell previous = row.cells.get(row.cells.size() - 1);
                    previous.span += span;
                    previous.cp.gridSpan = previous.span;
                    if (directCell.right != null) {
                        previous.cp.right = directCell.right;
                    }
                    col += span;
                    continue;
                }
                List<Block> content = trailingMark(blocks(tc, layer));
                for (Block b : content) {
                    if (b instanceof Para para) {
                        para.items.removeIf(ContentReader::pageBreak);
                    }
                }
                TableBlock.Cell cell = new TableBlock.Cell(cp, content);
                cell.col = col;
                cell.span = span;
                row.cells.add(cell);
                col += span;
            }
            t.rows.add(row);
        }
        return t;
    }

    // Word ignores page and column breaks inside a table cell
    private static boolean pageBreak(Inline in) {
        return in instanceof Inline.Break b && ("page".equals(b.type()) || "column".equals(b.type()));
    }

    // Word gives no line to the empty paragraph that must follow a nested table at the end of a cell
    static List<Block> trailingMark(List<Block> content) {
        int n = content.size();
        if (n >= 2 && content.get(n - 1) instanceof Para p && p.empty() && p.section == null
                && content.get(n - 2) instanceof TableBlock) {
            return new ArrayList<>(content.subList(0, n - 1));
        }
        return content;
    }

    private static List<String> conditions(TableProps tp, int ri, int rows, int col, int span, int gridCols, int ci,
            int cells, RowProps rp, int rowBand, int colBand, int headingRows) {
        List<String> out = new ArrayList<>();
        boolean firstRow = Boolean.TRUE.equals(tp.firstRow) && ri < headingRows;
        boolean lastRow = Boolean.TRUE.equals(tp.lastRow) && ri == rows - 1;
        boolean firstCol = Boolean.TRUE.equals(tp.firstCol) && ci == 0;
        boolean lastCol = Boolean.TRUE.equals(tp.lastCol) && ci == cells - 1;
        out.add("wholeTable");
        if (!Boolean.TRUE.equals(tp.noVBand)) {
            int c = ci - (Boolean.TRUE.equals(tp.firstCol) ? 1 : 0);
            if (!firstCol && !lastCol && c >= 0) {
                out.add((c / colBand) % 2 == 0 ? "band1Vert" : "band2Vert");
            }
        }
        if (!Boolean.TRUE.equals(tp.noHBand)) {
            int r = ri - (Boolean.TRUE.equals(tp.firstRow) ? headingRows : 0);
            if (!firstRow && !lastRow && r >= 0) {
                out.add((r / rowBand) % 2 == 0 ? "band1Horz" : "band2Horz");
            }
        }
        if (firstCol) {
            out.add("firstCol");
        }
        if (lastCol) {
            out.add("lastCol");
        }
        if (firstRow) {
            out.add("firstRow");
        }
        if (lastRow) {
            out.add("lastRow");
        }
        if (firstRow && firstCol) {
            out.add("nwCell");
        }
        if (firstRow && lastCol) {
            out.add("neCell");
        }
        if (lastRow && firstCol) {
            out.add("swCell");
        }
        if (lastRow && lastCol) {
            out.add("seCell");
        }
        return out;
    }

    private static int headingRows(List<XEl> rows, TableStyle style) {
        int n = 0;
        for (XEl tr : rows) {
            RowProps rp = new RowProps();
            rp.mergeFrom(style.base.trPr);
            rp.apply(tr.child("w:trPr"));
            if (!Boolean.TRUE.equals(rp.header)) {
                break;
            }
            n++;
        }
        return n;
    }

    private static void collectRows(XEl e, List<XEl> out) {
        for (XEl k : e.kids) {
            switch (k.name) {
                case "w:tr" -> {
                    XEl trPr = k.child("w:trPr");
                    if (trPr == null || trPr.child("w:del") == null && trPr.child("w:moveFrom") == null) {
                        out.add(k);
                    }
                }
                case "w:sdt" -> {
                    XEl c = k.child("w:sdtContent");
                    if (c != null) {
                        collectRows(c, out);
                    }
                }
                case "w:customXml", "w:ins", "w:moveTo" -> collectRows(k, out);
                default -> {
                }
            }
        }
    }

    private static void collectCells(XEl e, List<XEl> out) {
        for (XEl k : e.kids) {
            switch (k.name) {
                case "w:tc" -> {
                    XEl tcPr = k.child("w:tcPr");
                    if (tcPr == null || tcPr.child("w:cellDel") == null) {
                        out.add(k);
                    }
                }
                case "w:sdt" -> {
                    XEl c = k.child("w:sdtContent");
                    if (c != null) {
                        collectCells(c, out);
                    }
                }
                case "w:customXml", "w:ins", "w:moveTo" -> collectCells(k, out);
                default -> {
                }
            }
        }
    }
}
