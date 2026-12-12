package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.io.InterruptedIOException;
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

/**
 * Regenerates stale text/choice widget appearances from their field values
 * when the document sets {@code /NeedAppearances}, so extraction and rendering
 * show the values a viewer shows instead of a stored appearance stream an
 * editor left behind. Without the flag the stored appearance is authoritative
 * and nothing here changes.
 *
 * <p>Best-effort and in-memory only: extraction and rendering must never fail
 * because a form is hostile. A field whose refreshed appearance cannot be
 * produced keeps its stored appearance, and the flag is then left set so the
 * glyph-level synthesis in {@code GlyphCollector} remains the fallback for
 * that field. Password fields are never regenerated, so a value cannot leak
 * into extracted text through a fresh appearance. Widgets that are not in
 * the AcroForm field tree are not reached here at all; the flag stays set for
 * them and glyph synthesis still applies.
 */
public final class FieldAppearances {

    private static final Log LOG = LogFactory.getLog(FieldAppearances.class);

    private static final int MAX_FIELDS = 10_000;

    private static final int PASSWORD_FLAG = 1 << 13;

    private FieldAppearances() {}

    public static void regenerateStale(PDDocument doc) {
        try {
            // Read the flag from the raw dictionary: catalog.getAcroForm()
            // applies a fixup that refreshes every appearance (appending to
            // stale streams) and clears the flag before we could read it.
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
            boolean anyField = false;
            boolean anyFailed = false;
            for (PDField field : fields) {
                PdfFiles.stopIfInterrupted();
                if (isTextOrChoice(field) && !isPassword(field)) {
                    anyField = true;
                    if (!regenerate(form, field)) {
                        anyFailed = true;
                    }
                }
            }
            if (anyField && !anyFailed) {
                // Cleared like the pdfa path, so a later getAcroForm() fixup
                // cannot append a second copy of the regenerated text. Kept
                // when a field fell back to its stored appearance, so glyph
                // synthesis still wins over that stale stream where it can.
                acro.removeItem(COSName.NEED_APPEARANCES);
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof InterruptedIOException) {
                Thread.currentThread().interrupt();
            }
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

    private static boolean regenerate(PDAcroForm form, PDField field) {
        List<PDAnnotationWidget> widgets;
        try {
            widgets = field.getWidgets();
        } catch (RuntimeException e) {
            LOG.debug("Unreadable widgets left as-is", e);
            return false;
        }
        if (widgets.isEmpty()) {
            return false;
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
            // Refreshing appends a marked chunk to the existing stream, so redoing
            // a stale appearance would leave the old drawing underneath. Drop the
            // stored appearance first; restore it if the redraw fails, so a
            // hostile field loses nothing extraction could previously read.
            for (Map.Entry<COSDictionary, COSBase> entry : backup.entrySet()) {
                if (entry.getValue() == null) {
                    entry.getKey().removeItem(COSName.AP);
                } else {
                    entry.getKey().setItem(COSName.AP, entry.getValue());
                }
            }
        }
        return ok;
    }
}
