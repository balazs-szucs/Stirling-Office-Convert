package stirling.software.officeconvert.optimize;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.Deflater;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSObjectKey;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;

import stirling.software.officeconvert.extract.BrotliBudget;
import stirling.software.officeconvert.extract.PdfFiles;

/**
 * Crops uniform white border rows/columns from a scanned page image and compensates the placement
 * so the page renders exactly as before.
 *
 * <p>Only a narrow, provably safe shape is touched: the image is the first thing painted by a
 * page's single content stream, is referenced exactly once in the whole document (from that
 * page's resources), is drawn exactly once, its placement matrix is axis-aligned with positive
 * scales, and the document contains no form XObjects, tiling patterns or Type3 glyphs that
 * could draw it some other way. The trimmed pixels are re-encoded
 * with Flate, and the crop is only kept when that encoding is smaller than the stream it
 * replaces, so the result can never grow the file. JBIG2/CCITT/DCT/JPX encoded images are left
 * alone: this module has no encoder for them, and a Flate re-encode of a trimmed bilevel scan is
 * larger than the JBIG2/CCITT original (measured; see the margin-crop synth README).
 */
final class MarginCrop {

    private static final Set<String> PAINTING = Set.of("S", "s", "f", "F", "f*", "B", "B*", "b", "b*", "sh",
            "Do", "Tj", "TJ", "'", "\"");

    private static final COSName PATTERN_TYPE = COSName.getPDFName("PatternType");

    private static final COSName DL = COSName.getPDFName("DL");

    private static final long MAX_PIXELS = 100_000_000L;

    // The inserted correction operators and dictionary changes cost well under this many bytes;
    // requiring savings past it guarantees the file shrinks overall.
    private static final long MARGIN = 256;

    record Applied(List<COSBase> changed) {}

    private record Census(Map<COSObjectKey, Integer> refs, boolean blocked) {}

    /** box is {left, bottom, width, height} in source pixels, bottom counted from the last row. */
    private record Crop(COSStream stream, byte[] data, COSDictionary parms, int[] box, int sourceWidth,
            int sourceHeight) {}

    private record DoEvent(String name, int nameStart, int opEnd, boolean paintedBefore, boolean inText,
            boolean straight) {}

    private MarginCrop() {}

    static Applied apply(PDDocument doc, BrotliBudget budget, PdfOptimizer.Effort effort) throws IOException {
        Census census;
        try {
            census = census(doc);
        } catch (RuntimeException e) {
            return new Applied(List.of());
        }
        if (census.blocked()) {
            return new Applied(List.of());
        }
        List<PDPage> pages = new ArrayList<>();
        try {
            for (PDPage page : doc.getPages()) {
                pages.add(page);
            }
        } catch (RuntimeException e) {
            return new Applied(List.of());
        }
        List<COSBase> changed = new ArrayList<>();
        for (PDPage page : pages) {
            PdfFiles.stopIfInterrupted();
            try {
                processPage(page, census, budget, effort, changed);
            } catch (InterruptedIOException e) {
                throw e;
            } catch (IOException | RuntimeException e) {
                // A page that cannot be read closely enough is simply not cropped.
            }
        }
        return new Applied(changed);
    }

    private static void processPage(PDPage page, Census census, BrotliBudget budget,
            PdfOptimizer.Effort effort, List<COSBase> changed) throws IOException {
        COSDictionary pageDict = page.getCOSObject();
        if (!(Recoder.resolve(pageDict.getItem(COSName.CONTENTS)) instanceof COSStream content)) {
            return;
        }
        COSObjectKey contentKey = content.getKey();
        if (contentKey == null || census.refs().getOrDefault(contentKey, 0) != 1) {
            return;
        }
        COSDictionary resources = resources(pageDict);
        if (resources == null
                || !(Recoder.resolve(resources.getDictionaryObject(COSName.XOBJECT))
                        instanceof COSDictionary xobjects)) {
            return;
        }
        byte[] contentBytes = Recoder.decoded(content, budget);
        if (contentBytes == null) {
            return;
        }
        List<DoEvent> events = scan(contentBytes);
        if (events == null || events.isEmpty()) {
            return;
        }
        Map<String, Integer> uses = new HashMap<>();
        for (DoEvent event : events) {
            uses.merge(event.name(), 1, Integer::sum);
        }
        List<Crop> crops = new ArrayList<>();
        List<DoEvent> kept = new ArrayList<>();
        Set<COSObjectKey> planned = new HashSet<>();
        for (DoEvent event : events) {
            if (event.paintedBefore() || event.inText() || !event.straight()
                    || uses.get(event.name()) != 1) {
                continue;
            }
            if (!(xobjects.getItem(COSName.getPDFName(event.name())) instanceof COSObject ref)
                    || ref.getKey() == null || !planned.add(ref.getKey())
                    || census.refs().getOrDefault(ref.getKey(), 0) != 1
                    || !(Recoder.resolve(ref) instanceof COSStream image)) {
                continue;
            }
            Crop crop = crop(image, budget, effort);
            if (crop != null) {
                crops.add(crop);
                kept.add(event);
            }
        }
        if (crops.isEmpty()) {
            return;
        }
        byte[] rewritten = rewriteContent(contentBytes, crops, kept);
        byte[] encoded = Deflate.best(rewritten, effort);
        for (Crop crop : crops) {
            try (OutputStream out = crop.stream().createRawOutputStream()) {
                out.write(crop.data());
            }
            crop.stream().setItem(COSName.FILTER, COSName.FLATE_DECODE);
            if (crop.parms() != null) {
                crop.stream().setItem(COSName.DECODE_PARMS, crop.parms());
            } else {
                crop.stream().removeItem(COSName.DECODE_PARMS);
            }
            crop.stream().removeItem(DL);
            crop.stream().setInt(COSName.WIDTH, crop.box()[2]);
            crop.stream().setInt(COSName.HEIGHT, crop.box()[3]);
            changed.add(crop.stream());
        }
        try (OutputStream out = content.createRawOutputStream()) {
            out.write(encoded);
        }
        content.setItem(COSName.FILTER, COSName.FLATE_DECODE);
        content.removeItem(COSName.DECODE_PARMS);
        content.removeItem(DL);
        changed.add(content);
    }

    private static COSDictionary resources(COSDictionary pageDict) {
        Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        COSDictionary at = pageDict;
        while (at != null && seen.add(at)) {
            if (Recoder.resolve(at.getItem(COSName.RESOURCES)) instanceof COSDictionary resources) {
                return resources;
            }
            at = Recoder.resolve(at.getItem(COSName.PARENT)) instanceof COSDictionary parent ? parent : null;
        }
        return null;
    }

    /** Every {@code Do} in the content, or {@code null} when the content is not understood well enough. */
    private static List<DoEvent> scan(byte[] in) {
        List<DoEvent> events = new ArrayList<>();
        List<String> operands = new ArrayList<>();
        int operandStart = -1;
        boolean painted = false;
        boolean inText = false;
        int depth = 0;
        // Row-vector [a b c d e f]; an eighth slot remembers whether the matrix is still known.
        double[] ctm = {1, 0, 0, 1, 0, 0, 0};
        ArrayDeque<double[]> saved = new ArrayDeque<>();
        try {
            ContentLexer lex = new ContentLexer(in);
            while (lex.next()) {
                switch (lex.kind()) {
                    case OPEN_ARRAY, OPEN_DICT -> depth++;
                    case CLOSE_ARRAY, CLOSE_DICT -> {
                        if (--depth < 0) {
                            return null;
                        }
                        if (depth == 0) {
                            operands.add(null);
                            operandStart = -1;
                        }
                    }
                    case NAME -> {
                        if (depth == 0) {
                            operands.add(lex.text().substring(1));
                            operandStart = lex.start();
                        }
                    }
                    case NUMBER -> {
                        if (depth == 0) {
                            operands.add(lex.text());
                            operandStart = -1;
                        }
                    }
                    case STRING, KEYWORD -> {
                        if (depth == 0) {
                            operands.add(null);
                            operandStart = -1;
                        }
                    }
                    case OPERATOR -> {
                        if (depth != 0) {
                            return null;
                        }
                        String op = lex.text();
                        if ("BI".equals(op) || "ID".equals(op) || "EI".equals(op)) {
                            return null;
                        }
                        switch (op) {
                            case "q" -> saved.push(ctm.clone());
                            case "Q" -> {
                                double[] restored = saved.poll();
                                if (restored == null) {
                                    ctm[6] = 1;
                                } else {
                                    ctm = restored;
                                }
                            }
                            case "cm" -> ctm = concat(operands, ctm);
                            case "Do" -> {
                                if (operands.size() == 1 && operands.getFirst() != null
                                        && !operands.getFirst().startsWith("/")) {
                                    events.add(new DoEvent(operands.getFirst(), operandStart, lex.end(),
                                            painted, inText, straight(ctm)));
                                }
                            }
                            default -> {
                            }
                        }
                        if ("BT".equals(op)) {
                            inText = true;
                        } else if ("ET".equals(op)) {
                            inText = false;
                        }
                        if (PAINTING.contains(op)) {
                            painted = true;
                        }
                        operands.clear();
                        operandStart = -1;
                    }
                }
            }
        } catch (ContentLexer.Malformed | RuntimeException e) {
            return null;
        }
        return depth == 0 && operands.isEmpty() ? events : null;
    }

    /** The operand matrix concatenated onto the current one, or an unknown matrix when unreadable. */
    private static double[] concat(List<String> operands, double[] ctm) {
        double[] operand = {1, 0, 0, 1, 0, 0, 1};
        if (operands.size() != 6) {
            return operand;
        }
        for (int i = 0; i < 6; i++) {
            if (operands.get(i) == null) {
                return operand;
            }
            try {
                operand[i] = Double.parseDouble(operands.get(i));
            } catch (NumberFormatException e) {
                return operand;
            }
        }
        operand[6] = ctm[6];
        double[] next = new double[7];
        next[6] = ctm[6];
        next[0] = operand[0] * ctm[0] + operand[1] * ctm[2];
        next[1] = operand[0] * ctm[1] + operand[1] * ctm[3];
        next[2] = operand[2] * ctm[0] + operand[3] * ctm[2];
        next[3] = operand[2] * ctm[1] + operand[3] * ctm[3];
        next[4] = operand[4] * ctm[0] + operand[5] * ctm[2] + ctm[4];
        next[5] = operand[4] * ctm[1] + operand[5] * ctm[3] + ctm[5];
        return next;
    }

    /**
     * Whether the placement is axis-aligned with positive scales. The compensation inserted at
     * the {@code Do} is exact for those placements; rotated or mirrored ones are left alone
     * because renderers resample their edges differently once the matrix changes.
     */
    private static boolean straight(double[] ctm) {
        if (ctm[6] != 0) {
            return false;
        }
        double tolerance = 1e-6 * Math.max(1, Math.max(Math.abs(ctm[0]), Math.abs(ctm[3])));
        return Math.abs(ctm[1]) <= tolerance && Math.abs(ctm[2]) <= tolerance && ctm[0] > tolerance
                && ctm[3] > tolerance;
    }

    private static byte[] rewriteContent(byte[] in, List<Crop> crops, List<DoEvent> kept) {
        // " q a 0 0 d e f cm" goes right before the name operand and " Q" right after the Do, so
        // the correction concatenates with whatever transformation matrix was in force at the Do
        // and the surrounding graphics state is restored afterwards.
        record Insertion(int at, String text) {}
        List<Insertion> insertions = new ArrayList<>();
        for (int i = 0; i < crops.size(); i++) {
            insertions.add(new Insertion(kept.get(i).nameStart(), " q " + correction(crops.get(i)) + " cm "));
            insertions.add(new Insertion(kept.get(i).opEnd(), " Q"));
        }
        insertions.sort((a, b) -> Integer.compare(a.at(), b.at()));
        Bytes out = new Bytes(in.length + insertions.size() * 64);
        int at = 0;
        for (Insertion insertion : insertions) {
            out.write(in, at, insertion.at() - at);
            out.ascii(insertion.text());
            at = insertion.at();
        }
        out.write(in, at, in.length - at);
        return out.toByteArray();
    }

    private static String correction(Crop crop) {
        int[] box = crop.box();
        return fraction(box[2], crop.sourceWidth()) + " 0 0 " + fraction(box[3], crop.sourceHeight()) + " "
                + fraction(box[0], crop.sourceWidth()) + " " + fraction(box[1], crop.sourceHeight());
    }

    private static String fraction(long numerator, long denominator) {
        if (numerator == 0) {
            return "0";
        }
        return BigDecimal.valueOf(numerator)
                .divide(BigDecimal.valueOf(denominator), 10, RoundingMode.HALF_UP)
                .stripTrailingZeros()
                .toPlainString();
    }

    private static Crop crop(COSStream stream, BrotliBudget budget, PdfOptimizer.Effort effort)
            throws IOException {
        if (!COSName.IMAGE.equals(stream.getCOSName(COSName.SUBTYPE))
                || stream.getBoolean(COSName.IMAGE_MASK, stream.getBoolean(COSName.IM, false))
                || stream.containsKey(COSName.SMASK) || stream.containsKey(COSName.MASK)
                || stream.containsKey(COSName.OC) || stream.containsKey(COSName.DECODE)) {
            return null;
        }
        int width = stream.getInt(COSName.WIDTH, stream.getInt(COSName.W, -1));
        int height = stream.getInt(COSName.HEIGHT, stream.getInt(COSName.H, -1));
        Predictors.Layout layout = Roles.layout(stream);
        if (width < 1 || height < 1 || layout == null || (long) width * height > MAX_PIXELS) {
            return null;
        }
        int bpc = layout.bitsPerComponent();
        if (bpc != 1 && bpc != 2 && bpc != 4 && bpc != 8) {
            return null;
        }
        boolean cmyk;
        int expectedComponents;
        switch (family(stream)) {
            case "DeviceGray", "G" -> {
                cmyk = false;
                expectedComponents = 1;
            }
            case "DeviceRGB", "RGB" -> {
                cmyk = false;
                expectedComponents = 3;
            }
            case "DeviceCMYK", "CMYK" -> {
                cmyk = true;
                expectedComponents = 4;
            }
            default -> {
                return null;
            }
        }
        if (layout.colors() != expectedComponents) {
            return null;
        }
        byte[] decoded = Recoder.decoded(stream, budget);
        if (decoded == null || decoded.length != (long) layout.rowBytes() * height) {
            return null;
        }
        int components = layout.colors();
        int max = (1 << bpc) - 1;
        int minX = width;
        int minY = height;
        int maxX = -1;
        int maxY = -1;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if (!white(decoded, width, components, bpc, x, y, max, cmyk)) {
                    minX = Math.min(minX, x);
                    maxX = Math.max(maxX, x);
                    minY = Math.min(minY, y);
                    maxY = Math.max(maxY, y);
                }
            }
        }
        if (maxX < 0 || minX == 0 && minY == 0 && maxX == width - 1 && maxY == height - 1) {
            return null;
        }
        // A border totalling under one percent of the pixels buys almost nothing and is as
        // likely to be picture content (a white frame or rule) as scan margin; leave it.
        long removed = (long) width * height - (long) (maxX - minX + 1) * (maxY - minY + 1);
        if (removed * 100 < (long) width * height) {
            return null;
        }
        int outW = maxX - minX + 1;
        int outH = maxY - minY + 1;
        byte[] trimmed = trim(decoded, width, components, bpc, minX, minY, outW, outH);
        long encodedBefore = stream.getLength();
        if (encodedBefore <= 0) {
            return null;
        }
        byte[] plain = Deflate.best(trimmed, effort);
        Predictors.Layout trimmedLayout = new Predictors.Layout(components, bpc, outW);
        byte[] predicted = Predictors.deflatePng(trimmed, trimmedLayout, Predictors.ADAPTIVE,
                Deflater.BEST_COMPRESSION);
        byte[] data;
        COSDictionary parms;
        if (predicted.length + 48 < plain.length) {
            data = predicted;
            parms = Recoder.predictorParms(trimmedLayout);
        } else {
            data = plain;
            parms = null;
        }
        if (data.length + MARGIN >= encodedBefore) {
            return null;
        }
        int[] box = {minX, height - 1 - maxY, outW, outH};
        return new Crop(stream, data, parms, box, width, height);
    }

    private static String family(COSStream stream) {
        COSBase space = stream.getDictionaryObject(COSName.COLORSPACE, COSName.CS);
        if (space instanceof COSName name) {
            return name.getName();
        }
        if (space instanceof COSArray array && array.size() > 0
                && array.getObject(0) instanceof COSName name) {
            return name.getName();
        }
        return "";
    }

    private static int sample(byte[] data, int rowBytes, int components, int bpc, int x, int y, int c) {
        long bit = (long) x * components * bpc + (long) c * bpc;
        int shift = 8 - bpc - (int) (bit & 7);
        return data[y * rowBytes + (int) (bit >>> 3)] >> shift & (1 << bpc) - 1;
    }

    private static boolean white(byte[] data, int width, int components, int bpc, int x, int y, int max,
            boolean cmyk) {
        int rowBytes = (int) (((long) width * components * bpc + 7) / 8);
        for (int c = 0; c < components; c++) {
            int value = sample(data, rowBytes, components, bpc, x, y, c);
            if (cmyk ? value != 0 : value != max) {
                return false;
            }
        }
        return true;
    }

    private static byte[] trim(byte[] data, int width, int components, int bpc, int minX, int minY, int outW,
            int outH) {
        int rowBytes = (int) (((long) width * components * bpc + 7) / 8);
        int outRowBytes = (int) (((long) outW * components * bpc + 7) / 8);
        byte[] out = new byte[outRowBytes * outH];
        for (int y = 0; y < outH; y++) {
            for (int x = 0; x < outW; x++) {
                for (int c = 0; c < components; c++) {
                    int value = sample(data, rowBytes, components, bpc, x + minX, y + minY, c);
                    long bit = ((long) x * components + c) * bpc;
                    out[y * outRowBytes + (int) (bit >>> 3)] |= (byte) (value << (8 - bpc - (int) (bit & 7)));
                }
            }
        }
        return out;
    }

    private static Census census(PDDocument doc) {
        Map<COSObjectKey, Integer> refs = new HashMap<>();
        boolean blocked = false;
        Set<COSBase> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        ArrayDeque<COSBase> stack = new ArrayDeque<>();
        COSDictionary trailer = doc.getDocument().getTrailer();
        for (COSName key : List.of(COSName.ROOT, COSName.INFO)) {
            COSBase seed = trailer.getItem(key);
            if (seed != null) {
                stack.push(seed);
            }
        }
        while (!stack.isEmpty()) {
            COSBase current = stack.pop();
            if (current instanceof COSObject ref) {
                if (ref.getKey() != null) {
                    refs.merge(ref.getKey(), 1, Integer::sum);
                }
                if (ref.getKey() != null && !visited.add(ref)) {
                    continue;
                }
                current = ref.getObject();
            }
            if (current instanceof COSStream stream) {
                if (COSName.FORM.equals(stream.getCOSName(COSName.SUBTYPE))
                        || stream.getInt(PATTERN_TYPE, -1) == 1) {
                    blocked = true;
                }
                if (visited.add(stream)) {
                    for (COSBase value : stream.getValues()) {
                        stack.push(value);
                    }
                }
            } else if (current instanceof COSDictionary dict) {
                if (COSName.TYPE3.equals(dict.getCOSName(COSName.SUBTYPE))
                        && dict.containsKey(COSName.CHAR_PROCS)) {
                    blocked = true;
                }
                if (visited.add(dict)) {
                    for (COSBase value : dict.getValues()) {
                        stack.push(value);
                    }
                }
            } else if (current instanceof COSArray array) {
                if (visited.add(array)) {
                    for (int i = 0; i < array.size(); i++) {
                        stack.push(array.getObject(i));
                    }
                }
            }
        }
        return new Census(refs, blocked);
    }
}
