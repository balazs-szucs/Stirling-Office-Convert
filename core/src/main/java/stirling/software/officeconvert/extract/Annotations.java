package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicLong;

import org.apache.pdfbox.contentstream.PDFStreamEngine;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationPopup;

/**
 * Per-document cache of annotation enumerations, appearance checks and appearance generation.
 * A conversion walks a page's annotations several times (glyphs, graphics, widgets, links,
 * SVG), and {@code PDPage.getAnnotations()} rebuilds every annotation wrapper on each call.
 * Conversion passes only read annotation dictionaries (the one writing pass, generated
 * appearances in SVG, invalidates its own check), so the enumeration and the resolved
 * normal-appearance answer can be shared for the life of the document. The cached list is
 * keyed by the page dictionary and validated against the identity and size of its /Annots
 * array, so annots added, removed or replaced between passes are picked up again.
 */
public final class Annotations {

    // Test and profiling hooks: actual enumerations, appearance resolutions and generations.
    static final AtomicLong ENUMERATIONS = new AtomicLong();
    static final AtomicLong APPEARANCE_RESOLUTIONS = new AtomicLong();
    static final AtomicLong GENERATIONS = new AtomicLong();

    private static final Map<PDDocument, Cache> DOCUMENTS = Collections.synchronizedMap(new WeakHashMap<>());

    private static final class Entry {
        final COSArray source;
        final int size;
        final List<PDAnnotation> annotations;

        Entry(COSArray source, int size, List<PDAnnotation> annotations) {
            this.source = source;
            this.size = size;
            this.annotations = annotations;
        }
    }

    private static final class AppearanceCheck {
        final COSBase appearance;
        final COSBase normal;
        final boolean has;

        AppearanceCheck(COSBase appearance, COSBase normal, boolean has) {
            this.appearance = appearance;
            this.normal = normal;
            this.has = has;
        }
    }

    private static final class Cache {
        final Map<COSDictionary, Entry> pages = new IdentityHashMap<>();
        final Map<COSDictionary, AppearanceCheck> normalAppearance = new IdentityHashMap<>();
        final Set<COSDictionary> generated = Collections.newSetFromMap(new IdentityHashMap<>());
    }

    private Annotations() {}

    private static Cache cache(PDDocument document) {
        if (document == null) {
            return null;
        }
        synchronized (DOCUMENTS) {
            return DOCUMENTS.computeIfAbsent(document, d -> new Cache());
        }
    }

    private static COSArray sourceArray(PDPage page) {
        return page.getCOSObject().getDictionaryObject(COSName.ANNOTS) instanceof COSArray annots
                ? annots
                : null;
    }

    /**
     * The page's annotations, enumerated once per document and page. The list is unmodifiable
     * and shared; a null document enumerates directly without caching.
     */
    public static List<PDAnnotation> list(PDDocument document, PDPage page) throws IOException {
        Cache cache = cache(document);
        if (cache == null) {
            ENUMERATIONS.incrementAndGet();
            return page.getAnnotations();
        }
        COSDictionary pageObject = page.getCOSObject();
        synchronized (cache) {
            COSArray source = sourceArray(page);
            int size = source == null ? 0 : source.size();
            Entry entry = cache.pages.get(pageObject);
            if (entry != null && entry.source == source && entry.size == size) {
                return entry.annotations;
            }
            ENUMERATIONS.incrementAndGet();
            Entry fresh = new Entry(source, size, List.copyOf(page.getAnnotations()));
            cache.pages.put(pageObject, fresh);
            return fresh.annotations;
        }
    }

    /**
     * Whether the annotation has a normal appearance, resolved once per document and annotation.
     * The cached answer is validated against the identity of the /AP dictionary and its /N
     * entry, so an appearance stored or restored by another pass (for example a raster
     * renderer generating one) is picked up again instead of serving a stale answer.
     */
    public static boolean hasNormalAppearance(PDDocument document, PDAnnotation annotation) {
        Cache cache = cache(document);
        COSDictionary key = annotation.getCOSObject();
        if (cache == null) {
            APPEARANCE_RESOLUTIONS.incrementAndGet();
            return resolve(annotation);
        }
        synchronized (cache) {
            COSBase appearance = key.getDictionaryObject(COSName.AP);
            COSBase normal = appearance instanceof COSDictionary dict
                    ? dict.getDictionaryObject(COSName.N)
                    : null;
            AppearanceCheck known = cache.normalAppearance.get(key);
            if (known != null && known.appearance == appearance && known.normal == normal) {
                return known.has;
            }
            APPEARANCE_RESOLUTIONS.incrementAndGet();
            boolean has = resolve(annotation);
            cache.normalAppearance.put(key, new AppearanceCheck(appearance, normal, has));
            return has;
        }
    }

    private static boolean resolve(PDAnnotation annotation) {
        var appearance = annotation.getAppearance();
        return appearance != null && appearance.getNormalAppearance() != null;
    }

    /** Drops the cached appearance answer, for after a generated appearance may have been stored. */
    public static void forgetNormalAppearance(PDDocument document, PDAnnotation annotation) {
        Cache cache = cache(document);
        if (cache != null) {
            synchronized (cache) {
                cache.normalAppearance.remove(annotation.getCOSObject());
            }
        }
    }

    /** Whether a missing appearance was already generated (or attempted) for this annotation. */
    public static boolean generationAttempted(PDDocument document, PDAnnotation annotation) {
        Cache cache = cache(document);
        if (cache == null) {
            return false;
        }
        synchronized (cache) {
            return cache.generated.contains(annotation.getCOSObject());
        }
    }

    public static void markGenerationAttempted(PDDocument document, PDAnnotation annotation) {
        Cache cache = cache(document);
        if (cache != null) {
            synchronized (cache) {
                cache.generated.add(annotation.getCOSObject());
            }
        }
    }

    public static void countGeneration() {
        GENERATIONS.incrementAndGet();
    }

    static void show(PDFStreamEngine engine, PDPage page, OptionalContent layers) throws IOException {
        show(null, engine, page, layers);
    }

    static void show(PDDocument document, PDFStreamEngine engine, PDPage page, OptionalContent layers)
            throws IOException {
        for (PDAnnotation a : shown(document, page, layers)) {
            try {
                engine.showAnnotation(a);
            } catch (IOException | RuntimeException e) {
                BrokenOperators.brokenStream(e instanceof IOException io ? io : new IOException(e));
            }
        }
    }

    static boolean any(PDPage page) {
        return page.getCOSObject().getDictionaryObject(COSName.ANNOTS) instanceof COSArray annots && annots.size() > 0;
    }

    private static List<PDAnnotation> shown(PDDocument document, PDPage page, OptionalContent layers) {
        List<PDAnnotation> out = new ArrayList<>();
        try {
            for (PDAnnotation a : list(document, page)) {
                if (!(a instanceof PDAnnotationLink) && !(a instanceof PDAnnotationPopup) && !a.isHidden() && !a.isNoView()
                        && !layers.hidden(a.getCOSObject().getDictionaryObject(COSName.OC))) {
                    out.add(a);
                }
            }
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
        return out;
    }
}
