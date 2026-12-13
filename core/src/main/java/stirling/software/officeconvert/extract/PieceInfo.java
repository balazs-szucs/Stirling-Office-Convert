package stirling.software.officeconvert.extract;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;

/**
 * What a PDF's {@code /PieceInfo} application data can honestly become in an office
 * document.
 *
 * <p>{@code /PieceInfo} (specified on the page dictionary, also seen on the catalog)
 * maps application names such as {@code Illustrator} to that application's private
 * dictionary for the page: a {@code LastModified} date, other named scalar entries,
 * and a {@code Private} entry holding whatever the application chose to store, in
 * whatever shape it chose. Only the named scalar entries have a faithful office
 * counterpart, DOCX custom properties, so those are collected here as
 * {@code PieceInfo.<App>.<Entry>} properties (plus {@code PieceInfo.<App>.Pages}
 * listing the converted pages the application appears on). A {@code Private} entry
 * is arbitrary application data: it is reported, never copied, because no office
 * format can carry it back to the application it came from.
 */
public final class PieceInfo {

    private static final COSName PIECE_INFO = COSName.getPDFName("PieceInfo");

    private static final COSName PRIVATE = COSName.getPDFName("Private");

    /** Bound on carried properties, so a hostile PieceInfo cannot bloat the output. */
    private static final int MAX_PROPERTIES = 128;

    private static final int MAX_VALUE_LENGTH = 1024;

    /**
     * @param properties scalar PieceInfo entries as custom properties, sorted by name
     * @param apps applications that carry any PieceInfo data, in first-seen order
     * @param appsWithPrivate applications whose PieceInfo holds a {@code Private} entry
     *        or another non-scalar value that no office format can carry
     * @param truncated whether the caps above dropped entries or shortened a value
     */
    public record Summary(Map<String, String> properties, List<String> apps,
            List<String> appsWithPrivate, boolean truncated) {

        public Summary {
            properties = properties == null ? Map.of() : Map.copyOf(properties);
            apps = apps == null ? List.of() : List.copyOf(apps);
            appsWithPrivate = appsWithPrivate == null ? List.of() : List.copyOf(appsWithPrivate);
        }
    }

    private PieceInfo() {}

    /** Reads the catalog and pages {@code first}..{@code last} (0-based, inclusive). */
    public static Summary of(PDDocument doc, int first, int last) {
        Map<String, Map<String, LinkedHashSet<String>>> scalars = new LinkedHashMap<>();
        Map<String, LinkedHashSet<Integer>> pages = new LinkedHashMap<>();
        Set<String> apps = new LinkedHashSet<>();
        Set<String> appsWithPrivate = new LinkedHashSet<>();
        boolean[] truncated = {false};

        COSDictionary catalog = doc.getDocumentCatalog() == null ? null
                : doc.getDocumentCatalog().getCOSObject();
        scan(catalog, -1, scalars, pages, apps, appsWithPrivate, truncated);
        int count = doc.getNumberOfPages();
        for (int i = Math.max(0, first); i <= Math.min(last, count - 1); i++) {
            PDPage page = doc.getPage(i);
            scan(page == null ? null : page.getCOSObject(), i + 1, scalars, pages, apps,
                    appsWithPrivate, truncated);
        }

        Map<String, String> properties = new TreeMap<>();
        for (Map.Entry<String, Map<String, LinkedHashSet<String>>> app : scalars.entrySet()) {
            for (Map.Entry<String, LinkedHashSet<String>> entry : app.getValue().entrySet()) {
                String name = "PieceInfo." + app.getKey() + "." + entry.getKey();
                put(properties, name, String.join(", ", entry.getValue()), truncated);
            }
        }
        for (Map.Entry<String, LinkedHashSet<Integer>> app : pages.entrySet()) {
            if (app.getValue().isEmpty()) {
                continue;
            }
            List<String> numbers = new ArrayList<>();
            for (int page : app.getValue()) {
                numbers.add(Integer.toString(page));
            }
            put(properties, "PieceInfo." + app.getKey() + ".Pages", String.join(", ", numbers),
                    truncated);
        }
        return new Summary(properties, new ArrayList<>(apps), new ArrayList<>(appsWithPrivate),
                truncated[0]);
    }

    private static void scan(COSDictionary holder, int page,
            Map<String, Map<String, LinkedHashSet<String>>> scalars,
            Map<String, LinkedHashSet<Integer>> pages, Set<String> apps,
            Set<String> appsWithPrivate, boolean[] truncated) {
        if (holder == null) {
            return;
        }
        COSDictionary pieceInfo = dict(holder.getItem(PIECE_INFO));
        if (pieceInfo == null) {
            return;
        }
        for (Map.Entry<COSName, COSBase> e : pieceInfo.entrySet()) {
            String app = clean(e.getKey() == null ? "" : e.getKey().getName());
            apps.add(app);
            if (page > 0) {
                pages.computeIfAbsent(app, k -> new LinkedHashSet<>()).add(page);
            }
            COSDictionary data = dict(e.getValue());
            if (data == null) {
                if (e.getValue() != null && resolve(e.getValue()) != null) {
                    appsWithPrivate.add(app);
                }
                continue;
            }
            for (Map.Entry<COSName, COSBase> entry : data.entrySet()) {
                String key = clean(entry.getKey() == null ? "" : entry.getKey().getName());
                if (PRIVATE.equals(entry.getKey())) {
                    appsWithPrivate.add(app);
                    continue;
                }
                String value = scalar(entry.getValue());
                if (value == null) {
                    appsWithPrivate.add(app);
                    continue;
                }
                scalars.computeIfAbsent(app, k -> new LinkedHashMap<>())
                        .computeIfAbsent(key, k -> new LinkedHashSet<>())
                        .add(value);
            }
        }
    }

    private static void put(Map<String, String> properties, String name, String value,
            boolean[] truncated) {
        if (properties.size() >= MAX_PROPERTIES && !properties.containsKey(name)) {
            truncated[0] = true;
            return;
        }
        if (value.length() > MAX_VALUE_LENGTH) {
            value = value.substring(0, MAX_VALUE_LENGTH);
            truncated[0] = true;
        }
        properties.put(name, value);
    }

    private static String scalar(COSBase value) {
        value = resolve(value);
        if (value instanceof COSString s) {
            return s.getString();
        }
        if (value instanceof COSName n) {
            return n.getName();
        }
        if (value instanceof COSBoolean b) {
            return Boolean.toString(b.getValue());
        }
        if (value instanceof COSNumber n) {
            return n.toString();
        }
        return null;
    }

    private static COSDictionary dict(COSBase value) {
        value = resolve(value);
        return value instanceof COSDictionary d ? d : null;
    }

    private static COSBase resolve(COSBase value) {
        while (value instanceof COSObject o) {
            value = o.getObject();
        }
        return value;
    }

    /** Property-name characters Word accepts; anything else becomes an underscore. */
    private static String clean(String name) {
        StringBuilder sb = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            sb.append(c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9'
                    || c == '.' || c == '_' || c == '-' ? c : '_');
        }
        return sb.isEmpty() ? "_" : sb.toString();
    }
}
