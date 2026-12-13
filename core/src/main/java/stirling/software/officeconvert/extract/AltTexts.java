package stirling.software.officeconvert.extract;

import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import org.apache.pdfbox.contentstream.PDFStreamEngine;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.OperatorName;
import org.apache.pdfbox.contentstream.operator.markedcontent.BeginMarkedContentSequence;
import org.apache.pdfbox.contentstream.operator.markedcontent.BeginMarkedContentSequenceWithProperties;
import org.apache.pdfbox.contentstream.operator.markedcontent.EndMarkedContentSequence;
import org.apache.pdfbox.contentstream.operator.DrawObject;
import org.apache.pdfbox.contentstream.operator.state.Concatenate;
import org.apache.pdfbox.contentstream.operator.state.Restore;
import org.apache.pdfbox.contentstream.operator.state.Save;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.documentinterchange.markedcontent.PDPropertyList;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.util.Matrix;

/**
 * Image alternative text carried outside the structure tree: marked-content
 * /Alt property lists enclosing an image, and /Contents on annotations lying
 * over an image. Extents are PDF user space, keyed by page index; the XObject
 * /Alt of a single image is read directly from its stream dictionary.
 */
public final class AltTexts {

    /** An alternative text and the user-space extent it describes. */
    public record Alt(int page, float left, float bottom, float right, float top, String text, int rank) {}

    public static final int RANK_MARKED = 0;

    public static final int RANK_ANNOT = 1;

    private static final COSName ALT = COSName.getPDFName("Alt");

    private static final int MAX_PER_PAGE = 8192;

    private static final int MAX_CHARS = 4000;

    private AltTexts() {}

    /** Marked-content and annotation texts on one page; empty when none carry text. */
    public static List<Alt> onPage(PDDocument doc, int index) {
        try {
            List<Alt> alts = new ArrayList<>();
            PDPage page = doc.getPage(index);
            scan(page, index, alts);
            annotations(page, index, alts);
            return List.copyOf(alts);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    /** The /Alt entry of an image XObject stream, or null when it carries none. */
    public static String xObjectAlt(COSBase key) {
        COSDictionary dict = dict(key);
        if (dict == null) {
            return null;
        }
        String text = clean(string(dict.getDictionaryObject(ALT)));
        return text.isEmpty() ? null : text;
    }

    private static void scan(PDPage page, int index, List<Alt> out) {
        MarkedScan scan = new MarkedScan(index, out);
        try {
            scan.processPage(page);
        } catch (IOException | RuntimeException e) {
            // A hostile content stream keeps the texts collected so far out:
            // partial extents could attach to the wrong picture.
            out.removeIf(a -> a.rank() == RANK_MARKED);
        }
    }

    private static void annotations(PDPage page, int index, List<Alt> out) {
        List<PDAnnotation> annots;
        try {
            annots = page.getAnnotations();
        } catch (IOException | RuntimeException e) {
            return;
        }
        int seen = 0;
        for (PDAnnotation a : annots) {
            if (out.size() >= MAX_PER_PAGE) {
                return;
            }
            if ((++seen & 0xFF) == 0) {
                try {
                    PdfFiles.stopIfInterrupted();
                } catch (IOException e) {
                    return;
                }
            }
            try {
                if (COSName.POPUP.equals(a.getSubtype()) || a.isHidden() || a.isNoView()) {
                    continue;
                }
                String text = clean(a.getCOSObject().getString(COSName.CONTENTS));
                if (text.isEmpty() || a.getRectangle() == null) {
                    continue;
                }
                float l = a.getRectangle().getLowerLeftX();
                float b = a.getRectangle().getLowerLeftY();
                float r = a.getRectangle().getUpperRightX();
                float t = a.getRectangle().getUpperRightY();
                if (!finite(l, b, r, t) || r <= l || t <= b) {
                    continue;
                }
                out.add(new Alt(index, Math.min(l, r), Math.min(b, t), Math.max(l, r), Math.max(b, t),
                        text, RANK_ANNOT));
            } catch (RuntimeException e) {
                // One malformed annotation must not lose the others.
            }
        }
    }

    private static COSDictionary dict(COSBase base) {
        if (base instanceof COSDictionary d) {
            return d;
        }
        return base instanceof COSObject o && o.getObject() instanceof COSDictionary d ? d : null;
    }

    private static String string(COSBase base) {
        return base instanceof COSString s ? s.getString() : null;
    }

    private static boolean finite(float... values) {
        for (float v : values) {
            if (!Float.isFinite(v)) {
                return false;
            }
        }
        return true;
    }

    static String clean(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(Math.min(s.length(), MAX_CHARS));
        for (int i = 0; i < s.length() && sb.length() < MAX_CHARS; i++) {
            char c = s.charAt(i);
            if (c == '\n' || c == '\t' || c >= 0x20 && c != 0x7F) {
                sb.append(c);
            } else if (c == '\r') {
                sb.append('\n');
            }
        }
        return sb.toString().strip();
    }

    /** Image extents painted under a marked-content /Alt, innermost text first. */
    private static final class MarkedScan extends PDFStreamEngine {

        private static final String NONE = "";

        private final int page;

        private final List<Alt> out;

        private final Deque<String> marked = new ArrayDeque<>();

        private int skipped;

        private long ops;

        MarkedScan(int page, List<Alt> out) {
            this.page = page;
            this.out = out;
            // A bare PDFStreamEngine registers no operators; without these
            // the marked-content callbacks never fire and cm/q/Q are lost.
            addOperator(new BeginMarkedContentSequenceWithProperties(this));
            addOperator(new BeginMarkedContentSequence(this));
            addOperator(new EndMarkedContentSequence(this));
            addOperator(new DrawObject(this));
            addOperator(new Concatenate(this));
            addOperator(new Save(this));
            addOperator(new Restore(this));
        }

        @Override
        protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
            String name = operator.getName();
            if (OperatorName.BEGIN_MARKED_CONTENT_SEQ.equals(name) || OperatorName.BEGIN_MARKED_CONTENT.equals(name)) {
                String text = OperatorName.BEGIN_MARKED_CONTENT_SEQ.equals(name) ? altText(operands) : NONE;
                if (marked.size() < MAX_PER_PAGE) {
                    marked.push(text);
                } else {
                    skipped++;
                }
            } else if (OperatorName.END_MARKED_CONTENT.equals(name)) {
                if (skipped > 0) {
                    skipped--;
                } else {
                    marked.poll();
                }
            }
            if (OperatorName.DRAW_OBJECT.equals(name)) {
                record(operands);
            }
            if ((++ops & 0x3FF) == 0) {
                PdfFiles.stopIfInterrupted();
            }
            super.processOperator(operator, operands);
        }

        private String altText(List<COSBase> operands) {
            if (operands.size() < 2) {
                return NONE;
            }
            COSBase props = operands.get(1);
            COSDictionary dict = dict(props);
            if (dict == null && props instanceof COSName name && getResources() != null) {
                try {
                    PDPropertyList list = getResources().getProperties(name);
                    dict = list == null ? null : list.getCOSObject();
                } catch (RuntimeException e) {
                    return NONE;
                }
            }
            String text = dict == null ? "" : clean(string(dict.getDictionaryObject(ALT)));
            return text.isEmpty() ? NONE : text;
        }

        private void record(List<COSBase> operands) {
            String text = NONE;
            for (String held : marked) {
                if (!held.isEmpty()) {
                    text = held;
                    break;
                }
            }
            if (text.isEmpty() || out.size() >= MAX_PER_PAGE || operands.isEmpty()
                    || !(operands.get(0) instanceof COSName name) || getResources() == null) {
                return;
            }
            PDXObject xobject;
            try {
                xobject = getResources().getXObject(name);
            } catch (IOException | RuntimeException e) {
                return;
            }
            if (!(xobject instanceof PDImageXObject)) {
                return;
            }
            Matrix ctm = getGraphicsState().getCurrentTransformationMatrix();
            if (ctm == null) {
                return;
            }
            AffineTransform at = ctm.createAffineTransform();
            float minX = Float.MAX_VALUE;
            float minY = Float.MAX_VALUE;
            float maxX = -Float.MAX_VALUE;
            float maxY = -Float.MAX_VALUE;
            for (double[] corner : new double[][] {{0, 0}, {1, 0}, {0, 1}, {1, 1}}) {
                Point2D p = at.transform(new Point2D.Double(corner[0], corner[1]), null);
                minX = Math.min(minX, (float) p.getX());
                minY = Math.min(minY, (float) p.getY());
                maxX = Math.max(maxX, (float) p.getX());
                maxY = Math.max(maxY, (float) p.getY());
            }
            if (!finite(minX, minY, maxX, maxY) || maxX <= minX || maxY <= minY) {
                return;
            }
            out.add(new Alt(page, minX, minY, maxX, maxY, text, RANK_MARKED));
        }
    }
}
