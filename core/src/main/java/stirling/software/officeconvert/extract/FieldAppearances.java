package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;

final class FieldAppearances {

    private static final Log LOG = LogFactory.getLog(FieldAppearances.class);

    private static final int MAX_FIELDS = 10_000;

    private static final int PASSWORD_FLAG = 1 << 13;

    private FieldAppearances() {}

    static void regenerateStale(PDDocument doc) {
        try {
            COSBase acroBase = doc.getDocumentCatalog().getCOSObject()
                    .getDictionaryObject(COSName.ACRO_FORM);
            if (!(acroBase instanceof COSDictionary acro)
                    || !acro.getBoolean(COSName.NEED_APPEARANCES, false)) {
                return;
            }
            PDAcroForm form = new PDAcroForm(doc, acro);
            List<PDField> fields = new ArrayList<>();
            for (PDField field : form.getFieldTree()) {
                if (fields.size() >= MAX_FIELDS) {
                    LOG.debug("Skipping stale appearance regeneration for an oversized form");
                    return;
                }
                fields.add(field);
            }
            for (PDField field : fields) {
                PdfFiles.stopIfInterrupted();
                if (isTextOrChoice(field) && !isPassword(field)) {
                    regenerate(form, field);
                }
            }
            acro.removeItem(COSName.NEED_APPEARANCES);
        } catch (IOException | RuntimeException e) {
            LOG.debug("Stale appearance regeneration left as-is", e);
        }
    }

    private static boolean isTextOrChoice(PDField field) {
        String type = field.getFieldType();
        return "Tx".equals(type) || "Ch".equals(type);
    }

    private static boolean isPassword(PDField field) {
        return (inheritedInt(field.getCOSObject(), COSName.FF) & PASSWORD_FLAG) != 0;
    }

    private static int inheritedInt(COSDictionary dict, COSName key) {
        COSDictionary node = dict;
        for (int depth = 0; node != null && depth < 64; depth++) {
            COSBase value = node.getDictionaryObject(key);
            if (value instanceof COSNumber number) {
                return number.intValue();
            }
            if (value != null) {
                return 0;
            }
            COSBase parent = node.getDictionaryObject(COSName.PARENT);
            node = parent instanceof COSDictionary parentDict ? parentDict : null;
        }
        return 0;
    }

    private static void regenerate(PDAcroForm form, PDField field) {
        List<PDAnnotationWidget> widgets;
        try {
            widgets = field.getWidgets();
        } catch (RuntimeException e) {
            LOG.debug("Unreadable widgets left as-is", e);
            return;
        }
        if (widgets.isEmpty()) {
            return;
        }
        Map<COSDictionary, COSBase> backup = new IdentityHashMap<>();
        for (PDAnnotationWidget widget : widgets) {
            COSDictionary dict = widget.getCOSObject();
            backup.put(dict, dict.getItem(COSName.AP));
            dict.removeItem(COSName.AP);
        }
        String value;
        try {
            value = field.getValueAsString();
        } catch (RuntimeException e) {
            value = null;
        }
        boolean ok;
        try {
            form.refreshAppearances(List.of(field));
            ok = value == null || value.isEmpty()
                    || widgets.stream().anyMatch(widget -> widget.getNormalAppearanceStream() != null);
        } catch (IOException | RuntimeException e) {
            LOG.debug("Appearance refresh failed for one field", e);
            ok = false;
        }
        if (!ok) {
            for (Map.Entry<COSDictionary, COSBase> entry : backup.entrySet()) {
                if (entry.getValue() == null) {
                    entry.getKey().removeItem(COSName.AP);
                } else {
                    entry.getKey().setItem(COSName.AP, entry.getValue());
                }
            }
        }
    }
}
