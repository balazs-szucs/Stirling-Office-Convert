package stirling.software.officeconvert.extract;

import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferByte;
import java.awt.image.DataBufferUShort;
import java.awt.image.PixelInterleavedSampleModel;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.filter.DecodeOptions;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceCMYK;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceGray;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.color.PDICCBased;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

final class SubrangeDecodeImage implements PDImage {

    private final PDImageXObject image;

    private final float[] decode;

    private final boolean baseSubrange;

    private final PDImageXObject softMask;

    private final float[] softDecode;

    private final boolean softSubrange;

    private BufferedImage decoded;

    private WritableRaster decodedRaster;

    private SubrangeDecodeImage(PDImageXObject image, float[] decode, boolean baseSubrange,
            PDImageXObject softMask, float[] softDecode, boolean softSubrange) {
        this.image = image;
        this.decode = decode;
        this.baseSubrange = baseSubrange;
        this.softMask = softMask;
        this.softDecode = softDecode;
        this.softSubrange = softSubrange;
    }

    static PDImage wrap(PDImageXObject image) {
        try {
            if (image.isStencil() || image.getWidth() <= 0 || image.getHeight() <= 0
                    || image.getBitsPerComponent() <= 0 || image.getBitsPerComponent() > 16
                    || "jpx".equals(image.getSuffix()) || image.getColorKeyMask() != null) {
                return image;
            }
            PDImageXObject explicit = image.getMask();
            if (explicit != null && explicit.isStencil()) {
                return image;
            }
            PDColorSpace space = image.getColorSpace();
            if (!(space instanceof PDDeviceGray || space instanceof PDDeviceRGB
                    || space instanceof PDDeviceCMYK || space instanceof PDICCBased)) {
                return image;
            }
            int components = space.getNumberOfComponents();
            float[] decode = null;
            boolean baseSubrange = false;
            if (image.getDecode() != null) {
                decode = parse(image.getDecode(), components);
                if (decode == null) {
                    return image;
                }
                baseSubrange = subrange(decode, components);
            }
            PDImageXObject soft = image.getSoftMask();
            float[] softDecode = null;
            boolean softSubrange = false;
            if (soft != null) {
                if (soft.isStencil() || soft.getSoftMask() != null || "jpx".equals(soft.getSuffix())
                        || soft.getCOSObject().containsKey(COSName.MATTE)
                        || soft.getColorSpace() == null || soft.getColorSpace().getNumberOfComponents() != 1
                        || !(soft.getColorSpace() instanceof PDDeviceGray
                                || soft.getColorSpace() instanceof PDICCBased)) {
                    return image;
                }
                if (soft.getDecode() != null) {
                    softDecode = parse(soft.getDecode(), 1);
                    if (softDecode == null) {
                        return image;
                    }
                    softSubrange = subrange(softDecode, 1);
                }
            }
            if (!baseSubrange && !softSubrange) {
                return image;
            }
            return new SubrangeDecodeImage(image, decode, baseSubrange, soft, softDecode, softSubrange);
        } catch (IOException | RuntimeException e) {
            return image;
        }
    }

    private static float[] parse(COSArray array, int components) {
        if (array.size() < components * 2) {
            return null;
        }
        float[] values = new float[components * 2];
        for (int i = 0; i < values.length; i++) {
            COSBase base = array.get(i);
            if (!(base instanceof COSNumber number)) {
                return null;
            }
            float v = number.floatValue();
            if (!(v >= 0 && v <= 1)) {
                return null;
            }
            values[i] = v;
        }
        return values;
    }

    private static boolean subrange(float[] decode, int components) {
        for (int c = 0; c < components; c++) {
            float lo = Math.min(decode[c * 2], decode[c * 2 + 1]);
            float hi = Math.max(decode[c * 2], decode[c * 2 + 1]);
            if (lo > 0 || hi < 1) {
                return true;
            }
        }
        return false;
    }

    private WritableRaster correctedRaster() throws IOException {
        if (decodedRaster == null) {
            decodedRaster = baseSubrange ? remap(image, decode) : image.getRawRaster();
        }
        return decodedRaster;
    }

    private BufferedImage opaque() throws IOException {
        if (!baseSubrange) {
            return image.getOpaqueImage();
        }
        return image.getColorSpace().toRGBImage(correctedRaster());
    }

    @Override
    public BufferedImage getImage() throws IOException {
        if (decoded == null) {
            BufferedImage base = opaque();
            decoded = softMask == null ? base : applySoftMask(base);
        }
        return decoded;
    }

    private BufferedImage applySoftMask(BufferedImage base) throws IOException {
        byte[] alpha;
        int mw = softMask.getWidth();
        int mh = softMask.getHeight();
        if (softSubrange) {
            WritableRaster r = remap(softMask, softDecode);
            byte[] data = ((DataBufferByte) r.getDataBuffer()).getData();
            alpha = data.length == mw * mh ? data : band(r, mw, mh);
        } else {
            alpha = band(softMask.getOpaqueImage().getRaster(), mw, mh);
        }
        int width = Math.max(base.getWidth(), mw);
        int height = Math.max(base.getHeight(), mh);
        BufferedImage argb = scale(base, width, height, BufferedImage.TYPE_INT_ARGB, image.getInterpolate());
        BufferedImage gray = new BufferedImage(mw, mh, BufferedImage.TYPE_BYTE_GRAY);
        byte[] bank = ((DataBufferByte) gray.getRaster().getDataBuffer()).getData();
        System.arraycopy(alpha, 0, bank, 0, Math.min(bank.length, alpha.length));
        WritableRaster alphaRaster = scale(gray, width, height, BufferedImage.TYPE_BYTE_GRAY,
                softMask.getInterpolate()).getRaster();
        int[] row = new int[width];
        WritableRaster raster = argb.getRaster();
        for (int y = 0; y < height; y++) {
            alphaRaster.getSamples(0, y, width, 1, 0, row);
            raster.setSamples(0, y, width, 1, 3, row);
        }
        return argb;
    }

    private static byte[] band(WritableRaster raster, int w, int h) {
        byte[] out = new byte[w * h];
        int[] pixel = new int[1];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                raster.getPixel(x, y, pixel);
                out[y * w + x] = (byte) pixel[0];
            }
        }
        return out;
    }

    private static BufferedImage scale(BufferedImage src, int w, int h, int type, boolean interpolate) {
        if (src.getWidth() == w && src.getHeight() == h && src.getType() == type) {
            return src;
        }
        BufferedImage out = new BufferedImage(w, h, type);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, interpolate
                    ? RenderingHints.VALUE_INTERPOLATION_BILINEAR
                    : RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g.drawImage(src, 0, 0, w, h, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    private static WritableRaster remap(PDImageXObject x, float[] decode) throws IOException {
        int components = decode.length / 2;
        COSStream copy = new COSStream();
        COSBase space = x.getCOSObject().getDictionaryObject(COSName.COLORSPACE, COSName.CS);
        if (space != null) {
            copy.setItem(COSName.COLORSPACE, space);
        }
        copy.setInt(COSName.WIDTH, x.getWidth());
        copy.setInt(COSName.HEIGHT, x.getHeight());
        copy.setInt(COSName.BITS_PER_COMPONENT, x.getBitsPerComponent());
        COSArray full = new COSArray();
        for (int c = 0; c < components; c++) {
            if (decode[c * 2] <= decode[c * 2 + 1]) {
                full.add(COSInteger.ZERO);
                full.add(COSInteger.ONE);
            } else {
                full.add(COSInteger.ONE);
                full.add(COSInteger.ZERO);
            }
        }
        copy.setItem(COSName.DECODE, full);
        byte[] samples;
        try (InputStream in = x.createInputStream()) {
            samples = in.readAllBytes();
        }
        try (OutputStream out = copy.createOutputStream()) {
            out.write(samples);
        }
        WritableRaster raster = new PDImageXObject(new PDStream(copy), null).getRawRaster();
        return remap(raster, decode);
    }

    private static WritableRaster remap(WritableRaster raster, float[] decode) {
        int components = decode.length / 2;
        int w = raster.getWidth();
        int h = raster.getHeight();
        DataBuffer buffer = raster.getDataBuffer();
        if (buffer instanceof DataBufferByte bytes && interleaved(raster, components)) {
            byte[] data = bytes.getData();
            for (int i = 0; i < data.length; i++) {
                int c = i % components;
                int n = data[i] & 0xFF;
                data[i] = (byte) value(n, 255f, decode, c);
            }
            return raster;
        }
        if (buffer instanceof DataBufferUShort shorts && interleaved(raster, components)) {
            WritableRaster out = Raster.createInterleavedRaster(DataBuffer.TYPE_BYTE, w, h, components, null);
            byte[] data = ((DataBufferByte) out.getDataBuffer()).getData();
            short[] values = shorts.getData();
            for (int i = 0; i < data.length && i < values.length; i++) {
                int c = i % components;
                data[i] = (byte) value(values[i] & 0xFFFF, 65535f, decode, c);
            }
            return out;
        }
        int[] pixel = new int[components];
        for (int y = 0; y < h; y++) {
            for (int px = 0; px < w; px++) {
                raster.getPixel(px, y, pixel);
                for (int c = 0; c < components; c++) {
                    pixel[c] = value(pixel[c], 255f, decode, c);
                }
                raster.setPixel(px, y, pixel);
            }
        }
        return raster;
    }

    private static boolean interleaved(WritableRaster raster, int components) {
        if (!(raster.getSampleModel() instanceof PixelInterleavedSampleModel model)
                || model.getPixelStride() != components
                || model.getScanlineStride() != raster.getWidth() * components) {
            return false;
        }
        int[] offsets = model.getBandOffsets();
        for (int i = 0; i < offsets.length; i++) {
            if (offsets[i] != i) {
                return false;
            }
        }
        return true;
    }

    private static int value(float normalised, float max, float[] decode, int component) {
        float d0 = decode[component * 2];
        float d1 = decode[component * 2 + 1];
        float lo = Math.min(d0, d1);
        float range = Math.abs(d1 - d0);
        return Math.clamp(Math.round(255f * lo + normalised * 255f / max * range), 0, 255);
    }

    @Override
    public BufferedImage getImage(Rectangle region, int subsampling) throws IOException {
        if (subsampling > 1) {
            return image.getImage(region, subsampling);
        }
        BufferedImage full = getImage();
        if (region == null) {
            return full;
        }
        Rectangle area = region.intersection(new Rectangle(0, 0, full.getWidth(), full.getHeight()));
        if (area.isEmpty()) {
            return image.getImage(region, subsampling);
        }
        if (area.x == 0 && area.y == 0 && area.width == full.getWidth() && area.height == full.getHeight()) {
            return full;
        }
        int type = full.getType() == BufferedImage.TYPE_CUSTOM ? BufferedImage.TYPE_INT_ARGB : full.getType();
        BufferedImage out = new BufferedImage(area.width, area.height, type);
        Graphics2D g = out.createGraphics();
        try {
            g.drawImage(full, 0, 0, area.width, area.height, area.x, area.y,
                    area.x + area.width, area.y + area.height, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    @Override
    public WritableRaster getRawRaster() throws IOException {
        return correctedRaster();
    }

    @Override
    public BufferedImage getRawImage() throws IOException {
        return image.getColorSpace().toRawImage(correctedRaster());
    }

    @Override
    public BufferedImage getStencilImage(Paint paint) throws IOException {
        return image.getStencilImage(paint);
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
    public String toString() {
        return "SubrangeDecodeImage[" + image.getWidth() + "x" + image.getHeight() + "]";
    }
}
