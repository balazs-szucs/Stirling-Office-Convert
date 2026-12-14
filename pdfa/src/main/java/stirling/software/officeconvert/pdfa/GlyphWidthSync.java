package stirling.software.officeconvert.pdfa;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDCIDFont;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;
import org.apache.pdfbox.pdmodel.font.PDFontFactory;
import org.apache.pdfbox.pdmodel.font.PDSimpleFont;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType3Font;

import stirling.software.officeconvert.extract.PdfFiles;

/** Rewrites a font dictionary's widths from its embedded program when the two disagree by more than the
 *  PDF/A tolerance of one glyph-space unit. Fonts whose widths already agree are left untouched. Runs after
 *  every step that can create, rebuild or compact a font program, so the widths it writes describe the
 *  program that is actually saved. */
final class GlyphWidthSync {

    private static final double TOLERANCE = 1;

    private GlyphWidthSync() {}

    static void run(PDDocument doc, FontUsage usage, Report report) throws IOException {
        List<COSDictionary> fonts = new ArrayList<>();
        Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (COSDictionary d : usage.codes().keySet()) {
            if (d != null && seen.add(d)) {
                fonts.add(d);
            }
        }
        CosWalk.walk(doc, b -> {
            if (b instanceof COSDictionary d && isTopFont(d) && seen.add(d)) {
                fonts.add(d);
            }
        });
        boolean changed = false;
        for (COSDictionary d : fonts) {
            PdfFiles.stopIfInterrupted();
            try {
                changed |= sync(d, usage);
            } catch (IOException | RuntimeException e) {
                PdfFiles.stopIfInterrupted();
            }
        }
        if (changed) {
            report.warn("Synchronized glyph widths in the font dictionaries with the embedded font programs");
        }
    }

    private static boolean isTopFont(COSDictionary d) {
        COSName subtype = d.getCOSName(COSName.SUBTYPE);
        return COSName.TYPE0.equals(subtype) || COSName.TRUE_TYPE.equals(subtype) || COSName.TYPE1.equals(subtype)
                || COSName.MM_TYPE1.equals(subtype);
    }

    private static boolean sync(COSDictionary dict, FontUsage usage) throws IOException {
        PDFont font;
        try {
            font = PDFontFactory.createFont(dict);
        } catch (IOException | RuntimeException e) {
            PdfFiles.stopIfInterrupted();
            return false;
        }
        if (font instanceof PDType3Font || font.isDamaged()) {
            return false;
        }
        if (font instanceof PDType0Font t0) {
            return syncType0(t0, dict, usage);
        }
        if (font instanceof PDSimpleFont simple) {
            return syncSimple(simple, dict);
        }
        return false;
    }

    private static boolean syncSimple(PDSimpleFont font, COSDictionary dict) throws IOException {
        PDFontDescriptor fd = font.getFontDescriptor();
        if (!FontCheck.embedded(fd)) {
            return false;
        }
        COSArray widths = ContentGraph.array(dict.getDictionaryObject(COSName.WIDTHS));
        int first = dict.getInt(COSName.FIRST_CHAR, -1);
        if (widths == null || first < 0) {
            return false;
        }
        StrictGlyphs strict = null;
        if (font instanceof PDTrueTypeFont tt) {
            if (tt.getTrueTypeFont() == null) {
                return false;
            }
            strict = StrictGlyphs.of(dict, fd != null && fd.isSymbolic(), tt.getTrueTypeFont());
            if (strict == null) {
                return false;
            }
        }
        boolean changed = false;
        for (int i = 0; i < widths.size(); i++) {
            PdfFiles.stopIfInterrupted();
            int code = first + i;
            if (code < 0 || code > 255) {
                continue;
            }
            if (!(widths.getObject(i) instanceof COSNumber num)) {
                continue;
            }
            if (!present(font, strict, code)) {
                continue;
            }
            double program;
            try {
                program = FontCheck.programWidth(font, code);
            } catch (IOException | RuntimeException e) {
                continue;
            }
            if (Double.isNaN(program) || Double.isInfinite(program)) {
                continue;
            }
            if (Math.abs(num.floatValue() - program) <= TOLERANCE) {
                continue;
            }
            widths.set(i, COSInteger.get(Math.max(0, Math.round(program))));
            changed = true;
        }
        return changed;
    }

    private static boolean present(PDSimpleFont font, StrictGlyphs strict, int code) {
        try {
            if (font instanceof PDTrueTypeFont tt) {
                int gid = tt.codeToGID(code);
                return gid > 0 && (strict == null || strict.gid(code) == gid);
            }
            return FontCheck.present(font, code);
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static boolean syncType0(PDType0Font font, COSDictionary dict, FontUsage usage) throws IOException {
        PDCIDFont cid = font.getDescendantFont();
        if (cid == null || FontCheck.isDamaged(cid) || !FontCheck.embedded(cid.getFontDescriptor())) {
            return false;
        }
        COSBase encoding = dict.getDictionaryObject(COSName.ENCODING);
        if (encoding instanceof COSName n && n.getName().endsWith("-V")) {
            return false;
        }
        COSDictionary cidDict = cid.getCOSObject();
        TreeMap<Integer, Float> explicit = parseW(cidDict);
        TreeSet<Integer> codes = new TreeSet<>();
        Set<Integer> used = usage.codes().get(dict);
        if (used != null) {
            codes.addAll(used);
        }
        if (isIdentity(font, encoding)) {
            codes.addAll(explicit.keySet());
        }
        TreeMap<Integer, Long> updates = new TreeMap<>();
        for (int code : codes) {
            PdfFiles.stopIfInterrupted();
            try {
                if (!FontCheck.present(font, code)) {
                    continue;
                }
                double program = FontCheck.programWidth(font, code);
                if (Double.isNaN(program) || Double.isInfinite(program)) {
                    continue;
                }
                if (Math.abs(font.getWidth(code) - program) <= TOLERANCE) {
                    continue;
                }
                updates.put(cid.codeToCID(code), Math.max(0, Math.round(program)));
            } catch (IOException | RuntimeException e) {
                PdfFiles.stopIfInterrupted();
            }
        }
        if (updates.isEmpty()) {
            return false;
        }
        TreeMap<Integer, Float> merged = new TreeMap<>(explicit);
        updates.forEach((c, w) -> merged.put(c, w.floatValue()));
        cidDict.setItem(COSName.W, buildW(merged));
        return true;
    }

    private static boolean isIdentity(PDType0Font font, COSBase encoding) {
        if (encoding instanceof COSName n && n.getName().startsWith("Identity")) {
            return true;
        }
        try {
            return font.getCMap() != null && font.getCMap().getName() != null
                    && font.getCMap().getName().startsWith("Identity");
        } catch (RuntimeException e) {
            return false;
        }
    }

    static TreeMap<Integer, Float> parseW(COSDictionary cidDict) {
        TreeMap<Integer, Float> widths = new TreeMap<>();
        COSArray w = ContentGraph.array(cidDict.getDictionaryObject(COSName.W));
        if (w == null) {
            return widths;
        }
        int i = 0;
        while (i < w.size()) {
            if (!(w.getObject(i) instanceof COSNumber firstNum)) {
                i++;
                continue;
            }
            int first = firstNum.intValue();
            if (i + 1 >= w.size()) {
                break;
            }
            COSBase next = w.getObject(i + 1);
            if (next instanceof COSArray list) {
                for (int j = 0; j < list.size(); j++) {
                    if (list.getObject(j) instanceof COSNumber num && first >= 0) {
                        widths.put(first + j, num.floatValue());
                    }
                }
                i += 2;
            } else if (next instanceof COSNumber lastNum && i + 2 < w.size()
                    && w.getObject(i + 2) instanceof COSNumber value && lastNum.intValue() >= first
                    && lastNum.intValue() - first < 1_000_000) {
                for (int c = first; c <= lastNum.intValue(); c++) {
                    widths.put(c, value.floatValue());
                }
                i += 3;
            } else {
                i++;
            }
        }
        return widths;
    }

    private static COSArray buildW(TreeMap<Integer, Float> widths) {
        COSArray out = new COSArray();
        List<Map.Entry<Integer, Float>> entries = new ArrayList<>(widths.entrySet());
        int i = 0;
        while (i < entries.size()) {
            int start = entries.get(i).getKey();
            int end = start;
            boolean same = true;
            float firstValue = entries.get(i).getValue();
            while (i + 1 < entries.size() && entries.get(i + 1).getKey() == end + 1) {
                i++;
                end++;
                if (entries.get(i).getValue() != firstValue) {
                    same = false;
                }
            }
            if (end > start && same) {
                out.add(COSInteger.get(start));
                out.add(COSInteger.get(end));
                out.add(width(firstValue));
            } else {
                out.add(COSInteger.get(start));
                COSArray values = new COSArray();
                for (int c = start; c <= end; c++) {
                    values.add(width(widths.get(c)));
                }
                out.add(values);
            }
            i++;
        }
        return out;
    }

    private static COSBase width(float v) {
        return v == Math.rint(v) ? COSInteger.get((long) v) : new COSFloat(v);
    }
}
