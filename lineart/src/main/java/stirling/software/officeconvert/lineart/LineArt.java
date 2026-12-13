package stirling.software.officeconvert.lineart;

import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
import org.apache.pdfbox.pdmodel.graphics.color.PDSeparation;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

import stirling.software.officeconvert.extract.PdfFiles;
import stirling.software.officeconvert.extract.StrictFilters;
import stirling.software.officeconvert.jpx.JpxImageIO;
import stirling.software.officeconvert.memory.Admission;
import stirling.software.officeconvert.memory.Deadline;

public final class LineArt {

    // An A0 sheet scanned at 400 dpi is about 250 M pixels; larger pictures cost minutes of CPU each.
    public static final long DEFAULT_MAX_PIXELS = 300_000_000L;

    public static final int DEFAULT_MAX_IMAGES = 10_000;

    public static final Duration DEFAULT_TIMEOUT = Duration.ofMinutes(5);

    public static final long MAX_INPUT_BYTES = PdfFiles.MAX_INPUT_BYTES;

    public enum Method {
        EDGES,
        FIXED,
        OTSU,
        SAUVOLA
    }

    public enum Codec {
        SMALLEST,
        JBIG2,
        CCITT_G4,
        FLATE
    }

    public record Options(Method method, double threshold, int edgeLevel, int window, double k, Codec codec,
            boolean inkColour, long maxPixels, String password, Duration timeout, int maxImages) {

        public Options(Method method, double threshold, int edgeLevel, int window, double k, Codec codec,
                boolean inkColour, long maxPixels, String password) {
            this(method, threshold, edgeLevel, window, k, codec, inkColour, maxPixels, password, DEFAULT_TIMEOUT,
                    DEFAULT_MAX_IMAGES);
        }

        public Options {
            Objects.requireNonNull(method, "method");
            Objects.requireNonNull(codec, "codec");
            if (!(threshold >= 0 && threshold <= 100)) {
                throw new IllegalArgumentException("threshold must be from 0 to 100, was " + threshold);
            }
            if (edgeLevel < 1 || edgeLevel > 3) {
                throw new IllegalArgumentException("edgeLevel must be 1, 2 or 3, was " + edgeLevel);
            }
            if (window != 0 && (window < 3 || window > 1001)) {
                throw new IllegalArgumentException("window must be 0 (automatic) or from 3 to 1001 pixels, was " + window);
            }
            if (!(k >= 0 && k <= 1)) {
                throw new IllegalArgumentException("k must be from 0 to 1, was " + k);
            }
            if (maxPixels < 1) {
                throw new IllegalArgumentException("maxPixels must be 1 or more, was " + maxPixels);
            }
            Objects.requireNonNull(timeout, "timeout");
            if (timeout.isNegative()) {
                throw new IllegalArgumentException("The timeout must be zero (none) or more, was " + timeout);
            }
            if (maxImages < 0) {
                throw new IllegalArgumentException("maxImages must be 0 or more, was " + maxImages);
            }
        }

        public static Options defaults() {
            return new Options(Method.SAUVOLA, 50, 1, 0, 0.5, Codec.SMALLEST, false, DEFAULT_MAX_PIXELS, null);
        }

        public static Options imageMagickEdges(int edgeLevel) {
            return defaults().method(Method.EDGES).edgeLevel(edgeLevel);
        }

        public Options method(Method to) {
            return new Options(to, threshold, edgeLevel, window, k, codec, inkColour, maxPixels, password,
                    timeout, maxImages);
        }

        public Options threshold(double percent) {
            return new Options(method, percent, edgeLevel, window, k, codec, inkColour, maxPixels, password,
                    timeout, maxImages);
        }

        public Options edgeLevel(int level) {
            return new Options(method, threshold, level, window, k, codec, inkColour, maxPixels, password,
                    timeout, maxImages);
        }

        public Options window(int pixels) {
            return new Options(method, threshold, edgeLevel, pixels, k, codec, inkColour, maxPixels, password,
                    timeout, maxImages);
        }

        public Options k(double k) {
            return new Options(method, threshold, edgeLevel, window, k, codec, inkColour, maxPixels, password,
                    timeout, maxImages);
        }

        public Options codec(Codec to) {
            return new Options(method, threshold, edgeLevel, window, k, to, inkColour, maxPixels, password,
                    timeout, maxImages);
        }

        public Options inkColour(boolean keep) {
            return new Options(method, threshold, edgeLevel, window, k, codec, keep, maxPixels, password,
                    timeout, maxImages);
        }

        public Options maxPixels(long limit) {
            return new Options(method, threshold, edgeLevel, window, k, codec, inkColour, limit, password,
                    timeout, maxImages);
        }

        public Options password(String secret) {
            return new Options(method, threshold, edgeLevel, window, k, codec, inkColour, maxPixels, secret,
                    timeout, maxImages);
        }

        public Options timeout(Duration limit) {
            return new Options(method, threshold, edgeLevel, window, k, codec, inkColour, maxPixels, password, limit,
                    maxImages);
        }

        public Options maxImages(int limit) {
            return new Options(method, threshold, edgeLevel, window, k, codec, inkColour, maxPixels, password, timeout,
                    limit);
        }

        @Override
        public String toString() {
            return "Options[method=" + method + ", threshold=" + threshold + ", edgeLevel=" + edgeLevel + ", window="
                    + window + ", k=" + k + ", codec=" + codec + ", inkColour=" + inkColour
                    + ", maxPixels=" + maxPixels + ", password=" + (password == null ? "none" : "given") + ", timeout="
                    + timeout + ", maxImages=" + maxImages + "]";
        }
    }

    public record Result(int images, int converted, long bytesBefore, long bytesAfter, Map<Codec, Integer> codecs,
            List<String> warnings) {

        public Result {
            EnumMap<Codec, Integer> copy = new EnumMap<>(Codec.class);
            copy.putAll(codecs);
            codecs = Collections.unmodifiableMap(copy);
            warnings = List.copyOf(warnings);
        }

        public int skipped() {
            return images - converted;
        }
    }

    public static final class TimedOut extends IOException {
        TimedOut(Duration limit) {
            super("The line-art conversion took longer than " + limit.toMillis() + " ms and was stopped");
        }
    }

    static final String SIGNED = "The PDF is signed; it was left unchanged because rewriting it would invalidate its"
            + " signatures";

    private static final Deadline DEADLINE = new Deadline("pdf-lineart", "Line-art conversion interrupted",
            "convert to line art", "converting to line art", TimedOut::new);

    private static final COSName DL = COSName.getPDFName("DL");

    private static final COSName[] STALE = {COSName.FILTER, COSName.DECODE_PARMS, COSName.DECODE, COSName.F,
        COSName.F_FILTER, COSName.F_DECODE_PARMS, DL, COSName.SMASK_IN_DATA};

    private LineArt() {}

    public static Bitmap binarize(BufferedImage image, Options options) {
        Objects.requireNonNull(image, "image");
        Objects.requireNonNull(options, "options");
        long pixels = (long) image.getWidth() * image.getHeight();
        if (pixels > options.maxPixels()) {
            throw new IllegalArgumentException("The image has " + pixels + " pixels; the limit is " + options.maxPixels());
        }
        return Binarizer.binarize(image, options);
    }

    public static Result convert(Path in, Path out) throws IOException {
        return convert(in, out, Options.defaults());
    }

    public static Result convert(Path in, Path out, Options options) throws IOException {
        return Admission.readmitting(() -> convertOnce(in, out, options));
    }

    private static Result convertOnce(Path in, Path out, Options options) throws IOException {
        Objects.requireNonNull(in, "in");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(options, "options");
        long size = PdfFiles.checkSize(in);
        return PdfFiles.writeThenMove(out, ".lineart-", part -> DEADLINE.run(options.timeout(), () -> {
            Result result;
            try (PDDocument doc = PdfFiles.open(in, options.password())) {
                if (Signed.is(doc)) {
                    Files.copy(in, part, StandardCopyOption.REPLACE_EXISTING);
                    return new Result(0, 0, size, size, Map.of(), List.of(SIGNED));
                }
                result = convert(doc, options);
                if (doc.isEncrypted()) {
                    doc.setAllSecurityToBeRemoved(true);
                    List<String> warnings = new ArrayList<>(result.warnings());
                    warnings.add("The PDF's encryption was removed: it cannot be rewritten with the same keys");
                    result = new Result(result.images(), result.converted(), result.bytesBefore(), result.bytesAfter(),
                            result.codecs(), warnings);
                }
                try (OutputStream os = new BufferedOutputStream(Files.newOutputStream(part), 1 << 16)) {
                    PdfSave.save(doc, os);
                }
            }
            return result;
        }));
    }

    public static Result convert(PDDocument document, Options options) throws IOException {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(options, "options");
        PdfFiles.checkOpen(document);
        PdfFiles.stopIfInterrupted();
        if (Signed.is(document)) {
            return new Result(0, 0, 0, 0, Map.of(), List.of(SIGNED));
        }
        JpxImageIO.install();
        ImageWalk.Walk walk = ImageWalk.walk(document);
        List<ImageWalk.Found> found = walk.images();
        Jbig2Symbols.Shared shared = sharedDictionary(found, options);
        COSStream globalsStream = null;
        Map<Codec, Integer> codecs = new EnumMap<>(Codec.class);
        List<String> warnings = new ArrayList<>();
        long before = 0;
        long after = 0;
        int converted = 0;
        boolean jbig2 = false;
        int[] tried = {0};
        for (ImageWalk.Found f : found) {
            PdfFiles.stopIfInterrupted();
            if (!take(tried, options, warnings)) {
                break;
            }
            COSStream stream = f.stream();
            long length = stream.getLength();
            Codecs.Encoded encoded;
            try {
                encoded = convert(document, f, options, warnings, shared);
            } catch (IOException | RuntimeException e) {
                rethrowCancelled(e);
                if (tooLarge(e)) {
                    warnings.add("Page " + f.page() + ": a " + stream.getInt(COSName.WIDTH) + "x"
                            + stream.getInt(COSName.HEIGHT)
                            + " image decodes to far more data than its size needs and was left as it was");
                    continue;
                }
                warnings.add("Page " + f.page() + ": an image could not be read and was left as it was (" + e.getMessage() + ")");
                continue;
            }
            if (encoded == null) {
                continue;
            }
            converted++;
            before += length;
            after += encoded.data().length;
            if (encoded.jbig2Globals() && shared != null) {
                if (globalsStream == null) {
                    globalsStream = document.getDocument().createCOSStream();
                    try (OutputStream os = globalsStream.createRawOutputStream()) {
                        os.write(shared.globals());
                    }
                    after += shared.globals().length;
                }
                COSDictionary parms = new COSDictionary();
                parms.setItem(COSName.JBIG2_GLOBALS, globalsStream);
                stream.setItem(COSName.DECODE_PARMS, parms);
            }
            codecs.merge(encoded.codec(), 1, Integer::sum);
            jbig2 |= encoded.codec() == Codec.JBIG2;
        }
        long[] inline = new long[4];
        for (ImageWalk.Content content : walk.contents()) {
            try {
                InlineImages.convert(content, options, codecs, inline, tried, warnings);
            } catch (IOException | RuntimeException e) {
                rethrowCancelled(e);
                warnings.add("Page " + content.page() + ": a content stream could not be read for inline images ("
                        + e.getMessage() + ")");
            }
        }
        PdfFiles.stopIfInterrupted();
        if (jbig2 && document.getVersion() < 1.4f) {
            document.setVersion(1.4f);
        }
        return new Result(found.size() + (int) inline[0], converted + (int) inline[1], before + inline[2],
                after + inline[3], codecs, warnings);
    }

    static boolean take(int[] tried, LineArt.Options options, List<String> warnings) {
        if (tried[0] < options.maxImages()) {
            tried[0]++;
            return true;
        }
        if (tried[0] == options.maxImages()) {
            tried[0]++;
            warnings.add("The PDF has more than " + options.maxImages() + " images; the rest were left as they were");
        }
        return false;
    }

    static void checkpoint() {
        try {
            PdfFiles.stopIfInterrupted();
        } catch (IOException stopped) {
            throw new UncheckedIOException(stopped);
        }
    }

    private static boolean tooLarge(Exception error) {
        Throwable cause = error;
        for (int depth = 0; cause != null && depth < 32; depth++, cause = cause.getCause()) {
            if (cause instanceof TooLarge) {
                return true;
            }
        }
        return false;
    }

    static void rethrowCancelled(Exception error) throws IOException {
        Throwable cause = error;
        for (int depth = 0; cause != null && depth < 32; depth++, cause = cause.getCause()) {
            if (cause instanceof InterruptedIOException stopped) {
                throw stopped;
            }
        }
        PdfFiles.stopIfInterrupted();
    }

    private static final class Prepared implements AutoCloseable {

        private final COSStream stream;
        private final Bitmap bitmap;
        private final Source source;
        private final boolean alreadyBilevel;
        private final PDColorSpace colourSpace;
        private final COSStream soft;
        private final boolean matte;
        private final int rows;
        private final Admission.Ticket ticket;

        private Prepared(COSStream stream, Bitmap bitmap, Source source, boolean alreadyBilevel,
                PDColorSpace colourSpace, COSStream soft, boolean matte, int rows, Admission.Ticket ticket) {
            this.stream = stream;
            this.bitmap = bitmap;
            this.source = source;
            this.alreadyBilevel = alreadyBilevel;
            this.colourSpace = colourSpace;
            this.soft = soft;
            this.matte = matte;
            this.rows = rows;
            this.ticket = ticket;
        }

        @Override
        public void close() {
            ticket.close();
        }
    }

    private static void warn(List<String> warnings, String message) {
        if (warnings != null) {
            warnings.add(message);
        }
    }

    private static Prepared prepare(ImageWalk.Found f, Options options, List<String> warnings) throws IOException {
        COSStream stream = f.stream();
        if (stream.getBoolean(COSName.IMAGE_MASK, false) || stream.getDictionaryObject(COSName.F) != null
                || !StrictFilters.decodable(stream)) {
            return null;
        }
        PDImageXObject image = new PDImageXObject(new PDStream(stream), f.resources());
        long pixels = (long) image.getWidth() * image.getHeight();
        if (image.getWidth() <= 0 || image.getHeight() <= 0) {
            return null;
        }
        if (pixels > options.maxPixels()) {
            warn(warnings, "Page " + f.page() + ": a " + image.getWidth() + "x" + image.getHeight()
                    + " image is larger than " + options.maxPixels() + " pixels and was left as it was");
            return null;
        }
        PDColorSpace colourSpace = image.getColorSpace();
        boolean alreadyBilevel = image.getBitsPerComponent() == 1 && colourSpace.getNumberOfComponents() == 1
                && options.method() != Method.EDGES;
        COSStream soft = stream.getDictionaryObject(COSName.SMASK) instanceof COSStream s ? s : null;
        boolean matte = soft != null && soft.getDictionaryObject(COSName.MATTE) != null;
        long budget = bandBudget();
        int w = image.getWidth();
        int h = image.getHeight();
        int context = Binarizer.context(options, w, h);
        int rows = Source.bandRows(w, h, context, budget);
        long band = Source.bandBytes(w, h, context, rows);
        long kept = 0;
        if (options.method() == Method.EDGES && rows < h && Binarizer.edgeBytes(w, h) <= budget / 4) {
            int fewer = Source.bandRows(w, h, context, budget - Binarizer.edgeBytes(w, h));
            long smaller = Source.bandBytes(w, h, context, fewer);
            if (smaller + Binarizer.edgeBytes(w, h) <= budget) {
                rows = fewer;
                band = smaller;
                kept = Binarizer.edgeBytes(w, h);
            }
        }
        if (band > budget) {
            warn(warnings, "Page " + f.page() + ": a " + w + "x" + h
                    + " image has rows too wide to convert in the memory available and was left as it was");
            return null;
        }
        Source source = Source.of(image, f.resources(), matte);
        Admission.Ticket ticket = Admission.jvm().enter(pixels / 8 * 4 + band + kept);
        try {
            Bitmap bitmap = Binarizer.binarize(source, options, rows, rows >= h || kept > 0);
            return new Prepared(stream, bitmap, source, alreadyBilevel, colourSpace, soft, matte, rows, ticket);
        } catch (IOException | RuntimeException | Error e) {
            ticket.close();
            throw e;
        }
    }

    private static Jbig2Symbols.Shared sharedDictionary(List<ImageWalk.Found> found, Options options)
            throws IOException {
        if (options.codec() != Codec.JBIG2 || found.size() < 2) {
            return null;
        }
        Jbig2Symbols.Census census = new Jbig2Symbols.Census();
        int limit = Math.min(found.size(), Math.max(0, options.maxImages()));
        for (int i = 0; i < limit; i++) {
            PdfFiles.stopIfInterrupted();
            try (Prepared prepared = prepare(found.get(i), options, null)) {
                if (prepared != null) {
                    census.add(prepared.bitmap);
                }
            } catch (IOException | RuntimeException e) {
                rethrowCancelled(e);
            }
        }
        return census.finish();
    }

    private static Codecs.Encoded convert(PDDocument document, ImageWalk.Found f, Options options,
            List<String> warnings, Jbig2Symbols.Shared shared) throws IOException {
        try (Prepared prepared = prepare(f, options, warnings)) {
            if (prepared == null) {
                return null;
            }
            COSStream stream = prepared.stream;
            Bitmap bitmap = prepared.bitmap;
            Codecs.Encoded encoded = shared != null ? Codecs.jbig2Shared(bitmap, shared)
                    : Codecs.encode(bitmap, options.codec());
            if (prepared.alreadyBilevel && encoded.data().length >= stream.getLength()) {
                return null;
            }
            COSStream keyMask = prepared.soft == null
                    && stream.getDictionaryObject(COSName.MASK) instanceof COSArray
                            ? keyMask(document, prepared.source, prepared.rows, options.codec()) : null;
            rewrite(stream, encoded, colour(bitmap, prepared.colourSpace, options.inkColour()), null);
            if (keyMask != null) {
                stream.setItem(COSName.MASK, keyMask);
            }
            if (prepared.matte) {
                stream.setItem(COSName.SMASK, withoutMatte(document, prepared.soft));
            }
            return encoded;
        }
    }

    static long bandBudget() {
        return Math.clamp(Admission.jvm().budget() / 2, (long) Source.BYTES_PER_PIXEL << 20,
                (long) Source.BYTES_PER_PIXEL << 22);
    }

    private static COSStream withoutMatte(PDDocument document, COSStream soft) throws IOException {
        COSStream copy = document.getDocument().createCOSStream();
        for (COSName key : soft.keySet()) {
            if (!COSName.MATTE.equals(key) && !COSName.LENGTH.equals(key)) {
                copy.setItem(key, soft.getItem(key));
            }
        }
        try (InputStream in = soft.createRawInputStream(); OutputStream os = copy.createRawOutputStream()) {
            in.transferTo(os);
        }
        return copy;
    }

    private static COSStream keyMask(PDDocument document, Source source, int rows, Codec codec) throws IOException {
        int w = source.width;
        int h = source.height;
        Bitmap masked = Bitmap.blank(w, h);
        int[] row = new int[w];
        source.bands(rows, true, (y0, keyed) -> {
            Raster alpha = keyed.getAlphaRaster();
            if (alpha == null) {
                return;
            }
            for (int y = 0; y < keyed.getHeight(); y++) {
                alpha.getSamples(0, y, w, 1, 0, row);
                for (int x = 0; x < w; x++) {
                    if (row[x] == 0) {
                        masked.set(x, y0 + y);
                    }
                }
            }
        });
        Codecs.Encoded encoded = Codecs.encode(masked, codec);
        COSStream mask = document.getDocument().createCOSStream();
        mask.setItem(COSName.TYPE, COSName.XOBJECT);
        mask.setItem(COSName.SUBTYPE, COSName.IMAGE);
        mask.setInt(COSName.WIDTH, w);
        mask.setInt(COSName.HEIGHT, h);
        mask.setBoolean(COSName.IMAGE_MASK, true);
        rewrite(mask, encoded, null, inverted());
        mask.removeItem(COSName.COLORSPACE);
        return mask;
    }

    static COSBase colour(Bitmap bitmap, PDColorSpace source, boolean keepInk) {
        if (!keepInk) {
            return COSName.DEVICEGRAY;
        }
        byte[] palette;
        COSBase base;
        if (source instanceof PDSeparation) {
            base = source.getCOSObject();
            palette = new byte[2];
            palette[0] = (byte) 0xFF;
        } else {
            int rgb = bitmap.inkRgb();
            int r = (rgb >>> 16) & 0xFF;
            int g = (rgb >>> 8) & 0xFF;
            int b = rgb & 0xFF;
            boolean neutral = Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) < 32;
            base = COSName.DEVICERGB;
            palette = new byte[6];
            palette[3] = palette[4] = palette[5] = (byte) 0xFF;
            if (!neutral) {
                palette[0] = (byte) r;
                palette[1] = (byte) g;
                palette[2] = (byte) b;
            }
        }
        COSArray indexed = new COSArray();
        indexed.add(COSName.INDEXED);
        indexed.add(base);
        indexed.add(COSInteger.ONE);
        indexed.add(new COSString(palette));
        return indexed;
    }

    static COSArray inverted() {
        COSArray decode = new COSArray();
        decode.add(COSInteger.ONE);
        decode.add(COSInteger.ZERO);
        return decode;
    }

    private static void rewrite(COSStream stream, Codecs.Encoded encoded, COSBase colourSpace, COSArray decode)
            throws IOException {
        for (COSName key : STALE) {
            stream.removeItem(key);
        }
        try (OutputStream os = stream.createRawOutputStream()) {
            os.write(encoded.data());
        }
        stream.setItem(COSName.FILTER, encoded.filter());
        COSDictionary parameters = encoded.parameters();
        if (parameters != null && parameters.size() > 0) {
            stream.setItem(COSName.DECODE_PARMS, parameters);
        }
        stream.setInt(COSName.BITS_PER_COMPONENT, 1);
        if (colourSpace != null) {
            stream.setItem(COSName.COLORSPACE, colourSpace);
        }
        if (decode != null) {
            stream.setItem(COSName.DECODE, decode);
        }
    }
}
