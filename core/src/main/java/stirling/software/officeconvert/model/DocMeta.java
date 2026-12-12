package stirling.software.officeconvert.model;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

public record DocMeta(String title, String author, String subject, String keywords, String created, String modified,
        Map<String, String> custom, String language, String identifier) {

    private static final Pattern LANGUAGE_TAG = Pattern.compile("[A-Za-z]{1,8}(-[A-Za-z0-9]{1,8})*");

    public static final DocMeta EMPTY = new DocMeta(null, null, null, null, null, null, Map.of(), null, null);

    public DocMeta {
        title = title == null ? "" : title;
        author = author == null ? "" : author;
        subject = subject == null ? "" : subject;
        keywords = keywords == null ? "" : keywords;
        created = validDate(created);
        modified = validDate(modified);
        language = validLanguage(language);
        identifier = identifier == null ? "" : identifier.strip();
        if (custom == null || custom.isEmpty()) {
            custom = Map.of();
        } else {
            Map<String, String> sorted = new TreeMap<>();
            custom.forEach((k, v) -> {
                if (k != null && !k.isBlank() && v != null && !v.isBlank()) {
                    sorted.put(k, v);
                }
            });
            custom = Collections.unmodifiableMap(sorted);
        }
    }

    public DocMeta(String title, String author, String subject, String keywords, String created, String modified,
            Map<String, String> custom) {
        this(title, author, subject, keywords, created, modified, custom, null, null);
    }

    public DocMeta(String title, String author) {
        this(title, author, null, null, null, null, null);
    }

    public DocMeta withLanguage(String value) {
        return new DocMeta(title, author, subject, keywords, created, modified, custom, value, identifier);
    }

    public DocMeta withIdentifier(String value) {
        return new DocMeta(title, author, subject, keywords, created, modified, custom, language, value);
    }

    private static String validDate(String value) {
        if (value == null) {
            return "";
        }
        String s = value.strip();
        if (s.isEmpty()) {
            return "";
        }
        try {
            return Instant.parse(s).toString();
        } catch (RuntimeException e) {
            // try the forms Instant.parse rejects
        }
        try {
            return OffsetDateTime.parse(s).toInstant().toString();
        } catch (RuntimeException e) {
            // try a zone-less date-time, taken as UTC
        }
        try {
            return LocalDateTime.parse(s).toInstant(ZoneOffset.UTC).toString();
        } catch (RuntimeException e) {
            // try a plain date
        }
        try {
            return LocalDate.parse(s).atStartOfDay(ZoneOffset.UTC).toInstant().toString();
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static String validLanguage(String value) {
        if (value == null) {
            return "";
        }
        String s = value.strip();
        return LANGUAGE_TAG.matcher(s).matches() ? s : "";
    }

    public java.util.List<String> keywordList() {
        if (keywords.isBlank()) {
            return List.of();
        }
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String part : keywords.split(",")) {
            String token = part.strip();
            if (!token.isEmpty() && out.size() < 50) {
                out.add(token);
            }
        }
        return out.isEmpty() ? List.of(keywords.strip()) : List.copyOf(out);
    }

    public boolean hasDates() {
        return !created.isBlank() || !modified.isBlank();
    }
}
