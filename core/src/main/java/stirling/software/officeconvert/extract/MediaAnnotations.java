package stirling.software.officeconvert.extract;

import java.util.Set;

/** Annotations whose payload is media the output formats cannot carry. Their appearance stream can still be shown. */
public final class MediaAnnotations {

    private static final Set<String> SUBTYPES = Set.of("RichMedia", "Sound", "Movie", "3D");

    private MediaAnnotations() {}

    public static boolean carriesMedia(String subtype) {
        return subtype != null && SUBTYPES.contains(subtype);
    }

    /** The warning named for one such annotation: what was left out, and whether its appearance could be shown instead. */
    public static String notCarried(String subtype, int pageNumber, boolean hasAppearance) {
        return subtype + " media on page " + pageNumber + " not carried into the output; "
                + (hasAppearance ? "only its appearance is shown" : "the annotation has no appearance to show");
    }
}
