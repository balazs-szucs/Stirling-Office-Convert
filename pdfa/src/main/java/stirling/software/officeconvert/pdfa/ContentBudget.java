package stirling.software.officeconvert.pdfa;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.apache.pdfbox.cos.COSStream;

import org.apache.pdfbox.pdmodel.PDDocument;

import stirling.software.officeconvert.extract.PdfFiles;

final class ContentBudget {

    static final long BYTES_PER_TOKEN = 96;

    /** Distinct content nodes scanned before a peak switches from exact to sampled. */
    static final int SAMPLED_NODES = 16;

    private ContentBudget() {}

    static long peakBytes(PDDocument doc) throws IOException {
        long most = 0;
        for (List<COSStream> streams : distinctStreams(doc)) {
            PdfFiles.stopIfInterrupted();
            most = Math.max(most, nodeBytes(streams));
        }
        return most;
    }

    /**
     * Peak over a sample instead of every content stream: exact for at most {@link #SAMPLED_NODES} distinct nodes,
     * otherwise the nodes with the largest encoded streams, the first and last, and a strided spread. A caller
     * whose admission decision could turn on the exact value near its boundary must fall back to
     * {@link #peakBytes}.
     */
    static long sampledPeakBytes(PDDocument doc) throws IOException {
        List<List<COSStream>> nodes = distinctStreams(doc);
        long most = 0;
        if (nodes.size() <= SAMPLED_NODES) {
            for (List<COSStream> streams : nodes) {
                PdfFiles.stopIfInterrupted();
                most = Math.max(most, nodeBytes(streams));
            }
            return most;
        }
        boolean[] pick = new boolean[nodes.size()];
        pick[0] = true;
        pick[nodes.size() - 1] = true;
        List<Integer> byEncoded = new ArrayList<>(nodes.size());
        for (int i = 0; i < nodes.size(); i++) {
            byEncoded.add(i);
        }
        byEncoded.sort((a, b) -> {
            long ea = encodedLength(nodes.get(a));
            long eb = encodedLength(nodes.get(b));
            return ea != eb ? Long.compare(eb, ea) : Integer.compare(a, b);
        });
        for (int i = 0; i < Math.min(8, byEncoded.size()); i++) {
            pick[byEncoded.get(i)] = true;
        }
        int step = (nodes.size() + 7) / 8;
        for (int i = step; i < nodes.size(); i += step) {
            pick[i] = true;
        }
        for (int i = 0; i < nodes.size(); i++) {
            if (pick[i]) {
                PdfFiles.stopIfInterrupted();
                most = Math.max(most, nodeBytes(nodes.get(i)));
            }
        }
        return most;
    }

    /**
     * The refusals of {@link #peakBytes} (the content and token caps) without joining the streams, filling the
     * content cache or counting past the token cap: for content that is only checked, never converted, nothing
     * decoded here would be reused.
     */
    static void withinLimits(PDDocument doc) throws IOException {
        for (List<COSStream> streams : distinctStreams(doc)) {
            PdfFiles.stopIfInterrupted();
            long joined = 0;
            long tokens = 0;
            for (COSStream stream : streams) {
                byte[] data;
                try {
                    data = Decoded.bytes(stream, ContentTokens.MAX_CONTENT_BYTES - joined, "A content stream");
                } catch (IOException e) {
                    Decoded.rethrowFatal(e);
                    joined += 1;
                    continue;
                }
                tokens += ContentTokens.tokensUpTo(data, ContentTokens.MAX_TOKENS - tokens);
                if (tokens > ContentTokens.MAX_TOKENS) {
                    throw new Decoded.TooLarge("A content stream has more than "
                            + ContentTokens.MAX_TOKENS + " operators and operands");
                }
                joined += data.length + 1;
            }
        }
    }

    private static long nodeBytes(List<COSStream> streams) throws IOException {
        byte[] content = ContentTokens.bytes(streams);
        return content.length + ContentTokens.checkedTokens(content) * BYTES_PER_TOKEN;
    }

    private static List<List<COSStream>> distinctStreams(PDDocument doc) throws IOException {
        List<List<COSStream>> nodes = new ArrayList<>();
        Set<List<COSStream>> seen = new HashSet<>();
        for (ContentGraph.Node n : ContentGraph.of(doc).nodes()) {
            PdfFiles.stopIfInterrupted();
            if (seen.add(n.streams())) {
                nodes.add(n.streams());
            }
        }
        return nodes;
    }

    private static long encodedLength(List<COSStream> streams) {
        long total = 0;
        for (COSStream stream : streams) {
            try {
                total += Math.max(0, stream.getLength());
            } catch (RuntimeException e) {
                // A stream being written has no readable length; the strided picks still cover it.
            }
        }
        return total;
    }
}
