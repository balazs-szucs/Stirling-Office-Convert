package stirling.software.officeconvert.optimize;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdfparser.PDFStreamParser;
import org.apache.pdfbox.pdfwriter.ContentStreamWriter;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceCMYK;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDAbstractPattern;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDShadingPattern;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDTilingPattern;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShading;

import stirling.software.officeconvert.extract.BrotliBudget;
import stirling.software.officeconvert.extract.PdfFiles;

/**
 * DeviceCMYK ink reduction: grey component replacement (GCR) plus a total ink
 * limit, applied in place to DeviceCMYK vector colours, sampled images,
 * inline images and exponential/stitching shadings. Separation, DeviceN and
 * ICCBased colours are never touched, so spot colourants are preserved.
 *
 * <p>The arithmetic is device arithmetic, deliberately not an ICC profile
 * regeneration: the grey component removed from C/M/Y is added to K (capped
 * by the remaining K headroom, so the removal never exceeds what K can take
 * up), and a total above the limit is scaled back proportionally. Colours
 * whose DeviceCMYK samples cannot be reached safely (sampled-function
 * shadings, mesh shadings, DCT/JPX images, images without an explicit
 * Decode, ICCBased/Indexed CMYK) are left exactly as they are and counted.
 */
final class CmykInk {

    private static final COSName DECODED_LENGTH = COSName.getPDFName("DL");

    private static final COSName INLINE_HEX = COSName.getPDFName("AHx");

    private static final byte[] HEX_DIGITS = "0123456789ABCDEF".getBytes(StandardCharsets.US_ASCII);

    record Applied(List<COSBase> changed, int unconverted) {}

    private final PdfOptimizer.InkReduction settings;

    private final Fresh fresh;

    private final BrotliBudget budget;

    private final Set<COSBase> changed = new LinkedHashSet<>();

    private final Set<COSBase> visited = Collections.newSetFromMap(new IdentityHashMap<>());

    private final Set<COSBase> visitedFunctions = Collections.newSetFromMap(new IdentityHashMap<>());

    private int unconverted;

    private CmykInk(PdfOptimizer.InkReduction settings, Fresh fresh, BrotliBudget budget) {
        this.settings = settings;
        this.fresh = fresh;
        this.budget = budget;
    }

    static Applied apply(PDDocument doc, Fresh fresh, PdfOptimizer.InkReduction settings) throws IOException {
        CmykInk run = new CmykInk(settings, fresh, BrotliBudget.of(doc));
        for (PDPage page : doc.getPages()) {
            PdfFiles.stopIfInterrupted();
            COSDictionary dict = page.getCOSObject();
            PDResources resources = page.getResources();
            COSBase holder = holderOf(resources, dict);
            run.fonts(resources, holder);
            run.scanResources(resources, holder);
            COSBase contents = dict.getDictionaryObject(COSName.CONTENTS);
            if (contents instanceof COSStream stream) {
                run.content(stream, resources, holder);
            } else if (contents instanceof COSArray array) {
                run.contentArray(array, dict, resources, holder);
            }
            if (dict.getDictionaryObject(COSName.ANNOTS) instanceof COSArray annots) {
                for (int i = 0; i < annots.size(); i++) {
                    if (annots.getObject(i) instanceof COSDictionary annot) {
                        run.annotation(annot, annots.get(i) instanceof COSObject ? annot : dict, resources,
                                holder);
                    }
                }
            }
        }
        COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
        if (catalog.getDictionaryObject(COSName.ACRO_FORM) instanceof COSDictionary form) {
            COSBase holder = catalog.getItem(COSName.ACRO_FORM) instanceof COSObject ? form : catalog;
            run.appearanceString(form, holder);
            if (form.getDictionaryObject(COSName.FIELDS) instanceof COSArray fields) {
                run.fields(fields, form);
            }
        }
        return new Applied(new ArrayList<>(run.changed), run.unconverted);
    }

    /** Grey component replacement then total-ink scaling, on clamped 0..1 ink values. */
    static float[] reduce(float c, float m, float y, float k, float strength, float limit) {
        c = clamp01(c);
        m = clamp01(m);
        y = clamp01(y);
        k = clamp01(k);
        float grey = Math.min(c, Math.min(m, y));
        float drop = Math.min(strength * grey, 1 - k);
        c -= drop;
        m -= drop;
        y -= drop;
        k += drop;
        float total = c + m + y + k;
        if (total > limit && total > 0) {
            float scale = limit / total;
            c *= scale;
            m *= scale;
            y *= scale;
            k *= scale;
        }
        return new float[] {c, m, y, k};
    }

    private float[] reduce(float[] cmyk) {
        return reduce(cmyk[0], cmyk[1], cmyk[2], cmyk[3], settings.gcrStrength(), settings.totalInkLimit());
    }

    private static float clamp01(float v) {
        return Math.max(0, Math.min(1, v));
    }

    private static float rounded(float v) {
        return Math.round(v * 10000) / 10000f;
    }

    private static boolean differs(float[] a, float[] b) {
        for (int i = 0; i < 4; i++) {
            if (Math.abs(a[i] - b[i]) > 0.00005f) {
                return true;
            }
        }
        return false;
    }

    // -- traversal -----------------------------------------------------------

    private void fields(COSArray fields, COSBase holder) throws IOException {
        ArrayDeque<COSArray> queue = new ArrayDeque<>();
        queue.add(fields);
        while (!queue.isEmpty()) {
            COSArray level = queue.poll();
            for (int i = 0; i < level.size(); i++) {
                if (level.getObject(i) instanceof COSDictionary field && visited.add(field)) {
                    appearanceString(field, level.get(i) instanceof COSObject ? field : holder);
                    if (field.getDictionaryObject(COSName.KIDS) instanceof COSArray kids) {
                        queue.add(kids);
                    }
                }
            }
        }
    }

    private void annotation(COSDictionary annot, COSBase holder, PDResources pageResources, COSBase pageHolder)
            throws IOException {
        if (!visited.add(annot)) {
            return;
        }
        boolean edited = cmykArray(annot, COSName.C) | cmykArray(annot, COSName.IC);
        if (annot.getDictionaryObject(COSName.MK) instanceof COSDictionary mk) {
            edited |= cmykArray(mk, COSName.BC) | cmykArray(mk, COSName.BG);
        }
        if (edited) {
            changed.add(holder);
        }
        appearanceString(annot, holder);
        if (annot.getDictionaryObject(COSName.AP) instanceof COSDictionary ap) {
            for (COSName which : new COSName[] {COSName.N, COSName.R, COSName.D}) {
                COSBase entry = ap.getDictionaryObject(which);
                if (entry instanceof COSStream stream) {
                    form(stream, pageResources, pageHolder);
                } else if (entry instanceof COSDictionary states) {
                    for (COSName state : states.keySet()) {
                        if (states.getDictionaryObject(state) instanceof COSStream stream) {
                            form(stream, pageResources, pageHolder);
                        }
                    }
                }
            }
        }
    }

    /** Annotation colour arrays of four numbers are DeviceCMYK by definition. */
    private boolean cmykArray(COSDictionary dict, COSName key) {
        if (!(dict.getDictionaryObject(key) instanceof COSArray colour) || colour.size() != 4) {
            return false;
        }
        float[] components = numbers(colour);
        if (components == null) {
            return false;
        }
        float[] reduced = reduce(components);
        if (!differs(reduced, components)) {
            return false;
        }
        COSArray out = new COSArray();
        for (float v : reduced) {
            out.add(new COSFloat(rounded(v)));
        }
        dict.setItem(key, out);
        return true;
    }

    private void appearanceString(COSDictionary dict, COSBase holder) throws IOException {
        if (!(dict.getDictionaryObject(COSName.DA) instanceof COSString da)) {
            return;
        }
        byte[] rewritten = rewrite(da.getBytes(), null, holder);
        if (rewritten != null) {
            dict.setItem(COSName.DA, new COSString(rewritten));
            changed.add(holder);
        }
    }

    private void form(COSStream stream, PDResources parent, COSBase parentHolder) throws IOException {
        if (visited.contains(stream)) {
            return;
        }
        PDFormXObject form = new PDFormXObject(stream);
        PDResources resources = form.getResources() != null ? form.getResources() : parent;
        COSBase holder = form.getResources() != null ? holderOf(resources, stream) : parentHolder;
        fonts(resources, holder);
        scanResources(resources, holder);
        content(stream, resources, holder);
    }

    private void fonts(PDResources resources, COSBase holder) throws IOException {
        if (resources == null) {
            return;
        }
        for (COSName name : resources.getFontNames()) {
            PDFont font;
            try {
                font = resources.getFont(name);
            } catch (IOException | RuntimeException e) {
                continue;
            }
            if (font instanceof PDType3Font type3 && visited.add(type3.getCOSObject())
                    && type3.getCharProcs() != null) {
                PDResources own = type3.getResources() != null ? type3.getResources() : resources;
                COSBase ownHolder = type3.getResources() != null
                        ? holderOf(own, type3.getCOSObject().getKey() != null ? type3.getCOSObject()
                                : holder instanceof COSDictionary d ? d : type3.getCOSObject())
                        : holder;
                if (own != resources) {
                    fonts(own, ownHolder);
                }
                for (COSName glyph : type3.getCharProcs().keySet()) {
                    if (type3.getCharProcs().getDictionaryObject(glyph) instanceof COSStream proc) {
                        content(proc, own, ownHolder);
                    }
                }
            }
        }
    }

    /** Shadings and tiling patterns named in resources, reached even if an operator is missed. */
    private void scanResources(PDResources resources, COSBase holder) throws IOException {
        if (resources == null) {
            return;
        }
        COSDictionary dict = resources.getCOSObject();
        if (dict.getDictionaryObject(COSName.SHADING) instanceof COSDictionary shadings) {
            for (COSName name : shadings.keySet()) {
                PDShading shading = safeShading(resources, name);
                if (shading != null) {
                    shading(shading, holderOf(resources, COSName.SHADING, shading.getCOSObject(), holder));
                }
            }
        }
        if (dict.getDictionaryObject(COSName.PATTERN) instanceof COSDictionary patterns) {
            for (COSName name : patterns.keySet()) {
                pattern(resources, name, holder);
            }
        }
    }

    private void contentArray(COSArray array, COSDictionary page, PDResources resources, COSBase holder)
            throws IOException {
        List<COSStream> streams = new ArrayList<>();
        for (int i = 0; i < array.size(); i++) {
            if (array.getObject(i) instanceof COSStream stream) {
                streams.add(stream);
            }
        }
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        for (COSStream stream : streams) {
            if (!visited.add(stream)) {
                return;
            }
            byte[] data = Recoder.decoded(stream, budget);
            if (data == null) {
                unconverted++;
                return;
            }
            all.write(data);
            all.write('\n');
        }
        byte[] rewritten = rewrite(all.toByteArray(), resources, holder);
        if (rewritten == null) {
            return;
        }
        COSStream single = new COSStream();
        try (OutputStream out = single.createOutputStream()) {
            out.write(rewritten);
        }
        page.setItem(COSName.CONTENTS, fresh.add(single));
        changed.add(page.getKey() != null ? page : holder);
    }

    private void content(COSStream stream, PDResources resources, COSBase holder) throws IOException {
        if (!visited.add(stream)) {
            return;
        }
        byte[] data = Recoder.decoded(stream, budget);
        if (data == null) {
            unconverted++;
            return;
        }
        byte[] rewritten = rewrite(data, resources, holder);
        if (rewritten != null) {
            overwrite(stream, rewritten);
            changed.add(stream);
        }
    }

    private static void overwrite(COSStream stream, byte[] data) throws IOException {
        stream.removeItem(COSName.DECODE_PARMS);
        stream.removeItem(DECODED_LENGTH);
        try (OutputStream out = stream.createOutputStream(COSName.FLATE_DECODE)) {
            out.write(data);
        }
    }

    private static COSBase holderOf(PDResources resources, COSDictionary owner) {
        if (resources == null) {
            return owner;
        }
        COSDictionary dict = resources.getCOSObject();
        if (dict.getKey() != null) {
            return dict;
        }
        COSDictionary node = owner;
        for (int depth = 0; node != null && depth < 64; depth++) {
            if (node.getDictionaryObject(COSName.RESOURCES) == dict) {
                return node;
            }
            node = node.getDictionaryObject(COSName.PARENT) instanceof COSDictionary parent ? parent : null;
        }
        return owner;
    }

    private static COSBase holderOf(PDResources resources, COSName category, COSDictionary target, COSBase holder) {
        if (target.getKey() != null) {
            return target;
        }
        if (resources != null && resources.getCOSObject().getDictionaryObject(category) instanceof COSDictionary sub
                && sub.getKey() != null) {
            return sub;
        }
        return holder;
    }

    // -- content streams -----------------------------------------------------

    private static final class State {

        boolean fillCmyk;

        boolean strokeCmyk;

        boolean fillPattern;

        boolean strokePattern;

        PDColorSpace fillUnder;

        PDColorSpace strokeUnder;

        State copy() {
            State s = new State();
            s.fillCmyk = fillCmyk;
            s.strokeCmyk = strokeCmyk;
            s.fillPattern = fillPattern;
            s.strokePattern = strokePattern;
            s.fillUnder = fillUnder;
            s.strokeUnder = strokeUnder;
            return s;
        }
    }

    private byte[] rewrite(byte[] data, PDResources resources, COSBase holder) throws IOException {
        List<Object> tokens;
        try {
            tokens = new PDFStreamParser(data).parse();
        } catch (IOException | RuntimeException e) {
            if (e instanceof InterruptedIOException interrupted) {
                throw interrupted;
            }
            unconverted++;
            return null;
        }
        List<Object> out = new ArrayList<>(tokens.size());
        List<COSBase> operands = new ArrayList<>();
        State state = new State();
        ArrayDeque<State> saved = new ArrayDeque<>();
        boolean edited = false;
        for (Object token : tokens) {
            if (token instanceof COSBase operand) {
                operands.add(operand);
                continue;
            }
            if (!(token instanceof Operator op)) {
                continue;
            }
            List<Object> replacement = convert(op, operands, state, saved, resources, holder);
            if (replacement != null) {
                out.addAll(replacement);
                edited = true;
            } else {
                out.addAll(operands);
                out.add(op);
            }
            operands.clear();
        }
        if (!operands.isEmpty()) {
            unconverted++;
            return null;
        }
        if (!edited) {
            return null;
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(data.length);
        new ContentStreamWriter(bytes).writeTokens(out);
        return bytes.toByteArray();
    }

    private List<Object> convert(Operator op, List<COSBase> operands, State state, ArrayDeque<State> saved,
            PDResources resources, COSBase holder) throws IOException {
        String name = op.getName();
        switch (name) {
            case "q" -> saved.push(state.copy());
            case "Q" -> {
                if (!saved.isEmpty()) {
                    State back = saved.pop();
                    state.fillCmyk = back.fillCmyk;
                    state.strokeCmyk = back.strokeCmyk;
                    state.fillPattern = back.fillPattern;
                    state.strokePattern = back.strokePattern;
                    state.fillUnder = back.fillUnder;
                    state.strokeUnder = back.strokeUnder;
                }
            }
            case "k", "K" -> {
                boolean fill = name.equals("k");
                setSpace(state, fill, true, false, null);
                float[] c = numbers(operands, 4);
                return c == null ? null : cmykOperands(c, name);
            }
            case "g", "G", "rg", "RG" -> setSpace(state, name.equals("g") || name.equals("rg"), false, false, null);
            case "cs", "CS" -> colourSpace(operands, state, name.equals("cs"), resources);
            case "sc", "scn", "SC", "SCN" -> {
                return colour(op, operands, state, name.equals("sc") || name.equals("scn"), resources, holder);
            }
            case "sh" -> {
                if (operands.size() == 1 && operands.get(0) instanceof COSName shading && resources != null) {
                    PDShading found = safeShading(resources, shading);
                    if (found != null) {
                        shading(found, holderOf(resources, COSName.SHADING, found.getCOSObject(), holder));
                    }
                }
            }
            case "gs" -> {
                if (operands.size() == 1 && operands.get(0) instanceof COSName gs && resources != null) {
                    graphicsState(resources, gs, holder);
                }
            }
            case "Do" -> {
                if (operands.size() == 1 && operands.get(0) instanceof COSName xobject && resources != null) {
                    xobject(resources, xobject, holder);
                }
            }
            case "BI" -> {
                return inlineImage(op);
            }
            default -> {
                return null;
            }
        }
        return null;
    }

    private List<Object> cmykOperands(float[] components, String operator) {
        float[] reduced = reduce(components);
        if (!differs(reduced, components)) {
            return null;
        }
        List<Object> out = new ArrayList<>(5);
        for (float v : reduced) {
            out.add(new COSFloat(rounded(v)));
        }
        out.add(Operator.getOperator(operator));
        return out;
    }

    private static void setSpace(State state, boolean fill, boolean cmyk, boolean pattern, PDColorSpace under) {
        if (fill) {
            state.fillCmyk = cmyk;
            state.fillPattern = pattern;
            state.fillUnder = under;
        } else {
            state.strokeCmyk = cmyk;
            state.strokePattern = pattern;
            state.strokeUnder = under;
        }
    }

    private void colourSpace(List<COSBase> operands, State state, boolean fill, PDResources resources)
            throws IOException {
        if (operands.size() != 1 || !(operands.get(0) instanceof COSName name)) {
            return;
        }
        if (COSName.DEVICECMYK.equals(name)) {
            setSpace(state, fill, true, false, null);
            return;
        }
        if (resources == null) {
            setSpace(state, fill, false, false, null);
            return;
        }
        PDColorSpace space;
        try {
            space = PDColorSpace.create(name, resources);
        } catch (IOException | RuntimeException e) {
            if (e instanceof InterruptedIOException interrupted) {
                throw interrupted;
            }
            setSpace(state, fill, false, false, null);
            return;
        }
        if (space instanceof PDPattern pattern) {
            setSpace(state, fill, false, true, pattern.getUnderlyingColorSpace());
        } else {
            // Separation/DeviceN/ICCBased/Lab/Indexed keep their colourants untouched.
            setSpace(state, fill, space instanceof PDDeviceCMYK, false, null);
        }
    }

    private List<Object> colour(Operator op, List<COSBase> operands, State state, boolean fill,
            PDResources resources, COSBase holder) throws IOException {
        boolean pattern = fill ? state.fillPattern : state.strokePattern;
        if (pattern) {
            if (!operands.isEmpty() && operands.get(operands.size() - 1) instanceof COSName name) {
                if (resources != null) {
                    pattern(resources, name, holder);
                }
                PDColorSpace under = fill ? state.fillUnder : state.strokeUnder;
                if (under instanceof PDDeviceCMYK && operands.size() == 5) {
                    float[] components = numbers(operands.subList(0, 4), 4);
                    if (components != null) {
                        float[] reduced = reduce(components);
                        if (differs(reduced, components)) {
                            List<Object> out = new ArrayList<>(6);
                            for (float v : reduced) {
                                out.add(new COSFloat(rounded(v)));
                            }
                            out.add(name);
                            out.add(op);
                            return out;
                        }
                    }
                }
            }
            return null;
        }
        boolean cmyk = fill ? state.fillCmyk : state.strokeCmyk;
        if (!cmyk) {
            return null;
        }
        float[] components = numbers(operands, 4);
        return components == null ? null : cmykOperands(components, op.getName());
    }

    private void graphicsState(PDResources resources, COSName name, COSBase holder) throws IOException {
        if (!(resources.getCOSObject().getDictionaryObject(COSName.EXT_G_STATE) instanceof COSDictionary states)
                || !(states.getDictionaryObject(name) instanceof COSDictionary state) || !visited.add(state)) {
            return;
        }
        if (state.getDictionaryObject(COSName.SMASK) instanceof COSDictionary mask
                && mask.getDictionaryObject(COSName.G) instanceof COSStream group) {
            form(group, resources, mask.getKey() != null ? mask : holder);
        }
    }

    private void xobject(PDResources resources, COSName name, COSBase holder) throws IOException {
        PDXObject xobject;
        try {
            xobject = resources.getXObject(name);
        } catch (IOException | RuntimeException e) {
            if (e instanceof InterruptedIOException interrupted) {
                throw interrupted;
            }
            return;
        }
        if (xobject instanceof PDImageXObject image) {
            image(image);
        } else if (xobject instanceof PDFormXObject form) {
            form(form.getCOSObject(), resources, holder);
        }
    }

    private void pattern(PDResources resources, COSName name, COSBase holder) throws IOException {
        PDAbstractPattern pattern;
        try {
            pattern = resources.getPattern(name);
        } catch (IOException | RuntimeException e) {
            if (e instanceof InterruptedIOException interrupted) {
                throw interrupted;
            }
            return;
        }
        if (pattern instanceof PDTilingPattern tiling && tiling.getCOSObject() instanceof COSStream stream) {
            PDResources own = tiling.getResources() != null ? tiling.getResources() : resources;
            COSBase ownHolder = tiling.getResources() != null ? holderOf(own, stream) : holder;
            fonts(own, ownHolder);
            scanResources(own, ownHolder);
            content(stream, own, ownHolder);
        } else if (pattern instanceof PDShadingPattern shadingPattern) {
            PDShading found = safeShading(shadingPattern);
            if (found != null) {
                shading(found, holderOf(resources, COSName.PATTERN, found.getCOSObject(), holder));
            }
        }
    }

    private static PDShading safeShading(PDResources resources, COSName name) {
        try {
            return resources.getShading(name);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static PDShading safeShading(PDShadingPattern pattern) {
        try {
            return pattern.getShading();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    // -- shadings ------------------------------------------------------------

    private void shading(PDShading shading, COSBase holder) {
        COSDictionary dict = shading.getCOSObject();
        if (!visited.add(dict)) {
            return;
        }
        PDColorSpace space;
        try {
            space = shading.getColorSpace();
        } catch (IOException | RuntimeException e) {
            return;
        }
        if (!(space instanceof PDDeviceCMYK)) {
            return;
        }
        boolean reduced = function(dict.getDictionaryObject(COSName.FUNCTION), holder);
        if (dict.getDictionaryObject(COSName.BACKGROUND) instanceof COSArray background
                && background.size() == 4) {
            float[] components = numbers(background);
            if (components != null) {
                float[] out = reduce(components);
                if (differs(out, components)) {
                    COSArray reducedArray = new COSArray();
                    for (float v : out) {
                        reducedArray.add(new COSFloat(rounded(v)));
                    }
                    dict.setItem(COSName.BACKGROUND, reducedArray);
                    reduced = true;
                }
            }
        }
        if (!reduced) {
            unconverted++;
        } else {
            changed.add(dict.getKey() != null ? dict : holder);
        }
    }

    /** Exponential (Type 2) and stitching (Type 3) functions only; sampled/mesh keeps counted by caller. */
    private boolean function(COSBase fn, COSBase holder) {
        if (fn instanceof COSArray array) {
            boolean any = false;
            for (int i = 0; i < array.size(); i++) {
                any |= function(array.getObject(i), holder);
            }
            return any;
        }
        if (!(fn instanceof COSDictionary dict) || !visitedFunctions.add(dict)) {
            return fn instanceof COSDictionary;
        }
        int type = dict.getInt(COSName.FUNCTION_TYPE, -1);
        if (type == 2) {
            boolean any = false;
            for (COSName key : new COSName[] {COSName.C0, COSName.C1}) {
                if (dict.getDictionaryObject(key) instanceof COSArray values && values.size() == 4) {
                    float[] components = numbers(values);
                    if (components != null) {
                        float[] out = reduce(components);
                        if (differs(out, components)) {
                            COSArray reduced = new COSArray();
                            for (float v : out) {
                                reduced.add(new COSFloat(rounded(v)));
                            }
                            dict.setItem(key, reduced);
                            any = true;
                        }
                    }
                }
            }
            if (any) {
                changed.add(dict.getKey() != null ? dict : holder);
            }
            return true;
        }
        if (type == 3 && dict.getDictionaryObject(COSName.FUNCTIONS) instanceof COSArray subs) {
            boolean any = false;
            for (int i = 0; i < subs.size(); i++) {
                any |= function(subs.getObject(i), holder);
            }
            return any;
        }
        return false;
    }

    // -- images ----------------------------------------------------------------

    private void image(PDImageXObject image) throws IOException {
        COSStream stream = image.getCOSObject();
        if (!visited.add(stream)) {
            return;
        }
        PDColorSpace space;
        try {
            space = image.getColorSpace();
        } catch (IOException | RuntimeException e) {
            return;
        }
        if (!(space instanceof PDDeviceCMYK) || image.isStencil()) {
            return;
        }
        if (image.getBitsPerComponent() != 8 || !plainFilters(stream)) {
            unconverted++;
            return;
        }
        long width = stream.getInt(COSName.WIDTH, stream.getInt(COSName.W, -1));
        long height = stream.getInt(COSName.HEIGHT, stream.getInt(COSName.H, -1));
        if (width <= 0 || height <= 0 || width * height > Recoder.MAX_DECODED_BYTES / 4) {
            unconverted++;
            return;
        }
        float[][] decode = decodePairs(stream.getDictionaryObject(COSName.DECODE, COSName.D));
        if (decode == null) {
            unconverted++;
            return;
        }
        byte[] data = Recoder.decoded(stream, budget);
        if (data == null || data.length != width * height * 4) {
            unconverted++;
            return;
        }
        if (reduceSamples(data, decode)) {
            overwrite(stream, data);
            changed.add(stream);
        }
    }

    private List<Object> inlineImage(Operator op) {
        COSDictionary params = op.getImageParameters();
        if (params == null || op.getImageData() == null) {
            return null;
        }
        COSBase cs = params.getDictionaryObject(COSName.CS, COSName.COLORSPACE);
        boolean cmyk = COSName.CMYK.equals(cs) || COSName.DEVICECMYK.equals(cs);
        if (!cmyk) {
            return null;
        }
        long width = params.getInt(COSName.W, params.getInt(COSName.WIDTH, -1));
        long height = params.getInt(COSName.H, params.getInt(COSName.HEIGHT, -1));
        byte[] data = op.getImageData();
        float[][] decode = decodePairs(params.getDictionaryObject(COSName.D, COSName.DECODE));
        long needed = width > 0 && height > 0 && width * height <= Recoder.MAX_DECODED_BYTES / 4
                ? width * height * 4 : -1;
        if (params.getInt(COSName.BPC, params.getInt(COSName.BITS_PER_COMPONENT, 1)) != 8
                || params.getDictionaryObject(COSName.F, COSName.FILTER) != null || decode == null || needed < 0
                || data.length < needed) {
            unconverted++;
            return null;
        }
        // The parser keeps the whitespace before EI in the data; only the first
        // width*height*4 bytes are samples and the rest is re-encoded away.
        byte[] samples = data.length == needed ? data : java.util.Arrays.copyOf(data, (int) needed);
        if (!reduceSamples(samples, decode)) {
            return null;
        }
        COSDictionary out = new COSDictionary();
        for (COSName key : params.keySet()) {
            if (!COSName.F.equals(key) && !COSName.FILTER.equals(key)
                    && !COSName.DP.equals(key) && !COSName.DECODE_PARMS.equals(key)) {
                out.setItem(key, params.getDictionaryObject(key));
            }
        }
        out.setItem(COSName.F, INLINE_HEX);
        Operator replacement = Operator.getOperator("BI");
        replacement.setImageParameters(out);
        replacement.setImageData(hex(samples));
        List<Object> result = new ArrayList<>(1);
        result.add(replacement);
        return result;
    }

    private static boolean plainFilters(COSStream stream) {
        COSBase filter = stream.getDictionaryObject(COSName.FILTER);
        if (filter == null) {
            return true;
        }
        List<String> names = new ArrayList<>();
        if (filter instanceof COSName n) {
            names.add(n.getName());
        } else if (filter instanceof COSArray a) {
            for (int i = 0; i < a.size(); i++) {
                if (a.getObject(i) instanceof COSName n) {
                    names.add(n.getName());
                }
            }
        } else {
            return false;
        }
        for (String name : names) {
            switch (name) {
                case "FlateDecode", "Fl", "ASCII85Decode", "A85", "ASCIIHexDecode", "AHx", "RunLengthDecode", "RL",
                        "LZWDecode", "LZW" -> {
                }
                default -> {
                    return false;
                }
            }
        }
        return true;
    }

    /** Per-channel [lo,hi] pairs, each exactly 0..1 or 1..0; anything else is left alone. */
    private static float[][] decodePairs(COSBase decode) {
        if (!(decode instanceof COSArray array) || array.size() != 8) {
            return null;
        }
        float[] values = numbers(array);
        if (values == null) {
            return null;
        }
        float[][] pairs = new float[4][2];
        for (int c = 0; c < 4; c++) {
            float lo = values[2 * c];
            float hi = values[2 * c + 1];
            boolean forward = Math.abs(lo) < 0.0001f && Math.abs(hi - 1) < 0.0001f;
            boolean reverse = Math.abs(lo - 1) < 0.0001f && Math.abs(hi) < 0.0001f;
            if (!forward && !reverse) {
                return null;
            }
            pairs[c][0] = lo;
            pairs[c][1] = hi;
        }
        return pairs;
    }

    private boolean reduceSamples(byte[] data, float[][] decode) {
        boolean any = false;
        float[] components = new float[4];
        for (int i = 0; i + 3 < data.length; i += 4) {
            boolean pixel = false;
            for (int c = 0; c < 4; c++) {
                components[c] = decode[c][0] + (data[i + c] & 0xFF) / 255f * (decode[c][1] - decode[c][0]);
            }
            float[] reduced = reduce(components);
            for (int c = 0; c < 4; c++) {
                if (Math.abs(reduced[c] - components[c]) > 0.5f / 255) {
                    pixel = true;
                }
                float sample = (reduced[c] - decode[c][0]) / (decode[c][1] - decode[c][0]);
                data[i + c] = (byte) Math.round(clamp01(sample) * 255);
            }
            any |= pixel;
        }
        return any;
    }

    private static byte[] hex(byte[] samples) {
        byte[] out = new byte[samples.length * 2 + 1];
        for (int i = 0; i < samples.length; i++) {
            out[2 * i] = HEX_DIGITS[samples[i] >> 4 & 0xF];
            out[2 * i + 1] = HEX_DIGITS[samples[i] & 0xF];
        }
        out[out.length - 1] = '>';
        return out;
    }

    // -- numbers ---------------------------------------------------------------

    private static float[] numbers(List<COSBase> operands, int count) {
        if (operands.size() != count) {
            return null;
        }
        float[] values = new float[count];
        for (int i = 0; i < count; i++) {
            if (!(operands.get(i) instanceof COSNumber n)) {
                return null;
            }
            values[i] = n.floatValue();
        }
        return values;
    }

    private static float[] numbers(COSArray array) {
        float[] values = new float[array.size()];
        for (int i = 0; i < values.length; i++) {
            if (!(array.getObject(i) instanceof COSNumber n)) {
                return null;
            }
            values[i] = n.floatValue();
        }
        return values;
    }
}
