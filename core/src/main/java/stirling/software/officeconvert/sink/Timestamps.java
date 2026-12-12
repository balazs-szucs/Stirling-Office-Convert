package stirling.software.officeconvert.sink;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

/** The creation and modification time written into document properties. */
public final class Timestamps {

    /** System property naming a fixed time in epoch seconds. The SOURCE_DATE_EPOCH environment variable is not read:
     * a server inheriting it from its build image would stamp every document with the build date. */
    public static final String PROPERTY = "stirling.officeconvert.sourceDateEpoch";

    private Timestamps() {}

    /** The fixed time when one is configured, otherwise the current time, to the second. */
    public static Instant now() {
        String fixed = System.getProperty(PROPERTY);
        if (fixed != null && !fixed.isBlank()) {
            try {
                return Instant.ofEpochSecond(Long.parseLong(fixed.strip()));
            } catch (NumberFormatException | DateTimeException e) {
                // A malformed value falls back to the clock, as reproducible-build tools do
            }
        }
        return Instant.now().truncatedTo(ChronoUnit.SECONDS);
    }

    /** A document-supplied date as W3CDTF, or null when it is not a recognisable date. A bare date is midnight
     * UTC; a date-time without an offset is read as UTC; an offset date-time keeps its instant. */
    public static String w3cdtf(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String v = value.strip();
        try {
            return LocalDate.parse(v).atStartOfDay(ZoneOffset.UTC).toInstant().truncatedTo(ChronoUnit.SECONDS)
                    .toString();
        } catch (DateTimeParseException ignored) {
        }
        try {
            return OffsetDateTime.parse(v).toInstant().truncatedTo(ChronoUnit.SECONDS).toString();
        } catch (DateTimeParseException ignored) {
        }
        try {
            return Instant.parse(v).truncatedTo(ChronoUnit.SECONDS).toString();
        } catch (DateTimeParseException ignored) {
        }
        try {
            return LocalDateTime.parse(v.replace(' ', 'T')).toInstant(ZoneOffset.UTC)
                    .truncatedTo(ChronoUnit.SECONDS).toString();
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }
}
