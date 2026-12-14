package stirling.software.officeconvert.pdfa;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.pdfparser.PDFStreamParser;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.apache.pdfbox.pdmodel.interactive.form.PDVariableText;

import stirling.software.officeconvert.extract.PdfFiles;

final class FormAppearances {

    private static final Pattern FONT = Pattern.compile("(/[^\\s/\\[\\]()<>{}%]*)\\s+([-+]?[0-9]*\\.?[0-9]+)\\s+Tf");

    private static final Set<String> SHOW_TEXT_OPS = Set.of("Tj", "TJ", "'", "\"");

    private static final long MAX_AP_SCAN_BYTES = 1L << 20;

    // Text field flag bit 14 (1-based): password. Regenerating its appearance from the stored
    // value would draw the secret as ordinary text, so password fields are never regenerated.
    private static final int PASSWORD_FLAG = 1 << 13;

    private FormAppearances() {}

    static void run(PDDocument doc, COSDictionary dictionary, Report report) throws IOException {
        boolean refresh = dictionary.getBoolean(COSName.NEED_APPEARANCES, false);
        dictionary.removeItem(COSName.NEED_APPEARANCES);
        if (!refresh && !missingText(dictionary)) {
            return;
        }
        AppearanceBudget.check(dictionary);
        checkFields(dictionary);
        PDAcroForm form = new PDAcroForm(doc, dictionary);
        List<PDField> missing = new ArrayList<>();
        for (PDField field : form.getFieldTree()) {
            PdfFiles.stopIfInterrupted();
            if (("Tx".equals(field.getFieldType()) || "Ch".equals(field.getFieldType()))
                    && !isPassword(field.getCOSObject())
                    && (refresh || field.getWidgets().stream()
                            .anyMatch(widget -> widgetNeedsDrawing(widget, !field.getValueAsString().isEmpty())))) {
                missing.add(field);
            }
        }
        if (missing.isEmpty()) {
            return;
        }
        PDResources resources = form.getDefaultResources();
        if (resources == null) {
            resources = new PDResources();
            form.setDefaultResources(resources);
        }
        COSName helv = COSName.getPDFName("Helv");
        if (resources.getFont(helv) == null) {
            resources.put(helv, new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        }
        if (form.getDefaultAppearance() == null || form.getDefaultAppearance().isBlank()) {
            form.setDefaultAppearance("/Helv 0 Tf 0 g");
        }
        Set<PDField> failed = Collections.newSetFromMap(new IdentityHashMap<>());
        for (PDField field : missing) {
            if (!refresh(form, field)) {
                failed.add(field);
            }
        }
        ContentCache cache = ContentCache.current();
        if (cache != null) {
            for (PDField field : missing) {
                for (PDAnnotationWidget widget : field.getWidgets()) {
                    PDAppearanceStream stream = widget.getNormalAppearanceStream();
                    if (stream != null) {
                        cache.changed(stream.getCOSObject());
                    }
                }
            }
        }
        for (PDField field : missing) {
            if (!field.getValueAsString().isEmpty() && (failed.contains(field)
                    || field.getWidgets().stream()
                            .anyMatch(widget -> widgetNeedsDrawing(widget, true)))) {
                throw new IOException("A form field's value could not be given a visible appearance");
            }
        }
        report.warn("Generated form appearances from the stored text and choice values");
    }

    private static boolean refresh(PDAcroForm form, PDField field) throws IOException {
        try {
            form.refreshAppearances(List.of(field));
            return true;
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            PdfFiles.stopIfInterrupted();
        }
        if (!(field instanceof PDVariableText text)) {
            return false;
        }
        text.setDefaultAppearance(withStandardFont(text.getDefaultAppearance()));
        for (PDAnnotationWidget widget : field.getWidgets()) {
            if (widget.getCOSObject() != field.getCOSObject()) {
                widget.getCOSObject().removeItem(COSName.DA);
            }
        }
        try {
            form.refreshAppearances(List.of(field));
            return true;
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            PdfFiles.stopIfInterrupted();
            return false;
        }
    }

    static String withStandardFont(String appearance) {
        String da = appearance == null ? "" : appearance;
        Matcher m = FONT.matcher(da);
        if (m.find()) {
            return da.substring(0, m.start()) + "/Helv " + m.group(2) + " Tf" + da.substring(m.end());
        }
        return da.isBlank() ? "/Helv 0 Tf 0 g" : "/Helv 0 Tf " + da.strip();
    }

    private static boolean missingText(COSDictionary form) throws IOException {
        List<COSDictionary> stack = new ArrayList<>();
        push(ContentGraph.array(form.getDictionaryObject(COSName.FIELDS)), stack);
        Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        while (!stack.isEmpty()) {
            PdfFiles.stopIfInterrupted();
            COSDictionary field = stack.removeLast();
            if (!seen.add(field)) {
                continue;
            }
            if (seen.size() > 100_000) {
                throw new IOException("A form field tree is too large to inspect safely");
            }
            org.apache.pdfbox.cos.COSBase type = ButtonAppearances.inherited(field, COSName.FT);
            COSDictionary ap = ContentGraph.dict(field.getDictionaryObject(COSName.AP));
            if (field.containsKey(COSName.RECT) && (COSName.TX.equals(type) || COSName.CH.equals(type))
                    && !isPassword(field)
                    && (ap == null || ap.getDictionaryObject(COSName.N) == null
                            || (hasStoredValue(field) && !streamShowsText(normalStream(ap))))) {
                return true;
            }
            push(ContentGraph.array(field.getDictionaryObject(COSName.KIDS)), stack);
        }
        return false;
    }

    private static boolean isPassword(COSDictionary field) {
        COSBase flags = ButtonAppearances.inherited(field, COSName.FF);
        return flags instanceof COSNumber number && (number.intValue() & PASSWORD_FLAG) != 0;
    }

    private static boolean widgetNeedsDrawing(PDAnnotationWidget widget, boolean hasValue) {
        PDAppearanceStream stream = widget.getNormalAppearanceStream();
        return stream == null || (hasValue && !streamShowsText(stream.getCOSObject()));
    }

    private static COSStream normalStream(COSDictionary ap) {
        if (ap == null) {
            return null;
        }
        COSBase normal = ap.getDictionaryObject(COSName.N);
        return normal instanceof COSStream stream ? stream : null;
    }

    private static boolean hasStoredValue(COSDictionary node) {
        for (int depth = 0; node != null && depth < 32; depth++) {
            COSBase value = node.getDictionaryObject(COSName.V);
            if (value instanceof COSString string) {
                return !string.getString().isBlank();
            }
            if (value instanceof COSArray array) {
                for (int i = 0; i < array.size(); i++) {
                    if (array.getObject(i) instanceof COSString item && !item.getString().isBlank()) {
                        return true;
                    }
                }
                return false;
            }
            if (value instanceof COSName name) {
                return !name.getName().isEmpty();
            }
            node = ContentGraph.dict(node.getDictionaryObject(COSName.PARENT));
        }
        return false;
    }

    private static boolean streamShowsText(COSStream stream) {
        if (stream == null) {
            return false;
        }
        final byte[] content;
        try {
            content = Decoded.bytes(stream, MAX_AP_SCAN_BYTES, "appearance stream");
        } catch (Decoded.TooLarge e) {
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
        PDFStreamParser parser = null;
        try {
            parser = new PDFStreamParser(content);
            Object previous = null;
            for (Object token = parser.parseNextToken(); token != null; token = parser.parseNextToken()) {
                if (token instanceof Operator op) {
                    if ("Do".equals(op.getName())) {
                        return true;
                    }
                    if (SHOW_TEXT_OPS.contains(op.getName()) && showsNonEmptyText(previous)) {
                        return true;
                    }
                }
                previous = token;
            }
            return false;
        } catch (IOException | RuntimeException e) {
            return false;
        } finally {
            if (parser != null) {
                try {
                    parser.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static boolean showsNonEmptyText(Object operand) {
        if (operand instanceof COSString string) {
            return string.getBytes().length > 0;
        }
        if (operand instanceof COSArray array) {
            for (int i = 0; i < array.size(); i++) {
                if (array.getObject(i) instanceof COSString item && item.getBytes().length > 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void checkFields(COSDictionary form) throws IOException {
        COSArray fields = ContentGraph.array(form.getDictionaryObject(COSName.FIELDS));
        List<COSDictionary> stack = new ArrayList<>();
        push(fields, stack);
        Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        while (!stack.isEmpty()) {
            PdfFiles.stopIfInterrupted();
            COSDictionary field = stack.removeLast();
            if (!seen.add(field) || seen.size() > 10_000) {
                throw new IOException("A form field tree is recursive, shared, or too large to refresh safely");
            }
            push(ContentGraph.array(field.getDictionaryObject(COSName.KIDS)), stack);
        }
    }

    private static void push(COSArray fields, List<COSDictionary> stack) {
        for (int i = 0; fields != null && i < fields.size(); i++) {
            COSDictionary field = ContentGraph.dict(fields.getObject(i));
            if (field != null) {
                stack.add(field);
            }
        }
    }
}
