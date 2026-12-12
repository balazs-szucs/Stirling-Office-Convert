package stirling.software.officeconvert.pdfa;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType3Font;

import stirling.software.officeconvert.extract.PdfFiles;

final class Type3Repair {

    private static final int MAX_WIDTHS = 4096;

    private Type3Repair() {}

    static void run(PDDocument doc, PDType3Font font, Set<Integer> codes, PdfALevel level, Report report)
            throws IOException {
        COSDictionary procs = new COSDictionary();
        if (font.getCharProcs() != null) {
            procs.addAll(font.getCharProcs());
        }
        purgeNonStreams(procs, report);
        font.getCOSObject().setItem(COSName.CHAR_PROCS, procs);
        ownEncoding(font);
        Declared declared = Declared.of(font.getCOSObject());
        Map<Integer, COSName> names = new TreeMap<>();
        Map<Integer, COSStream> glyphs = new TreeMap<>();
        Map<Integer, List<Object>> tokens = new TreeMap<>();
        Map<Integer, Float> widths = new TreeMap<>();
        for (int code : codes) {
            PdfFiles.stopIfInterrupted();
            String glyphName = glyphName(font, code);
            COSName name = glyphName == null ? null : COSName.getPDFName(glyphName);
            COSStream glyph = name == null ? null
                    : procs.getDictionaryObject(name) instanceof COSStream s ? s : null;
            List<Object> parsed = glyph == null ? null
                    : new ArrayList<>(ContentTokens.parse(List.of(glyph)));
            names.put(code, name);
            glyphs.put(code, glyph);
            tokens.put(code, parsed);
            widths.put(code, width(font, code, declared, parsed));
        }
        ensureWidths(font.getCOSObject(), declared, codes, widths, level);
        for (int code : codes) {
            PdfFiles.stopIfInterrupted();
            float width = widths.get(code);
            COSName name = names.get(code);
            COSStream glyph = glyphs.get(code);
            if (glyph == null) {
                name = COSName.getPDFName("Missing" + code);
                glyph = doc.getDocument().createCOSStream();
                ContentTokens.write(glyph, List.of(number(width, level),
                        COSInteger.ZERO, Operator.getOperator("d0")));
                procs.setItem(name, glyph);
                difference(font, code, name);
                report.warn("Gave a missing Type3 glyph an empty appearance with its original advance");
                continue;
            }
            List<Object> repairedTokens = normalized(tokens.get(code), width, font, level);
            COSStream repaired = doc.getDocument().createCOSStream();
            repaired.addAll(glyph);
            String base = "Repaired" + code;
            int suffix = 0;
            name = COSName.getPDFName(base);
            while (procs.containsKey(name)) {
                name = COSName.getPDFName(base + "_" + ++suffix);
            }
            ContentTokens.write(repaired, repairedTokens);
            procs.setItem(name, repaired);
            difference(font, code, name);
        }
    }

    private static String glyphName(PDType3Font font, int code) {
        return font.getEncoding() == null ? null : font.getEncoding().getName(code);
    }

    private static void purgeNonStreams(COSDictionary procs, Report report) {
        int removed = 0;
        for (COSName name : new ArrayList<>(procs.keySet())) {
            COSBase value = procs.getDictionaryObject(name);
            if (value != null && !(value instanceof COSStream)) {
                procs.removeItem(name);
                removed++;
            }
        }
        if (removed > 0) {
            report.warn("Removed Type 3 glyph procedures that are not streams");
        }
    }

    /** Widths/FirstChar/LastChar as declared; an inverted or absent range counts as undeclared. */
    private record Declared(boolean valid, int first, int last, COSArray entries) {

        static Declared of(COSDictionary dict) {
            Integer first = integer(dict.getDictionaryObject(COSName.FIRST_CHAR));
            Integer last = integer(dict.getDictionaryObject(COSName.LAST_CHAR));
            COSArray entries = ContentGraph.array(dict.getDictionaryObject(COSName.WIDTHS));
            boolean valid = first != null && last != null && last >= first;
            return new Declared(valid, valid ? first : 0, valid ? last : -1, entries);
        }

        Float entry(int code) {
            if (!valid || entries == null) {
                return null;
            }
            int at = code - first;
            if (at < 0 || at >= entries.size()) {
                return null;
            }
            return entries.getObject(at) instanceof COSNumber n ? n.floatValue() : null;
        }

        private static Integer integer(COSBase value) {
            return value instanceof COSNumber n ? n.intValue() : null;
        }
    }

    private static float width(PDType3Font font, int code, Declared declared, List<Object> tokens)
            throws IOException {
        Float entry = declared.entry(code);
        if (entry != null) {
            return entry;
        }
        Float fromGlyph = glyphWidth(tokens);
        if (fromGlyph != null) {
            return fromGlyph;
        }
        try {
            return font.getWidth(code);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            PdfFiles.stopIfInterrupted();
            return 0;
        }
    }

    /** The wx a CharProc itself declares, when d0/d1 leads the stream with a numeric first operand. */
    private static Float glyphWidth(List<Object> tokens) {
        if (tokens == null || tokens.isEmpty() || !(tokens.get(0) instanceof COSNumber n)) {
            return null;
        }
        int first = firstOperator(tokens);
        if (first < 0 || !(tokens.get(first) instanceof Operator op) || !widthOperator(op)) {
            return null;
        }
        return n.floatValue();
    }

    private static void ensureWidths(COSDictionary dict, Declared declared, Set<Integer> codes,
            Map<Integer, Float> widths, PdfALevel level) {
        if (codes.isEmpty()) {
            return;
        }
        int low = codes.stream().mapToInt(Integer::intValue).min().orElse(0);
        int high = codes.stream().mapToInt(Integer::intValue).max().orElse(low);
        int first = declared.valid() ? Math.min(declared.first(), low) : low;
        int last = declared.valid() ? Math.max(declared.last(), high) : high;
        if (last - first + 1 > MAX_WIDTHS) {
            first = low;
            last = high;
        }
        COSArray copy = new COSArray();
        for (int code = first; code <= last; code++) {
            Float entry = declared.entry(code);
            float value = entry != null ? entry : widths.getOrDefault(code, 0f);
            copy.add(number(value, level));
        }
        dict.setItem(COSName.FIRST_CHAR, COSInteger.get(first));
        dict.setItem(COSName.LAST_CHAR, COSInteger.get(last));
        dict.setItem(COSName.WIDTHS, copy);
    }

    /**
     * Gives the glyph a leading d0/d1 with this code's advance. A leading d0/d1 keeps its kind and,
     * for d1, its box where the stream has one; stray operands before it and later d0/d1 operators
     * (which readers ignore) are dropped. Without a leading d0/d1 one is inserted.
     */
    private static List<Object> normalized(List<Object> tokens, float width, PDType3Font font,
            PdfALevel level) {
        List<Object> out = new ArrayList<>(tokens);
        int first = firstOperator(out);
        if (first >= 0 && out.get(first) instanceof Operator op && widthOperator(op)) {
            List<Object> head = new ArrayList<>();
            head.add(number(width, level));
            head.add(COSInteger.ZERO);
            if (op.getName().equals("d1")) {
                float[] box = box(out.subList(0, first), font);
                for (float value : box) {
                    head.add(number(value, level));
                }
            }
            out.subList(0, first + 1).clear();
            out.addAll(0, head);
            out.add(head.size(), op);
        } else {
            out.addAll(0, List.of(number(width, level), COSInteger.ZERO, Operator.getOperator("d0")));
        }
        stripLaterWidthOperators(out);
        return out;
    }

    private static float[] box(List<Object> operands, PDType3Font font) {
        List<Float> numbers = new ArrayList<>();
        for (Object token : operands) {
            if (token instanceof COSNumber n) {
                numbers.add(n.floatValue());
            }
        }
        if (numbers.size() >= 6) {
            int at = numbers.size() - 4;
            return new float[] {numbers.get(at), numbers.get(at + 1), numbers.get(at + 2), numbers.get(at + 3)};
        }
        PDRectangle bbox = font.getFontBBox();
        return bbox == null ? new float[4]
                : new float[] {bbox.getLowerLeftX(), bbox.getLowerLeftY(), bbox.getUpperRightX(),
                        bbox.getUpperRightY()};
    }

    private static void stripLaterWidthOperators(List<Object> tokens) {
        int operators = 0;
        int run = 0;
        for (int i = 0; i < tokens.size(); i++) {
            if (!(tokens.get(i) instanceof Operator op)) {
                continue;
            }
            if (operators > 0 && widthOperator(op)) {
                tokens.subList(run, i + 1).clear();
                i = run - 1;
                continue;
            }
            operators++;
            run = i + 1;
        }
    }

    private static boolean widthOperator(Operator op) {
        return op.getName().equals("d0") || op.getName().equals("d1");
    }

    private static int firstOperator(List<Object> tokens) {
        for (int i = 0; i < tokens.size(); i++) {
            if (tokens.get(i) instanceof Operator) {
                return i;
            }
        }
        return -1;
    }

    private static COSBase number(float value, PdfALevel level) {
        return Limits.number(new COSFloat(value), level);
    }

    private static void ownEncoding(PDType3Font font) {
        COSDictionary dict = font.getCOSObject();
        COSDictionary shared = ContentGraph.dict(dict.getDictionaryObject(COSName.ENCODING));
        if (shared == null) {
            return;
        }
        COSDictionary own = new COSDictionary();
        own.addAll(shared);
        COSArray differences = ContentGraph.array(shared.getDictionaryObject(COSName.DIFFERENCES));
        if (differences != null) {
            COSArray copy = new COSArray();
            for (int i = 0; i < differences.size(); i++) {
                copy.add(differences.getObject(i));
            }
            own.setItem(COSName.DIFFERENCES, copy);
        }
        dict.setItem(COSName.ENCODING, own);
    }

    private static void difference(PDType3Font font, int code, COSName name) {
        COSDictionary dict = font.getCOSObject();
        COSDictionary encoding = ContentGraph.dict(dict.getDictionaryObject(COSName.ENCODING));
        if (encoding == null) {
            encoding = new COSDictionary();
            if (dict.getDictionaryObject(COSName.ENCODING) instanceof COSName base) {
                encoding.setItem(COSName.BASE_ENCODING, base);
            }
            dict.setItem(COSName.ENCODING, encoding);
        }
        COSArray differences = ContentGraph.array(encoding.getDictionaryObject(COSName.DIFFERENCES));
        if (differences == null) {
            differences = new COSArray();
            encoding.setItem(COSName.DIFFERENCES, differences);
        }
        differences.add(COSInteger.get(code));
        differences.add(name);
    }
}
