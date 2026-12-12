package stirling.software.officeconvert.model;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public record DocMeta(String title, String author, String subject, String keywords, String created, String modified,
        Map<String, String> custom) {

    public static final DocMeta EMPTY = new DocMeta(null, null, null, null, null, null, Map.of());

    public DocMeta {
        title = title == null ? "" : title;
        author = author == null ? "" : author;
        subject = subject == null ? "" : subject;
        keywords = keywords == null ? "" : keywords;
        created = created == null ? "" : created;
        modified = modified == null ? "" : modified;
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

    public DocMeta(String title, String author) {
        this(title, author, null, null, null, null, null);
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
