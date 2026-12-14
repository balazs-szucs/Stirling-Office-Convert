package stirling.software.officeconvert.optimize;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.awt.image.WritableRaster;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.Deflater;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import org.apache.pdfbox.contentstream.PDFStreamEngine;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.state.Concatenate;
import org.apache.pdfbox.contentstream.operator.state.Restore;
import org.apache.pdfbox.contentstream.operator.state.Save;
import org.apache.pdfbox.contentstream.operator.state.SetMatrix;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSObjectKey;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.color.PDCalGray;
import org.apache.pdfbox.pdmodel.graphics.color.PDCalRGB;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceN;
import org.apache.pdfbox.pdmodel.graphics.color.PDICCBased;
import org.apache.pdfbox.pdmodel.graphics.color.PDIndexed;
import org.apache.pdfbox.pdmodel.graphics.color.PDLab;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.color.PDSeparation;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.util.Matrix;

import stirling.software.officeconvert.extract.BrotliBudget;
import stirling.software.officeconvert.extract.ImageBudget;
import stirling.software.officeconvert.extract.PdfFiles;
import stirling.software.officeconvert.jpx.JpxDecoder;
import stirling.software.officeconvert.jpx.JpxEncoder;

final class Downsample {

    private static final int MIN_PIXELS = 48 * 48;

    private static final double RESAMPLE_HEADROOM = 1.15;

    private static final int MIN_COLOURS_FOR_JPEG = 128;

    private static final int SAMPLE_GRID = 128;

    private static final float TRIAL_QUALITY = 0.75f;

    private static final int MAX_JPEG_EDGE_ERROR = 32;

    private static final String JDK_PLUGINS = "com.sun.imageio.plugins.";

    private static final double MIN_SAVING = 0.92;

    private static final long MAX_JPX_SAMPLES = 1L << 22;

    private static final float GRAY_QUALITY = 0.9f;

    private static final float LOWEST_GRAY_QUALITY = 0.5f;

    private static final float GRAY_QUALITY_STEP = 0.1f;

    private static final int PARMS_BYTES = 48;

    private static final double MAX_PALETTE_ERROR = 6;

    private static final double MAX_QUANTISED_ERROR = 2;

    private static final COSName MATTE = COSName.getPDFName("Matte");

    private static final int SRGB_PROFILE_BYTES = deflated(ICC_Profile.getInstance(ColorSpace.CS_sRGB).getData()).length;

    record Applied(List<COSStream> images, int failed, int colourKeyed) {}

    private final PdfOptimizer.Images settings;

    private final boolean gray;

    private final Fresh fresh;

    private final BrotliBudget budget;

    private final List<COSStream> masks = new ArrayList<>();

    private final Map<COSStream, Encoded> waitingForProfile = new LinkedHashMap<>();

    private final Map<COSStream, Map<String, COSObject>> resampledMasks = new HashMap<>();

    private final Map<String, Prepared> preparedByContent = new HashMap<>();

    private final Map<String, BufferedImage> decodedByContent = new LinkedHashMap<>(16, 0.75f, true);

    private long decodedPixelsCached;

    private long preparedBytesCached;

    private COSArray srgb;

    private int colourKeyed;

    private Downsample(PdfOptimizer.Images settings, boolean gray, Fresh fresh, BrotliBudget budget) {
        this.settings = settings;
        this.gray = gray;
        this.fresh = fresh;
        this.budget = budget;
    }

    static Applied apply(PDDocument doc, PdfOptimizer.Images settings, boolean gray, Set<COSStream> more,
            Fresh fresh) throws IOException {
        Downsample run = new Downsample(settings, gray, fresh, BrotliBudget.of(doc));
        Map<COSObjectKey, Double> needed = new LinkedHashMap<>();
        Map<COSObjectKey, COSStream> streams = new HashMap<>();
        Placements placements = null;
        if (settings != null) {
            placements = placements(doc);
            needed.putAll(placements.needed);
            streams.putAll(placements.streams);
        }
        for (COSStream stream : more) {
            if (stream.getKey() != null && streams.putIfAbsent(stream.getKey(), stream) == null) {
                needed.put(stream.getKey(), Double.POSITIVE_INFINITY);
            }
        }
        List<COSStream> changed = new ArrayList<>();
        int failed = 0;
        for (Map.Entry<COSObjectKey, Double> e : needed.entrySet()) {
            failed += run.tryRewrite(streams.get(e.getKey()), e.getValue(), changed);
        }
        if (run.srgb != null) {
            for (Map.Entry<COSStream, Encoded> e : run.waitingForProfile.entrySet()) {
                failed += run.tryApplyDeferred(e.getKey(), e.getValue(), changed);
            }
        }
        changed.addAll(run.masks);
        return new Applied(changed, failed, run.colourKeyed);
    }

    private int tryRewrite(COSStream stream, double inchesPerPixel, List<COSStream> changed) throws IOException {
        PdfFiles.stopIfInterrupted();
        try {
            if (rewrite(stream, inchesPerPixel)) {
                changed.add(stream);
            }
            return 0;
        } catch (IOException | RuntimeException ex) {
            if (ex instanceof java.io.InterruptedIOException interrupted) {
                throw interrupted;
            }
            return 1;
        }
    }

    private int tryApplyDeferred(COSStream stream, Encoded best, List<COSStream> changed) throws IOException {
        PdfFiles.stopIfInterrupted();
        try {
            if (cost(best) < stream.getLength() * MIN_SAVING) {
                PDColorSpace colorSpace = new PDImageXObject(new PDStream(stream), null).getColorSpace();
                if (applyBest(stream, best, false, colorSpace)) {
                    changed.add(stream);
                }
            }
            return 0;
        } catch (IOException | RuntimeException ex) {
            if (ex instanceof java.io.InterruptedIOException interrupted) {
                throw interrupted;
            }
            return 1;
        }
    }

    private static Placements placements(PDDocument doc) throws IOException {
        Placements engine = new Placements(BrotliBudget.of(doc));
        for (PDPage page : doc.getPages()) {
            PdfFiles.stopIfInterrupted();
            try {
                if (engine.decodable(page.getCOSObject().getDictionaryObject(COSName.CONTENTS))) {
                    engine.processPage(page);
                }
            } catch (IOException | RuntimeException e) {
                if (e instanceof java.io.InterruptedIOException interrupted) {
                    throw interrupted;
                }
            }
        }
        return engine;
    }

    private static final class Placements extends PDFStreamEngine {

        private final Map<COSObjectKey, Double> needed = new LinkedHashMap<>();

        private final Map<COSObjectKey, COSStream> streams = new HashMap<>();

        private final Set<COSStream> forms = new HashSet<>();

        private final BrotliBudget budget;

        private final Map<COSObjectKey, int[]> jpxSizes = new HashMap<>();

        Placements(BrotliBudget budget) {
            this.budget = budget;
            addOperator(new Concatenate(this));
            addOperator(new Save(this));
            addOperator(new Restore(this));
            addOperator(new SetMatrix(this));
        }

        @Override
        protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
            if (!"Do".equals(operator.getName())) {
                super.processOperator(operator, operands);
                return;
            }
            PDResources resources = getResources();
            if (operands.isEmpty() || !(operands.getFirst() instanceof COSName name) || resources == null) {
                return;
            }
            PDXObject xobject = resources.getXObject(name);
            if (xobject instanceof PDImageXObject image) {
                record(image);
            } else if (xobject instanceof PDFormXObject form && decodable(form.getCOSObject())
                    && forms.add(form.getCOSObject())) {
                try {
                    showForm(form);
                } finally {
                    forms.remove(form.getCOSObject());
                }
            }
        }

        boolean decodable(COSBase contents) throws IOException {
            if (contents instanceof COSStream stream) {
                return Recoder.decoded(stream, budget) != null;
            }
            if (contents instanceof COSArray array) {
                for (int i = 0; i < array.size(); i++) {
                    if (!decodable(array.getObject(i))) {
                        return false;
                    }
                }
            }
            return true;
        }

        private void record(PDImageXObject image) {
            COSObjectKey key = image.getCOSObject().getKey();
            if (key == null) {
                return;
            }
            int[] size = size(image);
            if (size[0] <= 0 || size[1] <= 0) {
                return;
            }
            Matrix ctm = getGraphicsState().getCurrentTransformationMatrix();
            Point2D.Float origin = ctm.transformPoint(0, 0);
            double widthPt = origin.distance(ctm.transformPoint(1, 0));
            double heightPt = origin.distance(ctm.transformPoint(0, 1));
            double inchesPerPixel = Math.max(widthPt / 72 / size[0], heightPt / 72 / size[1]);
            needed.merge(key, inchesPerPixel, Math::max);
            streams.putIfAbsent(key, image.getCOSObject());
        }

        private int[] size(PDImageXObject image) {
            COSStream stream = image.getCOSObject();
            int width = stream.getInt(COSName.WIDTH);
            int height = stream.getInt(COSName.HEIGHT);
            if (width > 0 && height > 0 && onlyJpx(stream)) {
                COSObjectKey key = stream.getKey();
                int[] cached = key == null ? null : jpxSizes.get(key);
                if (cached != null) {
                    return cached;
                }
                int[] result;
                try (var in = stream.createRawInputStream()) {
                    int[] header = JpxDecoder.size(in.readAllBytes());
                    result = header[0] == width && header[1] == height ? new int[] {width, height}
                            : new int[] {image.getWidth(), image.getHeight()};
                } catch (IOException | RuntimeException e) {
                    result = new int[] {image.getWidth(), image.getHeight()};
                }
                if (key != null) {
                    jpxSizes.put(key, result);
                }
                return result;
            }
            return new int[] {image.getWidth(), image.getHeight()};
        }
    }

    private PDImageXObject withoutBrotli(COSStream stream) throws IOException {
        byte[] data = Recoder.decoded(stream, budget);
        if (data == null) {
            return null;
        }
        COSStream plain = new COSStream();
        for (Map.Entry<COSName, COSBase> entry : stream.entrySet()) {
            COSName key = entry.getKey();
            if (!COSName.FILTER.equals(key) && !COSName.DECODE_PARMS.equals(key) && !COSName.LENGTH.equals(key)) {
                plain.setItem(key, entry.getValue());
            }
        }
        try (OutputStream out = plain.createRawOutputStream()) {
            out.write(data);
        }
        return new PDImageXObject(new PDStream(plain), null);
    }

    private record Encoded(byte[] data, COSName filter, COSDictionary parms, int bitsPerComponent, int width,
            int height, Output space, int[] palette) {}

    private static final int PREP_KEEP = 0;

    private static final int PREP_APPLY = 1;

    private static final int PREP_DEFER = 2;

    private static final long MAX_DECODED_CACHE_PIXELS = 16_000_000L;

    private static final long MAX_DECODED_CACHE_ENTRY_PIXELS = 8_000_000L;

    private static final long MAX_PREPARED_CACHE_BYTES = 32L << 20;

    private record Prepared(Encoded best, boolean toGray, int decision) {}

    private enum Output { GRAY, RGB, SRGB_PALETTE, SOURCE }

    private boolean rewrite(COSStream stream, double inchesPerPixel) throws IOException {
        PDImageXObject image = new PDImageXObject(new PDStream(stream), null);
        if (image.isStencil()) {
            return false;
        }
        long pixels = (long) image.getWidth() * image.getHeight();
        PDColorSpace colorSpace = image.getColorSpace();
        int components = colorSpace.getNumberOfComponents();
        String family = colorSpace.getName();
        boolean indexed = colorSpace instanceof PDIndexed;
        boolean special = indexed || "Separation".equals(family) || "DeviceN".equals(family) || "Lab".equals(family);
        if (!faithfullyDecodable(colorSpace)) {
            return false;
        }
        boolean toGray = gray && !rendersGray(colorSpace);
        boolean colourKey = stream.getDictionaryObject(COSName.MASK) instanceof COSArray
                || stream.getInt(COSName.SMASK_IN_DATA, 0) != 0
                || hasFilter(stream, COSName.JPX_DECODE) && !onlyJpx(stream);
        if (toGray && colourKey) {
            colourKeyed++;
            return false;
        }
        boolean plainSamples = image.getBitsPerComponent() >= 8 && (components == 1 || components == 3 || components == 4);
        if (!toGray && (settings == null || pixels < MIN_PIXELS || colourKey || !special && !plainSamples)) {
            return false;
        }

        double scale = settings == null ? 1.0 : Math.min(1.0, inchesPerPixel * settings.targetDpi());
        boolean resample = scale * RESAMPLE_HEADROOM < 1.0 && !hasMattedMask(stream);
        if (!resample) {
            scale = 1.0;
        }
        if (special && (!resample && !toGray || invisible(colorSpace))) {
            return false;
        }
        int subsampling = Math.max(1, (int) Math.floor(1.0 / scale / 1.5));
        long sampled = (long) ((image.getWidth() + subsampling - 1) / subsampling)
                * ((image.getHeight() + subsampling - 1) / subsampling);
        if (sampled * 4 > Recoder.MAX_DECODED_BYTES) {
            return false;
        }
        int width = Math.max(1, (int) Math.round(image.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(image.getHeight() * scale));
        String fingerprint = contentFingerprint(stream);
        String preparedKey = fingerprint == null ? null
                : fingerprint + '|' + subsampling + '|' + width + 'x' + height + '|' + (srgb != null) + '|'
                        + stream.getLength();
        Prepared prepared = preparedKey == null ? null : preparedByContent.get(preparedKey);
        if (prepared != null) {
            return applyPrepared(stream, prepared, colorSpace);
        }
        prepared = prepare(stream, image, colorSpace, components, special, indexed, toGray, resample, subsampling,
                width, height, fingerprint);
        if (preparedKey != null) {
            storePrepared(preparedKey, prepared);
        }
        return applyPrepared(stream, prepared, colorSpace);
    }

    private Prepared prepare(COSStream stream, PDImageXObject image, PDColorSpace colorSpace, int components,
            boolean special, boolean indexed, boolean toGray, boolean resample, int subsampling, int width,
            int height, String fingerprint) throws IOException {
        PDImageXObject readable = Filters.brotli(stream.getItem(COSName.FILTER)) ? withoutBrotli(stream) : image;
        if (readable == null) {
            return new Prepared(null, toGray, PREP_KEEP);
        }
        PDImage source = onlyJpx(stream) && ImageBudget.affordable(readable) ? ImageBudget.fitted(readable) : readable;
        boolean fitted = source != readable;
        String decodedKey = fingerprint == null ? null
                : fingerprint + "#decoded|" + subsampling + '|' + fitted;
        BufferedImage decoded = decodedKey == null ? null : decodedByContent.get(decodedKey);
        if (decoded == null) {
            decoded = fitted ? source.getImage(null, subsampling) : readable.getOpaqueImage(null, subsampling);
            if (decoded != null && decodedKey != null) {
                storeDecoded(decodedKey, decoded);
            }
        }
        if (decoded == null) {
            return new Prepared(null, toGray, PREP_KEEP);
        }
        boolean lossySource = hasFilter(stream, COSName.DCT_DECODE) || hasFilter(stream, COSName.JPX_DECODE);
        boolean manyColours = colours(decoded) >= MIN_COLOURS_FOR_JPEG;
        if (!lossySource && !resample && !gray && !manyColours) {
            return new Prepared(null, toGray, PREP_KEEP);
        }

        boolean grayOut = gray || (special ? neutral(decoded) : components == 1);
        Resized resized = resize(decoded, width, height, grayOut);
        boolean photographic = lossySource
                || manyColours && (survivesJpeg(resized.image) || resample && survivesJpeg(rawGrayToRgb(decoded)));
        if (!photographic && !resample && !gray) {
            return new Prepared(null, toGray, PREP_KEEP);
        }
        float quality = settings == null ? GRAY_QUALITY : settings.quality();
        List<Encoded> options = new ArrayList<>();
        if (photographic) {
            byte[] jpeg = jpeg(resized.image, quality);
            if (toGray) {
                jpeg = noLargerThan(resized.image, quality, jpeg, stream.getLength());
            }
            Encoded dct = new Encoded(jpeg, COSName.DCT_DECODE, null, 8, width, height,
                    grayOut ? Output.GRAY : Output.RGB, null);
            options.add(dct);
            boolean jpegReplaces = toGray || cost(dct) < stream.getLength() * MIN_SAVING;
            byte[] jpx = onlyJpx(stream) && jpegReplaces ? jpx(resized.image, jpeg, grayOut) : null;
            if (jpx != null) {
                options.add(new Encoded(jpx, COSName.JPX_DECODE, null, 8, width, height,
                        grayOut ? Output.GRAY : Output.RGB, null));
            }
            if (resample && !manyColours) {
                lossless(resized.image, grayOut, false, options);
            }
        } else {
            lossless(resized.image, grayOut, resample, options);
            if (resized.halved != null) {
                lossless(resized.halved, grayOut, true, options);
            }
        }
        int sourceBits = image.getBitsPerComponent();
        if (indexed && !toGray && !stream.containsKey(COSName.DECODE)
                && (sourceBits == 1 || sourceBits == 2 || sourceBits == 4 || sourceBits == 8)) {
            Encoded own = sourcePalette((PDIndexed) colorSpace, sourceBits, resized.image);
            if (own != null) {
                options.add(own);
            }
        }
        Encoded best = options.getFirst();
        for (Encoded option : options) {
            if (cost(option) < cost(best)) {
                best = option;
            }
        }
        long profile = profileCost(best);
        if (!toGray && cost(best) >= stream.getLength() * MIN_SAVING) {
            boolean defer = profile > 0 && cost(best) - profile < stream.getLength() * MIN_SAVING;
            return new Prepared(best, toGray, defer ? PREP_DEFER : PREP_KEEP);
        }
        return new Prepared(best, toGray, PREP_APPLY);
    }

    private boolean applyPrepared(COSStream stream, Prepared prepared, PDColorSpace colorSpace) throws IOException {
        if (prepared.decision() == PREP_KEEP) {
            return false;
        }
        if (prepared.decision() == PREP_DEFER) {
            waitingForProfile.put(stream, prepared.best());
            return false;
        }
        return applyBest(stream, prepared.best(), prepared.toGray(), colorSpace);
    }

    private boolean applyBest(COSStream stream, Encoded best, boolean toGray, PDColorSpace colorSpace)
            throws IOException {
        if (toGray) {
            grayMatte(stream, colorSpace);
        }
        if (best.width != stream.getInt(COSName.WIDTH) || best.height != stream.getInt(COSName.HEIGHT)) {
            resampleMask(stream, best.width, best.height);
        }

        try (OutputStream out = stream.createRawOutputStream()) {
            out.write(best.data);
        }
        stream.setItem(COSName.FILTER, best.filter);
        stream.setItem(COSName.DECODE_PARMS, best.parms);
        stream.removeItem(COSName.DECODE);
        stream.setInt(COSName.WIDTH, best.width);
        stream.setInt(COSName.HEIGHT, best.height);
        stream.setInt(COSName.BITS_PER_COMPONENT, best.bitsPerComponent);
        stream.setItem(COSName.COLORSPACE, switch (best.space) {
            case GRAY -> COSName.DEVICEGRAY;
            case RGB -> srgb();
            case SRGB_PALETTE -> indexedSrgb(best.palette);
            case SOURCE -> stream.getDictionaryObject(COSName.COLORSPACE);
        });
        return true;
    }

    private void storePrepared(String key, Prepared prepared) {
        long bytes = prepared.best() == null ? 0
                : prepared.best().data.length
                        + (prepared.best().palette == null ? 0 : prepared.best().palette.length * 3L);
        if (preparedBytesCached + bytes > MAX_PREPARED_CACHE_BYTES) {
            preparedByContent.clear();
            preparedBytesCached = 0;
        }
        if (bytes <= MAX_PREPARED_CACHE_BYTES && preparedByContent.put(key, prepared) == null) {
            preparedBytesCached += bytes;
        }
    }

    private void storeDecoded(String key, BufferedImage image) {
        long pixels = (long) image.getWidth() * image.getHeight();
        if (pixels > MAX_DECODED_CACHE_ENTRY_PIXELS) {
            return;
        }
        while (decodedPixelsCached + pixels > MAX_DECODED_CACHE_PIXELS && !decodedByContent.isEmpty()) {
            Iterator<Map.Entry<String, BufferedImage>> it = decodedByContent.entrySet().iterator();
            Map.Entry<String, BufferedImage> eldest = it.next();
            decodedPixelsCached -= (long) eldest.getValue().getWidth() * eldest.getValue().getHeight();
            it.remove();
        }
        if (decodedPixelsCached + pixels <= MAX_DECODED_CACHE_PIXELS) {
            decodedByContent.put(key, image);
            decodedPixelsCached += pixels;
        }
    }

    private String contentFingerprint(COSStream stream) throws IOException {
        if (stream.getLength() > Recoder.MAX_RAW_BYTES) {
            return null;
        }
        MessageDigest digest = sha256();
        update(digest, "rawtop:" + stream.getLength() + ":");
        long rawCount = 0;
        try (InputStream in = stream.createRawInputStream()) {
            byte[] buffer = new byte[1 << 16];
            int read;
            while ((read = in.read(buffer)) >= 0) {
                if (read > 0) {
                    digest.update(buffer, 0, read);
                    rawCount += read;
                }
            }
        }
        if (rawCount != stream.getLength()) {
            return null;
        }
        update(digest, "|len=" + stream.getLength() + "|");
        List<COSName> keys = new ArrayList<>(stream.keySet());
        keys.sort((a, b) -> a.getName().compareTo(b.getName()));
        Set<Object> stack = Collections.newSetFromMap(new IdentityHashMap<>());
        for (COSName key : keys) {
            if (COSName.LENGTH.equals(key)) {
                continue;
            }
            update(digest, key.getName() + '=');
            boolean ok;
            if (COSName.SMASK.equals(key) || COSName.MASK.equals(key)) {
                ok = maskSummary(digest, stream.getDictionaryObject(key), stack);
            } else {
                ok = fingerprintValue(digest, stream.getItem(key), stack, 0);
            }
            if (!ok) {
                return null;
            }
            update(digest, ";");
        }
        byte[] hash = digest.digest();
        StringBuilder hex = new StringBuilder(hash.length * 2);
        for (byte b : hash) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
    }

    private boolean maskSummary(MessageDigest digest, COSBase resolved, Set<Object> stack) throws IOException {
        if (resolved instanceof COSStream mask) {
            // Hash the mask fully: its bytes and whole dictionary, not just its dimensions and
            // filter. Two soft masks with the same size but different pixels must not share a
            // dedup key, or the second image would reuse an encoding prepared for the first mask.
            if (mask.getLength() > Recoder.MAX_RAW_BYTES) {
                return false;
            }
            update(digest, "maskstream:");
            return fingerprintValue(digest, mask, stack, 0);
        }
        if (resolved == null) {
            update(digest, "masknone");
            return true;
        }
        update(digest, "mask:");
        return fingerprintValue(digest, resolved, stack, 0);
    }

    private boolean fingerprintValue(MessageDigest digest, COSBase base, Set<Object> stack, int depth)
            throws IOException {
        if (depth > 12) {
            return false;
        }
        if (base == null) {
            update(digest, "null");
            return true;
        }
        if (base instanceof COSObject object) {
            if (!stack.add(object)) {
                return false;
            }
            try {
                COSBase resolved = object.getObject();
                if (resolved == null) {
                    COSObjectKey key = object.getKey();
                    update(digest, "ref:" + (key == null ? "?" : key.getNumber() + "_" + key.getGeneration()));
                    return true;
                }
                return fingerprintValue(digest, resolved, stack, depth);
            } finally {
                stack.remove(object);
            }
        }
        if (base instanceof COSStream stream) {
            if (!stack.add(stream)) {
                return false;
            }
            try {
                update(digest, "stream[" + stream.getLength() + ":");
                long rawCount = 0;
                try (InputStream in = stream.createRawInputStream()) {
                    byte[] buffer = new byte[1 << 16];
                    int read;
                    while ((read = in.read(buffer)) >= 0) {
                        if (read > 0) {
                            digest.update(buffer, 0, read);
                            rawCount += read;
                        }
                    }
                }
                if (rawCount != stream.getLength()) {
                    return false;
                }
                if (!fingerprintDictionary(digest, stream, stack, depth)) {
                    return false;
                }
                update(digest, "]");
                return true;
            } finally {
                stack.remove(stream);
            }
        }
        if (base instanceof COSDictionary dictionary) {
            if (!stack.add(dictionary)) {
                return false;
            }
            try {
                update(digest, "{");
                boolean ok = fingerprintDictionary(digest, dictionary, stack, depth);
                if (ok) {
                    update(digest, "}");
                }
                return ok;
            } finally {
                stack.remove(dictionary);
            }
        }
        if (base instanceof COSArray array) {
            if (!stack.add(array)) {
                return false;
            }
            try {
                update(digest, "[");
                for (int i = 0; i < array.size(); i++) {
                    if (!fingerprintValue(digest, array.getObject(i), stack, depth + 1)) {
                        return false;
                    }
                    update(digest, ",");
                }
                update(digest, "]");
                return true;
            } finally {
                stack.remove(array);
            }
        }
        if (base instanceof COSString string) {
            byte[] bytes = string.getBytes();
            update(digest, "str:" + bytes.length + ":");
            digest.update(bytes);
            return true;
        }
        if (base instanceof COSName name) {
            update(digest, "/" + name.getName());
            return true;
        }
        if (base instanceof COSNumber number) {
            update(digest, "num:" + number.toString());
            return true;
        }
        if (base instanceof COSBoolean bool) {
            update(digest, "bool:" + bool.getValue());
            return true;
        }
        if (base instanceof org.apache.pdfbox.cos.COSNull) {
            update(digest, "null");
            return true;
        }
        return false;
    }

    private boolean fingerprintDictionary(MessageDigest digest, COSDictionary dictionary, Set<Object> stack, int depth)
            throws IOException {
        List<COSName> keys = new ArrayList<>(dictionary.keySet());
        keys.sort((a, b) -> a.getName().compareTo(b.getName()));
        for (COSName key : keys) {
            if (COSName.LENGTH.equals(key)) {
                continue;
            }
            update(digest, key.getName() + '=');
            if (!fingerprintValue(digest, dictionary.getItem(key), stack, depth + 1)) {
                return false;
            }
            update(digest, ";");
        }
        return true;
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void update(MessageDigest digest, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        digest.update(new byte[] {(byte) (bytes.length >>> 24), (byte) (bytes.length >>> 16),
                (byte) (bytes.length >>> 8), (byte) bytes.length});
        digest.update(bytes);
    }

    private static void lossless(BufferedImage image, boolean grayOut, boolean quantise, List<Encoded> options) {
        int width = image.getWidth();
        int height = image.getHeight();
        options.add(flate(samples(image), grayOut ? 1 : 3, 8, width, height, grayOut ? Output.GRAY : Output.RGB, null));
        if (grayOut) {
            return;
        }
        int[] palette = Palette.exact(image);
        boolean exact = palette != null;
        if (palette == null && quantise) {
            palette = Palette.medianCut(image, Palette.MAX_COLOURS);
        }
        if (palette != null) {
            int bits = Palette.bitsFor(palette.length);
            byte[] indices = Palette.indices(image, palette);
            if (!exact && Palette.meanError(image, palette, indices) > MAX_QUANTISED_ERROR) {
                return;
            }
            byte[] packed = Palette.pack(indices, width, height, bits);
            options.add(flate(packed, 1, bits, width, height, Output.SRGB_PALETTE, palette));
        }
    }

    private long profileCost(Encoded option) {
        boolean addsProfile = option.space == Output.RGB || option.space == Output.SRGB_PALETTE;
        return !addsProfile || srgb != null ? 0 : SRGB_PROFILE_BYTES;
    }

    private long cost(Encoded option) {
        return option.data.length + profileCost(option) + (option.palette == null ? 0 : option.palette.length * 3L)
                + (option.parms == null ? 0 : PARMS_BYTES);
    }

    private static boolean neutral(BufferedImage image) {
        if (image.getType() == BufferedImage.TYPE_BYTE_GRAY) {
            return true;
        }
        int[] row = new int[image.getWidth()];
        for (int y = 0; y < image.getHeight(); y++) {
            Palette.rgbRow(image, y, row);
            for (int x = 0; x < image.getWidth(); x++) {
                int c = row[x];
                int r = c >> 16 & 0xFF;
                if (r != (c >> 8 & 0xFF) || r != (c & 0xFF)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static Encoded sourcePalette(PDIndexed space, int bits, BufferedImage image) throws IOException {
        int count = space.getCOSObject() instanceof COSArray array && array.getObject(2) instanceof COSNumber hival
                ? Math.min(hival.intValue() + 1, 1 << bits) : 1 << bits;
        int[] palette = new int[count];
        for (int i = 0; i < count; i++) {
            float[] rgb = space.toRGB(new float[] {i});
            palette[i] = channel(rgb[0]) << 16 | channel(rgb[1]) << 8 | channel(rgb[2]);
        }
        int width = image.getWidth();
        int height = image.getHeight();
        BufferedImage rgb = rawGrayToRgb(image);
        byte[] indices = Palette.indices(rgb, palette);
        if (Palette.meanError(rgb, palette, indices) > MAX_PALETTE_ERROR) {
            return null;
        }
        byte[] packed = Palette.pack(indices, width, height, bits);
        return flate(packed, 1, bits, width, height, Output.SOURCE, null);
    }

    private static int channel(float value) {
        return Math.max(0, Math.min(255, Math.round(value * 255)));
    }

    private static Encoded flate(byte[] samples, int colours, int bits, int width, int height, Output space,
            int[] palette) {
        byte[] plain = deflated(samples);
        Predictors.Layout layout = new Predictors.Layout(colours, bits, width);
        byte[] predicted = Predictors.deflatePng(samples, layout, Predictors.ADAPTIVE, Deflater.BEST_COMPRESSION);
        if (plain.length <= predicted.length) {
            return new Encoded(plain, COSName.FLATE_DECODE, null, bits, width, height, space, palette);
        }
        COSDictionary parms = new COSDictionary();
        parms.setInt(COSName.PREDICTOR, 15);
        parms.setInt(COSName.COLORS, colours);
        parms.setInt(COSName.BITS_PER_COMPONENT, bits);
        parms.setInt(COSName.COLUMNS, width);
        return new Encoded(predicted, COSName.FLATE_DECODE, parms, bits, width, height, space, palette);
    }

    private COSArray indexedSrgb(int[] palette) throws IOException {
        COSArray space = new COSArray();
        space.add(COSName.INDEXED);
        space.add(srgb());
        space.add(COSInteger.get(palette.length - 1));
        space.add(new COSString(Palette.lookup(palette)));
        return space;
    }

    private void resampleMask(COSStream stream, int width, int height) throws IOException {
        if (!(stream.getDictionaryObject(COSName.SMASK) instanceof COSStream mask) || mask.containsKey(MATTE)
                || mask.containsKey(COSName.DECODE)) {
            return;
        }
        String size = width + "x" + height;
        Map<String, COSObject> sized = resampledMasks.computeIfAbsent(mask, k -> new HashMap<>());
        COSObject done = sized.get(size);
        if (done != null) {
            stream.setItem(COSName.SMASK, done);
            return;
        }
        PDImageXObject maskImage = new PDImageXObject(new PDStream(mask), null);
        if (maskImage.getWidth() <= width || maskImage.getHeight() <= height
                || (long) maskImage.getWidth() * maskImage.getHeight() * 4 > Recoder.MAX_DECODED_BYTES) {
            return;
        }
        PDImageXObject readable = Filters.brotli(mask.getItem(COSName.FILTER)) ? withoutBrotli(mask) : maskImage;
        BufferedImage decoded = readable == null ? null : readable.getImage();
        if (decoded == null) {
            return;
        }
        BufferedImage resized = resize(decoded, width, height, true).image;
        Encoded encoded = flate(samples(resized), 1, 8, width, height, Output.GRAY, null);
        if (encoded.data.length >= mask.getLength()) {
            return;
        }
        COSStream copy = new COSStream();
        for (Map.Entry<COSName, COSBase> entry : mask.entrySet()) {
            if (!COSName.FILTER.equals(entry.getKey()) && !COSName.DECODE_PARMS.equals(entry.getKey())
                    && !COSName.LENGTH.equals(entry.getKey())) {
                copy.setItem(entry.getKey(), entry.getValue());
            }
        }
        try (OutputStream out = copy.createRawOutputStream()) {
            out.write(encoded.data);
        }
        copy.setItem(COSName.FILTER, COSName.FLATE_DECODE);
        copy.setItem(COSName.DECODE_PARMS, encoded.parms);
        copy.setInt(COSName.WIDTH, width);
        copy.setInt(COSName.HEIGHT, height);
        copy.setInt(COSName.BITS_PER_COMPONENT, 8);
        copy.setItem(COSName.COLORSPACE, COSName.DEVICEGRAY);
        COSObject added = fresh.add(copy);
        sized.put(size, added);
        stream.setItem(COSName.SMASK, added);
    }

    private static byte[] noLargerThan(BufferedImage image, float quality, byte[] encoded, long limit)
            throws IOException {
        byte[] best = encoded;
        for (float q = quality - GRAY_QUALITY_STEP; best.length > limit && q >= LOWEST_GRAY_QUALITY - 1e-3f;
                q -= GRAY_QUALITY_STEP) {
            byte[] smaller = jpeg(image, q);
            if (smaller.length < best.length) {
                best = smaller;
            }
        }
        return best;
    }

    private void grayMatte(COSStream stream, PDColorSpace colorSpace) throws IOException {
        if (!(stream.getDictionaryObject(COSName.SMASK) instanceof COSStream mask)
                || !(mask.getDictionaryObject(MATTE) instanceof COSArray matte) || mask.getKey() == null) {
            return;
        }
        float[] values = new float[matte.size()];
        for (int i = 0; i < values.length; i++) {
            values[i] = matte.getObject(i) instanceof COSNumber n ? n.floatValue() : 0;
        }
        float[] rgb = values.length == colorSpace.getNumberOfComponents() ? colorSpace.toRGB(values) : new float[3];
        COSArray grayMatte = new COSArray();
        grayMatte.add(new org.apache.pdfbox.cos.COSFloat(0.3f * rgb[0] + 0.59f * rgb[1] + 0.11f * rgb[2]));
        mask.setItem(MATTE, grayMatte);
        masks.add(mask);
    }

    private COSArray srgb() throws IOException {
        if (srgb == null) {
            COSStream profile = new COSStream();
            try (OutputStream out = profile.createOutputStream(COSName.FLATE_DECODE)) {
                out.write(ICC_Profile.getInstance(ColorSpace.CS_sRGB).getData());
            }
            profile.setInt(COSName.N, 3);
            profile.setItem(COSName.ALTERNATE, COSName.DEVICERGB);
            srgb = new COSArray();
            srgb.add(COSName.ICCBASED);
            srgb.add(fresh.add(profile));
        }
        return srgb;
    }

    private static final float[] D50_WHITE_POINT = {0.9642f, 1f, 0.8249f};

    private static final float D50_TOLERANCE = 0.01f;

    private static boolean faithfullyDecodable(PDColorSpace space) throws IOException {
        // PDFBox returns the samples (nearly) unchanged for CalRGB/CalGray, reads a
        // Lab space against its dictionary white point with no Bradford adaptation,
        // and takes an ICCBased profile's component count over the declared /N.
        // Decoding through any of those and writing the result as sRGB shifts the
        // colour by tens of ΔE, so such images are left alone instead. The walk is
        // iterative and cycle-guarded: spaces may reference themselves.
        Set<COSBase> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<PDColorSpace> todo = new ArrayDeque<>();
        todo.push(space);
        int steps = 0;
        while (!todo.isEmpty()) {
            if (++steps > 64) {
                return false;
            }
            PDColorSpace current = todo.pop();
            if (current == null || !seen.add(current.getCOSObject())) {
                continue;
            }
            try {
                if (current instanceof PDCalRGB || current instanceof PDCalGray) {
                    return false;
                } else if (current instanceof PDLab lab) {
                    var whitePoint = lab.getWhitepoint();
                    if (Math.abs(whitePoint.getX() - D50_WHITE_POINT[0]) > D50_TOLERANCE
                            || Math.abs(whitePoint.getY() - D50_WHITE_POINT[1]) > D50_TOLERANCE
                            || Math.abs(whitePoint.getZ() - D50_WHITE_POINT[2]) > D50_TOLERANCE) {
                        return false;
                    }
                } else if (current instanceof PDICCBased icc) {
                    if (icc.getPDStream().getCOSObject().getInt(COSName.N, -1)
                            != icc.getNumberOfComponents()) {
                        return false;
                    }
                    todo.push(icc.getAlternateColorSpace());
                } else if (current instanceof PDIndexed indexed) {
                    todo.push(indexed.getBaseColorSpace());
                } else if (current instanceof PDSeparation separation) {
                    todo.push(separation.getAlternateColorSpace());
                } else if (current instanceof PDDeviceN deviceN) {
                    todo.push(deviceN.getAlternateColorSpace());
                } else if (current instanceof PDPattern pattern) {
                    todo.push(pattern.getUnderlyingColorSpace());
                }
            } catch (java.io.InterruptedIOException interrupted) {
                throw interrupted;
            } catch (IOException | RuntimeException e) {
                return false;
            }
        }
        return true;
    }

    private static boolean invisible(PDColorSpace space) throws IOException {
        if (space instanceof PDIndexed indexed) {
            return invisible(indexed.getBaseColorSpace());
        }
        if (space instanceof PDSeparation separation) {
            return "None".equals(separation.getColorantName());
        }
        if (space instanceof PDDeviceN deviceN) {
            return deviceN.getColorantNames().stream().allMatch("None"::equals);
        }
        return false;
    }

    private static boolean rendersGray(PDColorSpace space) throws IOException {
        if (space instanceof PDIndexed indexed) {
            return rendersGray(indexed.getBaseColorSpace());
        }
        if (space instanceof PDSeparation separation) {
            return rendersGray(separation.getAlternateColorSpace());
        }
        if (space instanceof PDDeviceN deviceN) {
            return rendersGray(deviceN.getAlternateColorSpace());
        }
        return space.getNumberOfComponents() == 1;
    }

    private static boolean hasMattedMask(COSStream stream) {
        return stream.getDictionaryObject(COSName.SMASK) instanceof COSStream mask && mask.containsKey(MATTE);
    }

    private static boolean onlyJpx(COSStream stream) {
        COSBase filter = stream.getDictionaryObject(COSName.FILTER);
        if (filter instanceof COSArray array && array.size() == 1) {
            filter = array.getObject(0);
        }
        return COSName.JPX_DECODE.equals(filter);
    }

    private static boolean hasFilter(COSStream stream, COSName filter) {
        COSBase filters = stream.getDictionaryObject(COSName.FILTER);
        if (filters instanceof COSArray array) {
            for (int i = 0; i < array.size(); i++) {
                if (filter.equals(array.getObject(i))) {
                    return true;
                }
            }
            return false;
        }
        return filter.equals(filters);
    }

    private static int colours(BufferedImage image) {
        int stepX = Math.max(1, image.getWidth() / SAMPLE_GRID);
        int stepY = Math.max(1, image.getHeight() / SAMPLE_GRID);
        Set<Integer> colours = new HashSet<>();
        for (int y = 0; y < image.getHeight(); y += stepY) {
            for (int x = 0; x < image.getWidth(); x += stepX) {
                colours.add(image.getRGB(x, y) & 0xFFFFFF);
                if (colours.size() >= MIN_COLOURS_FOR_JPEG) {
                    return colours.size();
                }
            }
        }
        return colours.size();
    }

    private boolean survivesJpeg(BufferedImage image) throws IOException {
        BufferedImage back = decodeJpeg(jpeg(image, TRIAL_QUALITY));
        if (back == null || back.getWidth() != image.getWidth() || back.getHeight() != image.getHeight()) {
            return false;
        }
        int stepX = Math.max(1, image.getWidth() / (SAMPLE_GRID * 2));
        int stepY = Math.max(1, image.getHeight() / (SAMPLE_GRID * 2));
        int[] histogram = new int[256];
        int samples = 0;
        for (int y = 0; y < image.getHeight(); y += stepY) {
            for (int x = 0; x < image.getWidth(); x += stepX) {
                int a = image.getRGB(x, y);
                int b = back.getRGB(x, y);
                int error = Math.max(Math.abs((a >> 16 & 0xFF) - (b >> 16 & 0xFF)),
                        Math.max(Math.abs((a >> 8 & 0xFF) - (b >> 8 & 0xFF)), Math.abs((a & 0xFF) - (b & 0xFF))));
                histogram[error]++;
                samples++;
            }
        }
        int allowed = samples / 100;
        for (int error = 255; error > MAX_JPEG_EDGE_ERROR; error--) {
            allowed -= histogram[error];
            if (allowed < 0) {
                return false;
            }
        }
        return true;
    }

    private record Resized(BufferedImage image, BufferedImage halved) {}

    private static Resized resize(BufferedImage source, int width, int height, boolean gray) {
        BufferedImage current = rawGrayToRgb(source);
        int w = current.getWidth();
        int h = current.getHeight();
        boolean halvedOnce = false;
        while (w / 2 >= width && h / 2 >= height) {
            w /= 2;
            h /= 2;
            current = draw(current, w, h);
            halvedOnce = true;
        }
        BufferedImage halved = halvedOnce && (w != width || h != height) ? current : null;
        if (w != width || h != height || current.getType() != BufferedImage.TYPE_INT_RGB) {
            current = draw(current, width, height);
        }
        return gray ? new Resized(toGray(current), halved == null ? null : toGray(halved))
                : new Resized(current, halved);
    }

    private static BufferedImage rawGrayToRgb(BufferedImage source) {
        if (source.getType() != BufferedImage.TYPE_BYTE_GRAY) {
            return source;
        }
        BufferedImage rgb = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_RGB);
        WritableRaster raster = source.getRaster();
        for (int y = 0; y < source.getHeight(); y++) {
            for (int x = 0; x < source.getWidth(); x++) {
                int v = raster.getSample(x, y, 0);
                rgb.setRGB(x, y, v << 16 | v << 8 | v);
            }
        }
        return rgb;
    }

    private static BufferedImage toGray(BufferedImage rgb) {
        BufferedImage gray = new BufferedImage(rgb.getWidth(), rgb.getHeight(), BufferedImage.TYPE_BYTE_GRAY);
        WritableRaster raster = gray.getRaster();
        int[] row = new int[rgb.getWidth()];
        for (int y = 0; y < rgb.getHeight(); y++) {
            Palette.rgbRow(rgb, y, row);
            for (int x = 0; x < rgb.getWidth(); x++) {
                int c = row[x];
                row[x] = ((c >> 16 & 0xFF) * 299 + (c >> 8 & 0xFF) * 587 + (c & 0xFF) * 114) / 1000;
            }
            raster.setSamples(0, y, row.length, 1, 0, row);
        }
        return gray;
    }

    private static BufferedImage draw(BufferedImage source, int width, int height) {
        BufferedImage target = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = target.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(source, 0, 0, width, height, null);
        } finally {
            g.dispose();
        }
        return target;
    }

    private static byte[] samples(BufferedImage image) {
        boolean gray = image.getType() == BufferedImage.TYPE_BYTE_GRAY;
        int width = image.getWidth();
        int height = image.getHeight();
        byte[] samples = new byte[width * height * (gray ? 1 : 3)];
        int i = 0;
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            if (!gray) {
                Palette.rgbRow(image, y, row);
            }
            for (int x = 0; x < width; x++) {
                if (gray) {
                    samples[i++] = (byte) image.getRaster().getSample(x, y, 0);
                } else {
                    int rgb = row[x];
                    samples[i++] = (byte) (rgb >> 16);
                    samples[i++] = (byte) (rgb >> 8);
                    samples[i++] = (byte) rgb;
                }
            }
        }
        return samples;
    }

    private static byte[] deflated(byte[] samples) {
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION);
        try {
            deflater.setInput(samples);
            deflater.finish();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(samples.length / 4 + 64);
            byte[] buffer = new byte[1 << 16];
            while (!deflater.finished()) {
                bytes.write(buffer, 0, deflater.deflate(buffer));
            }
            return bytes.toByteArray();
        } finally {
            deflater.end();
        }
    }

    private static BufferedImage decodeJpeg(byte[] data) throws IOException {
        ImageWriter writer = jpegWriter();
        ImageReader reader = ImageIO.getImageReader(writer);
        writer.dispose();
        if (reader == null) {
            return null;
        }
        // Memory-cached streams keep document bytes out of ImageIO's temp-file cache
        try (ImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            reader.setInput(in, true, true);
            return reader.read(0);
        } finally {
            reader.dispose();
        }
    }

    private static ImageWriter jpegWriter() {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
        ImageWriter first = writers.next();
        if (first.getClass().getName().startsWith(JDK_PLUGINS)) {
            return first;
        }
        while (writers.hasNext()) {
            ImageWriter next = writers.next();
            if (next.getClass().getName().startsWith(JDK_PLUGINS)) {
                first.dispose();
                return next;
            }
            next.dispose();
        }
        return first;
    }

    private byte[] jpx(BufferedImage image, byte[] jpeg, boolean gray) throws IOException {
        if ((long) image.getWidth() * image.getHeight() * (gray ? 1 : 3) > MAX_JPX_SAMPLES) {
            return null;
        }
        JpxEncoder.Planes planes = JpxEncoder.planes(image);
        JpxEncoder.Target target = target(planes, jpeg, gray);
        return target == null ? null : JpxEncoder.encodeAsClose(planes, target, jpeg.length);
    }

    private JpxEncoder.Target target(JpxEncoder.Planes planes, byte[] jpeg, boolean gray) throws IOException {
        BufferedImage decoded = decodeJpeg(jpeg);
        if (decoded == null || planes.depths().length != (gray ? 1 : 3)) {
            return null;
        }
        JpxEncoder.Planes reference = JpxEncoder.planes(decoded);
        if (reference.width() != planes.width() || reference.height() != planes.height()
                || reference.depths().length != planes.depths().length) {
            return null;
        }
        return JpxEncoder.target(planes, reference);
    }

    private static byte[] jpeg(BufferedImage image, float quality) throws IOException {
        ImageWriter writer = jpegWriter();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            writer.setOutput(out);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }
}
