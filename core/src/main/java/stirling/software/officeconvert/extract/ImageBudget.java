package stirling.software.officeconvert.extract;

import java.awt.Color;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNull;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;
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
        if (step == 1) {
            PDColorSpace space = componentsOverridden(image);
            PDImage base = space == null ? image : new JpxSamplesImage((PDImageXObject) image, space);
            return cached(image, base, space == null ? "raw" : "jpxsamples");
        }
        if (step < 1 || !(image instanceof PDImageXObject x) || x.getCOSObject().containsKey(COSName.OC)) {
            return null;
        }
        return cached(image, new Subsampled(x, step), "subsampled" + step);
    }

    /** Whether {@link #fitted} hands back the image itself rather than a wrapper that changes the decode. */
    public static boolean plain(PDImage image) {
        try {
            return step(image) == 1 && componentsOverridden(image) == null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Whether {@link #fitted} reads this JPX image through its own sample decoder. */
    public static boolean jpxSamples(PDImage image) {
        try {
            return step(image) == 1 && componentsOverridden(image) != null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The image without its mask applied, through the decoded-image cache when the image is plain. */
    public static BufferedImage opaqueImage(PDImageXObject image) throws IOException {
        if (plain(image) && fitted(image) instanceof CachedImage cached) {
            return cached.opaque();
        }
        return image.getOpaqueImage();
    }

    private static PDImage cached(PDImage input, PDImage base, String kind) {
        // PageDrawer recognises optional-content images by type; leave those unwrapped.
        if (!(input instanceof PDImageXObject x) || x.getCOSObject().containsKey(COSName.OC)) {
            return base;
        }
        String fingerprint = fingerprint(x);
        if (fingerprint == null) {
            return base;
        }
        DecodedImageCache.Key key =
                new DecodedImageCache.Key(x.getCOSObject(), fingerprint, kind, 0, null, 1, 0);
        return new CachedImage(base, key);
    }

    private static String fingerprint(PDImageXObject image) {
        try {
            StringBuilder sb = new StringBuilder(512);
            appendSpace(sb, image);
            sb.append('|');
            appendDict(sb, image.getCOSObject(), newSeen(), 0);
            PDImageXObject softMask = image.getSoftMask();
            if (softMask != null) {
                sb.append("|smask");
                appendSpace(sb, softMask);
                appendDict(sb, softMask.getCOSObject(), newSeen(), 0);
            }
            PDImageXObject mask = image.getMask();
            if (mask != null) {
                sb.append("|mask");
                appendSpace(sb, mask);
                appendDict(sb, mask.getCOSObject(), newSeen(), 0);
            }
            return sb.toString();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static Set<Object> newSeen() {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }

    private static void appendSpace(StringBuilder sb, PDImage image) throws IOException {
        PDColorSpace space = image.getColorSpace();
        sb.append(space.getClass().getName()).append(':').append(space.getNumberOfComponents()).append(':');
        appendCos(sb, space.getCOSObject(), newSeen(), 0);
    }

    private static void appendDict(StringBuilder sb, COSDictionary dict, Set<Object> seen, int depth) {
        if (!seen.add(dict)) {
            sb.append("@cycle").append(System.identityHashCode(dict));
            return;
        }
        sb.append('{');
        List<COSName> keys = new ArrayList<>(dict.keySet());
        keys.sort(Comparator.comparing(COSName::getName));
        int limit = Math.min(keys.size(), 256);
        for (int i = 0; i < limit; i++) {
            COSName key = keys.get(i);
            sb.append(key.getName()).append('=');
            appendCos(sb, dict.getItem(key), seen, depth + 1);
            sb.append(';');
        }
        if (keys.size() > limit) {
            sb.append("@big").append(System.identityHashCode(dict));
        }
        sb.append('}');
        seen.remove(dict);
    }

    private static void appendCos(StringBuilder sb, COSBase base, Set<Object> seen, int depth) {
        if (base == null || base instanceof COSNull) {
            sb.append('~');
        } else if (depth > 12) {
            sb.append('@').append(System.identityHashCode(base));
        } else if (base instanceof COSObject indirect) {
            appendCos(sb, indirect.getObject(), seen, depth + 1);
        } else if (base instanceof COSStream stream) {
            sb.append("@s").append(System.identityHashCode(stream)).append(':').append(stream.getLength());
        } else if (base instanceof COSName name) {
            sb.append('/').append(name.getName());
        } else if (base instanceof COSInteger integer) {
            sb.append('i').append(integer.intValue());
        } else if (base instanceof COSFloat number) {
            sb.append('f').append(Float.floatToRawIntBits(number.floatValue()));
        } else if (base instanceof COSNumber number) {
            sb.append('n').append(number);
        } else if (base instanceof COSString string) {
            byte[] bytes = string.getBytes();
            sb.append("s\"").append(bytes.length).append(':').append(hash(bytes)).append('"');
        } else if (base instanceof COSBoolean bool) {
            sb.append(bool.getValue() ? 't' : 'f');
        } else if (base instanceof COSDictionary dict) {
            appendDict(sb, dict, seen, depth);
        } else if (base instanceof COSArray array) {
            if (!seen.add(array)) {
                sb.append("@cycle").append(System.identityHashCode(array));
                return;
            }
            sb.append('[');
            int limit = Math.min(array.size(), 1024);
            for (int i = 0; i < limit; i++) {
                appendCos(sb, array.get(i), seen, depth + 1);
                sb.append(',');
            }
            if (array.size() > limit) {
                sb.append("@big").append(System.identityHashCode(array));
            }
            sb.append(']');
            seen.remove(array);
        } else {
            sb.append('@').append(System.identityHashCode(base));
        }
    }

    private static String hash(byte[] bytes) {
        long h = 0xcbf29ce484222325L;
        for (byte b : bytes) {
            h ^= b & 0xFF;
            h *= 0x100000001b3L;
        }
        return Long.toHexString(h);
    }

    private static final class CachedImage implements PDImage {

        private final PDImage base;
        private final DecodedImageCache.Key key;

        private CachedImage(PDImage base, DecodedImageCache.Key key) {
            this.base = base;
            this.key = key;
        }

        private BufferedImage rgb(Rectangle region, int subsampling) throws IOException {
            DecodedImageCache.Key variant =
                    key.variant(DecodedImageCache.RGB, region, subsampling, 0);
            BufferedImage hit = DecodedImageCache.DEFAULT.get(variant);
            if (hit != null) {
                return hit;
            }
            BufferedImage decoded =
                    region == null && subsampling == 1 ? base.getImage() : base.getImage(region, subsampling);
            DecodedImageCache.DEFAULT.put(variant, decoded);
            return decoded;
        }

        private BufferedImage opaque() throws IOException {
            DecodedImageCache.Key variant =
                    key.variant(DecodedImageCache.OPAQUE, null, 1, 0);
            BufferedImage hit = DecodedImageCache.DEFAULT.get(variant);
            if (hit != null) {
                return hit;
            }
            BufferedImage decoded =
                    base instanceof PDImageXObject x ? x.getOpaqueImage() : base.getImage();
            DecodedImageCache.DEFAULT.put(variant, decoded);
            return decoded;
        }

        @Override
        public BufferedImage getImage() throws IOException {
            return rgb(null, 1);
        }

        @Override
        public BufferedImage getImage(Rectangle region, int subsampling) throws IOException {
            return rgb(region, subsampling);
        }

        @Override
        public BufferedImage getStencilImage(Paint paint) throws IOException {
            if (!(paint instanceof Color color)) {
                return base.getStencilImage(paint);
            }
            DecodedImageCache.Key variant =
                    key.variant(DecodedImageCache.STENCIL, null, 1, color.getRGB());
            BufferedImage hit = DecodedImageCache.DEFAULT.get(variant);
            if (hit != null) {
                return hit;
            }
            BufferedImage decoded = base.getStencilImage(paint);
            DecodedImageCache.DEFAULT.put(variant, decoded);
            return decoded;
        }

        @Override
        public WritableRaster getRawRaster() throws IOException {
            return base.getRawRaster();
        }

        @Override
        public BufferedImage getRawImage() throws IOException {
            return base.getRawImage();
        }

        @Override
        public InputStream createInputStream() throws IOException {
            return base.createInputStream();
        }

        @Override
        public InputStream createInputStream(List<String> stopFilters) throws IOException {
            return base.createInputStream(stopFilters);
        }

        @Override
        public InputStream createInputStream(DecodeOptions options) throws IOException {
            return base.createInputStream(options);
        }

        @Override
        public boolean isEmpty() {
            return base.isEmpty();
        }

        @Override
        public boolean isStencil() {
            return base.isStencil();
        }

        @Override
        public void setStencil(boolean stencil) {
            base.setStencil(stencil);
        }

        @Override
        public int getBitsPerComponent() {
            return base.getBitsPerComponent();
        }

        @Override
        public void setBitsPerComponent(int bits) {
            base.setBitsPerComponent(bits);
        }

        @Override
        public PDColorSpace getColorSpace() throws IOException {
            return base.getColorSpace();
        }

        @Override
        public void setColorSpace(PDColorSpace space) {
            base.setColorSpace(space);
        }

        @Override
        public int getHeight() {
            return base.getHeight();
        }

        @Override
        public void setHeight(int height) {
            base.setHeight(height);
        }

        @Override
        public int getWidth() {
            return base.getWidth();
        }

        @Override
        public void setWidth(int width) {
            base.setWidth(width);
        }

        @Override
        public void setDecode(COSArray decode) {
            base.setDecode(decode);
        }

        @Override
        public COSArray getDecode() {
            return base.getDecode();
        }

        @Override
        public boolean getInterpolate() {
            return base.getInterpolate();
        }

        @Override
        public void setInterpolate(boolean interpolate) {
            base.setInterpolate(interpolate);
        }

        @Override
        public String getSuffix() {
            return base.getSuffix();
        }

        @Override
        public COSStream getCOSObject() {
            return (COSStream) base.getCOSObject();
        }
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
            known = fit > 0 && codedBytes(image) <= limit && inflatesWithin(image) ? fit : 0;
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

    private static long shrunk(long length, int step) {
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
        try {
            return switch (image.getSuffix() == null ? "" : image.getSuffix()) {
                case "jpg" -> {
                    try (InputStream in = image.createInputStream(List.of(COSName.DCT_DECODE.getName(),
                            COSName.DCT_DECODE_ABBREVIATION.getName()))) {
                        Jpeg.Frame f = Jpeg.frame(in);
                        yield f == null ? Long.MAX_VALUE : (long) f.width() * f.height() * Math.max(1, f.components());
                    }
                }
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
