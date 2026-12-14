package stirling.software.officeconvert.pdfa;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.apache.pdfbox.pdmodel.interactive.form.PDVariableText;

import stirling.software.officeconvert.extract.PdfFiles;

final class FormAppearances {

    private static final Pattern FONT = Pattern.compile("(/[^\\s/\\[\\]()<>{}%]*)\\s+([-+]?[0-9]*\\.?[0-9]+)\\s+Tf");

    private static final COSName T_NAME = COSName.getPDFName("T");

    private static final COSName SIG = COSName.getPDFName("Sig");

    private FormAppearances() {}

    static void run(PDDocument doc, COSDictionary dictionary, Report report) throws IOException {
        boolean refresh = dictionary.getBoolean(COSName.NEED_APPEARANCES, false);
        dictionary.removeItem(COSName.NEED_APPEARANCES);
        new Repair(doc, dictionary, report).run();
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
                    && (refresh || field.getWidgets().stream().anyMatch(widget -> widget.getNormalAppearanceStream() == null))) {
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
        for (PDField field : missing) {
            if (!field.getValueAsString().isEmpty() && (failed.contains(field)
                    || field.getWidgets().stream().anyMatch(widget -> widget.getNormalAppearanceStream() == null))) {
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
                    && (ap == null || ap.getDictionaryObject(COSName.N) == null)) {
                return true;
            }
            push(ContentGraph.array(field.getDictionaryObject(COSName.KIDS)), stack);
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

    /**
     * Acrobat-class structural repair of the field tree, run before appearances are refreshed.
     * Prunes broken /Kids links (cycles, dangling or non-dictionary entries, nodes shared between
     * parents), attaches fields and widgets that page annotations reference but /Fields does not
     * reach, aligns /Parent pointers with /Kids ownership, and gives text and choice fields a
     * default appearance whose font is in /DR. Signature fields are left alone: their dictionaries
     * are signed content. Duplicate terminal field names are deliberately left alone: renaming a
     * field would break every lookup by name (scripts, XFDF and data submission, calculations)
     * made against the original name, so preserving a duplicate is the safer repair.
     */
    private static final class Repair {

        // Same bound as the field-tree walk in missingText: a form with more field nodes than
        // this is refused rather than inspected without limit.
        private static final int MAX_NODES = 100_000;

        private final PDDocument doc;

        private final COSDictionary form;

        private final Report report;

        private final Map<COSDictionary, COSDictionary> parent = new IdentityHashMap<>();

        private final Map<COSDictionary, COSDictionary> widgetOwner = new IdentityHashMap<>();

        private final Set<COSDictionary> visited = Collections.newSetFromMap(new IdentityHashMap<>());

        private final Set<COSDictionary> hasFieldChild = Collections.newSetFromMap(new IdentityHashMap<>());

        private final List<COSDictionary> order = new ArrayList<>();

        private COSArray fields;

        private int pruned;

        private int attached;

        private int parentFixed;

        private int daFixed;

        private int fontsAdded;

        Repair(PDDocument doc, COSDictionary form, Report report) {
            this.doc = doc;
            this.form = form;
            this.report = report;
        }

        void run() throws IOException {
            fields = ContentGraph.array(form.getDictionaryObject(COSName.FIELDS));
            if (fields == null) {
                fields = new COSArray();
                form.setItem(COSName.FIELDS, fields);
            }
            pruneRoots();
            attachWidgets();
            List<COSDictionary> terminals = terminals();
            repairDefaultAppearances(terminals);
            if (pruned + attached + parentFixed + daFixed + fontsAdded > 0) {
                report.warn("Repaired the AcroForm field structure: " + pruned + " broken field links removed, "
                        + attached + " orphaned fields or widgets attached, " + parentFixed
                        + " field parents corrected, " + daFixed + " missing default appearances added, "
                        + fontsAdded + " missing default-appearance fonts added");
            }
        }

        private void pruneRoots() throws IOException {
            COSArray kept = new COSArray();
            boolean changed = false;
            for (int i = 0; i < fields.size(); i++) {
                COSBase raw = fields.get(i);
                COSDictionary root = ContentGraph.dict(raw);
                if (root == null || visited.contains(root)) {
                    pruned++;
                    changed = true;
                    continue;
                }
                kept.add(raw);
                walk(root, null);
            }
            if (changed) {
                fields = kept;
                form.setItem(COSName.FIELDS, fields);
            }
        }

        private void walk(COSDictionary root, COSDictionary rootParent) throws IOException {
            if (!visited.add(root)) {
                return;
            }
            order.add(root);
            if (rootParent != null) {
                parent.put(root, rootParent);
                fixParent(root, rootParent);
            }
            Deque<COSDictionary> stack = new ArrayDeque<>();
            stack.push(root);
            while (!stack.isEmpty()) {
                PdfFiles.stopIfInterrupted();
                COSDictionary node = stack.pop();
                if (visited.size() > MAX_NODES) {
                    throw new IOException("A form field tree is too large to inspect safely");
                }
                List<COSDictionary> push = kids(node);
                for (int i = push.size() - 1; i >= 0; i--) {
                    stack.push(push.get(i));
                }
            }
        }

        /** Filters node's /Kids in place and returns the field kids to descend into. */
        private List<COSDictionary> kids(COSDictionary node) {
            COSBase raw = node.getDictionaryObject(COSName.KIDS);
            if (raw == null) {
                return List.of();
            }
            COSArray kids = ContentGraph.array(raw);
            if (kids == null) {
                node.setItem(COSName.KIDS, new COSArray());
                pruned++;
                return List.of();
            }
            COSArray kept = new COSArray();
            boolean changed = false;
            List<COSDictionary> descend = new ArrayList<>();
            for (int i = 0; i < kids.size(); i++) {
                COSBase entry = kids.get(i);
                COSDictionary kid = ContentGraph.dict(entry);
                if (kid == null || visited.contains(kid)) {
                    pruned++;
                    changed = true;
                    continue;
                }
                kept.add(entry);
                visited.add(kid);
                order.add(kid);
                parent.put(kid, node);
                fixParent(kid, node);
                if (isWidgetOnly(kid)) {
                    widgetOwner.put(kid, node);
                    if (kid.getDictionaryObject(COSName.KIDS) != null) {
                        kid.removeItem(COSName.KIDS);
                        pruned++;
                    }
                } else {
                    hasFieldChild.add(node);
                    descend.add(kid);
                }
            }
            if (changed) {
                node.setItem(COSName.KIDS, kept);
            }
            return descend;
        }

        private void attachWidgets() throws IOException {
            Set<COSDictionary> widgets = Collections.newSetFromMap(new IdentityHashMap<>());
            for (PDPage page : doc.getPages()) {
                PdfFiles.stopIfInterrupted();
                COSArray annots = ContentGraph.array(page.getCOSObject().getDictionaryObject(COSName.ANNOTS));
                if (annots == null) {
                    continue;
                }
                for (int i = 0; i < annots.size(); i++) {
                    COSDictionary annot = ContentGraph.dict(annots.getObject(i));
                    if (annot != null && COSName.WIDGET.equals(annot.getCOSName(COSName.SUBTYPE))) {
                        widgets.add(annot);
                    }
                }
            }
            for (COSDictionary widget : widgets) {
                PdfFiles.stopIfInterrupted();
                if (!widgetOwner.containsKey(widget)) {
                    attach(widget);
                }
            }
        }

        private void attach(COSDictionary widget) throws IOException {
            List<COSDictionary> chain = new ArrayList<>();
            Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            COSDictionary cur = widget;
            while (cur != null && seen.add(cur)) {
                chain.add(cur);
                cur = ContentGraph.dict(cur.getDictionaryObject(COSName.PARENT));
            }
            int fieldIndex = -1;
            for (int i = 0; i < chain.size(); i++) {
                if (chain.get(i).getCOSName(COSName.FT) != null) {
                    fieldIndex = i;
                    break;
                }
            }
            if (fieldIndex < 0) {
                return;
            }
            COSDictionary field = chain.get(fieldIndex);
            if (SIG.equals(field.getCOSName(COSName.FT))) {
                return;
            }
            COSDictionary root = chain.get(chain.size() - 1);
            if (!visited.contains(root)) {
                fields.add(root);
                attached++;
                walk(root, null);
            }
            COSDictionary above = root;
            for (int i = chain.size() - 2; i >= fieldIndex; i--) {
                COSDictionary node = chain.get(i);
                if (parent.get(node) != above && !visited.contains(node)) {
                    ensureKids(above, node);
                    attached++;
                    walk(node, above);
                }
                above = node;
            }
            if (field != widget && !widgetOwner.containsKey(widget) && !visited.contains(widget)) {
                ensureKids(field, widget);
                visited.add(widget);
                order.add(widget);
                parent.put(widget, field);
                widgetOwner.put(widget, field);
                attached++;
                if (isWidgetOnly(widget) && widget.getDictionaryObject(COSName.KIDS) != null) {
                    widget.removeItem(COSName.KIDS);
                    pruned++;
                }
            }
            if (field != widget && parent.get(widget) == field) {
                fixParent(widget, field);
            }
        }

        private void ensureKids(COSDictionary field, COSDictionary kid) {
            COSArray kids = ContentGraph.array(field.getDictionaryObject(COSName.KIDS));
            if (kids == null) {
                kids = new COSArray();
                field.setItem(COSName.KIDS, kids);
            }
            kids.add(kid);
        }

        private void fixParent(COSDictionary node, COSDictionary parent) {
            if (SIG.equals(node.getCOSName(COSName.FT))) {
                return;
            }
            if (ContentGraph.dict(node.getDictionaryObject(COSName.PARENT)) != parent) {
                node.setItem(COSName.PARENT, parent);
                parentFixed++;
            }
        }

        private List<COSDictionary> terminals() {
            List<COSDictionary> terminals = new ArrayList<>();
            for (COSDictionary node : order) {
                if (widgetOwner.containsKey(node) || hasFieldChild.contains(node)) {
                    continue;
                }
                if (fieldType(node) != null) {
                    terminals.add(node);
                }
            }
            return terminals;
        }

        private COSName fieldType(COSDictionary node) {
            COSDictionary cur = node;
            for (int i = 0; cur != null && i < 64; i++) {
                COSName type = cur.getCOSName(COSName.FT);
                if (type != null) {
                    return type;
                }
                cur = parent.get(cur);
            }
            return null;
        }

        private void repairDefaultAppearances(List<COSDictionary> terminals) {
            COSDictionary dr = ContentGraph.dict(form.getDictionaryObject(COSName.DR));
            COSDictionary fonts = dr == null ? null
                    : ContentGraph.dict(dr.getDictionaryObject(COSName.getPDFName("Font")));
            Set<String> present = new HashSet<>();
            if (fonts != null) {
                for (COSName key : fonts.keySet()) {
                    present.add(key.getName());
                }
            }
            Set<String> missing = new LinkedHashSet<>();
            for (COSDictionary terminal : terminals) {
                COSName type = fieldType(terminal);
                if (!COSName.TX.equals(type) && !COSName.CH.equals(type)) {
                    continue;
                }
                String da = appearance(terminal);
                if (da == null) {
                    terminal.setItem(COSName.DA, new COSString("/Helv 0 Tf 0 g"));
                    daFixed++;
                    da = "/Helv 0 Tf 0 g";
                }
                Matcher matcher = FONT.matcher(da);
                while (matcher.find()) {
                    String name = matcher.group(1).substring(1);
                    if (!present.contains(name)) {
                        missing.add(name);
                    }
                }
            }
            if (missing.isEmpty()) {
                return;
            }
            if (dr == null) {
                dr = new COSDictionary();
                form.setItem(COSName.DR, dr);
            }
            if (fonts == null) {
                fonts = new COSDictionary();
                dr.setItem(COSName.getPDFName("Font"), fonts);
            }
            for (String name : missing) {
                fonts.setItem(COSName.getPDFName(name),
                        new PDType1Font(standardFor(name)).getCOSObject());
                fontsAdded++;
            }
        }

        private String appearance(COSDictionary terminal) {
            COSDictionary cur = terminal;
            for (int i = 0; cur != null && i < 64; i++) {
                String da = text(cur.getDictionaryObject(COSName.DA));
                if (da != null) {
                    return da;
                }
                cur = parent.get(cur);
            }
            return text(form.getDictionaryObject(COSName.DA));
        }

        private Standard14Fonts.FontName standardFor(String name) {
            String upper = name.toUpperCase(java.util.Locale.ROOT);
            if (upper.contains("COUR")) {
                return Standard14Fonts.FontName.COURIER;
            }
            if (upper.contains("TIRO") || upper.contains("TIMES")) {
                return Standard14Fonts.FontName.TIMES_ROMAN;
            }
            if (upper.contains("ZADB") || upper.contains("ZAPF")) {
                return Standard14Fonts.FontName.ZAPF_DINGBATS;
            }
            if (upper.contains("SYMB")) {
                return Standard14Fonts.FontName.SYMBOL;
            }
            return Standard14Fonts.FontName.HELVETICA;
        }

        private boolean isWidgetOnly(COSDictionary dict) {
            return COSName.WIDGET.equals(dict.getCOSName(COSName.SUBTYPE))
                    && dict.getDictionaryObject(COSName.FT) == null
                    && dict.getDictionaryObject(T_NAME) == null;
        }

        private String text(COSBase base) {
            return base instanceof COSString string ? string.getString() : null;
        }
    }
}
