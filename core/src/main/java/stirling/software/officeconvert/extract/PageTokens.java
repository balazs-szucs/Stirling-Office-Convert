package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.OperatorName;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.io.RandomAccessRead;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdfparser.PDFStreamParser;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;

// Several figures are drawn from one page, so its parsed content is kept for the next draw of the same page.
// One instance may be shared by several renderers in a conversion; the totals below bound what it holds,
// and replay only reads the tokens, so sharing them between draws is safe.
public final class PageTokens {

    static final int MAX_TOKENS = 200_000;

    static final long MAX_BYTES = 8L * 1024 * 1024;

    private static final int MAX_ENTRIES = 1024;

    static final String REPLAY = "OfficeConvertReplay";

    private static final byte[] REPLAY_CONTENT = (REPLAY + "\n").getBytes(StandardCharsets.US_ASCII);

    private static final Object[] NONE = {};

    private record Key(COSBase page, COSBase contents) {}

    private record Entry(Object[] tokens, long bytes) {}

    private final Map<Key, Entry> cache = new LinkedHashMap<>(16, 0.75f, true);

    private long heldTokens;

    private long heldBytes;

    // Null when the page is too large or broken to keep, and then the stock engine draws it
    synchronized Object[] of(PDPage target) throws IOException {
        COSDictionary pageCos = target.getCOSObject();
        Key key = new Key(pageCos, pageCos.getDictionaryObject(COSName.CONTENTS));
        Entry kept = cache.get(key);
        if (kept != null) {
            return kept.tokens() == NONE ? null : kept.tokens();
        }
        Object[] all;
        try {
            all = parse(target);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            keep(key, NONE, 0);
            throw e;
        }
        if (all == null) {
            keep(key, NONE, 0);
        } else if (!inline(all)) {
            long bytes = 0;
            for (Object token : all) {
                bytes += ParsedStreams.weight(token);
            }
            keep(key, all, bytes);
        }
        return all;
    }

    private void keep(Key key, Object[] parsed, long bytes) {
        Entry old = cache.remove(key);
        if (old != null) {
            heldTokens -= old.tokens().length;
            heldBytes -= old.bytes();
        }
        if (parsed.length > MAX_TOKENS || bytes > MAX_BYTES) {
            return;
        }
        cache.put(key, new Entry(parsed, bytes));
        heldTokens += parsed.length;
        heldBytes += bytes;
        Iterator<Entry> eldest = cache.values().iterator();
        while ((heldTokens > MAX_TOKENS || heldBytes > MAX_BYTES || cache.size() > MAX_ENTRIES) && eldest.hasNext()) {
            Entry evicted = eldest.next();
            eldest.remove();
            heldTokens -= evicted.tokens().length;
            heldBytes -= evicted.bytes();
        }
    }

    private static Object[] parse(PDPage target) throws IOException {
        List<Object> parsed = new ArrayList<>();
        long bytes = 0;
        PDFStreamParser parser = new PDFStreamParser(target);
        for (Object token = parser.parseNextToken(); token != null; token = parser.parseNextToken()) {
            bytes += ParsedStreams.weight(token);
            if (parsed.size() >= MAX_TOKENS || bytes > MAX_BYTES) {
                return null;
            }
            if ((parsed.size() & 4095) == 0) {
                PdfFiles.stopIfInterrupted();
            }
            parsed.add(token);
        }
        return parsed.toArray();
    }

    // Inline images carry their data in the operator, so those pages are parsed afresh for each draw
    private static boolean inline(Object[] parsed) {
        for (Object token : parsed) {
            if (token instanceof Operator op && OperatorName.BEGIN_INLINE_IMAGE.equals(op.getName())) {
                return true;
            }
        }
        return false;
    }

    // The same page whose content is one marker operator, so the stock engine sets up state and then replays
    static final class Replayed extends PDPage {

        private final PDPage page;

        Replayed(PDPage page) {
            super(page.getCOSObject());
            this.page = page;
        }

        @Override
        public PDResources getResources() {
            return page.getResources();
        }

        @Override
        public boolean hasContents() {
            return true;
        }

        @Override
        public RandomAccessRead getContentsForStreamParsing() {
            return new RandomAccessReadBuffer(REPLAY_CONTENT);
        }
    }
}
