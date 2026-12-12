package stirling.software.officeconvert.pdfa;

import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.function.PDFunction;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.util.Matrix;

import stirling.software.officeconvert.extract.PdfFiles;

final class Transparency {

    static final long MAX_PIXELS = 40_000_000L;

    private static final float MASK_REACH = 100_000f;

    private static final float OUTSIDE_EPSILON = 1f / 512;

    private final PDDocument doc;

    private final float dpi;

    private final Report report;

    private final TransparencyScan scan = new TransparencyScan();

    private final Set<COSDictionary> flattenedAnnots = Collections.newSetFromMap(new IdentityHashMap<>());

    private FlattenRenderer renderer;

    private final InvisibleText invisible;

    private int counter;

    private Transparency(PDDocument doc, float dpi, Report report) {
        this.doc = doc;
        this.dpi = dpi;
        this.report = report;
        invisible = new InvisibleText(doc);
    }

    static void run(PDDocument doc, float dpi, Report report) throws IOException {
        Transparency t = new Transparency(doc, dpi, report);
        Map<COSDictionary, COSBase> groups = transferredMaskGroups(doc);
        try {
            int index = 0;
            for (PDPage page : doc.getPages()) {
                PdfFiles.stopIfInterrupted();
                try {
                    t.page(page, index);
                } catch (IOException | RuntimeException e) {
                    PdfFiles.stopIfInterrupted();
                    throw new IOException("The transparency on page " + (index + 1) + " could not be flattened for "
                            + "PDF/A-1 (" + e.getMessage() + "); use PDF/A-2 or 3, which keep it", e);
                }
                index++;
            }
        } finally {
            for (Map.Entry<COSDictionary, COSBase> e : groups.entrySet()) {
                e.getKey().setItem(COSName.G, e.getValue());
            }
        }
        t.neutralise();
    }

    private static Map<COSDictionary, COSBase> transferredMaskGroups(PDDocument doc) throws IOException {
        Map<COSDictionary, COSBase> groups = new IdentityHashMap<>();
        CosWalk.walk(doc, b -> {
            if (!(b instanceof COSDictionary mask) || !(mask.getDictionaryObject(COSName.G) instanceof COSStream)
                    || mask.getDictionaryObject(COSName.TR) == null || COSName.IDENTITY.equals(
                            mask.getDictionaryObject(COSName.TR)) || groups.containsKey(mask)) {
                return;
            }
            COSName s = mask.getCOSName(COSName.S);
            if ((COSName.ALPHA.equals(s) || COSName.LUMINOSITY.equals(s)) && transfersOutside(mask)) {
                groups.put(mask, mask.getItem(COSName.G));
            }
        });
        for (COSDictionary mask : groups.keySet()) {
            mask.setItem(COSName.G, everywhere(doc, (COSStream) mask.getDictionaryObject(COSName.G)));
        }
        return groups;
    }

    static boolean transfersOutside(COSDictionary mask) {
        if (COSName.LUMINOSITY.equals(mask.getCOSName(COSName.S)) && mask.containsKey(COSName.BC)) {
            return true;
        }
        try {
            float[] out = PDFunction.create(mask.getDictionaryObject(COSName.TR)).eval(new float[] {0f});
            return out.length == 0 || out[0] > OUTSIDE_EPSILON;
        } catch (IOException | RuntimeException e) {
            return true;
        }
    }

    private static COSStream everywhere(PDDocument doc, COSStream group) throws IOException {
        COSArray box = new COSArray();
        for (float v : new float[] {-MASK_REACH, -MASK_REACH, MASK_REACH, MASK_REACH}) {
            box.add(new COSFloat(v));
        }
        COSStream wrapper = doc.getDocument().createCOSStream();
        wrapper.setItem(COSName.TYPE, COSName.XOBJECT);
        wrapper.setItem(COSName.SUBTYPE, COSName.FORM);
        wrapper.setItem(COSName.BBOX, box);
        wrapper.setItem(COSName.GROUP, group.getDictionaryObject(COSName.GROUP));
        COSDictionary xobjects = new COSDictionary();
        xobjects.setItem(COSName.getPDFName("G0"), group);
        COSDictionary resources = new COSDictionary();
        resources.setItem(COSName.XOBJECT, xobjects);
        wrapper.setItem(COSName.RESOURCES, resources);
        try (java.io.OutputStream out = wrapper.createOutputStream()) {
            out.write("/G0 Do".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        }
        return wrapper;
    }

    private void page(PDPage page, int index) throws IOException {
        COSDictionary p = page.getCOSObject();
        COSDictionary res = page.getResources() == null ? null : page.getResources().getCOSObject();
        List<COSStream> streams = ContentGraph.contents(p);
        List<Object> tokens = streams.isEmpty() ? new ArrayList<>() : ContentTokens.parse(streams);
        TransparencyScan.Scan scanned = scan.scanAll(tokens, res, new Matrix(), 0);
        List<TransparencyScan.Op> ops = scanned.ops();
        List<COSDictionary> annots = transparentAnnotations(page, res);
        if (ops.isEmpty() && annots.isEmpty()) {
            return;
        }
        PDRectangle crop = page.getCropBox();
        Rectangle2D cropBox = new Rectangle2D.Double(crop.getLowerLeftX(), crop.getLowerLeftY(), crop.getWidth(),
                crop.getHeight());
        Rectangle2D region = null;
        for (TransparencyScan.Op op : ops) {
            Rectangle2D b = op.box() == null || op.text() ? cropBox : op.box();
            region = region == null ? (Rectangle2D) b.clone() : region.createUnion(b);
        }
        for (COSDictionary a : annots) {
            COSArray r = ContentGraph.array(a.getDictionaryObject(COSName.RECT));
            if (r != null && r.size() == 4) {
                PDRectangle rect = new PDRectangle(r);
                Rectangle2D b = new Rectangle2D.Double(rect.getLowerLeftX() - 1, rect.getLowerLeftY() - 1,
                        rect.getWidth() + 2, rect.getHeight() + 2);
                region = region == null ? b : region.createUnion(b);
            }
        }
        region = region == null ? null : region.createIntersection(cropBox);
        int insert = annots.isEmpty() ? insertionPoint(tokens, ops.get(ops.size() - 1).end() + 1) : tokens.size();
        PDImageXObject image = null;
        if (region != null && region.getWidth() >= 0.5 && region.getHeight() >= 0.5) {
            COSBase original = p.getItem(COSName.CONTENTS);
            COSStream prefix = doc.getDocument().createCOSStream();
            ContentTokens.write(prefix, tokens.subList(0, insert));
            p.setItem(COSName.CONTENTS, prefix);
            try {
                image = render(page, index, region, cropBox, annots);
            } finally {
                p.setItem(COSName.CONTENTS, original);
            }
        }
        if (image != null) {
            // The baked picture comes from the prefix renderer, which cannot simulate
            // overprint or DeviceCMYK group blending (PDFBox limits); say so instead
            // of silently shifting print colours. Live overprint outside the baked
            // prefix is untouched and needs no warning.
            boolean overprint = scanned.overprintOps().stream().anyMatch(o -> o.end() < insert)
                    || ops.stream().anyMatch(o -> o.overprint() && o.end() < insert);
            if (overprint) {
                report.warn("Overprint on page " + (index + 1) + " was drawn as a picture without"
                        + " overprint simulation, so printed colours may differ from the original");
            }
            if (ops.stream().anyMatch(o -> o.cmykGroup() && o.end() < insert)) {
                report.warn("A DeviceCMYK transparency group on page " + (index + 1) + " was blended"
                        + " in RGB while drawing transparent parts as pictures, so printed colours"
                        + " may differ from the original");
            }
            boolean cmykBaked = scanned.cmykOps().stream().anyMatch(c -> c.end() < insert
                    && ops.stream().anyMatch(o -> o.end() < insert && intersects(c.box(), o.box())));
            if (cmykBaked) {
                report.warn("DeviceCMYK colours on page " + (index + 1) + " were composited in RGB"
                        + " while drawing transparent parts as pictures, so printed colours may"
                        + " differ from the original");
            }
        }
        List<Object> out = rewrite(tokens, ops, insert, image, region, res, page);
        ContentTokens.replacePage(p, out);
        for (COSDictionary a : annots) {
            flattenedAnnots.add(a);
        }
        report.flattened(index);
    }

    private List<COSDictionary> transparentAnnotations(PDPage page, COSDictionary pageRes) {
        List<COSDictionary> out = new ArrayList<>();
        COSArray annots = ContentGraph.array(page.getCOSObject().getDictionaryObject(COSName.ANNOTS));
        if (annots == null) {
            return out;
        }
        for (int i = 0; i < annots.size(); i++) {
            COSDictionary a = ContentGraph.dict(annots.getObject(i));
            if (a == null) {
                continue;
            }
            boolean t = a.getDictionaryObject(COSName.CA) instanceof COSNumber n && n.floatValue() < 0.999f;
            COSDictionary ap = ContentGraph.dict(a.getDictionaryObject(COSName.AP));
            COSBase normal = ap == null ? null : ap.getDictionaryObject(COSName.N);
            if (!t && normal instanceof COSStream n) {
                t = scan.xobjectTransparent(n, pageRes, 0);
            } else if (!t && normal instanceof COSDictionary states) {
                for (COSName state : states.keySet()) {
                    if (!t && states.getDictionaryObject(state) instanceof COSStream n) {
                        t = scan.xobjectTransparent(n, pageRes, 0);
                    }
                }
            }
            if (t) {
                out.add(a);
            }
        }
        return out;
    }

    private PDImageXObject render(PDPage page, int index, Rectangle2D region, Rectangle2D crop,
            List<COSDictionary> annots) throws IOException {
        if (renderer == null) {
            renderer = new FlattenRenderer(doc);
        }
        Set<COSDictionary> include = Collections.newSetFromMap(new IdentityHashMap<>());
        include.addAll(annots);
        renderer.setAnnotationsFilter(a -> include.contains(a.getCOSObject()));
        double scale = dpi / 72.0;
        double pixels = crop.getWidth() * scale * crop.getHeight() * scale;
        if (pixels > MAX_PIXELS) {
            scale *= Math.sqrt(MAX_PIXELS / pixels);
        }
        int rotation = page.getRotation();
        page.setRotation(0);
        BufferedImage full;
        try {
            full = renderer.render(index, (float) scale);
        } finally {
            page.setRotation(rotation);
        }
        int x0 = clamp((int) Math.floor((region.getMinX() - crop.getMinX()) * scale), full.getWidth());
        int x1 = clamp((int) Math.ceil((region.getMaxX() - crop.getMinX()) * scale), full.getWidth());
        int y0 = clamp((int) Math.floor((crop.getMaxY() - region.getMaxY()) * scale), full.getHeight());
        int y1 = clamp((int) Math.ceil((crop.getMaxY() - region.getMinY()) * scale), full.getHeight());
        if (x1 <= x0 || y1 <= y0) {
            return null;
        }
        BufferedImage part = full.getSubimage(x0, y0, x1 - x0, y1 - y0);
        region.setRect(crop.getMinX() + x0 / scale, crop.getMaxY() - y1 / scale, (x1 - x0) / scale, (y1 - y0) / scale);
        return photographic(part) ? JPEGFactory.createFromImage(doc, part, 0.92f)
                : LosslessFactory.createFromImage(doc, part);
    }

    static boolean photographic(BufferedImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        long step = Math.max(1, (long) w * h / 65_536);
        java.util.HashSet<Integer> colours = new java.util.HashSet<>();
        for (long i = 0; i < (long) w * h; i += step) {
            colours.add(img.getRGB((int) (i % w), (int) (i / w)) & 0xFFFFFF);
            if (colours.size() > 1500) {
                return true;
            }
        }
        return false;
    }

    private static boolean intersects(Rectangle2D a, Rectangle2D b) {
        return a == null || b == null || a.intersects(b);
    }

    private static int clamp(int v, int max) {
        return Math.max(0, Math.min(max, v));
    }

    private static int insertionPoint(List<Object> tokens, int after) {
        int depth = 0;
        boolean text = false;
        for (int i = 0; i < tokens.size(); i++) {
            if (i >= after && depth <= 0 && !text) {
                return i;
            }
            if (tokens.get(i) instanceof Operator op) {
                switch (op.getName()) {
                    case "q" -> depth++;
                    case "Q" -> depth--;
                    case "BT" -> text = true;
                    case "ET" -> text = false;
                    default -> {
                    }
                }
            }
        }
        return tokens.size();
    }

    private List<Object> rewrite(List<Object> tokens, List<TransparencyScan.Op> ops, int insert, PDImageXObject image,
            Rectangle2D region, COSDictionary res, PDPage page) throws IOException {
        java.util.Map<Integer, TransparencyScan.Op> byEnd = new java.util.HashMap<>();
        for (TransparencyScan.Op op : ops) {
            byEnd.put(op.end(), op);
        }
        Set<Integer> dropped = new java.util.HashSet<>();
        for (TransparencyScan.Op op : ops) {
            if (!op.text() && !op.path()) {
                for (int i = op.start(); i <= op.end(); i++) {
                    dropped.add(i);
                }
            }
        }
        List<Object> out = new ArrayList<>(tokens.size() + 16);
        Deque<Matrix> ctmStack = new ArrayDeque<>();
        Deque<Integer> trStack = new ArrayDeque<>();
        Matrix ctm = new Matrix();
        int tr = 0;
        int start = 0;
        for (int i = 0; i <= tokens.size(); i++) {
            if (i == insert && image != null) {
                out.addAll(draw(image, region, ctm, res, page));
            }
            if (i == tokens.size()) {
                break;
            }
            Object t = tokens.get(i);
            if (!(t instanceof Operator op)) {
                continue;
            }
            List<Object> operation = tokens.subList(start, i + 1);
            int begin = start;
            start = i + 1;
            String name = op.getName();
            switch (name) {
                case "q" -> {
                    ctmStack.push(ctm.clone());
                    trStack.push(tr);
                }
                case "Q" -> {
                    if (!ctmStack.isEmpty()) {
                        ctm = ctmStack.pop();
                        tr = trStack.pop();
                    }
                }
                case "cm" -> {
                    Matrix m = TransparencyScan.matrix(operation.subList(0, operation.size() - 1));
                    if (m != null) {
                        ctm = m.multiply(ctm);
                    }
                }
                case "Tr" -> {
                    if (operation.size() == 2 && operation.get(0) instanceof COSNumber n) {
                        tr = n.intValue();
                    }
                }
                default -> {
                }
            }
            if (dropped.contains(begin) || dropped.contains(i)) {
                if ("Do".equals(name)) {
                    out.addAll(invisibleText(operation, res, page));
                }
                continue;
            }
            TransparencyScan.Op op2 = byEnd.get(i);
            if (op2 != null && op2.path()) {
                out.addAll(operation.subList(0, operation.size() - 1));
                out.add(Operator.getOperator("n"));
            } else if (op2 != null && op2.text()) {
                out.add(COSInteger.get(3));
                out.add(Operator.getOperator("Tr"));
                out.addAll(operation);
                out.add(COSInteger.get(tr));
                out.add(Operator.getOperator("Tr"));
            } else {
                out.addAll(operation);
            }
        }
        return out;
    }

    private List<Object> invisibleText(List<Object> operation, COSDictionary res, PDPage page) throws IOException {
        if (operation.size() != 2 || !(operation.get(0) instanceof COSName xn)
                || !(TransparencyScan.lookup(res, COSName.XOBJECT, xn) instanceof COSStream form)) {
            return List.of();
        }
        COSStream hidden = invisible.of(form);
        if (hidden == null) {
            return List.of();
        }
        COSDictionary x = xobjects(res, page);
        COSName name;
        do {
            name = COSName.getPDFName("PdfAText" + counter++);
        } while (x.containsKey(name));
        x.setItem(name, hidden);
        return List.of(name, Operator.getOperator("Do"));
    }

    private static COSDictionary xobjects(COSDictionary res, PDPage page) {
        COSDictionary resources = res;
        if (resources == null) {
            resources = new COSDictionary();
            page.getCOSObject().setItem(COSName.RESOURCES, resources);
        }
        COSDictionary x = ContentGraph.dict(resources.getDictionaryObject(COSName.XOBJECT));
        if (x == null) {
            x = new COSDictionary();
            resources.setItem(COSName.XOBJECT, x);
        }
        return x;
    }

    private List<Object> draw(PDImageXObject image, Rectangle2D region, Matrix ctm, COSDictionary res, PDPage page) {
        COSDictionary x = xobjects(res, page);
        COSName name;
        do {
            name = COSName.getPDFName("PdfAFlat" + counter++);
        } while (x.containsKey(name));
        x.setItem(name, image.getCOSObject());
        Matrix place = new Matrix((float) region.getWidth(), 0, 0, (float) region.getHeight(), (float) region.getX(),
                (float) region.getY());
        Matrix inverse;
        try {
            inverse = new Matrix(ctm.createAffineTransform().createInverse());
        } catch (java.awt.geom.NoninvertibleTransformException e) {
            inverse = new Matrix();
        }
        Matrix m = place.multiply(inverse);
        List<Object> ops = new ArrayList<>();
        ops.add(COSName.getPDFName("Artifact"));
        ops.add(Operator.getOperator("BMC"));
        ops.add(Operator.getOperator("q"));
        for (float v : new float[] {m.getScaleX(), m.getShearY(), m.getShearX(), m.getScaleY(), m.getTranslateX(),
                m.getTranslateY()}) {
            ops.add(new COSFloat(v));
        }
        ops.add(Operator.getOperator("cm"));
        ops.add(name);
        ops.add(Operator.getOperator("Do"));
        ops.add(Operator.getOperator("Q"));
        ops.add(Operator.getOperator("EMC"));
        return ops;
    }

    private void neutralise() throws IOException {
        CosWalk.walk(doc, b -> {
            if (!(b instanceof COSDictionary d)) {
                return;
            }
            if (COSName.EXT_G_STATE.equals(d.getCOSName(COSName.TYPE)) || d.containsKey(COSName.CA_NS)
                    || d.containsKey(COSName.CA)
                    || (d.containsKey(COSName.SMASK) || d.containsKey(COSName.BM)) && !(d instanceof COSStream)) {
                d.removeItem(COSName.SMASK);
                d.removeItem(COSName.CA);
                d.removeItem(COSName.CA_NS);
                COSBase bm = d.getDictionaryObject(COSName.BM);
                if (bm != null) {
                    d.setItem(COSName.BM, COSName.getPDFName("Normal"));
                }
            }
            if (d instanceof COSStream s && COSName.IMAGE.equals(s.getCOSName(COSName.SUBTYPE))) {
                s.removeItem(COSName.SMASK);
                s.removeItem(COSName.getPDFName("SMaskInData"));
            }
            COSDictionary group = ContentGraph.dict(d.getDictionaryObject(COSName.GROUP));
            if (group != null && COSName.TRANSPARENCY.equals(group.getCOSName(COSName.S))) {
                d.removeItem(COSName.GROUP);
            }
            if (COSName.ANNOT.equals(d.getCOSName(COSName.TYPE)) || d.containsKey(COSName.RECT) && d.containsKey(COSName.SUBTYPE)) {
                d.removeItem(COSName.CA);
            }
        });
        for (COSDictionary a : flattenedAnnots) {
            COSDictionary ap = new COSDictionary();
            COSStream empty = doc.getDocument().createCOSStream();
            empty.setItem(COSName.TYPE, COSName.XOBJECT);
            empty.setItem(COSName.SUBTYPE, COSName.FORM);
            COSArray r = ContentGraph.array(a.getDictionaryObject(COSName.RECT));
            PDRectangle rect = r == null || r.size() < 4 ? new PDRectangle(0, 0) : new PDRectangle(r);
            empty.setItem(COSName.BBOX, new PDRectangle(0, 0, rect.getWidth(), rect.getHeight()).getCOSArray());
            try (OutputStream o = empty.createOutputStream()) {
                o.write(new byte[0]);
            }
            COSDictionary old = ContentGraph.dict(a.getDictionaryObject(COSName.AP));
            COSDictionary states = old == null ? null : ContentGraph.dict(old.getDictionaryObject(COSName.N));
            if (states != null && !(states instanceof COSStream)) {
                COSDictionary blank = new COSDictionary();
                for (COSName state : states.keySet()) {
                    blank.setItem(state, empty);
                }
                ap.setItem(COSName.N, blank);
            } else {
                ap.setItem(COSName.N, empty);
            }
            a.setItem(COSName.AP, ap);
        }
    }
}
