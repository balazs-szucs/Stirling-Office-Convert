package stirling.software.officeconvert.extract;

import java.awt.Paint;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.awt.image.DataBuffer;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.filter.DecodeOptions;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

import stirling.software.officeconvert.jpx.JpxDecoder;
import stirling.software.officeconvert.jpx.JpxImage;
import stirling.software.officeconvert.jpx.JpxOptions;
import stirling.software.officeconvert.jpx.JpxRaster;

/**
 * A JPXDecode image whose alpha lives in the codestream ({@code /SMaskInData}). PDFBox only
 * extracts that alpha when the dictionary has no {@code /ColorSpace}, and then keeps the
 * premultiplied samples the JPEG 2000 reader returns, so a normal dictionary-carried image
 * is extracted opaque (a transparent pixel as opaque black). Decoding through the built-in
 * JPEG 2000 reader keeps the colour bands and the alpha band apart. {@code /SMaskInData 2}
 * (premultiplied samples) is carried straight, as MuPDF reads it; un-premultiplying is left
 * to the codestream's own channel definition.
 */
record JpxAlphaImage(PDImageXObject image, PDColorSpace space, int width, int height) implements PDImage {

    private static final int MAX_SAMPLE = 255;

    private static final List<String> BEFORE_JPX = List.of(COSName.JPX_DECODE.getName());

    private record Decoded(WritableRaster colour, int alphaMax, JpxRaster raster, int alphaIndex) {}

    private Decoded decode() throws IOException {
        byte[] data;
        try (InputStream in = image.createInputStream(BEFORE_JPX)) {
            data = in.readAllBytes();
        }
        JpxImage decoded = JpxDecoder.decode(data, new JpxOptions(0, null, ImageBudget.MAX_JPX_SAMPLES));
        JpxRaster raster = decoded.raster();
        int bands = space.getNumberOfComponents();
        int alpha = alphaIndex(decoded, raster, bands);
        if (alpha < 0 || raster.components() != bands + 1) {
            throw new IOException("The image has " + raster.components() + " components for a " + bands
                    + " component colour space plus its in-data alpha");
        }
        int w = raster.width();
        int h = raster.height();
        WritableRaster out = Raster.createBandedRaster(DataBuffer.TYPE_BYTE, w, h, bands, null);
        int[] row = new int[w];
        int b = 0;
        for (int band = 0; band < raster.components(); band++) {
            if (band == alpha) {
                continue;
            }
            int max = (1 << raster.depth(band)) - 1;
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    row[x] = Math.clamp(raster.imageSample(band, x, y) * MAX_SAMPLE / max, 0, MAX_SAMPLE);
                }
                out.setSamples(0, y, w, 1, b, row);
            }
            b++;
        }
        return new Decoded(out, (1 << raster.depth(alpha)) - 1, raster, alpha);
    }

    // The channel the colour definitions name as alpha, else the band past the colour space's own.
    private static int alphaIndex(JpxImage decoded, JpxRaster raster, int bands) {
        int[][] defs = decoded.channelDefinitions();
        if (defs != null) {
            for (int[] d : defs) {
                if (d.length > 1 && (d[1] == 1 || d[1] == 2) && d[0] >= 0 && d[0] < raster.components()) {
                    return d[0];
                }
            }
        }
        return raster.components() == bands + 1 ? bands : -1;
    }

    private BufferedImage argb(Decoded decoded) throws IOException {
        BufferedImage rgb = space.toRGBImage(decoded.colour());
        int w = rgb.getWidth();
        int h = rgb.getHeight();
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        JpxRaster raster = decoded.raster();
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            rgb.getRGB(0, y, w, 1, row, 0, w);
            for (int x = 0; x < w; x++) {
                int a = Math.clamp(raster.imageSample(decoded.alphaIndex(), x, y) * MAX_SAMPLE
                        / decoded.alphaMax(), 0, MAX_SAMPLE);
                row[x] = a << 24 | row[x] & 0xFFFFFF;
            }
            out.getRaster().setDataElements(0, y, w, 1, row);
        }
        return out;
    }

    @Override
    public BufferedImage getImage() throws IOException {
        return argb(decode());
    }

    @Override
    public BufferedImage getImage(Rectangle region, int subsampling) throws IOException {
        BufferedImage full = getImage();
        Rectangle area = region == null ? new Rectangle(0, 0, full.getWidth(), full.getHeight())
                : region.intersection(new Rectangle(0, 0, full.getWidth(), full.getHeight()));
        int step = Math.max(1, subsampling);
        if (area.isEmpty() || area.x == 0 && area.y == 0 && area.width == full.getWidth()
                && area.height == full.getHeight() && step == 1) {
            return full;
        }
        int w = Math.max(1, (area.width + step - 1) / step);
        int h = Math.max(1, (area.height + step - 1) / step);
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                out.setRGB(x, y, full.getRGB(area.x + x * step, area.y + y * step));
            }
        }
        return out;
    }

    @Override
    public WritableRaster getRawRaster() throws IOException {
        return decode().colour();
    }

    @Override
    public BufferedImage getRawImage() throws IOException {
        return space.toRawImage(decode().colour());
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
        return false;
    }

    @Override
    public void setStencil(boolean stencil) {
        image.setStencil(stencil);
    }

    @Override
    public int getBitsPerComponent() {
        return 8;
    }

    @Override
    public void setBitsPerComponent(int bits) {
        image.setBitsPerComponent(bits);
    }

    @Override
    public PDColorSpace getColorSpace() {
        return space;
    }

    @Override
    public void setColorSpace(PDColorSpace colorSpace) {
        image.setColorSpace(colorSpace);
    }

    @Override
    public int getHeight() {
        return height;
    }

    @Override
    public void setHeight(int height) {
        image.setHeight(height);
    }

    @Override
    public int getWidth() {
        return width;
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
        return null;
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
}
