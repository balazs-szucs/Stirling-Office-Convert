package stirling.software.officeconvert.pdfa;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDFormContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;

final class ButtonAppearances {

    private static final COSName OFF = COSName.getPDFName("Off");

    private static final Pattern DA_FONT = Pattern.compile("/(\\S+)\\s+([0-9]*\\.?[0-9]+)\\s+Tf");
    private static final Pattern DA_CMYK = Pattern.compile(
            "(-?[0-9]*\\.?[0-9]+)\\s+(-?[0-9]*\\.?[0-9]+)\\s+(-?[0-9]*\\.?[0-9]+)\\s+(-?[0-9]*\\.?[0-9]+)\\s+k");
    private static final Pattern DA_RGB = Pattern.compile(
            "(-?[0-9]*\\.?[0-9]+)\\s+(-?[0-9]*\\.?[0-9]+)\\s+(-?[0-9]*\\.?[0-9]+)\\s+rg");
    private static final Pattern DA_GREY = Pattern.compile("(-?[0-9]*\\.?[0-9]+)\\s+g(?![a-zA-Z])");

    private ButtonAppearances() {}

    static void run(PDDocument doc, COSDictionary widget, Report report) throws IOException {
        COSDictionary ap = ContentGraph.dict(widget.getDictionaryObject(COSName.AP));
        if (ap != null && drawn(ap.getDictionaryObject(COSName.N))) {
            alignState(widget, ap, report);
            return;
        }
        COSBase flags = inherited(widget, COSName.FF);
        int bits = flags instanceof COSNumber number ? number.intValue() : 0;
        boolean push = (bits & (1 << 16)) != 0;
        boolean radio = !push && (bits & (1 << 15)) != 0;
        PDRectangle rect =
                new org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget(widget).getRectangle();
        if (rect == null || rect.getWidth() <= 0 || rect.getHeight() <= 0) {
            return;
        }
        ap = ap == null ? new COSDictionary() : ap;
        if (push) {
            ap.setItem(COSName.N, drawPush(doc, rect, widget).getCOSObject());
            widget.setItem(COSName.AP, ap);
            if (widget.getDictionaryObject(COSName.AS) == null) {
                widget.setItem(COSName.AS, OFF);
            }
            report.warn("Generated the appearance of a push button");
            return;
        }
        COSBase value = inherited(widget, COSName.V);
        String valueName = value instanceof COSName name ? name.getName()
                : value instanceof COSString s ? s.getString() : null;
        COSName state = widget.getCOSName(COSName.AS);
        String optOn = optExport(widget);
        String on;
        if (state != null && !OFF.equals(state)) {
            on = state.getName();
        } else if (optOn != null) {
            on = optOn;
        } else if (valueName != null && !OFF.getName().equals(valueName)) {
            on = valueName;
        } else {
            on = "Yes";
        }
        boolean checked;
        if (state != null) {
            // Where /V and /AS differ, /AS is the deciding entry (ISO 32000-2 12.7.5.2.4).
            checked = !OFF.equals(state);
        } else if (radio && optOn != null) {
            checked = optOn.equals(valueName) && radioChosen(widget, optOn, (bits & (1 << 25)) != 0);
        } else {
            checked = valueName != null && !OFF.getName().equals(valueName);
        }
        COSDictionary states = new COSDictionary();
        states.setItem(OFF, draw(doc, rect, radio, false, widget).getCOSObject());
        states.setItem(COSName.getPDFName(on), draw(doc, rect, radio, true, widget).getCOSObject());
        ap.setItem(COSName.N, states);
        widget.setItem(COSName.AP, ap);
        widget.setItem(COSName.AS, COSName.getPDFName(checked ? on : OFF.getName()));
        report.warn("Generated the on and off appearances of a " + (radio ? "radio button" : "checkbox"));
    }

    private static boolean drawn(COSBase normal) {
        if (normal instanceof COSStream) {
            return true;
        }
        if (!(normal instanceof COSDictionary states) || states.size() == 0) {
            return false;
        }
        for (COSName k : states.keySet()) {
            if (!(states.getDictionaryObject(k) instanceof COSStream)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The export value {@code /Opt} assigns to this widget, by its position among its parent's
     * {@code /Kids} (ISO 32000-2 Table 220: one entry per kid widget, in kid order). A pair entry
     * contributes its export string. Null when the field declares no usable {@code /Opt}.
     */
    private static String optExport(COSDictionary widget) {
        COSDictionary[] parentAndKids = parentOf(widget);
        if (parentAndKids == null) {
            return null;
        }
        return optExportAt(parentAndKids[0], kidsIndex(parentAndKids[0], widget));
    }

    private static String optExportAt(COSDictionary parent, int index) {
        if (index < 0) {
            return null;
        }
        COSArray opt = ContentGraph.array(inherited(parent, COSName.OPT));
        if (opt == null || index >= opt.size()) {
            return null;
        }
        COSBase entry = opt.getObject(index);
        if (entry instanceof COSArray pair && pair.size() > 0) {
            entry = pair.getObject(0);
        }
        if (entry instanceof COSString s) {
            return s.getString().isEmpty() ? null : s.getString();
        }
        return entry instanceof COSName name ? name.getName() : null;
    }

    /**
     * In a radio group without RadiosInUnison at most one button is on (Table 229): of the
     * buttons sharing this export value, one carrying it as its {@code /AS} wins; failing that,
     * the first button without an {@code /AS}. With RadiosInUnison they turn on together.
     */
    private static boolean radioChosen(COSDictionary widget, String on, boolean unison) {
        if (unison) {
            return true;
        }
        COSDictionary[] parentAndKids = parentOf(widget);
        if (parentAndKids == null) {
            return true;
        }
        COSDictionary parent = parentAndKids[0];
        COSArray kids = ContentGraph.array(parent.getDictionaryObject(COSName.KIDS));
        int mine = kidsIndex(parent, widget);
        for (int i = 0; kids != null && i < kids.size(); i++) {
            if (i == mine) {
                continue;
            }
            COSDictionary sibling = ContentGraph.dict(kids.getObject(i));
            if (sibling == null) {
                continue;
            }
            COSName siblingAs = sibling.getCOSName(COSName.AS);
            if (siblingAs != null && on.equals(siblingAs.getName())) {
                return false;
            }
            if (i < mine && siblingAs == null && on.equals(optExportAt(parent, i))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Repair a button whose stored value and displayed state disagree: fillers that write
     * {@code /V} without touching {@code /AS} (or write both as strings) leave a checked
     * value drawn unchecked. When the normal appearance is a state dictionary, the widget's
     * own state keys say which appearance each value selects, so {@code /AS} (and a
     * string-typed {@code /V}) can be aligned to {@code /V} without losing the artwork.
     * A value with no matching state is left alone: its appearance cannot be invented here.
     */
    private static void alignState(COSDictionary widget, COSDictionary ap, Report report) {
        COSBase flags = inherited(widget, COSName.FF);
        int bits = flags instanceof org.apache.pdfbox.cos.COSNumber number ? number.intValue() : 0;
        if ((bits & (1 << 16)) != 0) {
            return;
        }
        COSDictionary normal = ContentGraph.dict(ap.getDictionaryObject(COSName.N));
        if (normal == null || !normal.containsKey(OFF)) {
            return;
        }
        COSDictionary holder = inheritedDict(widget, COSName.V);
        COSBase raw = holder == null ? null : holder.getDictionaryObject(COSName.V);
        String value = raw instanceof COSName name ? name.getName()
                : raw instanceof org.apache.pdfbox.cos.COSString s ? s.getString() : null;
        if (value == null || value.isEmpty()) {
            return;
        }
        boolean radio = (bits & (1 << 15)) != 0;
        COSName want;
        if (OFF.getName().equals(value)) {
            want = OFF;
        } else if (radio) {
            want = normal.containsKey(COSName.getPDFName(value)) ? COSName.getPDFName(value) : OFF;
            // Kids sharing one on-state name cannot be told apart by the group value: when a
            // sibling already shows it, this kid's stored state is the distinction, so leave
            // it alone (RadiosInUnison excepted, where every such kid shows the value).
            if (!OFF.equals(want) && (bits & (1 << 25)) == 0 && siblingShows(widget, want)) {
                return;
            }
        } else {
            if (!normal.containsKey(COSName.getPDFName(value))) {
                return;
            }
            want = COSName.getPDFName(value);
        }
        if (raw instanceof org.apache.pdfbox.cos.COSString) {
            holder.setItem(COSName.V, want);
        }
        COSBase current = widget.getDictionaryObject(COSName.AS);
        String shown = current instanceof COSName name ? name.getName()
                : current instanceof org.apache.pdfbox.cos.COSString s ? s.getString() : null;
        if (!want.getName().equals(shown)) {
            widget.setItem(COSName.AS, want);
            report.warn("Aligned the " + (radio ? "radio button" : "checkbox")
                    + " appearance state with its stored value");
        }
    }

    /** Whether a sibling kid widget already carries {@code want} as its appearance state. */
    private static boolean siblingShows(COSDictionary widget, COSName want) {
        COSDictionary[] parentAndKids = parentOf(widget);
        if (parentAndKids == null) {
            return false;
        }
        COSArray kids = ContentGraph.array(parentAndKids[0].getDictionaryObject(COSName.KIDS));
        for (int i = 0; kids != null && i < kids.size(); i++) {
            COSDictionary sibling = ContentGraph.dict(kids.getObject(i));
            if (sibling != null && sibling != widget && want.equals(sibling.getCOSName(COSName.AS))) {
                return true;
            }
        }
        return false;
    }

    private static COSDictionary inheritedDict(COSDictionary widget, COSName key) {
        COSDictionary field = widget;
        for (int depth = 0; field != null && depth < 64; depth++) {
            if (field.getDictionaryObject(key) != null) {
                return field;
            }
            field = ContentGraph.dict(field.getDictionaryObject(COSName.PARENT));
        }
        return null;
    }

    /** {field dictionary holding the /Kids array, the array's owner} or null for a merged widget. */
    private static COSDictionary[] parentOf(COSDictionary widget) {
        COSDictionary child = widget;
        for (int depth = 0; depth < 64; depth++) {
            COSDictionary parent = ContentGraph.dict(child.getDictionaryObject(COSName.PARENT));
            if (parent == null) {
                return null;
            }
            if (kidsIndex(parent, child) >= 0) {
                return new COSDictionary[] {parent};
            }
            child = parent;
        }
        return null;
    }

    private static int kidsIndex(COSDictionary parent, COSDictionary child) {
        COSArray kids = ContentGraph.array(parent.getDictionaryObject(COSName.KIDS));
        if (kids == null) {
            return -1;
        }
        for (int i = 0; i < kids.size(); i++) {
            if (kids.getObject(i) == child) {
                return i;
            }
        }
        return -1;
    }

    static COSBase inherited(COSDictionary widget, COSName key) {
        COSDictionary field = widget;
        for (int depth = 0; field != null && depth < 64; depth++) {
            COSBase value = field.getDictionaryObject(key);
            if (value != null) {
                return value;
            }
            field = ContentGraph.dict(field.getDictionaryObject(COSName.PARENT));
        }
        return null;
    }

    private record Da(String font, float size, float[] colour) {}

    private static Da daOf(COSDictionary widget) {
        COSBase raw = inherited(widget, COSName.DA);
        String da = raw instanceof COSString s ? s.getString() : null;
        String font = "Helv";
        float size = 0f;
        float[] colour = null;
        if (da != null) {
            Matcher fm = DA_FONT.matcher(da);
            if (fm.find()) {
                font = fm.group(1);
                size = Float.parseFloat(fm.group(2));
            }
            colour = lastColour(da);
        }
        return new Da(font, size, colour);
    }

    private static float[] lastColour(String da) {
        float[] best = null;
        int bestAt = -1;
        Matcher m = DA_CMYK.matcher(da);
        while (m.find()) {
            if (m.start() > bestAt) {
                bestAt = m.start();
                best = new float[] {f(m, 1), f(m, 2), f(m, 3), f(m, 4)};
            }
        }
        m = DA_RGB.matcher(da);
        while (m.find()) {
            if (m.start() > bestAt) {
                bestAt = m.start();
                best = new float[] {f(m, 1), f(m, 2), f(m, 3)};
            }
        }
        m = DA_GREY.matcher(da);
        while (m.find()) {
            if (m.start() > bestAt) {
                bestAt = m.start();
                best = new float[] {f(m, 1)};
            }
        }
        return best;
    }

    private static float f(Matcher m, int group) {
        return Float.parseFloat(m.group(group));
    }

    private static float[] colourArray(COSDictionary dict, COSName key) {
        COSArray array = dict == null ? null : ContentGraph.array(dict.getDictionaryObject(key));
        if (array == null || (array.size() != 1 && array.size() != 3 && array.size() != 4)) {
            return null;
        }
        float[] colour = new float[array.size()];
        for (int i = 0; i < array.size(); i++) {
            COSBase part = array.getObject(i);
            colour[i] = part instanceof COSNumber n ? n.floatValue() : 0f;
        }
        return colour;
    }

    private static void stroke(PDFormContentStream content, float[] colour) throws IOException {
        switch (colour.length) {
            case 1 -> content.setStrokingColor(colour[0]);
            case 3 -> content.setStrokingColor(colour[0], colour[1], colour[2]);
            default -> content.setStrokingColor(colour[0], colour[1], colour[2], colour[3]);
        }
    }

    private static void fill(PDFormContentStream content, float[] colour) throws IOException {
        switch (colour.length) {
            case 1 -> content.setNonStrokingColor(colour[0]);
            case 3 -> content.setNonStrokingColor(colour[0], colour[1], colour[2]);
            default -> content.setNonStrokingColor(colour[0], colour[1], colour[2], colour[3]);
        }
    }

    /**
     * The {@code /MK} background and border frame: {@code /BG} filled, {@code /BC} stroked at the
     * {@code /BS} width (an underline style strokes only the bottom edge). Without either colour
     * the historical plain black frame is drawn. Bevelled/inset ({@code /B}/{@code /I}) and dashed
     * ({@code /D}) border styles are stroked solid for now.
     */
    private static void frame(PDFormContentStream content, COSDictionary widget, boolean round,
            float w, float h) throws IOException {
        COSDictionary mk = ContentGraph.dict(widget.getDictionaryObject(COSName.MK));
        COSDictionary bs = ContentGraph.dict(widget.getDictionaryObject(COSName.BS));
        float[] bg = colourArray(mk, COSName.getPDFName("BG"));
        float[] bc = colourArray(mk, COSName.getPDFName("BC"));
        float bw = 1f;
        COSBase width = bs == null ? null : bs.getDictionaryObject(COSName.getPDFName("W"));
        if (width instanceof COSNumber n) {
            bw = Math.max(0f, n.floatValue());
        }
        COSName style = bs == null ? null : bs.getCOSName(COSName.getPDFName("S"));
        boolean underline = style != null && "U".equals(style.getName());
        float min = Math.min(w, h);
        if (bg != null) {
            fill(content, bg);
            if (round) {
                circle(content, w / 2, h / 2, Math.max(0, min / 2 - 1));
                content.fill();
            } else {
                content.addRect(0, 0, w, h);
                content.fill();
            }
        }
        if (bc != null) {
            if (bw <= 0) {
                return;
            }
            stroke(content, bc);
            content.setLineWidth(bw);
            if (underline) {
                content.moveTo(0, bw / 2);
                content.lineTo(w, bw / 2);
                content.stroke();
            } else if (round) {
                circle(content, w / 2, h / 2, Math.max(0, min / 2 - 1 - bw / 2));
                content.stroke();
            } else {
                content.addRect(bw / 2, bw / 2, Math.max(0, w - bw), Math.max(0, h - bw));
                content.stroke();
            }
            return;
        }
        if (bg != null) {
            return;
        }
        content.setStrokingColor(0f);
        content.setLineWidth(Math.max(0.5f, min / 16));
        if (round) {
            circle(content, w / 2, h / 2, Math.max(0, min / 2 - 1));
        } else {
            content.addRect(1, 1, Math.max(0, w - 2), Math.max(0, h - 2));
        }
        content.stroke();
    }

    private static PDFormXObject draw(PDDocument doc, PDRectangle rect, boolean radio, boolean checked,
            COSDictionary widget) throws IOException {
        PDFormXObject form = new PDFormXObject(doc);
        float w = rect.getWidth();
        float h = rect.getHeight();
        form.setBBox(new PDRectangle(w, h));
        form.setResources(new PDResources());
        Da da = daOf(widget);
        try (PDFormContentStream content = new PDFormContentStream(form)) {
            frame(content, widget, radio, w, h);
            if (checked) {
                mark(content, widget, radio, w, h, da);
            }
        }
        return form;
    }

    /**
     * The on-state mark: the widget's own {@code /MK /CA} ZapfDingbats character
     * ({@code 4} check, {@code l} circle, {@code 8} cross, {@code u} diamond, {@code n} square,
     * {@code H} star), drawn as vectors in the {@code /DA} colour; a check for check boxes and a
     * filled circle for radio buttons when the caption names no style.
     */
    private static void mark(PDFormContentStream content, COSDictionary widget, boolean radio,
            float w, float h, Da da) throws IOException {
        COSDictionary mk = ContentGraph.dict(widget.getDictionaryObject(COSName.MK));
        COSBase ca = mk == null ? null : mk.getDictionaryObject(COSName.getPDFName("CA"));
        String caption = ca instanceof COSString s ? s.getString() : null;
        char style = caption != null && !caption.isEmpty() ? caption.charAt(0) : 0;
        float min = Math.min(w, h);
        float cx = w / 2, cy = h / 2;
        float[] colour = da.colour() != null ? da.colour() : new float[] {0f};
        switch (style) {
            case '8' -> {
                stroke(content, colour);
                content.setLineWidth(Math.max(0.5f, min / 10));
                float d = min * 0.25f;
                content.moveTo(cx - d, cy - d);
                content.lineTo(cx + d, cy + d);
                content.stroke();
                content.moveTo(cx - d, cy + d);
                content.lineTo(cx + d, cy - d);
                content.stroke();
            }
            case 'n' -> {
                fill(content, colour);
                float d = min * 0.22f;
                content.addRect(cx - d, cy - d, 2 * d, 2 * d);
                content.fill();
            }
            case 'u' -> {
                fill(content, colour);
                float d = min * 0.3f;
                content.moveTo(cx, cy + d);
                content.lineTo(cx + d, cy);
                content.lineTo(cx, cy - d);
                content.lineTo(cx - d, cy);
                content.closePath();
                content.fill();
            }
            case 'H' -> {
                fill(content, colour);
                float outer = min * 0.32f, inner = outer * 0.382f;
                for (int i = 0; i < 10; i++) {
                    double a = Math.PI / 2 + i * Math.PI / 5;
                    float r = i % 2 == 0 ? outer : inner;
                    float x = cx + (float) (r * Math.cos(a)), y = cy + (float) (r * Math.sin(a));
                    if (i == 0) {
                        content.moveTo(x, y);
                    } else {
                        content.lineTo(x, y);
                    }
                }
                content.closePath();
                content.fill();
            }
            case 'l' -> {
                fill(content, colour);
                circle(content, cx, cy, min / 4);
                content.fill();
            }
            case '4' -> check(content, colour, w, h);
            default -> {
                if (radio) {
                    fill(content, colour);
                    circle(content, cx, cy, min / 4);
                    content.fill();
                } else {
                    check(content, colour, w, h);
                }
            }
        }
    }

    private static void check(PDFormContentStream content, float[] colour, float w, float h)
            throws IOException {
        stroke(content, colour);
        content.setLineWidth(Math.max(0.5f, Math.min(w, h) / 16));
        content.moveTo(w * 0.2f, h * 0.5f);
        content.lineTo(w * 0.4f, h * 0.25f);
        content.lineTo(w * 0.8f, h * 0.8f);
        content.stroke();
    }

    private static PDFormXObject drawPush(PDDocument doc, PDRectangle rect, COSDictionary widget)
            throws IOException {
        PDFormXObject form = new PDFormXObject(doc);
        float w = rect.getWidth();
        float h = rect.getHeight();
        form.setBBox(new PDRectangle(w, h));
        PDResources resources = new PDResources();
        form.setResources(resources);
        Da da = daOf(widget);
        try (PDFormContentStream content = new PDFormContentStream(form)) {
            frame(content, widget, false, w, h);
            COSDictionary mk = ContentGraph.dict(widget.getDictionaryObject(COSName.MK));
            COSBase ca = mk == null ? null : mk.getDictionaryObject(COSName.getPDFName("CA"));
            String caption = ca instanceof COSString s ? s.getString() : null;
            if (caption != null && !caption.isEmpty()) {
                PDType1Font font = new PDType1Font(standard14(da.font()));
                resources.put(COSName.getPDFName(da.font()), font);
                float size = da.size() > 0 ? da.size() : Math.max(4f, Math.min(14f, (h - 4) * 0.6f));
                if (da.colour() != null) {
                    fill(content, da.colour());
                } else {
                    content.setNonStrokingColor(0f);
                }
                float tw = font.getStringWidth(caption) / 1000 * size;
                content.beginText();
                content.setFont(font, size);
                content.newLineAtOffset(Math.max(0, (w - tw) / 2), Math.max(0, (h - size * 0.7f) / 2));
                content.showText(caption);
                content.endText();
            }
        }
        return form;
    }

    private static Standard14Fonts.FontName standard14(String daFont) {
        if (daFont.contains("Cour")) {
            return Standard14Fonts.FontName.COURIER;
        }
        if (daFont.contains("TiRo") || daFont.contains("Times")) {
            return Standard14Fonts.FontName.TIMES_ROMAN;
        }
        if (daFont.contains("ZaDb") || daFont.contains("Zapf")) {
            return Standard14Fonts.FontName.ZAPF_DINGBATS;
        }
        if (daFont.contains("Symb") || daFont.contains("Symbol")) {
            return Standard14Fonts.FontName.SYMBOL;
        }
        return Standard14Fonts.FontName.HELVETICA;
    }

    private static void circle(PDFormContentStream content, float x, float y, float r) throws IOException {
        float c = r * 0.55228475f;
        content.moveTo(x + r, y);
        content.curveTo(x + r, y + c, x + c, y + r, x, y + r);
        content.curveTo(x - c, y + r, x - r, y + c, x - r, y);
        content.curveTo(x - r, y - c, x - c, y - r, x, y - r);
        content.curveTo(x + c, y - r, x + r, y - c, x + r, y);
        content.closePath();
    }
}
