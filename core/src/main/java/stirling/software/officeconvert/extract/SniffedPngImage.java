package stirling.software.officeconvert.extract;

import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.awt.image.WritableRaster;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;
import java.util.List;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.filter.DecodeOptions;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;

/**
 * An image whose stream is PNG data although the dictionary declares {@code DCTDecode}.
 * Decoded as the PNG it is, at the budget step, instead of through the JPEG decoder it
 * declares. {@link ImageBudget} only hands this out after the PNG header has been sized
 * within the decode budget at that step.
 */
record SniffedPngImage(PDImage image, int step) implements PDImage {

    private static final List<String> BEFORE_DCT = List.of(COSName.DCT_DECODE.getName(),
            COSName.DCT_DECODE_ABBREVIATION.getName());

    private byte[] png() throws IOException {
        try (InputStream in = image.createInputStream(BEFORE_DCT)) {
            return in.readAllBytes();
        }
    }

    private BufferedImage decode(int effectiveStep) throws IOException {
        byte[] data = png();
        long[] head = ImageBudget.pngHead(data);
        if (head == null) {
            throw new IOException("The image stream is not a PNG image");
        }
        int step = Math.max(1, effectiveStep);
        Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("png");
        if (!readers.hasNext()) {
            throw new IOException("No PNG reader available");
        }
        ImageReader reader = readers.next();
        try {
            reader.setInput(new MemoryCacheImageInputStream(new ByteArrayInputStream(data)));
            ImageReadParam param = reader.getDefaultReadParam();
            if (step > 1) {
                param.setSourceSubsampling(step, step, 0, 0);
            }
            BufferedImage decoded = reader.read(0, param);
            if (decoded == null) {
                throw new IOException("The PNG image could not be decoded");
            }
            long wantW = ImageBudget.shrunk(head[0], step);
            long wantH = ImageBudget.shrunk(head[1], step);
            if (decoded.getWidth() == wantW && decoded.getHeight() == wantH) {
                return decoded;
            }
            // A reader that ignores source subsampling returned the full raster; decimate it.
            return decimate(decoded, (int) Math.min(Integer.MAX_VALUE, wantW),
                    (int) Math.min(Integer.MAX_VALUE, wantH), step);
        } finally {
            reader.dispose();
        }
    }

    private static BufferedImage decimate(BufferedImage full, int wantW, int wantH, int step) {
        if (wantW >= full.getWidth() && wantH >= full.getHeight()) {
            return full;
        }
        BufferedImage out = new BufferedImage(Math.max(1, wantW), Math.max(1, wantH), BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < out.getHeight(); y++) {
            for (int x = 0; x < out.getWidth(); x++) {
                out.setRGB(x, y, full.getRGB(Math.min(full.getWidth() - 1, x * step),
                        Math.min(full.getHeight() - 1, y * step)));
            }
        }
        return out;
    }

    @Override
    public BufferedImage getImage() throws IOException {
        return decode(step);
    }

    @Override
    public BufferedImage getImage(Rectangle region, int subsampling) throws IOException {
        int effective = Math.max(step, Math.max(1, subsampling));
        BufferedImage full = decode(effective);
        if (region == null) {
            return full;
        }
        Rectangle area = region.intersection(new Rectangle(0, 0, full.getWidth() * effective,
                full.getHeight() * effective));
        if (area.isEmpty()) {
            return full;
        }
        int x = area.x / effective;
        int y = area.y / effective;
        int w = Math.max(1, (area.width + effective - 1) / effective);
        int h = Math.max(1, (area.height + effective - 1) / effective);
        w = Math.min(w, full.getWidth() - x);
        h = Math.min(h, full.getHeight() - y);
        return w > 0 && h > 0 ? full.getSubimage(x, y, w, h) : full;
    }

    @Override
    public WritableRaster getRawRaster() throws IOException {
        if (step > 1) {
            throw new IOException("The image is too large to read at full size");
        }
        return decode(step).getRaster();
    }

    @Override
    public BufferedImage getRawImage() throws IOException {
        if (step > 1) {
            throw new IOException("The image is too large to read at full size");
        }
        return decode(step);
    }

    @Override
    public BufferedImage getStencilImage(Paint paint) throws IOException {
        BufferedImage mask = decode(step);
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
    public COSDictionary getCOSObject() {
        return image.getCOSObject();
    }
}
