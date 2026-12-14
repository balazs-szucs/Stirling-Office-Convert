package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.ResourceCache;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
import org.apache.pdfbox.pdmodel.graphics.color.PDICCBased;

/**
 * Shares one parsed ICCBased colour space between images of one document whose profiles have
 * the same bytes. PDFBox caches ICCBased spaces by indirect object only when a resources cache
 * is present, and several image decoders here build images without resources, so each image
 * used to parse the profile and build its colour transform again. The cache is per document:
 * no parsed space is ever shared across documents, and a document's entries die with it (the
 * registry is a weak map keyed by the document). Within a document the shared space is
 * read-only after creation: the JDK colour space caches its transform behind a volatile field
 * and PDFBox colour conversion builds a fresh transform per call. Entries are bounded per
 * document; creating a space that cannot be keyed safely, or whose profile cannot be read, is
 * left to the caller as before.
 */
public final class IccSpaces {

    private static final int MAX_PROFILES = 8;

    private static final int MAX_PROFILE_BYTES = 1 << 24;

    private static final Map<PDDocument, Map<String, PDColorSpace>> CACHES =
            Collections.synchronizedMap(new WeakHashMap<>());

    private IccSpaces() {}

    /** Resources carrying the document cache, for images decoded from a bare stream. */
    public static PDResources resources(PDDocument doc) {
        return new PDResources(new COSDictionary(), doc == null ? null : doc.getResourceCache());
    }

    private static Map<String, PDColorSpace> cacheFor(PDDocument doc) {
        synchronized (CACHES) {
            return CACHES.computeIfAbsent(doc, k -> new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, PDColorSpace> eldest) {
                    return size() > MAX_PROFILES;
                }
            });
        }
    }

    /**
     * Makes sure the document cache holds the shared space for this ICCBased space, parsing the
     * profile only when no space with the same profile bytes, component count, alternate and
     * range has been parsed yet. Anything else is ignored and decoded as before.
     */
    public static void prepare(PDDocument doc, COSBase colorSpace) throws IOException {
        if (doc == null || colorSpace == null) {
            return;
        }
        COSArray array = array(colorSpace);
        if (array == null || array.size() < 2 || !COSName.ICCBASED.equals(array.getObject(0))
                || !(array.getObject(1) instanceof COSStream profile)) {
            return;
        }
        String key = key(profile);
        if (key == null) {
            return;
        }
        Map<String, PDColorSpace> shared = cacheFor(doc);
        PDColorSpace space;
        synchronized (shared) {
            space = shared.get(key);
        }
        if (space == null) {
            try {
                space = PDICCBased.create(array, null);
            } catch (IOException | RuntimeException e) {
                if (e instanceof InterruptedIOException interrupted) {
                    throw interrupted;
                }
                if (e instanceof IOException io && Thread.currentThread().isInterrupted()) {
                    throw io;
                }
                return;
            }
            synchronized (shared) {
                shared.put(key, space);
            }
        }
        ResourceCache cache = doc.getResourceCache();
        if (cache != null && array.get(1) instanceof COSObject indirect) {
            cache.put(indirect, space);
        }
    }

    private static COSArray array(COSBase colorSpace) {
        COSBase resolved = colorSpace instanceof COSObject object ? object.getObject() : colorSpace;
        return resolved instanceof COSArray array ? array : null;
    }

    private static String key(COSStream profile) throws IOException {
        byte[] data;
        try (InputStream in = profile.createInputStream()) {
            data = in.readNBytes(MAX_PROFILE_BYTES + 1);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            return null;
        }
        if (data.length > MAX_PROFILE_BYTES) {
            return null;
        }
        String alternate = structural(profile.getDictionaryObject(COSName.ALTERNATE), 0);
        String range = structural(profile.getDictionaryObject(COSName.RANGE), 0);
        if (alternate == null || range == null) {
            return null;
        }
        return digest(data) + ":" + profile.getInt(COSName.N, -1) + ":" + alternate + ":" + range;
    }

    private static String structural(COSBase base, int depth) {
        if (base == null) {
            return ".";
        }
        if (base instanceof COSName name) {
            return "n" + name.getName();
        }
        if (base instanceof COSNumber) {
            return "v" + base.toString();
        }
        if (base instanceof COSBoolean bool) {
            return "b" + bool.getValue();
        }
        if (depth > 4) {
            return null;
        }
        if (base instanceof COSObject object) {
            return structural(object.getObject(), depth + 1);
        }
        if (base instanceof COSArray array) {
            if (array.size() > 64) {
                return null;
            }
            List<String> parts = new ArrayList<>(array.size());
            for (int i = 0; i < array.size(); i++) {
                String part = structural(array.getObject(i), depth + 1);
                if (part == null) {
                    return null;
                }
                parts.add(part);
            }
            return "a" + parts;
        }
        return null;
    }

    static String digest(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
