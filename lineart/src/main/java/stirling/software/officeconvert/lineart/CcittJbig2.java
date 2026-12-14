package stirling.software.officeconvert.lineart;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceGray;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

import stirling.software.officeconvert.memory.Admission;

/**
 * Lossless CCITT Group 4 to JBIG2 transcoding for already-bilevel images.
 *
 * <p>An image is transcoded only when its CCITT decode is faithful under the
 * PDF parameters (Group 4, matching Columns/Rows, strictly decodable filter
 * prefixes, exact decoded length), the JBIG2 encoding decodes back to the
 * identical pixels through the existing PDFBox decoder, and the JBIG2 stream
 * is smaller than the stored CCITT stream. Anything else is skipped.
 */
final class CcittJbig2 {

    private static final COSName CCF = COSName.getPDFName("CCF");

    private static final COSName AHX = COSName.getPDFName("AHx");

    private static final COSName A85 = COSName.getPDFName("A85");

    private static final COSName FL = COSName.getPDFName("Fl");

    private static final COSName RL = COSName.getPDFName("RL");

    private static final COSName LZW_ABBR = COSName.getPDFName("LZW");

    private CcittJbig2() {}

    enum Outcome {
        DONE,
        NOT_CCITT,
        UNFAITHFUL,
        NOT_SMALLER
    }

    record Attempt(Outcome outcome, Codecs.Encoded encoded, Bitmap bitmap) {}

    private record Gates(Outcome outcome, List<COSName> filters) {}

    static boolean isCcitt(COSName name) {
        return COSName.CCITTFAX_DECODE.equals(name) || CCF.equals(name);
    }

    private static COSName canonical(COSName name) {
        if (FL.equals(name)) {
            return COSName.FLATE_DECODE;
        }
        if (LZW_ABBR.equals(name)) {
            return COSName.LZW_DECODE;
        }
        if (RL.equals(name)) {
            return COSName.RUN_LENGTH_DECODE;
        }
        if (AHX.equals(name)) {
            return COSName.ASCII_HEX_DECODE;
        }
        if (A85.equals(name)) {
            return COSName.ASCII85_DECODE;
        }
        if (CCF.equals(name)) {
            return COSName.CCITTFAX_DECODE;
        }
        return name;
    }

    private static boolean prefix(COSName name) {
        COSName c = canonical(name);
        return COSName.FLATE_DECODE.equals(c) || COSName.LZW_DECODE.equals(c)
                || COSName.RUN_LENGTH_DECODE.equals(c) || COSName.ASCII_HEX_DECODE.equals(c)
                || COSName.ASCII85_DECODE.equals(c);
    }

    /**
     * Classifies an image for transcoding. {@code NOT_CCITT} leaves the image
     * to the ordinary conversion path; {@code UNFAITHFUL} means the stream
     * claims to be Group 4 but cannot be decoded faithfully, so it must be
     * left exactly as it is.
     */
    static Gates gates(COSStream stream, PDImageXObject image) {
        try {
            if (stream.getBoolean(COSName.IMAGE_MASK, false) || image.getBitsPerComponent() != 1
                    || !(image.getColorSpace() instanceof PDDeviceGray)
                    || stream.getDictionaryObject(COSName.SMASK) != null
                    || stream.getDictionaryObject(COSName.MASK) != null
                    || stream.getDictionaryObject(COSName.F) != null) {
                return new Gates(Outcome.NOT_CCITT, null);
            }
        } catch (IOException | RuntimeException e) {
            return new Gates(Outcome.NOT_CCITT, null);
        }
        List<COSName> filters = Source.filters(stream);
        if (filters == null || filters.isEmpty() || !isCcitt(filters.get(filters.size() - 1))) {
            return new Gates(Outcome.NOT_CCITT, null);
        }
        int ccitt = filters.size() - 1;
        Set<COSName> seen = new HashSet<>();
        for (int i = 0; i < ccitt; i++) {
            if (!prefix(filters.get(i)) || !seen.add(canonical(filters.get(i)))) {
                return new Gates(Outcome.NOT_CCITT, null);
            }
        }
        if (!seen.add(COSName.CCITTFAX_DECODE)) {
            return new Gates(Outcome.NOT_CCITT, null);
        }
        COSDictionary parms = Decoded.parameters(stream, ccitt);
        if (parms.getInt(COSName.K, 0) != -1) {
            return new Gates(Outcome.NOT_CCITT, null);
        }
        int width = image.getWidth();
        int height = image.getHeight();
        if (parms.getInt(COSName.COLUMNS, 1728) != width) {
            return new Gates(Outcome.UNFAITHFUL, filters);
        }
        int rows = parms.getInt(COSName.ROWS, 0);
        if (rows != 0 && rows != height) {
            return new Gates(Outcome.UNFAITHFUL, filters);
        }
        COSBase decode = stream.getDictionaryObject(COSName.DECODE);
        if (decode != null) {
            if (!(decode instanceof COSArray array) || array.size() != 2
                    || !(array.get(0) instanceof COSNumber) || !(array.get(1) instanceof COSNumber)
                    || !decodePair(((COSNumber) array.get(0)).floatValue(), ((COSNumber) array.get(1)).floatValue())) {
                return new Gates(Outcome.UNFAITHFUL, filters);
            }
        }
        return new Gates(Outcome.DONE, filters);
    }

    private static boolean decodePair(float first, float second) {
        return first == 0 && second == 1 || first == 1 && second == 0;
    }

    static Attempt transcode(PDImageXObject image, PDResources resources) throws IOException {
        COSStream stream = image.getCOSObject();
        Gates gates = gates(stream, image);
        if (gates.outcome() != Outcome.DONE) {
            return new Attempt(gates.outcome(), null, null);
        }
        int w = image.getWidth();
        int h = image.getHeight();
        long pixels = (long) w * h;
        long need = ((w + 7L) / 8) * h;
        Admission.Ticket ticket = Admission.jvm().enter(pixels / 8 * 4 + need + (pixels / 8));
        try {
            if (!faithfulDecode(stream, gates.filters(), need)) {
                return new Attempt(Outcome.UNFAITHFUL, null, null);
            }
            Bitmap bitmap;
            try {
                bitmap = pixels(image, resources, w, h);
            } catch (Exception e) {
                LineArt.rethrowCancelled(e);
                return new Attempt(Outcome.UNFAITHFUL, null, null);
            }
            Codecs.Encoded encoded = verifiedJbig2(bitmap);
            if (encoded == null) {
                return new Attempt(Outcome.UNFAITHFUL, null, bitmap);
            }
            if (encoded.data().length >= stream.getLength()) {
                return new Attempt(Outcome.NOT_SMALLER, encoded, bitmap);
            }
            return new Attempt(Outcome.DONE, encoded, bitmap);
        } finally {
            ticket.close();
        }
    }

    /**
     * Decodes the whole chain and requires exactly {@code need} sample bytes.
     * PDFBox's CCITT filter zero-pads missing rows, so byte count alone cannot
     * spot a truncated stream; the tracker also records whether the CCITT
     * decoder ever hit end-of-input. A faithful stream ends (with its EOFB or
     * at the last row) before the decoder asks for more input, while a
     * truncated one asks and receives EOF.
     */
    private static boolean faithfulDecode(COSStream stream, List<COSName> filters, long need) throws IOException {
        Tracker tracker = new Tracker();
        int last = filters.size() - 1;
        Decoded.StageHook hook = new Decoded.StageHook() {
            @Override
            public InputStream wrapInput(int index, InputStream in) {
                return index == last ? tracker.input(in) : in;
            }

            @Override
            public OutputStream wrapOutput(int index, OutputStream out) {
                return out;
            }
        };
        long total = 0;
        byte[] buffer = new byte[8192];
        try (InputStream in = Decoded.open(stream, filters, need, hook)) {
            for (int n; (n = in.read(buffer)) >= 0; ) {
                total += n;
                if (total > need) {
                    return false;
                }
            }
        }
        return total == need && !tracker.eofReached();
    }

    static final class Tracker {

        private volatile boolean eof;

        InputStream input(InputStream in) {
            return new java.io.FilterInputStream(in) {
                @Override
                public int read() throws IOException {
                    int b = super.read();
                    if (b < 0) {
                        eof = true;
                    }
                    return b;
                }

                @Override
                public int read(byte[] b, int off, int len) throws IOException {
                    int n = super.read(b, off, len);
                    if (n < 0) {
                        eof = true;
                    }
                    return n;
                }
            };
        }

        boolean eofReached() {
            return eof;
        }
    }

    private static Bitmap pixels(PDImageXObject image, PDResources resources, int w, int h) throws IOException {
        Bitmap out = Bitmap.blank(w, h);
        Source source = Source.of(image, resources, false);
        int budgetRows = Source.bandRows(w, h, 0, LineArt.bandBudget());
        source.bands(budgetRows, false, (y0, band) -> stampInk(band, out, y0));
        return out;
    }

    static void stampInk(BufferedImage band, Bitmap out, int y0) {
        int w = Math.min(band.getWidth(), out.width());
        for (int y = 0; y < band.getHeight(); y++) {
            LineArt.checkpoint();
            for (int x = 0; x < w; x++) {
                int rgb = band.getRGB(x, y);
                int r = (rgb >>> 16) & 0xFF;
                int g = (rgb >>> 8) & 0xFF;
                int b = rgb & 0xFF;
                if (r + g + b < 384) {
                    out.set(x, y0 + y);
                }
            }
        }
    }

    static Bitmap exact(BufferedImage image) {
        Bitmap out = Bitmap.blank(image.getWidth(), image.getHeight());
        stampInk(image, out, 0);
        return out;
    }

    /** True when the bytes contain a whitespace-plus-EI sequence that would end an inline image early. */
    static boolean containsMarker(byte[] data) {
        for (int i = 1; i + 1 < data.length; i++) {
            int before = data[i - 1] & 0xFF;
            boolean ws = before == 0 || before == 9 || before == 10 || before == 12 || before == 13 || before == 32;
            if (ws && data[i] == 'E' && data[i + 1] == 'I') {
                return true;
            }
        }
        return false;
    }

    static Outcome inlineGates(COSDictionary given, int w, int h, long decodedBytes) {
        COSBase f = given.getDictionaryObject(COSName.F, COSName.FILTER);
        List<COSName> filters = new ArrayList<>();
        if (f instanceof COSName name) {
            filters.add(name);
        } else if (f instanceof COSArray array) {
            for (COSBase item : array) {
                if (!(item instanceof COSName name)) {
                    return Outcome.NOT_CCITT;
                }
                filters.add(name);
            }
        } else {
            return Outcome.NOT_CCITT;
        }
        if (filters.isEmpty() || !isCcitt(filters.get(filters.size() - 1))) {
            return Outcome.NOT_CCITT;
        }
        int ccitt = filters.size() - 1;
        Set<COSName> seen = new HashSet<>();
        for (int i = 0; i < ccitt; i++) {
            if (!prefix(filters.get(i)) || !seen.add(canonical(filters.get(i)))) {
                return Outcome.NOT_CCITT;
            }
        }
        COSDictionary parms = inlineParms(given, ccitt);
        if (parms.getInt(COSName.K, 0) != -1) {
            return Outcome.NOT_CCITT;
        }
        if (parms.getInt(COSName.COLUMNS, 1728) != w) {
            return Outcome.UNFAITHFUL;
        }
        int rows = parms.getInt(COSName.ROWS, 0);
        if (rows != 0 && rows != h) {
            return Outcome.UNFAITHFUL;
        }
        COSBase decode = given.getDictionaryObject(COSName.getPDFName("D"), COSName.DECODE);
        if (decode != null && !(decode instanceof COSArray array && array.size() == 2
                && array.get(0) instanceof COSNumber first && array.get(1) instanceof COSNumber second
                && decodePair(first.floatValue(), second.floatValue()))) {
            return Outcome.UNFAITHFUL;
        }
        if (decodedBytes != ((w + 7L) / 8) * h) {
            return Outcome.UNFAITHFUL;
        }
        return Outcome.DONE;
    }

    static COSDictionary inlineParms(COSDictionary given, int index) {
        COSBase p = given.getDictionaryObject(COSName.DP, COSName.DECODE_PARMS);
        if (p instanceof COSDictionary d) {
            return index == 0 ? d : new COSDictionary();
        }
        if (p instanceof COSArray array && index < array.size()
                && array.getObject(index) instanceof COSDictionary d) {
            return d;
        }
        return new COSDictionary();
    }

    /** Encodes JBIG2 and proves, with the existing PDFBox decoder, that it decodes to the same pixels. */
    static Codecs.Encoded verifiedJbig2(Bitmap bitmap) throws IOException {
        Codecs.Encoded encoded = Codecs.jbig2(bitmap);
        try (COSStream probe = new COSStream()) {
            probe.setItem(COSName.TYPE, COSName.XOBJECT);
            probe.setItem(COSName.SUBTYPE, COSName.IMAGE);
            probe.setInt(COSName.WIDTH, bitmap.width());
            probe.setInt(COSName.HEIGHT, bitmap.height());
            probe.setInt(COSName.BITS_PER_COMPONENT, 1);
            probe.setItem(COSName.COLORSPACE, COSName.DEVICEGRAY);
            probe.setItem(COSName.FILTER, COSName.JBIG2_DECODE);
            try (OutputStream os = probe.createRawOutputStream()) {
                os.write(encoded.data());
            }
            PDImageXObject image = new PDImageXObject(new PDStream(probe), null);
            BufferedImage decoded;
            try {
                decoded = image.getOpaqueImage(null, 1);
            } catch (Exception e) {
                LineArt.rethrowCancelled(e);
                return null;
            }
            if (decoded.getWidth() != bitmap.width() || decoded.getHeight() != bitmap.height()) {
                return null;
            }
            for (int y = 0; y < bitmap.height(); y++) {
                LineArt.checkpoint();
                for (int x = 0; x < bitmap.width(); x++) {
                    int rgb = decoded.getRGB(x, y);
                    int r = (rgb >>> 16) & 0xFF;
                    int g = (rgb >>> 8) & 0xFF;
                    int b = rgb & 0xFF;
                    if (bitmap.ink(x, y) == (r + g + b >= 384)) {
                        return null;
                    }
                }
            }
            return encoded;
        }
    }

    /** Transcodes every faithful CCITT G4 image in the document; returns the streams that changed. */
    static List<COSStream> transcodeDocument(PDDocument document) throws IOException {
        List<COSStream> changed = new ArrayList<>();
        // JBIG2Decode requires PDF 1.4 or later; older documents keep their CCITT streams.
        if (document.getVersion() < 1.4f) {
            return changed;
        }
        if (Signed.is(document)) {
            return changed;
        }
        boolean anyJbig2 = false;
        for (ImageWalk.Found found : ImageWalk.walk(document).images()) {
            LineArt.checkpoint();
            COSStream stream = found.stream();
            try {
                PDImageXObject image = new PDImageXObject(new PDStream(stream), found.resources());
                int w = image.getWidth();
                int h = image.getHeight();
                if (w <= 0 || h <= 0 || (long) w * h > LineArt.DEFAULT_MAX_PIXELS) {
                    continue;
                }
                Attempt attempt = transcode(image, found.resources());
                if (attempt.outcome() == Outcome.DONE) {
                    LineArt.rewrite(stream, attempt.encoded(), COSName.DEVICEGRAY, null);
                    changed.add(stream);
                    anyJbig2 = true;
                }
            } catch (Exception e) {
                LineArt.rethrowCancelled(e);
            }
        }
        if (anyJbig2 && document.getVersion() < 1.4f) {
            document.setVersion(1.4f);
        }
        return changed;
    }
}
