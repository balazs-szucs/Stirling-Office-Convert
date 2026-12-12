package stirling.software.officeconvert.optimize;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** The 56-option Hyper Compress option set (clean-room SPEC §10.2), resolved from a preset plus {@code --set key=value} */
public record HyperOptions(
        int imageQuality,
        int maxDpi,
        int maxDpiColor,
        int maxDpiGray,
        int maxDpiMono,
        int thresholdDpi,
        boolean forceDownsample,
        boolean lossless,
        boolean grayscale,
        ColorTarget colorTarget,
        JpegSubsampling jpegSubsampling,
        boolean jpegProgressive,
        Speed speed,
        boolean reduceColor,
        boolean clipImages,
        boolean preferJpx,
        boolean removeAlternates,
        boolean flattenIcc,
        Mrc mrc,
        int mrcBackgroundDpi,
        int mrcBackgroundQuality,
        int mrcForegroundQuality,
        boolean mrcDetectPhotos,
        boolean jbig2Symbols,
        boolean rasterizePages,
        int rasterizeDpi,
        int rasterizeQuality,
        boolean rasterizeText,
        boolean subsetFonts,
        boolean removeStandardFonts,
        boolean unembedAliasedFonts,
        boolean mergeFonts,
        Annotations annotations,
        boolean removeAnnots,
        boolean removeBookmarks,
        boolean removeActions,
        boolean removeNamedDests,
        boolean removeAttachments,
        boolean removeSignatureAppearances,
        boolean flattenForms,
        boolean flattenLinks,
        boolean removeSignatures,
        boolean removeStructTree,
        boolean removeThreads,
        boolean removeThumbnails,
        boolean removeAppData,
        boolean removeSpiderInfo,
        boolean removeOutputIntents,
        boolean removeMetadata,
        boolean removePrintSettings,
        boolean removeSearchIndex,
        boolean preserveConformance,
        int contentPrecision,
        boolean linearize,
        MinVersion minVersion,
        boolean brotli) {

    public enum ColorTarget {
        ORIGINAL, RGB, CMYK, GRAY
    }

    public enum JpegSubsampling {
        AUTO, S444, S422, S420
    }

    public enum Speed {
        QUALITY, BALANCED, FAST
    }

    public enum Mrc {
        OFF, AUTO, FORCE
    }

    public enum Annotations {
        KEEP, FLATTEN, REMOVE
    }

    public enum MinVersion {
        NONE("none"), V14("1.4"), V15("1.5"), V16("1.6"), V17("1.7"), V20("2.0");

        final String label;

        MinVersion(String label) {
            this.label = label;
        }
    }

    public enum Preset {
        LOW, MEDIUM, HIGH, LOSSLESS
    }

    /** The documented medium column: also the preset base and (with two exceptions below) the fallback column. */
    static HyperOptions mediumBase() {
        return new HyperOptions(50, 150, 0, 0, 0, 0, false, false, false, ColorTarget.ORIGINAL,
                JpegSubsampling.AUTO, false, Speed.BALANCED, true, true, true, false, true, Mrc.OFF, 75, 30, 50,
                true, false, false, 150, 50, false, true, false, false, true, Annotations.KEEP, false, false,
                false, false, false, false, false, false, false, false, false, true, true, false, false, false,
                false, false, false, 6, false, MinVersion.NONE, false);
    }

    /** Fallback defaults for wrong-typed overrides: the SDK normalize-base table (probed black-box via the public {@code */
    static HyperOptions fallback() {
        HyperOptions m = mediumBase();
        return m.withImageQuality(80).withReduceColor(false).withClipImages(false).withFlattenIcc(false)
                .withPreferJpx(false).withSubsetFonts(false).withMergeFonts(false).withRemoveThumbnails(false)
                .withRemoveAppData(false).withContentPrecision(0);
    }

    public static HyperOptions preset(Preset preset) {
        return resolve(preset, Map.of());
    }

    public static HyperOptions resolve(Preset preset, Map<String, String> overrides) {
        HyperOptions base = presetValues(preset);
        HyperOptions fb = fallback();
        if (overrides == null || overrides.isEmpty()) {
            return base;
        }
        int imageQuality = base.imageQuality;
        int maxDpi = base.maxDpi;
        int maxDpiColor = base.maxDpiColor;
        int maxDpiGray = base.maxDpiGray;
        int maxDpiMono = base.maxDpiMono;
        int thresholdDpi = base.thresholdDpi;
        int mrcBackgroundDpi = base.mrcBackgroundDpi;
        int mrcBackgroundQuality = base.mrcBackgroundQuality;
        int mrcForegroundQuality = base.mrcForegroundQuality;
        int rasterizeDpi = base.rasterizeDpi;
        int rasterizeQuality = base.rasterizeQuality;
        int contentPrecision = base.contentPrecision;
        boolean forceDownsample = base.forceDownsample;
        boolean lossless = base.lossless;
        boolean grayscale = base.grayscale;
        boolean jpegProgressive = base.jpegProgressive;
        boolean reduceColor = base.reduceColor;
        boolean clipImages = base.clipImages;
        boolean preferJpx = base.preferJpx;
        boolean removeAlternates = base.removeAlternates;
        boolean flattenIcc = base.flattenIcc;
        boolean mrcDetectPhotos = base.mrcDetectPhotos;
        boolean jbig2Symbols = base.jbig2Symbols;
        boolean rasterizePages = base.rasterizePages;
        boolean rasterizeText = base.rasterizeText;
        boolean subsetFonts = base.subsetFonts;
        boolean removeStandardFonts = base.removeStandardFonts;
        boolean unembedAliasedFonts = base.unembedAliasedFonts;
        boolean mergeFonts = base.mergeFonts;
        boolean removeAnnots = base.removeAnnots;
        boolean removeBookmarks = base.removeBookmarks;
        boolean removeActions = base.removeActions;
        boolean removeNamedDests = base.removeNamedDests;
        boolean removeAttachments = base.removeAttachments;
        boolean removeSignatureAppearances = base.removeSignatureAppearances;
        boolean flattenForms = base.flattenForms;
        boolean flattenLinks = base.flattenLinks;
        boolean removeSignatures = base.removeSignatures;
        boolean removeStructTree = base.removeStructTree;
        boolean removeThreads = base.removeThreads;
        boolean removeThumbnails = base.removeThumbnails;
        boolean removeAppData = base.removeAppData;
        boolean removeSpiderInfo = base.removeSpiderInfo;
        boolean removeOutputIntents = base.removeOutputIntents;
        boolean removeMetadata = base.removeMetadata;
        boolean removePrintSettings = base.removePrintSettings;
        boolean removeSearchIndex = base.removeSearchIndex;
        boolean preserveConformance = base.preserveConformance;
        boolean linearize = base.linearize;
        boolean brotli = base.brotli;
        ColorTarget colorTarget = base.colorTarget;
        JpegSubsampling jpegSubsampling = base.jpegSubsampling;
        Speed speed = base.speed;
        Mrc mrc = base.mrc;
        Annotations annotations = base.annotations;
        MinVersion minVersion = base.minVersion;
        for (Map.Entry<String, String> e : overrides.entrySet()) {
            String v = e.getValue() == null ? "" : e.getValue();
            switch (e.getKey()) {
                case "imageQuality" -> imageQuality = intOption(v, 5, 100, fb.imageQuality);
                case "maxDpi" -> maxDpi = intOption(v, 0, 600, fb.maxDpi);
                case "maxDpiColor" -> maxDpiColor = intOption(v, 0, 600, fb.maxDpiColor);
                case "maxDpiGray" -> maxDpiGray = intOption(v, 0, 600, fb.maxDpiGray);
                case "maxDpiMono" -> maxDpiMono = intOption(v, 0, 1200, fb.maxDpiMono);
                case "thresholdDpi" -> thresholdDpi = intOption(v, 0, 2400, fb.thresholdDpi);
                case "mrcBackgroundDpi" -> mrcBackgroundDpi = intOption(v, 36, 300, fb.mrcBackgroundDpi);
                case "mrcBackgroundQuality" -> mrcBackgroundQuality = intOption(v, 5, 100, fb.mrcBackgroundQuality);
                case "mrcForegroundQuality" -> mrcForegroundQuality = intOption(v, 5, 100, fb.mrcForegroundQuality);
                case "rasterizeDpi" -> rasterizeDpi = intOption(v, 36, 600, fb.rasterizeDpi);
                case "rasterizeQuality" -> rasterizeQuality = intOption(v, 1, 100, fb.rasterizeQuality);
                case "contentPrecision" -> contentPrecision = intOption(v, 0, 8, fb.contentPrecision);
                case "forceDownsample" -> forceDownsample = boolOption(v, fb.forceDownsample);
                case "lossless" -> lossless = boolOption(v, fb.lossless);
                case "grayscale" -> grayscale = boolOption(v, fb.grayscale);
                case "jpegProgressive" -> jpegProgressive = boolOption(v, fb.jpegProgressive);
                case "reduceColor" -> reduceColor = boolOption(v, fb.reduceColor);
                case "clipImages" -> clipImages = boolOption(v, fb.clipImages);
                case "preferJpx" -> preferJpx = boolOption(v, fb.preferJpx);
                case "removeAlternates" -> removeAlternates = boolOption(v, fb.removeAlternates);
                case "flattenIcc" -> flattenIcc = boolOption(v, fb.flattenIcc);
                case "mrcDetectPhotos" -> mrcDetectPhotos = boolOption(v, fb.mrcDetectPhotos);
                case "jbig2Symbols" -> jbig2Symbols = boolOption(v, fb.jbig2Symbols);
                case "rasterizePages" -> rasterizePages = boolOption(v, fb.rasterizePages);
                case "rasterizeText" -> rasterizeText = boolOption(v, fb.rasterizeText);
                case "subsetFonts" -> subsetFonts = boolOption(v, fb.subsetFonts);
                case "removeStandardFonts" -> removeStandardFonts = boolOption(v, fb.removeStandardFonts);
                case "unembedAliasedFonts" -> unembedAliasedFonts = boolOption(v, fb.unembedAliasedFonts);
                case "mergeFonts" -> mergeFonts = boolOption(v, fb.mergeFonts);
                case "removeAnnots" -> removeAnnots = boolOption(v, fb.removeAnnots);
                case "removeBookmarks" -> removeBookmarks = boolOption(v, fb.removeBookmarks);
                case "removeActions" -> removeActions = boolOption(v, fb.removeActions);
                case "removeNamedDests" -> removeNamedDests = boolOption(v, fb.removeNamedDests);
                case "removeAttachments" -> removeAttachments = boolOption(v, fb.removeAttachments);
                case "removeSignatureAppearances" ->
                    removeSignatureAppearances = boolOption(v, fb.removeSignatureAppearances);
                case "flattenForms" -> flattenForms = boolOption(v, fb.flattenForms);
                case "flattenLinks" -> flattenLinks = boolOption(v, fb.flattenLinks);
                case "removeSignatures" -> removeSignatures = boolOption(v, fb.removeSignatures);
                case "removeStructTree" -> removeStructTree = boolOption(v, fb.removeStructTree);
                case "removeThreads" -> removeThreads = boolOption(v, fb.removeThreads);
                case "removeThumbnails" -> removeThumbnails = boolOption(v, fb.removeThumbnails);
                case "removeAppData" -> removeAppData = boolOption(v, fb.removeAppData);
                case "removeSpiderInfo" -> removeSpiderInfo = boolOption(v, fb.removeSpiderInfo);
                case "removeOutputIntents" -> removeOutputIntents = boolOption(v, fb.removeOutputIntents);
                case "removeMetadata" -> removeMetadata = boolOption(v, fb.removeMetadata);
                case "removePrintSettings" -> removePrintSettings = boolOption(v, fb.removePrintSettings);
                case "removeSearchIndex" -> removeSearchIndex = boolOption(v, fb.removeSearchIndex);
                case "preserveConformance" -> preserveConformance = boolOption(v, fb.preserveConformance);
                case "linearize" -> linearize = boolOption(v, fb.linearize);
                case "brotli" -> brotli = boolOption(v, fb.brotli);
                case "colorTarget" -> colorTarget = colorTarget(v, fb.colorTarget);
                case "jpegSubsampling" -> jpegSubsampling = subsampling(v, fb.jpegSubsampling);
                case "speed" -> speed = speed(v, fb.speed);
                case "mrc" -> mrc = mrc(v, fb.mrc);
                case "annotations" -> annotations = annotations(v, fb.annotations);
                case "minVersion" -> minVersion = minVersion(v, fb.minVersion);
                default -> {
                    // Unknown option names are silently ignored.
                }
            }
        }
        if (removeAnnots && annotations == Annotations.KEEP) {
            annotations = Annotations.FLATTEN;
        }
        return new HyperOptions(imageQuality, maxDpi, maxDpiColor, maxDpiGray, maxDpiMono, thresholdDpi,
                forceDownsample, lossless, grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed,
                reduceColor, clipImages, preferJpx, removeAlternates, flattenIcc, mrc, mrcBackgroundDpi,
                mrcBackgroundQuality, mrcForegroundQuality, mrcDetectPhotos, jbig2Symbols, rasterizePages,
                rasterizeDpi, rasterizeQuality, rasterizeText, subsetFonts, removeStandardFonts,
                unembedAliasedFonts, mergeFonts, annotations, removeAnnots, removeBookmarks, removeActions,
                removeNamedDests, removeAttachments, removeSignatureAppearances, flattenForms, flattenLinks,
                removeSignatures, removeStructTree, removeThreads, removeThumbnails, removeAppData,
                removeSpiderInfo, removeOutputIntents, removeMetadata, removePrintSettings, removeSearchIndex,
                preserveConformance, contentPrecision, linearize, minVersion, brotli);
    }

    private static HyperOptions presetValues(Preset preset) {
        HyperOptions m = mediumBase();
        return switch (preset) {
            case MEDIUM -> m;
            case LOW -> m.withImageQuality(80).withMaxDpi(200).withClipImages(false);
            case HIGH -> m.withImageQuality(20).withMaxDpi(72).withMaxDpiMono(150).withRemoveAlternates(true)
                    .withRemoveStandardFonts(true).withUnembedAliasedFonts(true).withRemoveThreads(true)
                    .withRemoveSpiderInfo(true);
            case LOSSLESS -> m.withImageQuality(100).withMaxDpi(0).withLossless(true).withClipImages(false)
                    .withFlattenIcc(false).withPreferJpx(false).withContentPrecision(0);
        };
    }

    /** JS-{@code Number()}-style parse: hex and exponents accepted; failure yields the fallback. */
    static int intOption(String raw, int min, int max, int fallbackValue) {
        Double d = jsNumber(raw);
        if (d == null || d.isNaN() || d.isInfinite()) {
            return fallbackValue;
        }
        long rounded = Math.round(d);
        if (rounded < min) {
            return min;
        }
        if (rounded > max) {
            return max;
        }
        return (int) rounded;
    }

    static boolean boolOption(String raw, boolean fallbackValue) {
        String v = raw.strip().toLowerCase(Locale.ROOT);
        if (v.equals("true")) {
            return true;
        }
        if (v.equals("false")) {
            return false;
        }
        return fallbackValue;
    }

    static Double jsNumber(String raw) {
        if (raw == null) {
            return null;
        }
        String v = raw.strip();
        if (v.isEmpty()) {
            return null;
        }
        try {
            if (v.startsWith("0x") || v.startsWith("0X")) {
                return (double) Long.parseLong(v.substring(2), 16);
            }
            if (v.startsWith("-0x") || v.startsWith("-0X")) {
                return -(double) Long.parseLong(v.substring(3), 16);
            }
            return Double.parseDouble(v);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static ColorTarget colorTarget(String v, ColorTarget fb) {
        return switch (v.strip().toLowerCase(Locale.ROOT)) {
            case "original" -> ColorTarget.ORIGINAL;
            case "rgb" -> ColorTarget.RGB;
            case "cmyk" -> ColorTarget.CMYK;
            case "gray" -> ColorTarget.GRAY;
            default -> fb;
        };
    }

    private static JpegSubsampling subsampling(String v, JpegSubsampling fb) {
        return switch (v.strip().toLowerCase(Locale.ROOT)) {
            case "auto" -> JpegSubsampling.AUTO;
            case "444" -> JpegSubsampling.S444;
            case "422" -> JpegSubsampling.S422;
            case "420" -> JpegSubsampling.S420;
            default -> fb;
        };
    }

    private static Speed speed(String v, Speed fb) {
        return switch (v.strip().toLowerCase(Locale.ROOT)) {
            case "quality" -> Speed.QUALITY;
            case "balanced" -> Speed.BALANCED;
            case "fast" -> Speed.FAST;
            default -> fb;
        };
    }

    private static Mrc mrc(String v, Mrc fb) {
        return switch (v.strip().toLowerCase(Locale.ROOT)) {
            case "off" -> Mrc.OFF;
            case "auto" -> Mrc.AUTO;
            case "force" -> Mrc.FORCE;
            default -> fb;
        };
    }

    private static Annotations annotations(String v, Annotations fb) {
        return switch (v.strip().toLowerCase(Locale.ROOT)) {
            case "keep" -> Annotations.KEEP;
            case "flatten" -> Annotations.FLATTEN;
            case "remove" -> Annotations.REMOVE;
            default -> fb;
        };
    }

    private static MinVersion minVersion(String v, MinVersion fb) {
        String s = v.strip().toLowerCase(Locale.ROOT);
        for (MinVersion mv : MinVersion.values()) {
            if (mv.label.equals(s)) {
                return mv;
            }
        }
        return fb;
    }

    /** Colour DPI limit: explicit colour limit, else the general limit (SPEC §3.6). */
    public int effectiveMaxDpiColor() {
        return maxDpiColor != 0 ? maxDpiColor : maxDpi;
    }

    public int effectiveMaxDpiGray() {
        return maxDpiGray != 0 ? maxDpiGray : maxDpi;
    }

    public float imageQualityFloat() {
        return imageQuality / 100f;
    }

    // Copy helpers used internally for presets, target search and testing.
    public HyperOptions withImageQuality(int v) {
        return copy(v, maxDpi, maxDpiColor, maxDpiGray, maxDpiMono, thresholdDpi, forceDownsample, lossless,
                grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed, reduceColor, clipImages, preferJpx,
                removeAlternates, flattenIcc, mrc, mrcBackgroundDpi, mrcBackgroundQuality, mrcForegroundQuality,
                mrcDetectPhotos, jbig2Symbols, rasterizePages, rasterizeDpi, rasterizeQuality, rasterizeText,
                subsetFonts, removeStandardFonts, unembedAliasedFonts, mergeFonts, annotations, removeAnnots,
                removeBookmarks, removeActions, removeNamedDests, removeAttachments, removeSignatureAppearances,
                flattenForms, flattenLinks, removeSignatures, removeStructTree, removeThreads, removeThumbnails,
                removeAppData, removeSpiderInfo, removeOutputIntents, removeMetadata, removePrintSettings,
                removeSearchIndex, preserveConformance, contentPrecision, linearize, minVersion, brotli);
    }

    public HyperOptions withMaxDpi(int v) {
        return copy(imageQuality, v, maxDpiColor, maxDpiGray, maxDpiMono, thresholdDpi, forceDownsample, lossless,
                grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed, reduceColor, clipImages, preferJpx,
                removeAlternates, flattenIcc, mrc, mrcBackgroundDpi, mrcBackgroundQuality, mrcForegroundQuality,
                mrcDetectPhotos, jbig2Symbols, rasterizePages, rasterizeDpi, rasterizeQuality, rasterizeText,
                subsetFonts, removeStandardFonts, unembedAliasedFonts, mergeFonts, annotations, removeAnnots,
                removeBookmarks, removeActions, removeNamedDests, removeAttachments, removeSignatureAppearances,
                flattenForms, flattenLinks, removeSignatures, removeStructTree, removeThreads, removeThumbnails,
                removeAppData, removeSpiderInfo, removeOutputIntents, removeMetadata, removePrintSettings,
                removeSearchIndex, preserveConformance, contentPrecision, linearize, minVersion, brotli);
    }

    public HyperOptions withMaxDpiColor(int v) {
        return copy(imageQuality, maxDpi, v, maxDpiGray, maxDpiMono, thresholdDpi, forceDownsample, lossless,
                grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed, reduceColor, clipImages, preferJpx,
                removeAlternates, flattenIcc, mrc, mrcBackgroundDpi, mrcBackgroundQuality, mrcForegroundQuality,
                mrcDetectPhotos, jbig2Symbols, rasterizePages, rasterizeDpi, rasterizeQuality, rasterizeText,
                subsetFonts, removeStandardFonts, unembedAliasedFonts, mergeFonts, annotations, removeAnnots,
                removeBookmarks, removeActions, removeNamedDests, removeAttachments, removeSignatureAppearances,
                flattenForms, flattenLinks, removeSignatures, removeStructTree, removeThreads, removeThumbnails,
                removeAppData, removeSpiderInfo, removeOutputIntents, removeMetadata, removePrintSettings,
                removeSearchIndex, preserveConformance, contentPrecision, linearize, minVersion, brotli);
    }

    public HyperOptions withMaxDpiGray(int v) {
        return copy(imageQuality, maxDpi, maxDpiColor, v, maxDpiMono, thresholdDpi, forceDownsample, lossless,
                grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed, reduceColor, clipImages, preferJpx,
                removeAlternates, flattenIcc, mrc, mrcBackgroundDpi, mrcBackgroundQuality, mrcForegroundQuality,
                mrcDetectPhotos, jbig2Symbols, rasterizePages, rasterizeDpi, rasterizeQuality, rasterizeText,
                subsetFonts, removeStandardFonts, unembedAliasedFonts, mergeFonts, annotations, removeAnnots,
                removeBookmarks, removeActions, removeNamedDests, removeAttachments, removeSignatureAppearances,
                flattenForms, flattenLinks, removeSignatures, removeStructTree, removeThreads, removeThumbnails,
                removeAppData, removeSpiderInfo, removeOutputIntents, removeMetadata, removePrintSettings,
                removeSearchIndex, preserveConformance, contentPrecision, linearize, minVersion, brotli);
    }

    public HyperOptions withForceDownsample(boolean v) {
        return copy(imageQuality, maxDpi, maxDpiColor, maxDpiGray, maxDpiMono, thresholdDpi, v, lossless, grayscale,
                colorTarget, jpegSubsampling, jpegProgressive, speed, reduceColor, clipImages, preferJpx,
                removeAlternates, flattenIcc, mrc, mrcBackgroundDpi, mrcBackgroundQuality, mrcForegroundQuality,
                mrcDetectPhotos, jbig2Symbols, rasterizePages, rasterizeDpi, rasterizeQuality, rasterizeText,
                subsetFonts, removeStandardFonts, unembedAliasedFonts, mergeFonts, annotations, removeAnnots,
                removeBookmarks, removeActions, removeNamedDests, removeAttachments, removeSignatureAppearances,
                flattenForms, flattenLinks, removeSignatures, removeStructTree, removeThreads, removeThumbnails,
                removeAppData, removeSpiderInfo, removeOutputIntents, removeMetadata, removePrintSettings,
                removeSearchIndex, preserveConformance, contentPrecision, linearize, minVersion, brotli);
    }

    public HyperOptions withLossless(boolean v) {
        return copy(imageQuality, maxDpi, maxDpiColor, maxDpiGray, maxDpiMono, thresholdDpi, forceDownsample, v,
                grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed, reduceColor, clipImages, preferJpx,
                removeAlternates, flattenIcc, mrc, mrcBackgroundDpi, mrcBackgroundQuality, mrcForegroundQuality,
                mrcDetectPhotos, jbig2Symbols, rasterizePages, rasterizeDpi, rasterizeQuality, rasterizeText,
                subsetFonts, removeStandardFonts, unembedAliasedFonts, mergeFonts, annotations, removeAnnots,
                removeBookmarks, removeActions, removeNamedDests, removeAttachments, removeSignatureAppearances,
                flattenForms, flattenLinks, removeSignatures, removeStructTree, removeThreads, removeThumbnails,
                removeAppData, removeSpiderInfo, removeOutputIntents, removeMetadata, removePrintSettings,
                removeSearchIndex, preserveConformance, contentPrecision, linearize, minVersion, brotli);
    }

    public HyperOptions withClipImages(boolean v) {
        return copy(imageQuality, maxDpi, maxDpiColor, maxDpiGray, maxDpiMono, thresholdDpi, forceDownsample,
                lossless, grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed, reduceColor, v, preferJpx,
                removeAlternates, flattenIcc, mrc, mrcBackgroundDpi, mrcBackgroundQuality, mrcForegroundQuality,
                mrcDetectPhotos, jbig2Symbols, rasterizePages, rasterizeDpi, rasterizeQuality, rasterizeText,
                subsetFonts, removeStandardFonts, unembedAliasedFonts, mergeFonts, annotations, removeAnnots,
                removeBookmarks, removeActions, removeNamedDests, removeAttachments, removeSignatureAppearances,
                flattenForms, flattenLinks, removeSignatures, removeStructTree, removeThreads, removeThumbnails,
                removeAppData, removeSpiderInfo, removeOutputIntents, removeMetadata, removePrintSettings,
                removeSearchIndex, preserveConformance, contentPrecision, linearize, minVersion, brotli);
    }

    public HyperOptions withFlattenIcc(boolean v) {
        return copy(imageQuality, maxDpi, maxDpiColor, maxDpiGray, maxDpiMono, thresholdDpi, forceDownsample,
                lossless, grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed, reduceColor, clipImages,
                preferJpx, removeAlternates, v, mrc, mrcBackgroundDpi, mrcBackgroundQuality, mrcForegroundQuality,
                mrcDetectPhotos, jbig2Symbols, rasterizePages, rasterizeDpi, rasterizeQuality, rasterizeText,
                subsetFonts, removeStandardFonts, unembedAliasedFonts, mergeFonts, annotations, removeAnnots,
                removeBookmarks, removeActions, removeNamedDests, removeAttachments, removeSignatureAppearances,
                flattenForms, flattenLinks, removeSignatures, removeStructTree, removeThreads, removeThumbnails,
                removeAppData, removeSpiderInfo, removeOutputIntents, removeMetadata, removePrintSettings,
                removeSearchIndex, preserveConformance, contentPrecision, linearize, minVersion, brotli);
    }

    public HyperOptions withPreferJpx(boolean v) {
        return copy(imageQuality, maxDpi, maxDpiColor, maxDpiGray, maxDpiMono, thresholdDpi, forceDownsample,
                lossless, grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed, reduceColor, clipImages,
                v, removeAlternates, flattenIcc, mrc, mrcBackgroundDpi, mrcBackgroundQuality, mrcForegroundQuality,
                mrcDetectPhotos, jbig2Symbols, rasterizePages, rasterizeDpi, rasterizeQuality, rasterizeText,
                subsetFonts, removeStandardFonts, unembedAliasedFonts, mergeFonts, annotations, removeAnnots,
                removeBookmarks, removeActions, removeNamedDests, removeAttachments, removeSignatureAppearances,
                flattenForms, flattenLinks, removeSignatures, removeStructTree, removeThreads, removeThumbnails,
                removeAppData, removeSpiderInfo, removeOutputIntents, removeMetadata, removePrintSettings,
                removeSearchIndex, preserveConformance, contentPrecision, linearize, minVersion, brotli);
    }

    public HyperOptions withReduceColor(boolean v) {
        return copy(imageQuality, maxDpi, maxDpiColor, maxDpiGray, maxDpiMono, thresholdDpi, forceDownsample,
                lossless, grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed, v, clipImages, preferJpx,
                removeAlternates, flattenIcc, mrc, mrcBackgroundDpi, mrcBackgroundQuality, mrcForegroundQuality,
                mrcDetectPhotos, jbig2Symbols, rasterizePages, rasterizeDpi, rasterizeQuality, rasterizeText,
                subsetFonts, removeStandardFonts, unembedAliasedFonts, mergeFonts, annotations, removeAnnots,
                removeBookmarks, removeActions, removeNamedDests, removeAttachments, removeSignatureAppearances,
                flattenForms, flattenLinks, removeSignatures, removeStructTree, removeThreads, removeThumbnails,
                removeAppData, removeSpiderInfo, removeOutputIntents, removeMetadata, removePrintSettings,
                removeSearchIndex, preserveConformance, contentPrecision, linearize, minVersion, brotli);
    }

    public HyperOptions withMaxDpiMono(int v) {
        return copy(imageQuality, maxDpi, maxDpiColor, maxDpiGray, v, thresholdDpi, forceDownsample, lossless,
                grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed, reduceColor, clipImages, preferJpx,
                removeAlternates, flattenIcc, mrc, mrcBackgroundDpi, mrcBackgroundQuality, mrcForegroundQuality,
                mrcDetectPhotos, jbig2Symbols, rasterizePages, rasterizeDpi, rasterizeQuality, rasterizeText,
                subsetFonts, removeStandardFonts, unembedAliasedFonts, mergeFonts, annotations, removeAnnots,
                removeBookmarks, removeActions, removeNamedDests, removeAttachments, removeSignatureAppearances,
                flattenForms, flattenLinks, removeSignatures, removeStructTree, removeThreads, removeThumbnails,
                removeAppData, removeSpiderInfo, removeOutputIntents, removeMetadata, removePrintSettings,
                removeSearchIndex, preserveConformance, contentPrecision, linearize, minVersion, brotli);
    }

    public HyperOptions withRemoveAlternates(boolean v) {
        return copy(imageQuality, maxDpi, maxDpiColor, maxDpiGray, maxDpiMono, thresholdDpi, forceDownsample,
                lossless, grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed, reduceColor, clipImages,
                preferJpx, v, flattenIcc, mrc, mrcBackgroundDpi, mrcBackgroundQuality, mrcForegroundQuality,
                mrcDetectPhotos, jbig2Symbols, rasterizePages, rasterizeDpi, rasterizeQuality, rasterizeText,
                subsetFonts, removeStandardFonts, unembedAliasedFonts, mergeFonts, annotations, removeAnnots,
                removeBookmarks, removeActions, removeNamedDests, removeAttachments, removeSignatureAppearances,
                flattenForms, flattenLinks, removeSignatures, removeStructTree, removeThreads, removeThumbnails,
                removeAppData, removeSpiderInfo, removeOutputIntents, removeMetadata, removePrintSettings,
                removeSearchIndex, preserveConformance, contentPrecision, linearize, minVersion, brotli);
    }

    public HyperOptions withRemoveStandardFonts(boolean v) {
        return copy(imageQuality, maxDpi, maxDpiColor, maxDpiGray, maxDpiMono, thresholdDpi, forceDownsample,
                lossless, grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed, reduceColor, clipImages,
                preferJpx, removeAlternates, flattenIcc, mrc, mrcBackgroundDpi, mrcBackgroundQuality,
                mrcForegroundQuality, mrcDetectPhotos, jbig2Symbols, rasterizePages, rasterizeDpi, rasterizeQuality,
                rasterizeText, subsetFonts, v, unembedAliasedFonts, mergeFonts, annotations, removeAnnots,
                removeBookmarks, removeActions, removeNamedDests, removeAttachments, removeSignatureAppearances,
                flattenForms, flattenLinks, removeSignatures, removeStructTree, removeThreads, removeThumbnails,
                removeAppData, removeSpiderInfo, removeOutputIntents, removeMetadata, removePrintSettings,
                removeSearchIndex, preserveConformance, contentPrecision, linearize, minVersion, brotli);
    }

    public HyperOptions withUnembedAliasedFonts(boolean v) {
        return copy(imageQuality, maxDpi, maxDpiColor, maxDpiGray, maxDpiMono, thresholdDpi, forceDownsample,
                lossless, grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed, reduceColor, clipImages,
                preferJpx, removeAlternates, flattenIcc, mrc, mrcBackgroundDpi, mrcBackgroundQuality,
                mrcForegroundQuality, mrcDetectPhotos, jbig2Symbols, rasterizePages, rasterizeDpi, rasterizeQuality,
                rasterizeText, subsetFonts, removeStandardFonts, v, mergeFonts, annotations, removeAnnots,
                removeBookmarks, removeActions, removeNamedDests, removeAttachments, removeSignatureAppearances,
                flattenForms, flattenLinks, removeSignatures, removeStructTree, removeThreads, removeThumbnails,
                removeAppData, removeSpiderInfo, removeOutputIntents, removeMetadata, removePrintSettings,
                removeSearchIndex, preserveConformance, contentPrecision, linearize, minVersion, brotli);
    }

    public HyperOptions withRemoveThreads(boolean v) {
        return copy(imageQuality, maxDpi, maxDpiColor, maxDpiGray, maxDpiMono, thresholdDpi, forceDownsample,
                lossless, grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed, reduceColor, clipImages,
                preferJpx, removeAlternates, flattenIcc, mrc, mrcBackgroundDpi, mrcBackgroundQuality,
                mrcForegroundQuality, mrcDetectPhotos, jbig2Symbols, rasterizePages, rasterizeDpi, rasterizeQuality,
                rasterizeText, subsetFonts, removeStandardFonts, unembedAliasedFonts, mergeFonts, annotations,
                removeAnnots, removeBookmarks, removeActions, removeNamedDests, removeAttachments,
                removeSignatureAppearances, flattenForms, flattenLinks, removeSignatures, removeStructTree, v,
                removeThumbnails, removeAppData, removeSpiderInfo, removeOutputIntents, removeMetadata,
                removePrintSettings, removeSearchIndex, preserveConformance, contentPrecision, linearize,
                minVersion, brotli);
    }

    public HyperOptions withRemoveSpiderInfo(boolean v) {
        return copy(imageQuality, maxDpi, maxDpiColor, maxDpiGray, maxDpiMono, thresholdDpi, forceDownsample,
                lossless, grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed, reduceColor, clipImages,
                preferJpx, removeAlternates, flattenIcc, mrc, mrcBackgroundDpi, mrcBackgroundQuality,
                mrcForegroundQuality, mrcDetectPhotos, jbig2Symbols, rasterizePages, rasterizeDpi, rasterizeQuality,
                rasterizeText, subsetFonts, removeStandardFonts, unembedAliasedFonts, mergeFonts, annotations,
                removeAnnots, removeBookmarks, removeActions, removeNamedDests, removeAttachments,
                removeSignatureAppearances, flattenForms, flattenLinks, removeSignatures, removeStructTree,
                removeThreads, removeThumbnails, removeAppData, v, removeOutputIntents, removeMetadata,
                removePrintSettings, removeSearchIndex, preserveConformance, contentPrecision, linearize,
                minVersion, brotli);
    }

    public HyperOptions withContentPrecision(int v) {
        return copy(imageQuality, maxDpi, maxDpiColor, maxDpiGray, maxDpiMono, thresholdDpi, forceDownsample,
                lossless, grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed, reduceColor, clipImages,
                preferJpx, removeAlternates, flattenIcc, mrc, mrcBackgroundDpi, mrcBackgroundQuality,
                mrcForegroundQuality, mrcDetectPhotos, jbig2Symbols, rasterizePages, rasterizeDpi, rasterizeQuality,
                rasterizeText, subsetFonts, removeStandardFonts, unembedAliasedFonts, mergeFonts, annotations,
                removeAnnots, removeBookmarks, removeActions, removeNamedDests, removeAttachments,
                removeSignatureAppearances, flattenForms, flattenLinks, removeSignatures, removeStructTree,
                removeThreads, removeThumbnails, removeAppData, removeSpiderInfo, removeOutputIntents,
                removeMetadata, removePrintSettings, removeSearchIndex, preserveConformance, v, linearize,
                minVersion, brotli);
    }

    public HyperOptions withSubsetFonts(boolean v) {
        return copy(imageQuality, maxDpi, maxDpiColor, maxDpiGray, maxDpiMono, thresholdDpi, forceDownsample,
                lossless, grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed, reduceColor, clipImages, preferJpx,
                removeAlternates, flattenIcc, mrc, mrcBackgroundDpi, mrcBackgroundQuality, mrcForegroundQuality,
                mrcDetectPhotos, jbig2Symbols, rasterizePages, rasterizeDpi, rasterizeQuality, rasterizeText,
                v, removeStandardFonts, unembedAliasedFonts, mergeFonts, annotations, removeAnnots,
                removeBookmarks, removeActions, removeNamedDests, removeAttachments, removeSignatureAppearances,
                flattenForms, flattenLinks, removeSignatures, removeStructTree, removeThreads, removeThumbnails,
                removeAppData, removeSpiderInfo, removeOutputIntents, removeMetadata, removePrintSettings,
                removeSearchIndex, preserveConformance, contentPrecision, linearize, minVersion, brotli);
    }

    public HyperOptions withMergeFonts(boolean v) {
        return copy(imageQuality, maxDpi, maxDpiColor, maxDpiGray, maxDpiMono, thresholdDpi, forceDownsample,
                lossless, grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed, reduceColor, clipImages, preferJpx,
                removeAlternates, flattenIcc, mrc, mrcBackgroundDpi, mrcBackgroundQuality, mrcForegroundQuality,
                mrcDetectPhotos, jbig2Symbols, rasterizePages, rasterizeDpi, rasterizeQuality, rasterizeText,
                subsetFonts, removeStandardFonts, unembedAliasedFonts, v, annotations, removeAnnots,
                removeBookmarks, removeActions, removeNamedDests, removeAttachments, removeSignatureAppearances,
                flattenForms, flattenLinks, removeSignatures, removeStructTree, removeThreads, removeThumbnails,
                removeAppData, removeSpiderInfo, removeOutputIntents, removeMetadata, removePrintSettings,
                removeSearchIndex, preserveConformance, contentPrecision, linearize, minVersion, brotli);
    }

    public HyperOptions withRemoveThumbnails(boolean v) {
        return copy(imageQuality, maxDpi, maxDpiColor, maxDpiGray, maxDpiMono, thresholdDpi, forceDownsample,
                lossless, grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed, reduceColor, clipImages, preferJpx,
                removeAlternates, flattenIcc, mrc, mrcBackgroundDpi, mrcBackgroundQuality, mrcForegroundQuality,
                mrcDetectPhotos, jbig2Symbols, rasterizePages, rasterizeDpi, rasterizeQuality, rasterizeText,
                subsetFonts, removeStandardFonts, unembedAliasedFonts, mergeFonts, annotations, removeAnnots,
                removeBookmarks, removeActions, removeNamedDests, removeAttachments, removeSignatureAppearances,
                flattenForms, flattenLinks, removeSignatures, removeStructTree, removeThreads, v,
                removeAppData, removeSpiderInfo, removeOutputIntents, removeMetadata, removePrintSettings,
                removeSearchIndex, preserveConformance, contentPrecision, linearize, minVersion, brotli);
    }

    public HyperOptions withRemoveAppData(boolean v) {
        return copy(imageQuality, maxDpi, maxDpiColor, maxDpiGray, maxDpiMono, thresholdDpi, forceDownsample,
                lossless, grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed, reduceColor, clipImages, preferJpx,
                removeAlternates, flattenIcc, mrc, mrcBackgroundDpi, mrcBackgroundQuality, mrcForegroundQuality,
                mrcDetectPhotos, jbig2Symbols, rasterizePages, rasterizeDpi, rasterizeQuality, rasterizeText,
                subsetFonts, removeStandardFonts, unembedAliasedFonts, mergeFonts, annotations, removeAnnots,
                removeBookmarks, removeActions, removeNamedDests, removeAttachments, removeSignatureAppearances,
                flattenForms, flattenLinks, removeSignatures, removeStructTree, removeThreads, removeThumbnails,
                v, removeSpiderInfo, removeOutputIntents, removeMetadata, removePrintSettings,
                removeSearchIndex, preserveConformance, contentPrecision, linearize, minVersion, brotli);
    }

    private HyperOptions copy(int imageQuality, int maxDpi, int maxDpiColor, int maxDpiGray, int maxDpiMono,
            int thresholdDpi, boolean forceDownsample, boolean lossless, boolean grayscale,
            ColorTarget colorTarget, JpegSubsampling jpegSubsampling, boolean jpegProgressive, Speed speed,
            boolean reduceColor, boolean clipImages, boolean preferJpx, boolean removeAlternates,
            boolean flattenIcc, Mrc mrc, int mrcBackgroundDpi, int mrcBackgroundQuality, int mrcForegroundQuality,
            boolean mrcDetectPhotos, boolean jbig2Symbols, boolean rasterizePages, int rasterizeDpi,
            int rasterizeQuality, boolean rasterizeText, boolean subsetFonts, boolean removeStandardFonts,
            boolean unembedAliasedFonts, boolean mergeFonts, Annotations annotations, boolean removeAnnots,
            boolean removeBookmarks, boolean removeActions, boolean removeNamedDests, boolean removeAttachments,
            boolean removeSignatureAppearances, boolean flattenForms, boolean flattenLinks, boolean removeSignatures,
            boolean removeStructTree, boolean removeThreads, boolean removeThumbnails, boolean removeAppData,
            boolean removeSpiderInfo, boolean removeOutputIntents, boolean removeMetadata, boolean removePrintSettings,
            boolean removeSearchIndex, boolean preserveConformance, int contentPrecision, boolean linearize,
            MinVersion minVersion, boolean brotli) {
        return new HyperOptions(imageQuality, maxDpi, maxDpiColor, maxDpiGray, maxDpiMono, thresholdDpi,
                forceDownsample, lossless, grayscale, colorTarget, jpegSubsampling, jpegProgressive, speed,
                reduceColor, clipImages, preferJpx, removeAlternates, flattenIcc, mrc, mrcBackgroundDpi,
                mrcBackgroundQuality, mrcForegroundQuality, mrcDetectPhotos, jbig2Symbols, rasterizePages,
                rasterizeDpi, rasterizeQuality, rasterizeText, subsetFonts, removeStandardFonts,
                unembedAliasedFonts, mergeFonts, annotations, removeAnnots, removeBookmarks, removeActions,
                removeNamedDests, removeAttachments, removeSignatureAppearances, flattenForms, flattenLinks,
                removeSignatures, removeStructTree, removeThreads, removeThumbnails, removeAppData, removeSpiderInfo,
                removeOutputIntents, removeMetadata, removePrintSettings, removeSearchIndex, preserveConformance,
                contentPrecision, linearize, minVersion, brotli);
    }

    /** Parses {@code key=value} items (the {@code --set} payload), preserving order. */
    public static Map<String, String> parseSets(java.util.List<String> sets) {
        Map<String, String> map = new LinkedHashMap<>();
        for (String s : sets) {
            int eq = s.indexOf('=');
            if (eq > 0) {
                map.put(s.substring(0, eq).strip(), s.substring(eq + 1));
            }
        }
        return map;
    }

    /** The resolved 56-option set as JSON (for {@code --resolve-options}). */
    public String toJson() {
        StringBuilder b = new StringBuilder(1024);
        b.append('{');
        num(b, "imageQuality", imageQuality);
        num(b, "maxDpi", maxDpi);
        num(b, "maxDpiColor", maxDpiColor);
        num(b, "maxDpiGray", maxDpiGray);
        num(b, "maxDpiMono", maxDpiMono);
        num(b, "thresholdDpi", thresholdDpi);
        bool(b, "forceDownsample", forceDownsample);
        bool(b, "lossless", lossless);
        bool(b, "grayscale", grayscale);
        text(b, "colorTarget", colorTarget.name().toLowerCase(Locale.ROOT));
        text(b, "jpegSubsampling", switch (jpegSubsampling) {
            case AUTO -> "auto";
            case S444 -> "444";
            case S422 -> "422";
            case S420 -> "420";
        });
        bool(b, "jpegProgressive", jpegProgressive);
        text(b, "speed", speed.name().toLowerCase(Locale.ROOT));
        bool(b, "reduceColor", reduceColor);
        bool(b, "clipImages", clipImages);
        bool(b, "preferJpx", preferJpx);
        bool(b, "removeAlternates", removeAlternates);
        bool(b, "flattenIcc", flattenIcc);
        text(b, "mrc", mrc.name().toLowerCase(Locale.ROOT));
        num(b, "mrcBackgroundDpi", mrcBackgroundDpi);
        num(b, "mrcBackgroundQuality", mrcBackgroundQuality);
        num(b, "mrcForegroundQuality", mrcForegroundQuality);
        bool(b, "mrcDetectPhotos", mrcDetectPhotos);
        bool(b, "jbig2Symbols", jbig2Symbols);
        bool(b, "rasterizePages", rasterizePages);
        num(b, "rasterizeDpi", rasterizeDpi);
        num(b, "rasterizeQuality", rasterizeQuality);
        bool(b, "rasterizeText", rasterizeText);
        bool(b, "subsetFonts", subsetFonts);
        bool(b, "removeStandardFonts", removeStandardFonts);
        bool(b, "unembedAliasedFonts", unembedAliasedFonts);
        bool(b, "mergeFonts", mergeFonts);
        text(b, "annotations", annotations.name().toLowerCase(Locale.ROOT));
        bool(b, "removeAnnots", removeAnnots);
        bool(b, "removeBookmarks", removeBookmarks);
        bool(b, "removeActions", removeActions);
        bool(b, "removeNamedDests", removeNamedDests);
        bool(b, "removeAttachments", removeAttachments);
        bool(b, "removeSignatureAppearances", removeSignatureAppearances);
        bool(b, "flattenForms", flattenForms);
        bool(b, "flattenLinks", flattenLinks);
        bool(b, "removeSignatures", removeSignatures);
        bool(b, "removeStructTree", removeStructTree);
        bool(b, "removeThreads", removeThreads);
        bool(b, "removeThumbnails", removeThumbnails);
        bool(b, "removeAppData", removeAppData);
        bool(b, "removeSpiderInfo", removeSpiderInfo);
        bool(b, "removeOutputIntents", removeOutputIntents);
        bool(b, "removeMetadata", removeMetadata);
        bool(b, "removePrintSettings", removePrintSettings);
        bool(b, "removeSearchIndex", removeSearchIndex);
        bool(b, "preserveConformance", preserveConformance);
        num(b, "contentPrecision", contentPrecision);
        bool(b, "linearize", linearize);
        text(b, "minVersion", minVersion.label);
        bool(b, "brotli", brotli);
        b.append('}');
        return b.toString();
    }

    private static void sep(StringBuilder b) {
        if (b.length() > 1) {
            b.append(',');
        }
    }

    private static void num(StringBuilder b, String name, int value) {
        sep(b);
        b.append('"').append(name).append('"').append(':').append(value);
    }

    private static void bool(StringBuilder b, String name, boolean value) {
        sep(b);
        b.append('"').append(name).append('"').append(':').append(value);
    }

    private static void text(StringBuilder b, String name, String value) {
        sep(b);
        b.append('"').append(name).append('"').append(":\"").append(value).append('"');
    }
}
