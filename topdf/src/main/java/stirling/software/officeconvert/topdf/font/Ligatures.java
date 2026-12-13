package stirling.software.officeconvert.topdf.font;

import java.util.Locale;

/** The ligature classes a {@code w14:ligatures} setting can switch on, as a bit mask. */
public final class Ligatures {

    public static final int STANDARD = 1;

    public static final int CONTEXTUAL = 2;

    public static final int HISTORICAL = 4;

    public static final int DISCRETIONARY = 8;

    private Ligatures() {}

    /**
     * The mask for an MS-DOCX {@code ST_Ligatures} value ({@code standard},
     * {@code standardContextual}, {@code discretional}, {@code all}, ...), or -1 when the value
     * names nothing recognised. {@code none} is a real setting and parses to 0.
     */
    public static int parse(String value) {
        if (value == null) {
            return -1;
        }
        String v = value.trim();
        if (v.isEmpty()) {
            return -1;
        }
        if (v.equalsIgnoreCase("none")) {
            return 0;
        }
        if (v.equalsIgnoreCase("all")) {
            return STANDARD | CONTEXTUAL | HISTORICAL | DISCRETIONARY;
        }
        String low = v.toLowerCase(Locale.ROOT);
        int mask = 0;
        if (low.contains("standard")) {
            mask |= STANDARD;
        }
        if (low.contains("contextual")) {
            mask |= CONTEXTUAL;
        }
        if (low.contains("historical")) {
            mask |= HISTORICAL;
        }
        // the schema spells it "discretional"; other writers use "discretionary"
        if (low.contains("discret")) {
            mask |= DISCRETIONARY;
        }
        return mask == 0 ? -1 : mask;
    }
}
