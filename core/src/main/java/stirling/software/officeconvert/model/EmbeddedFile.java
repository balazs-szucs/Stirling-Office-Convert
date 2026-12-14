package stirling.software.officeconvert.model;

import java.util.Objects;

/** One file embedded in the PDF (EF stream), as extracted for the output sinks. {@code data} is the decoded stream
 * bytes (its real length, never the declared {@code /Params /Size}); {@code null} when the stream is missing or
 * unreadable, when {@code tooLarge} capped it, or when the bytes were {@code withheld} (carrying embedded files
 * is opt-in, and the total carried payload is capped). {@code size} is the decoded length when known even though
 * the bytes are withheld, or -1 when unknown. {@code relationship} is the filespec's {@code /AFRelationship}
 * without the slash, or {@code null} when the filespec declares none. */
public record EmbeddedFile(String name, String contentType, String relationship, byte[] data, boolean tooLarge,
        long size, boolean withheld) {

    /** Decoded bytes held per embedded file; a larger stream is listed but not carried into the output. */
    public static final int MAX_BYTES = 32 * 1024 * 1024;

    /** Total decoded bytes carried into one output across all embedded files; a file that would take the
     * carried total past this is listed but its bytes stay behind. */
    public static final long MAX_TOTAL_BYTES = 64L * 1024 * 1024;

    public EmbeddedFile(String name, String contentType, String relationship, byte[] data, boolean tooLarge) {
        this(name, contentType, relationship, data, tooLarge, data == null ? -1 : data.length, false);
    }

    public EmbeddedFile {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(contentType, "contentType");
    }

    /** Whether the payload bytes travel with the listing into the output. */
    public boolean carried() {
        return data != null;
    }

    public boolean missing() {
        return data == null && !tooLarge && !withheld;
    }

    /** One listing line: {@code name (type, size[, relationship])}, or the reason no bytes travel with it. */
    public String detail() {
        StringBuilder sb = new StringBuilder(name).append(" (").append(contentType).append(", ");
        if (data != null) {
            sb.append(data.length).append(data.length == 1 ? " byte" : " bytes");
        } else if (tooLarge) {
            sb.append("over 32 MB");
        } else if (withheld && size >= 0) {
            sb.append(size).append(size == 1 ? " byte" : " bytes").append(", not carried");
        } else {
            sb.append("no data");
        }
        if (relationship != null && !relationship.isBlank()) {
            sb.append(", ").append(relationship);
        }
        return sb.append(')').toString();
    }
}
