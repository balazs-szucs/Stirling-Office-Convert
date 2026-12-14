package stirling.software.officeconvert.sink;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.model.Picture;

public final class MediaStore implements Closeable {

    private static final long MEMORY_LIMIT = 4L * 1024 * 1024;

    // EPUB display extent: twice the 96 css pixels per inch, so a picture keeps ~2x its display size
    private static final double DISPLAY_DPI = 192.0;

    // Only shrink when the pixels far exceed that extent; nearer sizes keep their original bytes
    private static final double FAR_EXCEEDS = 1.5;

    private final Map<Object, Picture.MediaRef> byKey = new HashMap<>();
    private final Map<String, Object> data = new HashMap<>();
    private final List<Picture.MediaRef> order = new ArrayList<>();
    private final Map<String, Picture.MediaRef> shaped = new HashMap<>();
    private long memoryBytes;
    private final SpillFile spill = new SpillFile("office-convert-media");
    private final boolean lossless;
    private final boolean fitToDisplay;

    public MediaStore() {
        this(Pictures.COMPACT);
    }

    public MediaStore(Pictures pictures) {
        this(pictures, false);
    }

    public MediaStore(Pictures pictures, boolean fitToDisplay) {
        this.lossless = pictures == Pictures.LOSSLESS;
        this.fitToDisplay = fitToDisplay;
    }

    public Picture.MediaRef get(Object key) {
        return byKey.get(key);
    }

    public Picture.MediaRef add(byte[] bytes, String ext, int pixelWidth, int pixelHeight, Object key) throws IOException {
        Picture.MediaRef existing = byKey.get(key);
        if (existing != null) {
            return existing;
        }
        Picture.MediaRef ref = store(bytes, ext, pixelWidth, pixelHeight);
        byKey.put(key, ref);
        return ref;
    }

    private Picture.MediaRef store(byte[] bytes, String ext, int pixelWidth, int pixelHeight) throws IOException {
        String name = "image" + (order.size() + 1) + "." + ext;
        Picture.MediaRef ref =
                new Picture.MediaRef(name, "jpeg".equals(ext) ? "image/jpeg" : "image/png", pixelWidth, pixelHeight);
        if (memoryBytes + bytes.length > MEMORY_LIMIT) {
            data.put(name, spill.append(bytes));
        } else {
            memoryBytes += bytes.length;
            data.put(name, bytes);
        }
        order.add(ref);
        return ref;
    }

    public byte[] bytes(Picture.MediaRef ref) throws IOException {
        Object d = data.get(ref.name());
        if (d instanceof byte[] b) {
            return b;
        }
        return d == null ? new byte[0] : spill.read((SpillFile.Block) d);
    }

    public List<Picture.MediaRef> all() {
        return List.copyOf(order);
    }

    public Picture.MediaRef shaped(Picture pic) throws IOException {
        boolean shape = ImageShaping.needed(pic);
        int[] target = fitToDisplay ? displayTarget(pic) : null;
        if (!shape && target == null) {
            return pic.media;
        }
        String key = ImageShaping.key(pic) + (target == null ? "" : "|" + target[0] + "x" + target[1]);
        Picture.MediaRef done = shaped.get(key);
        if (done != null) {
            return done;
        }
        byte[] base = bytes(pic.media);
        int width = pic.media.pixelWidth();
        int height = pic.media.pixelHeight();
        String type = pic.media.contentType();
        boolean shapedResult = false;
        if (shape) {
            ImageShaping.Result r = ImageShaping.apply(base, pic, lossless);
            if (r != null) {
                base = r.bytes();
                width = r.width();
                height = r.height();
                type = "jpeg".equals(r.ext()) ? "image/jpeg" : "image/png";
                shapedResult = true;
            }
        }
        Picture.MediaRef ref = null;
        if (target != null && width > 0 && height > 0
                && (width > FAR_EXCEEDS * target[0] || height > FAR_EXCEEDS * target[1])) {
            ImageShaping.Result r = ImageShaping.downscale(base, type, target[0], target[1], lossless);
            // A lossless re-encode (PNG) of a downscaled picture can come out larger than the
            // original bytes; only keep the resized result when it actually shrinks the payload.
            if (r != null && r.bytes().length < base.length) {
                ref = store(r.bytes(), r.ext(), r.width(), r.height());
            }
        }
        if (ref == null && shapedResult) {
            ref = store(base, "image/jpeg".equals(type) ? "jpeg" : "png", width, height);
        }
        if (ref == null) {
            ref = pic.media;
        }
        shaped.put(key, ref);
        return ref;
    }

    private static int[] displayTarget(Picture pic) {
        if (!(pic.width > 0) || !(pic.height > 0)) {
            return null;
        }
        int w = (int) Math.round(pic.width * DISPLAY_DPI / 72.0);
        int h = (int) Math.round(pic.height * DISPLAY_DPI / 72.0);
        return w < 1 || h < 1 ? null : new int[] {w, h};
    }

    @Override
    public void close() throws IOException {
        spill.close();
    }
}
