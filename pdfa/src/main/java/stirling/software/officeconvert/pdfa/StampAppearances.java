package stirling.software.officeconvert.pdfa;

import java.io.IOException;
import java.util.Map;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDFormContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceCMYK;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceGray;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;

/**
 * Builds the appearance viewers synthesise for a stamp annotation that carries only a
 * {@code /Name}: a bordered word in the annotation's {@code /C} colour (black by
 * default). PDFBox has no stamp appearance handler, so without this such a stamp is
 * given an empty appearance and stops being drawn.
 */
final class StampAppearances {

    private static final Map<String, String> TEXT = Map.ofEntries(
            Map.entry("Approved", "APPROVED"), Map.entry("AsIs", "AS IS"),
            Map.entry("Confidential", "CONFIDENTIAL"), Map.entry("Departmental", "DEPARTMENTAL"),
            Map.entry("Draft", "DRAFT"), Map.entry("Experimental", "EXPERIMENTAL"),
            Map.entry("Expired", "EXPIRED"), Map.entry("Final", "FINAL"),
            Map.entry("ForComment", "FOR COMMENT"), Map.entry("ForPublicRelease", "FOR PUBLIC RELEASE"),
            Map.entry("Information", "Information"), Map.entry("NotApproved", "NOT APPROVED"),
            Map.entry("NotForPublicRelease", "NOT FOR PUBLIC RELEASE"), Map.entry("Sold", "SOLD"),
            Map.entry("TopSecret", "TOP SECRET"));

    private static final COSName HELV = COSName.getPDFName("Helv");

    private StampAppearances() {}

    static boolean run(PDDocument doc, COSDictionary stamp, Report report) throws IOException {
        COSArray rect = ContentGraph.array(stamp.getDictionaryObject(COSName.RECT));
        if (rect == null || rect.size() < 4) {
            return false;
        }
        PDRectangle box = new PDRectangle(rect);
        float w = Math.abs(box.getWidth());
        float h = Math.abs(box.getHeight());
        if (w <= 0 || h <= 0) {
            return false;
        }
        String text = text(stamp);
        if (text.isEmpty()) {
            return false;
        }
        PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
        float size = Math.min(h * 0.5f, w);
        float textWidth;
        try {
            textWidth = font.getStringWidth(text) / 1000f * size;
        } catch (IOException | RuntimeException e) {
            return false;
        }
        if (textWidth > w * 0.86f) {
            size *= w * 0.86f / textWidth;
            textWidth = w * 0.86f;
        }
        if (size <= 0) {
            return false;
        }
        PDColor colour = colour(stamp.getDictionaryObject(COSName.C));
        PDFormXObject form = new PDFormXObject(doc);
        form.setBBox(new PDRectangle(w, h));
        PDResources resources = new PDResources();
        resources.put(HELV, font);
        form.setResources(resources);
        float inset = Math.max(1, Math.min(w, h) * 0.05f);
        try (PDFormContentStream content = new PDFormContentStream(form)) {
            content.setStrokingColor(colour);
            content.setNonStrokingColor(colour);
            content.setLineWidth(Math.max(0.5f, Math.min(w, h) / 14));
            content.addRect(inset, inset, Math.max(0, w - 2 * inset), Math.max(0, h - 2 * inset));
            content.stroke();
            content.beginText();
            content.setFont(font, size);
            content.newLineAtOffset((w - textWidth) / 2, (h - size) / 2 + size * 0.18f);
            content.showText(text);
            content.endText();
        }
        COSDictionary ap = ContentGraph.dict(stamp.getDictionaryObject(COSName.AP));
        if (ap == null) {
            ap = new COSDictionary();
        }
        ap.setItem(COSName.N, form.getCOSObject());
        stamp.setItem(COSName.AP, ap);
        report.warn("Generated the appearance of a Stamp annotation from its name");
        return true;
    }

    private static String text(COSDictionary stamp) {
        COSName name = stamp.getCOSName(COSName.getPDFName("Name"));
        String word = name == null ? "Draft" : TEXT.getOrDefault(name.getName(), name.getName());
        StringBuilder clean = new StringBuilder(word.length());
        for (int i = 0; i < word.length(); i++) {
            char c = word.charAt(i);
            clean.append(c >= 32 && c < 256 ? c : '?');
        }
        return clean.toString().strip().length() > 48 ? clean.toString().strip().substring(0, 48) : clean.toString().strip();
    }

    private static PDColor colour(COSBase value) {
        COSArray components = ContentGraph.array(value);
        if (components == null) {
            return new PDColor(new float[] {0}, PDDeviceGray.INSTANCE);
        }
        float[] values = new float[components.size()];
        for (int i = 0; i < components.size(); i++) {
            COSBase c = components.getObject(i);
            values[i] = c instanceof COSNumber n ? Math.max(0, Math.min(1, n.floatValue())) : 0;
        }
        return switch (values.length) {
            case 1 -> new PDColor(values, PDDeviceGray.INSTANCE);
            case 3 -> new PDColor(values, PDDeviceRGB.INSTANCE);
            case 4 -> new PDColor(values, PDDeviceCMYK.INSTANCE);
            default -> new PDColor(new float[] {0}, PDDeviceGray.INSTANCE);
        };
    }
}
