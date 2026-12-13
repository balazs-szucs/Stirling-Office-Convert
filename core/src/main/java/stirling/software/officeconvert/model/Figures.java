package stirling.software.officeconvert.model;

import java.util.Locale;

/** Digit figure variants, carried as the OpenType feature tag that selects them. */
public final class Figures {

    public static final int NONE = 0;

    public static final int OLDSTYLE = 1;

    public static final int PROPORTIONAL = 2;

    public static final int TABULAR = 3;

    public static final int LINING = 4;

    private Figures() {}

    /** The feature tag for a variant ("none" for the font's own default figures). */
    public static String tag(int figures) {
        return switch (figures) {
            case OLDSTYLE -> "onum";
            case PROPORTIONAL -> "pnum";
            case TABULAR -> "tnum";
            case LINING -> "lnum";
            default -> "none";
        };
    }

    /** The variant a feature tag selects, or {@link #NONE} for any other tag. */
    public static int ofTag(String tag) {
        if (tag == null) {
            return NONE;
        }
        return switch (tag.strip().toLowerCase(Locale.ROOT)) {
            case "onum" -> OLDSTYLE;
            case "pnum" -> PROPORTIONAL;
            case "tnum" -> TABULAR;
            case "lnum" -> LINING;
            default -> NONE;
        };
    }

    /** A variant code from a document, never outside {@link #NONE}..{@link #LINING}. */
    public static int checked(int figures) {
        return figures >= NONE && figures <= LINING ? figures : NONE;
    }
}
