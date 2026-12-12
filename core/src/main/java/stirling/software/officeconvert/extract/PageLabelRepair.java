package stirling.software.officeconvert.extract;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;

/**
 * Rebuilds a malformed {@code /PageLabels} number tree that a viewer can read consistently.
 *
 * <p>A sound tree is left untouched. A tree is rebuilt when its keys are not strictly increasing
 * page indices inside the document (duplicated, out of order, negative, fractional, or past the
 * last page), when an entry is dangling or its value is not a dictionary, when the first entry
 * does not start at page zero, or when a label dictionary carries an unknown {@code /S} style, a
 * non-string {@code /P} prefix, or a {@code /St} that is not a positive integer. The rebuild keeps
 * the entry a reader would see for each page where one can be recovered (integral reals become
 * integers, a repeated key keeps its later entry, exact continuations of one prefix and style are
 * merged, and pages before the first entry get the decimal labels a viewer otherwise invents for
 * them); entries that cannot be recovered are dropped, and a tree with nothing left is removed so
 * the document falls back to physical page numbers.
 */
public final class PageLabelRepair {

    private static final int MAX_DEPTH = 64;

    private static final int MAX_ENTRIES = 1_000_000;

    private static final Set<String> STYLES = Set.of("D", "R", "r", "A", "a");

    private record Raw(COSBase key, COSBase value) {}

    private record Label(String style, COSString prefix, Long start) {

        long effectiveStart() {
            return start == null ? 1L : start;
        }
    }

    private PageLabelRepair() {}

    public static boolean run(PDDocument doc) {
        COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
        COSBase stored = catalog.getDictionaryObject(COSName.PAGE_LABELS);
        if (stored == null) {
            return false;
        }
        int pages = doc.getNumberOfPages();
        List<Raw> found = new ArrayList<>();
        boolean[] sound = {true};
        COSDictionary root = dict(stored);
        if (root == null) {
            sound[0] = false;
        } else {
            collect(root, 0, Collections.newSetFromMap(new IdentityHashMap<>()), found, sound);
        }
        if (sound[0] && wellFormed(found, pages)) {
            return false;
        }
        Map<Integer, Label> byPage = new HashMap<>();
        for (Raw entry : found) {
            Integer page = pageIndex(entry.key(), pages);
            COSDictionary value = dict(entry.value());
            if (page == null || value == null) {
                continue;
            }
            byPage.put(page, label(value));
        }
        List<Integer> ordered = new ArrayList<>(byPage.keySet());
        ordered.sort(null);
        COSArray nums = new COSArray();
        Integer previousPage = null;
        Label previous = null;
        boolean front = !ordered.isEmpty() && ordered.get(0) > 0;
        if (front) {
            emit(nums, 0, new Label("D", null, null));
            previousPage = 0;
            previous = new Label("D", null, null);
        }
        for (Integer page : ordered) {
            Label label = byPage.get(page);
            if (previousPage != null
                    && Objects.equals(previous.style(), label.style())
                    && samePrefix(previous.prefix(), label.prefix())
                    && label.effectiveStart() == previous.effectiveStart() + (page - previousPage)) {
                continue;
            }
            emit(nums, page, label);
            previousPage = page;
            previous = label;
        }
        if (nums.size() == 0) {
            catalog.removeItem(COSName.PAGE_LABELS);
        } else {
            COSDictionary labels = new COSDictionary();
            labels.setItem(COSName.NUMS, nums);
            catalog.setItem(COSName.PAGE_LABELS, labels);
        }
        return true;
    }

    private static boolean wellFormed(List<Raw> found, int pages) {
        long previous = -1;
        for (Raw entry : found) {
            Integer page = pageIndex(entry.key(), pages);
            COSDictionary value = dict(entry.value());
            if (page == null || page <= previous || value == null || !labelSound(value)) {
                return false;
            }
            previous = page;
        }
        return found.isEmpty() || pageIndex(found.get(0).key(), pages) == 0;
    }

    private static boolean labelSound(COSDictionary value) {
        COSBase style = value.getDictionaryObject(COSName.S);
        boolean styleOk = !value.containsKey(COSName.S)
                || style instanceof COSName name && STYLES.contains(name.getName());
        boolean prefixOk = !value.containsKey(COSName.P)
                || value.getDictionaryObject(COSName.P) instanceof COSString;
        boolean startOk = !value.containsKey(COSName.ST)
                || start(value.getDictionaryObject(COSName.ST)) != null;
        return styleOk && prefixOk && startOk;
    }

    private static Label label(COSDictionary value) {
        COSString prefix = value.getDictionaryObject(COSName.P) instanceof COSString s ? s : null;
        Long start = start(value.getDictionaryObject(COSName.ST));
        return new Label(style(value), prefix, start);
    }

    private static String style(COSDictionary value) {
        return value.getDictionaryObject(COSName.S) instanceof COSName name
                && STYLES.contains(name.getName()) ? name.getName() : null;
    }

    private static boolean samePrefix(COSString a, COSString b) {
        if (a == null || b == null) {
            return a == b;
        }
        return Objects.equals(a.getString(), b.getString());
    }

    private static void emit(COSArray nums, int page, Label label) {
        nums.add(COSInteger.get(page));
        COSDictionary dict = new COSDictionary();
        if (label.prefix() != null) {
            dict.setItem(COSName.P, label.prefix());
        }
        if (label.style() != null) {
            dict.setItem(COSName.S, COSName.getPDFName(label.style()));
        }
        if (label.start() != null) {
            dict.setItem(COSName.ST, COSInteger.get(label.start()));
        }
        nums.add(dict);
    }

    private static void collect(COSDictionary node, int depth, Set<COSDictionary> seen,
            List<Raw> found, boolean[] sound) {
        if (depth > MAX_DEPTH || !seen.add(node)) {
            sound[0] = false;
            return;
        }
        boolean any = false;
        COSArray nums = array(node.getDictionaryObject(COSName.NUMS));
        if (node.containsKey(COSName.NUMS)) {
            any = true;
            if (nums == null || nums.size() % 2 != 0) {
                sound[0] = false;
            }
            if (nums != null) {
                for (int i = 0; i + 1 < nums.size() && found.size() < MAX_ENTRIES; i += 2) {
                    found.add(new Raw(nums.getObject(i), nums.getObject(i + 1)));
                }
            }
        }
        COSArray kids = array(node.getDictionaryObject(COSName.KIDS));
        if (node.containsKey(COSName.KIDS)) {
            any = true;
            if (kids == null) {
                sound[0] = false;
            } else {
                for (int i = 0; i < kids.size(); i++) {
                    COSDictionary kid = dict(kids.getObject(i));
                    if (kid == null) {
                        sound[0] = false;
                    } else {
                        collect(kid, depth + 1, seen, found, sound);
                    }
                }
            }
        }
        if (!any) {
            sound[0] = false;
        }
    }

    private static Integer pageIndex(COSBase key, int pages) {
        Long value = integral(key);
        if (value == null || value < 0 || value >= pages) {
            return null;
        }
        return value.intValue();
    }

    private static Long start(COSBase stored) {
        Long value = integral(stored);
        return value == null || value < 1 ? null : value;
    }

    private static Long integral(COSBase stored) {
        if (stored instanceof COSObject o) {
            stored = o.getObject();
        }
        if (stored instanceof COSInteger integer) {
            return integer.longValue();
        }
        if (stored instanceof COSFloat real) {
            double value = real.floatValue();
            if (Double.isFinite(value) && value == Math.floor(value)
                    && value >= Long.MIN_VALUE && value <= Long.MAX_VALUE) {
                return (long) value;
            }
        }
        return null;
    }

    private static COSDictionary dict(COSBase b) {
        if (b instanceof COSObject o) {
            b = o.getObject();
        }
        return b instanceof COSDictionary d ? d : null;
    }

    private static COSArray array(COSBase b) {
        if (b instanceof COSObject o) {
            b = o.getObject();
        }
        return b instanceof COSArray a ? a : null;
    }
}
