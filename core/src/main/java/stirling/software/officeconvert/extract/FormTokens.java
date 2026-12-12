package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.OperatorName;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.io.RandomAccessRead;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.ResourceCache;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroupAttributes;

public final class FormTokens {

    public static final String REPLAY = "OfficeConvertFormReplay";

    private static final byte[] REPLAY_CONTENT = (REPLAY + "\n").getBytes(StandardCharsets.US_ASCII);

    private static final Object[] NONE = {};

    private final ParsedStreams parsed = new ParsedStreams();

    private static final int MIN_RECORDED = 1024;

    public Object[] of(PDFormXObject form) throws IOException {
        if (form.getCOSObject().getLength() < MIN_RECORDED) {
            return null;
        }
        COSBase key = form.getCOSObject();
        Object[] hit = parsed.take(key);
        if (hit != null) {
            return hit.length == 0 ? null : hit;
        }
        Object[] recorded;
        try {
            recorded = parse(form);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            recorded = null;
        }
        if (recorded == null) {
            parsed.put(key, NONE, 0, true);
            return null;
        }
        parsed.put(key, recorded, true);
        return recorded;
    }

    public static boolean replays(Operator operator) {
        return REPLAY.equals(operator.getName());
    }

    public static PDFormXObject wrap(PDFormXObject form) {
        return form instanceof PDTransparencyGroup ? new ReplayedGroup((PDTransparencyGroup) form)
                : new ReplayedForm(form);
    }

    private static Object[] parse(PDFormXObject form) throws IOException {
        StreamRunner.Tokens tokens = ContentTokens.open(form);
        List<Object> recorded = new ArrayList<>();
        long bytes = 0;
        for (Object token = tokens.next(); token != null; token = tokens.next()) {
            bytes += ParsedStreams.weight(token);
            if (recorded.size() >= ParsedStreams.MAX_TOKENS || bytes > ParsedStreams.MAX_BYTES) {
                return null;
            }
            if (token instanceof Operator op && OperatorName.BEGIN_INLINE_IMAGE.equals(op.getName())) {
                return null;
            }
            recorded.add(token);
        }
        return recorded.isEmpty() ? null : recorded.toArray();
    }

    static final class ReplayedForm extends PDFormXObject {

        ReplayedForm(PDFormXObject form) {
            super(form.getCOSObject());
        }

        @Override
        public RandomAccessRead getContentsForStreamParsing() {
            return new RandomAccessReadBuffer(REPLAY_CONTENT);
        }
    }

    static final class ReplayedGroup extends PDTransparencyGroup {

        private final PDTransparencyGroupAttributes attributes;

        ReplayedGroup(PDTransparencyGroup form) {
            super(form.getCOSObject(), cache(form));
            attributes = form.getGroup();
        }

        @Override
        public PDTransparencyGroupAttributes getGroup() {
            return attributes;
        }

        private static ResourceCache cache(PDTransparencyGroup form) {
            var resources = form.getResources();
            return resources == null ? null : resources.getResourceCache();
        }

        @Override
        public RandomAccessRead getContentsForStreamParsing() {
            return new RandomAccessReadBuffer(REPLAY_CONTENT);
        }
    }
}
