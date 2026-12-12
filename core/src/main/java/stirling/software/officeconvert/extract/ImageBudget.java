package stirling.software.officeconvert.extract;

import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.awt.image.WritableRaster;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.SequenceInputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.filter.DecodeOptions;
import org.apache.pdfbox.filter.FilterFactory;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceN;
import org.apache.pdfbox.pdmodel.graphics.color.PDIndexed;
import org.apache.pdfbox.pdmodel.graphics.color.PDSeparation;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

import stirling.software.officeconvert.jpx.JpxDecoder;

public final class ImageBudget {

    public static final long MAX_DECODED_BYTES = 256L * 1024 * 1024;

    public static final long MAX_JPX_SAMPLES = 1L << 26;

    private static final int JPX_HEADER_SCAN = 1 << 20;

    private ImageBudget() {}

    public static final int MAX_SUBSAMPLING = 16;

    private static final Map<COSBase, Integer> STEPS = Collections.synchronizedMap(new WeakHashMap<>());

    public static boolean affordable(PDImage image) {
        return step(image) == 1;
    }

    public static PDImage fitted(PDImage image) {
        int step = step(image);
        if (step < 1) {
            return null;
        }
        PDImage png = sniffedPng(image, step);
        if (png != null) {
            return png;
        }
        if (step == 1) {
            PDColorSpace space = componentsOverridden(image);
            return space == null ? image : new JpxSamplesImage((PDImageXObject) image, space);
        }
        if (!(image instanceof PDImageXObject x) || x.getCOSObject().containsKey(COSName.OC)) {
            return null;
        }
        return new Subsampled(x, step);
    }

    /**
     * Why {@link #fitted} refused an image, for the warning left when a picture is dropped: an
     * unreadable coded size means the stream could not even be sized, not that it was measured
     * and found too large.
     */
    public static String refusal(PDImage image) {
        return codedBytes(image) == Long.MAX_VALUE
                ? "Image left out: it could not be decoded"
                : "Image left out: too large to decode";
    }

    private static PDImage sniffedPng(PDImage image, int step) {
        if (!"jpg".equals(image.getSuffix()) || hasOptionalContent(image)) {
            return null;
        }
        return pngHead(image) == null ? null : new SniffedPngImage(image, step);
    }

    private static boolean hasOptionalContent(PDImage image) {
        return image instanceof PDImageXObject x && x.getCOSObject().containsKey(COSName.OC);
    }

    static int step(PDImage image) {
        boolean jpx = jpx(image);
        long limit = jpx ? MAX_JPX_SAMPLES : MAX_DECODED_BYTES;
        if (!(image instanceof PDImageXObject x)) {
            return codedBytes(image) <= limit && cost(image, 1, jpx, null) <= MAX_DECODED_BYTES ? 1 : 0;
        }
        Integer known = STEPS.get(x.getCOSObject());
        if (known == null) {
            Sizes sizes = sizes(x);
            int most = jpx ? 1 : MAX_SUBSAMPLING;
            int fit = 0;
            for (int s = 1; s <= most && fit == 0; s++) {
                if (cost(image, s, jpx, sizes) <= MAX_DECODED_BYTES) {
                    fit = s;
                }
            }
            known = fit > 0 && codedBytes(image, fit) <= limit && inflatesWithin(image) ? fit : 0;
            STEPS.put(x.getCOSObject(), known);
        }
        return known;
    }

    private static long cost(PDImage image, int step, boolean jpx, Sizes sizes) {
        return add(jpx ? 0 : decodedBytes(image, step), maskedRenderBytes(image, step, sizes));
    }

    private record Subsampled(PDImageXObject image, int step) implements PDImage {

        @Override
        public BufferedImage getImage() throws IOException {
            return image.getImage(null, step);
        }

        @Override
        public BufferedImage getImage(Rectangle region, int subsampling) throws IOException {
            return image.getImage(region, Math.max(step, subsampling));
        }

        @Override
        public WritableRaster getRawRaster() throws IOException {
            throw new IOException("The image is too large to read at full size");
        }

        @Override
        public BufferedImage getRawImage() throws IOException {
            throw new IOException("The image is too large to read at full size");
        }

        @Override
        public InputStream createInputStream() throws IOException {
            return image.createInputStream();
        }

        @Override
        public InputStream createInputStream(List<String> stopFilters) throws IOException {
            return image.createInputStream(stopFilters);
        }

        @Override
        public InputStream createInputStream(DecodeOptions options) throws IOException {
            return image.createInputStream(options);
        }

        @Override
        public boolean isEmpty() {
            return image.isEmpty();
        }

        @Override
        public boolean isStencil() {
            return image.isStencil();
        }

        @Override
        public void setStencil(boolean stencil) {
            image.setStencil(stencil);
        }

        @Override
        public int getBitsPerComponent() {
            return image.getBitsPerComponent();
        }

        @Override
        public void setBitsPerComponent(int bits) {
            image.setBitsPerComponent(bits);
        }

        @Override
        public PDColorSpace getColorSpace() throws IOException {
            return image.getColorSpace();
        }

        @Override
        public void setColorSpace(PDColorSpace space) {
            image.setColorSpace(space);
        }

        @Override
        public int getHeight() {
            return image.getHeight();
        }

        @Override
        public void setHeight(int height) {
            image.setHeight(height);
        }

        @Override
        public int getWidth() {
            return image.getWidth();
        }

        @Override
        public void setWidth(int width) {
            image.setWidth(width);
        }

        @Override
        public void setDecode(COSArray decode) {
            image.setDecode(decode);
        }

        @Override
        public COSArray getDecode() {
            return image.getDecode();
        }

        @Override
        public boolean getInterpolate() {
            return image.getInterpolate();
        }

        @Override
        public void setInterpolate(boolean interpolate) {
            image.setInterpolate(interpolate);
        }

        @Override
        public String getSuffix() {
            return image.getSuffix();
        }

        @Override
        public COSStream getCOSObject() {
            return image.getCOSObject();
        }

        @Override
        public BufferedImage getStencilImage(Paint paint) throws IOException {
            BufferedImage mask = image.getImage(null, step);
            int w = mask.getWidth();
            int h = mask.getHeight();
            BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = out.createGraphics();
            try {
                g.setPaint(paint);
                g.fillRect(0, 0, w, h);
            } finally {
                g.dispose();
            }
            WritableRaster alpha = out.getAlphaRaster();
            int[] row = new int[w];
            for (int y = 0; y < h; y++) {
                mask.getRGB(0, y, w, 1, row, 0, w);
                for (int x = 0; x < w; x++) {
                    row[x] = 255 - (row[x] & 0xFF);
                }
                alpha.setSamples(0, y, w, 1, 0, row);
            }
            return out;
        }
    }

    private static final Map<COSBase, int[]> JP2_SHAPES = Collections.synchronizedMap(new WeakHashMap<>());

    private static final int NO_PALETTE = 0;

    private static PDColorSpace componentsOverridden(PDImage image) {
        if (!(image instanceof PDImageXObject x) || !jpx(x.getCOSObject())) {
            return null;
        }
        COSStream stream = x.getCOSObject();
        if (stream.containsKey(COSName.SMASK) || stream.containsKey(COSName.MASK) || stream.containsKey(COSName.DECODE)
                || stream.getInt(COSName.SMASK_IN_DATA, 0) != 0
                || !(stream.getDictionaryObject(COSName.COLORSPACE, COSName.CS) instanceof COSArray)) {
            return null;
        }
        // Parsed outside the map's lock so a slow or hostile header cannot stall other conversions.
        int[] shape = JP2_SHAPES.get(stream);
        if (shape == null) {
            shape = shape(stream);
            int[] raced = JP2_SHAPES.putIfAbsent(stream, shape);
            shape = raced == null ? shape : raced;
        }
        PDColorSpace space;
        try {
            space = x.getColorSpace();
        } catch (IOException | RuntimeException e) {
            return null;
        }
        if (space instanceof PDIndexed) {
            return shape[0] != NO_PALETTE ? space : null;
        }
        int n = space.getNumberOfComponents();
        boolean inferable = n == 1 || n == 3 || n == 4;
        return shape[0] == NO_PALETTE && !inferable && shape[1] == n ? space : null;
    }

    private static int[] shape(COSStream stream) {
        byte[] header;
        try {
            header = jpxHeader(stream);
        } catch (IOException | RuntimeException e) {
            return new int[] {NO_PALETTE, 0};
        }
        int palette;
        try {
            palette = JpxDecoder.palette(header) ? 1 : NO_PALETTE;
        } catch (RuntimeException e) {
            palette = NO_PALETTE;
        }
        try {
            return new int[] {palette, JpxDecoder.size(header)[2]};
        } catch (IOException | RuntimeException e) {
            return new int[] {palette, 0};
        }
    }

    private static boolean jpx(PDImage image) {
        return "jpx".equals(image.getSuffix());
    }

    private static boolean jpx(COSStream stream) {
        List<COSName> filters = filters(stream);
        return !filters.isEmpty() && COSName.JPX_DECODE.equals(filters.get(filters.size() - 1));
    }

    private static List<COSName> filters(COSStream stream) {
        COSBase f = stream.getFilters();
        List<COSName> out = new ArrayList<>();
        if (f instanceof COSName n) {
            out.add(n);
        } else if (f instanceof COSArray a) {
            for (COSBase b : a) {
                if (b instanceof COSName n) {
                    out.add(n);
                }
            }
        }
        return out;
    }

    private static byte[] jpxHeader(COSStream stream) throws IOException {
        List<COSName> filters = filters(stream);
        InputStream data = stream.createRawInputStream();
        try {
            for (int i = 0; i < filters.size() - 1; i++) {
                Head out = new Head();
                try {
                    FilterFactory.INSTANCE.getFilter(filters.get(i)).decode(data, out, stream, i);
                } catch (IOException | RuntimeException stopped) {
                }
                data.close();
                data = new ByteArrayInputStream(out.bytes());
            }
            return data.readNBytes(JPX_HEADER_SCAN);
        } finally {
            data.close();
        }
    }

    private static final class Head extends OutputStream {

        private final ByteArrayOutputStream kept = new ByteArrayOutputStream();

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            int room = JPX_HEADER_SCAN - kept.size();
            kept.write(b, off, Math.min(room, len));
            if (len >= room) {
                throw new IOException("JPX header window filled");
            }
        }

        byte[] bytes() {
            return kept.toByteArray();
        }
    }

    private static boolean inflatesWithin(PDImage image) {
        if (!(image instanceof PDImageXObject x)) {
            return true;
        }
        COSStream mask = appliedMask(x.getCOSObject());
        return StreamGuard.fits(x.getCOSObject()) && (mask == null || StreamGuard.fits(mask));
    }

    private static COSStream appliedMask(COSStream image) {
        COSStream soft = image.getCOSStream(COSName.SMASK);
        if (soft != null) {
            return soft;
        }
        COSStream mask = image.getCOSStream(COSName.MASK);
        return mask != null && mask.getBoolean(COSName.IMAGE_MASK, false) ? mask : null;
    }

    private static long[] size(COSStream stream) {
        if (!jpx(stream)) {
            return new long[] {Math.max(0, stream.getInt(COSName.WIDTH, 0)), Math.max(0, stream.getInt(COSName.HEIGHT, 0))};
        }
        try {
            return jpxSize(jpxHeader(stream));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * Bytes {@code getImage()} allocates for a masked image or a stencil: it scales the base image
     * and its {@code /SMask} or stencil {@code /Mask} to a common size and builds a
     * 4-byte-per-pixel raster. {@link #decodedBytes} measures the base image only, so the mask
     * and stencil dimensions are accounted for here, as are the grey key mask and ARGB copy a
     * colour-key {@code /Mask} array adds. Returns 0 when no mask applies, leaving plain images to
     * {@code decodedBytes}.
     */
    static long maskedRenderBytes(PDImage image) {
        return maskedRenderBytes(image, 1);
    }

    static long maskedRenderBytes(PDImage image, int step) {
        return maskedRenderBytes(image, step, image instanceof PDImageXObject x ? sizes(x) : null);
    }

    private record Sizes(long[] base, COSStream mask, long[] applied) {}

    private static Sizes sizes(PDImageXObject image) {
        COSStream mask = appliedMask(image.getCOSObject());
        long[] base = size(image.getCOSObject());
        return new Sizes(base, mask, mask == null ? base : size(mask));
    }

    private static long maskedRenderBytes(PDImage image, int step, Sizes sizes) {
        boolean stencil = isStencil(image);
        if (!(image instanceof PDImageXObject x)) {
            return stencil ? samples(shrunk(image.getWidth(), step), shrunk(image.getHeight(), step), 4) : 0;
        }
        COSStream mask = sizes.mask();
        if (mask == null && !stencil) {
            return x.getCOSObject().getDictionaryObject(COSName.MASK) instanceof COSArray
                    ? colourKeyBytes(sizes.base(), components(image), step) : 0;
        }
        long[] base = sizes.base();
        long[] applied = sizes.applied();
        if (base == null || applied == null) {
            return Long.MAX_VALUE;
        }
        long composite = samples(Math.max(shrunk(base[0], step), shrunk(applied[0], step)),
                Math.max(shrunk(base[1], step), shrunk(applied[1], step)), 4);
        if (mask == null) {
            return composite;
        }
        long own = samples(shrunk(applied[0], step), shrunk(applied[1], step), 5);
        long packed = filters(mask).isEmpty() ? 0
                : packed(applied[0], applied[1], mask.getInt(COSName.BITS_PER_COMPONENT, 8), 1,
                        subsampledByFilter(mask) ? step : 1);
        return add(composite, add(own, packed));
    }

    static long decodedBytes(PDImage image) {
        return decodedBytes(image, 1);
    }

    static long decodedBytes(PDImage image, int step) {
        long unpacked = samples(shrunk(image.getWidth(), step), shrunk(image.getHeight(), step), components(image) + 4);
        if (!(image.getCOSObject() instanceof COSStream s) || filters(s).isEmpty()) {
            return unpacked;
        }
        boolean stencil = isStencil(image);
        int bits = stencil ? 1 : image.getBitsPerComponent();
        long packed = packed(image.getWidth(), image.getHeight(), bits <= 0 ? 8 : bits, stencil ? 1 : channels(image),
                subsampledByFilter(s) ? step : 1);
        return add(unpacked, packed);
    }

    private static long packed(long width, long height, int bits, int channels, int step) {
        long rowBits = samples(shrunk(width, step), 1, Math.max(1, bits) * Math.max(1, channels));
        return rowBits == Long.MAX_VALUE ? Long.MAX_VALUE : samples((rowBits + 7) / 8, shrunk(height, step), 1);
    }

    private static boolean subsampledByFilter(COSStream stream) {
        List<COSName> filters = filters(stream);
        if (filters.isEmpty()) {
            return false;
        }
        String last = filters.get(filters.size() - 1).getName();
        return switch (last) {
            case "DCTDecode", "DCT", "JPXDecode", "JBIG2Decode" -> true;
            default -> false;
        };
    }

    private static long add(long a, long b) {
        return a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b;
    }

    private static boolean isStencil(PDImage image) {
        try {
            return image.isStencil();
        } catch (RuntimeException e) {
            return false;
        }
    }

    static long shrunk(long length, int step) {
        return length <= 0 ? length : (length + step - 1) / step;
    }

    private static long colourKeyBytes(long[] base, int components, int step) {
        return base == null ? Long.MAX_VALUE : samples(shrunk(base[0], step), shrunk(base[1], step), components + 9);
    }

    private static int components(PDImage image) {
        try {
            if (image.isStencil() || image.getColorSpace() == null) {
                return 1;
            }
            PDColorSpace space = image.getColorSpace();
            int own = Math.max(1, space.getNumberOfComponents());
            if (space instanceof PDSeparation separation) {
                return own + alternate(separation.getAlternateColorSpace());
            }
            if (space instanceof PDDeviceN deviceN) {
                return own + alternate(deviceN.getAlternateColorSpace());
            }
            return own;
        } catch (Exception e) {
            return 4;
        }
    }

    private static int alternate(PDColorSpace space) {
        return space == null ? 4 : Math.max(1, space.getNumberOfComponents());
    }

    private static int channels(PDImage image) {
        try {
            return image.getColorSpace() == null ? 1 : Math.max(1, image.getColorSpace().getNumberOfComponents());
        } catch (Exception e) {
            return 4;
        }
    }

    static long codedBytes(PDImage image) {
        return codedBytes(image, 1);
    }

    /**
     * Coded samples {@code step} would decode. Only the JPEG-labelled case scales with the step:
     * its decoder subsamples as it reads. The other codings are charged at full size, as their
     * fitted step is 1 or their decode expands the whole raster before any subsampling.
     */
    static long codedBytes(PDImage image, int step) {
        try {
            return switch (image.getSuffix() == null ? "" : image.getSuffix()) {
                case "jpg" -> jpegBytes(image, Math.max(1, step));
                case "jpx" -> {
                    if (image.getCOSObject() instanceof COSStream stream) {
                        yield jpxBytes(jpxHeader(stream));
                    }
                    try (InputStream in = image.createInputStream(List.of(COSName.JPX_DECODE.getName()))) {
                        yield jpxBytes(in.readNBytes(JPX_HEADER_SCAN));
                    }
                }
                case "tiff" -> faxBytes(image);
                case "jb2" -> jbig2Bytes(image);
                default -> 0;
            };
        } catch (IOException | RuntimeException e) {
            return Long.MAX_VALUE;
        }
    }

    private static long jpegBytes(PDImage image, int step) throws IOException {
        List<String> stop = List.of(COSName.DCT_DECODE.getName(), COSName.DCT_DECODE_ABBREVIATION.getName());
        try (InputStream in = image.createInputStream(stop)) {
            byte[] head = in.readNBytes(PNG_HEAD_BYTES);
            long[] png = pngHead(head);
            if (png != null) {
                // PNG data under a DCTDecode label: sized from its IHDR, not refused as unreadable.
                return samples(shrunk(png[0], step), shrunk(png[1], step), (int) (png[2] * png[3]));
            }
            Jpeg.Frame f = Jpeg.frame(new SequenceInputStream(new ByteArrayInputStream(head), in));
            return f == null ? Long.MAX_VALUE
                    : samples(shrunk(f.width(), step), shrunk(f.height(), step), Math.max(1, f.components()));
        }
    }

    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};

    /** Signature plus the whole IHDR chunk: length, type, 13 data bytes and CRC. */
    private static final int PNG_HEAD_BYTES = 8 + 4 + 4 + 13 + 4;

    static long[] pngHead(PDImage image) {
        List<String> stop = List.of(COSName.DCT_DECODE.getName(), COSName.DCT_DECODE_ABBREVIATION.getName());
        try (InputStream in = image.createInputStream(stop)) {
            return pngHead(in.readNBytes(PNG_HEAD_BYTES));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** Width, height, channels and bytes per sample from PNG signature and IHDR, or null if not a PNG header. */
    static long[] pngHead(byte[] b) {
        if (b == null || b.length < PNG_HEAD_BYTES) {
            return null;
        }
        for (int i = 0; i < PNG_SIGNATURE.length; i++) {
            if (b[i] != PNG_SIGNATURE[i]) {
                return null;
            }
        }
        if (uint32(b, 8) != 13 || b[12] != 'I' || b[13] != 'H' || b[14] != 'D' || b[15] != 'R') {
            return null;
        }
        long width = uint32(b, 16);
        long height = uint32(b, 20);
        int bitDepth = b[24] & 0xFF;
        int colour = b[25] & 0xFF;
        int channels = switch (colour) {
            case 0, 3 -> 1;
            case 2 -> 3;
            case 4 -> 2;
            case 6 -> 4;
            default -> 0;
        };
        boolean depthOk = bitDepth == 1 || bitDepth == 2 || bitDepth == 4 || bitDepth == 8 || bitDepth == 16;
        if (width <= 0 || height <= 0 || channels == 0 || !depthOk) {
            return null;
        }
        if ((colour == 2 || colour == 4 || colour == 6) && bitDepth < 8) {
            return null;
        }
        if (colour == 3 && bitDepth > 8) {
            return null;
        }
        return new long[] {width, height, channels, bitDepth >= 8 ? bitDepth / 8 : 1};
    }

    private static long uint32(byte[] b, int at) {
        return ((b[at] & 0xFFL) << 24) | ((b[at + 1] & 0xFFL) << 16) | ((b[at + 2] & 0xFFL) << 8)
                | (b[at + 3] & 0xFFL);
    }

    private static long jbig2Bytes(PDImage image) throws IOException {
        long largest;
        try (InputStream in = image.createInputStream(List.of(COSName.JBIG2_DECODE.getName()))) {
            largest = Jbig2Size.largestBitmap(in);
        } catch (IOException e) {
            return Long.MAX_VALUE;
        }
        if (image.getCOSObject() instanceof COSDictionary dict
                && dict.getDictionaryObject(COSName.DECODE_PARMS, COSName.DP) instanceof COSDictionary parms
                && parms.getDictionaryObject(COSName.JBIG2_GLOBALS) instanceof COSStream globals) {
            try (InputStream in = globals.createInputStream()) {
                largest = Math.max(largest, Jbig2Size.largestBitmap(in));
            } catch (IOException e) {
                return Long.MAX_VALUE;
            }
        }
        return largest;
    }

    static long jpxBytes(byte[] b) {
        long[] size = jpxSize(b);
        return size == null ? Long.MAX_VALUE : samples(size[0], size[1], (int) size[2]);
    }

    // Read with the decoder's own box parser, so a decoy SIZ in an earlier box cannot shrink the image.
    private static long[] jpxSize(byte[] b) {
        try {
            int[] size = JpxDecoder.size(b);
            return new long[] {size[0], size[1], size[2]};
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static long samples(long width, long height, int components) {
        if (width <= 0 || height <= 0 || components <= 0 || width > Long.MAX_VALUE / height) {
            return Long.MAX_VALUE;
        }
        long pixels = width * height;
        return pixels > Long.MAX_VALUE / components ? Long.MAX_VALUE : pixels * components;
    }

    private static long faxBytes(PDImage image) {
        COSDictionary parms = faxParms(image);
        long columns = parms == null ? 1728 : parms.getInt(COSName.COLUMNS, 1728);
        long rows = parms == null ? 0 : parms.getInt(COSName.ROWS, 0);
        long height = image.getHeight();
        rows = rows > 0 && height > 0 ? Math.min(rows, height) : Math.max(rows, height);
        return (columns + 7) / 8 * Math.max(0, rows);
    }

    private static COSDictionary faxParms(PDImage image) {
        if (!(image.getCOSObject() instanceof COSDictionary dict)) {
            return null;
        }
        COSBase parms = dict.getDictionaryObject(COSName.DECODE_PARMS, COSName.DP);
        if (parms instanceof COSDictionary d) {
            return d;
        }
        if (parms instanceof COSArray a) {
            COSBase filters = dict.getDictionaryObject(COSName.FILTER, COSName.F);
            int at = filters instanceof COSArray f ? f.indexOf(COSName.CCITTFAX_DECODE) : 0;
            if (at < 0 && filters instanceof COSArray f) {
                at = f.indexOf(COSName.CCITTFAX_DECODE_ABBREVIATION);
            }
            return at >= 0 && at < a.size() && a.getObject(at) instanceof COSDictionary d ? d : null;
        }
        return null;
    }
}
