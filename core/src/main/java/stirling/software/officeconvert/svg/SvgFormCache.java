package stirling.software.officeconvert.svg;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.OperatorName;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.io.RandomAccessRead;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.ResourceCache;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroupAttributes;

import stirling.software.officeconvert.extract.ContentTokens;

// Records each form XObject's tokens once for one SVG page render, then replays
// the recording at every later placement. Replay goes through a stand-in form
// sharing the original's dictionary (so PDFBox applies the current transform,
// clip and resources exactly as for the original) whose content is one marker
// operator; PageSvg intercepts the marker and replays the recorded tokens
// through its own operator handling with the placement's graphics state.
// Forms that are tiny, inline-image bearing, oversized or unparseable are left
// to the stock path and remembered as misses for this page render.
final class SvgFormCache {

    static final String REPLAY = "OfficeConvertSvgFormReplay";

    private static final byte[] REPLAY_CONTENT = (REPLAY + "\n").getBytes(StandardCharsets.US_ASCII);

    private static final int MIN_ENCODED = 1024;

    private static final int MAX_TOKENS = 500_000;

    private static final long MAX_WEIGHT = 32L * 1024 * 1024;

    private static final int MAX_ENTRIES = 4096;

    private static final long TOKEN_WEIGHT = 32;

    private record Entry(Object[] tokens, long weight) {}

    private final Map<COSBase, Entry> cache = new LinkedHashMap<>(16, 0.75f, true);

    private long heldTokens;

    private long heldWeight;

    private int parses;

    int parses() {
        return parses;
    }

    Object[] recorded(PDFormXObject form) throws InterruptedIOException {
        if (form.getCOSObject().getLength() < MIN_ENCODED) {
            return null;
        }
        COSBase key = form.getCOSObject();
        Entry hit = cache.get(key);
        if (hit != null) {
            return hit.tokens();
        }
        parses++;
        Object[] tokens;
        try {
            tokens = parse(form);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            tokens = null;
        }
        put(key, tokens);
        return tokens;
    }

    static boolean isReplay(Operator operator) {
        return REPLAY.equals(operator.getName());
    }

    static PDFormXObject wrap(PDFormXObject form) {
        return form instanceof PDTransparencyGroup group ? new Group(group) : new Form(form);
    }

    private void put(COSBase key, Object[] tokens) {
        long weight = 0;
        if (tokens != null) {
            for (Object token : tokens) {
                weight += weight(token);
            }
            if (tokens.length > MAX_TOKENS || weight > MAX_WEIGHT) {
                tokens = null;
                weight = 0;
            }
        }
        Entry old = cache.remove(key);
        if (old != null) {
            release(old);
        }
        cache.put(key, new Entry(tokens, weight));
        if (tokens != null) {
            heldTokens += tokens.length;
            heldWeight += weight;
        }
        Iterator<Entry> eldest = cache.values().iterator();
        while ((heldTokens > MAX_TOKENS || heldWeight > MAX_WEIGHT || cache.size() > MAX_ENTRIES)
                && eldest.hasNext()) {
            Entry evicted = eldest.next();
            eldest.remove();
            if (evicted.tokens() != null) {
                heldTokens -= evicted.tokens().length;
                heldWeight -= evicted.weight();
            }
        }
    }

    private void release(Entry entry) {
        if (entry.tokens() != null) {
            heldTokens -= entry.tokens().length;
            heldWeight -= entry.weight();
        }
    }

    private static Object[] parse(PDFormXObject form) throws IOException {
        List<Object> tokens = ContentTokens.parse(form, MAX_TOKENS, MAX_WEIGHT);
        if (tokens == null || tokens.isEmpty()) {
            return null;
        }
        for (Object token : tokens) {
            if (token instanceof Operator operator
                    && (REPLAY.equals(operator.getName())
                            || OperatorName.BEGIN_INLINE_IMAGE.equals(operator.getName()))) {
                return null;
            }
        }
        return tokens.toArray();
    }

    private static long weight(Object token) {
        if (token instanceof COSString string) {
            return TOKEN_WEIGHT + string.getBytes().length;
        }
        if (token instanceof Operator operator && operator.getImageData() != null) {
            return TOKEN_WEIGHT + operator.getImageData().length;
        }
        if (token instanceof COSArray array) {
            long sum = TOKEN_WEIGHT;
            for (COSBase item : array) {
                sum += weight(item);
            }
            return sum;
        }
        return TOKEN_WEIGHT;
    }

    private static ResourceCache resourceCache(PDFormXObject form) {
        var resources = form.getResources();
        return resources == null ? null : resources.getResourceCache();
    }

    private static final class Form extends PDFormXObject {

        Form(PDFormXObject form) {
            super(form.getCOSObject(), resourceCache(form));
        }

        @Override
        public RandomAccessRead getContentsForStreamParsing() {
            return new RandomAccessReadBuffer(REPLAY_CONTENT);
        }
    }

    private static final class Group extends PDTransparencyGroup {

        private final PDTransparencyGroupAttributes attributes;

        Group(PDTransparencyGroup group) {
            super(group.getCOSObject(), resourceCache(group));
            attributes = group.getGroup();
        }

        @Override
        public PDTransparencyGroupAttributes getGroup() {
            return attributes;
        }

        @Override
        public RandomAccessRead getContentsForStreamParsing() {
            return new RandomAccessReadBuffer(REPLAY_CONTENT);
        }
    }
}
