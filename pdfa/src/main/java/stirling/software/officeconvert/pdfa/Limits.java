package stirling.software.officeconvert.pdfa;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;

final class Limits {

    static final int MAX_KIDS = 8191;

    private static final int NODE = 1024;

    private final PdfALevel level;

    private final Report report;

    private Limits(PdfALevel level, Report report) {
        this.level = level;
        this.report = report;
    }

    static CosWalk.Visitor prepare(PDDocument doc, PdfALevel level, Report report) throws IOException {
        return prepare(doc, level, report, Snapshot.pageDicts(doc));
    }

    static CosWalk.Visitor prepare(PDDocument doc, PdfALevel level, Report report,
            List<COSDictionary> pageDicts) {
        Limits l = new Limits(level, report);
        if (level.part() == 1) {
            l.pageTree(doc, pageDicts);
        }
        return l::visit;
    }

    static final int MAX_NAME_BYTES = 127;

    private static final COSFloat MAX_REAL = real("340000000000000000000000000000000000000.0");

    private static final COSFloat MIN_REAL = real("-340000000000000000000000000000000000000.0");

    private static COSFloat real(String digits) {
        try {
            return new COSFloat(digits);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static int maxString(PdfALevel level) {
        return level.part() == 1 ? 65_535 : level.part() == 4 ? Integer.MAX_VALUE : 32_767;
    }

    static int maxArray(PdfALevel level) {
        return level.part() == 1 ? 8191 : Integer.MAX_VALUE;
    }

    static COSName name(COSName n) {
        return name(n, true);
    }

    static COSName name(COSName n, PdfALevel level) {
        return name(n, level.part() < 4);
    }

    private static COSName name(COSName n, boolean shorten) {
        if (!NameText.accepted(n.getBytes())) {
            return name(COSName.getPDFName(NameText.repair(n.getBytes())), shorten);
        }
        if (!shorten) {
            return n;
        }
        if (n.getName().length() <= MAX_NAME_BYTES / 3) {
            return n;
        }
        byte[] b = n.getName().getBytes(StandardCharsets.UTF_8);
        if (b.length <= MAX_NAME_BYTES) {
            return n;
        }
        String s = n.getName();
        int keep = s.length();
        while (s.substring(0, keep).getBytes(StandardCharsets.UTF_8).length > 100) {
            keep--;
        }
        if (keep > 0 && Character.isHighSurrogate(s.charAt(keep - 1))) {
            keep--;
        }
        return COSName.getPDFName(s.substring(0, keep) + "_" + Integer.toHexString(s.hashCode()));
    }

    static void names(PDDocument doc, PdfALevel level, Report report) throws IOException {
        boolean[] changed = {false};
        CosWalk.walk(doc, b -> {
            if (b instanceof COSDictionary d && longNames(d)) {
                for (Map.Entry<COSName, COSBase> e : new ArrayList<>(d.entrySet())) {
                    COSName k = name(e.getKey(), level);
                    COSBase v = e.getValue() instanceof COSName n ? name(n, level) : e.getValue();
                    if (k != e.getKey() || v != e.getValue()) {
                        d.removeItem(e.getKey());
                        d.setItem(k, v);
                        changed[0] = true;
                    }
                }
            } else if (b instanceof COSArray a) {
                for (int i = 0; i < a.size(); i++) {
                    if (a.get(i) instanceof COSName n && name(n, level) != n) {
                        a.set(i, name(n, level));
                        changed[0] = true;
                    }
                }
            }
        });
        if (changed[0]) {
            report.warn("Shortened names longer than " + MAX_NAME_BYTES + " bytes");
        }
    }

    private static boolean longNames(COSDictionary d) {
        for (Map.Entry<COSName, COSBase> e : d.entrySet()) {
            if (name(e.getKey()) != e.getKey() || e.getValue() instanceof COSName n && name(n) != n) {
                return true;
            }
        }
        return false;
    }

    static boolean numbersWithin(COSBase b, PdfALevel level, int depth) {
        boolean changed = false;
        if (depth > 32) {
            return false;
        }
        if (b instanceof COSArray a) {
            for (int i = 0; i < a.size(); i++) {
                COSBase v = a.get(i);
                COSBase f = number(v, level);
                if (f != v) {
                    a.set(i, f);
                    changed = true;
                } else {
                    changed |= numbersWithin(v, level, depth + 1);
                }
            }
        } else if (b instanceof COSDictionary d) {
            for (COSName k : new ArrayList<>(d.keySet())) {
                COSBase v = d.getItem(k);
                COSBase f = number(v, level);
                if (f != v) {
                    d.setItem(k, f);
                    changed = true;
                } else {
                    changed |= numbersWithin(v, level, depth + 1);
                }
            }
        }
        return changed;
    }

    static COSBase number(COSBase b, PdfALevel level) {
        if (level.part() == 4) {
            return b;
        }
        if (b instanceof COSFloat f) {
            double v = f.floatValue();
            double max = level.part() == 1 ? 32_767 : 3.4e38;
            if (Math.abs(v) > max && level.part() == 1) {
                return COSInteger.get(Math.clamp(Math.round(v), Integer.MIN_VALUE, Integer.MAX_VALUE));
            }
            if (Math.abs(v) > max) {
                return v < 0 ? MIN_REAL : MAX_REAL;
            }
            if (level.part() > 1 && v != 0 && Math.abs(v) < 1.2e-38) {
                return COSInteger.ZERO;
            }
        } else if (b instanceof COSInteger i && (i.longValue() > Integer.MAX_VALUE || i.longValue() < Integer.MIN_VALUE)) {
            return COSInteger.get(i.longValue() > 0 ? Integer.MAX_VALUE : Integer.MIN_VALUE);
        }
        return b;
    }

    private COSBase fix(COSBase b) {
        COSBase n = number(b, level);
        if (n != b) {
            report.warn("Clamped numbers beyond the range " + level.label() + " allows");
            return n;
        }
        int max = maxString(level);
        if (b instanceof COSString s && s.getBytes().length > max) {
            report.warn("Shortened a string longer than " + level.label() + " allows");
            return new COSString(java.util.Arrays.copyOf(s.getBytes(), max));
        }
        return b;
    }

    private void visit(COSBase b) throws IOException {
        if (level.part() == 1) {
            if (b instanceof COSDictionary d && LongArrays.fix(d)) {
                report.warn("Split arrays longer than PDF/A-1 allows");
            }
            List<String> unfixable = LongArrays.unfixable(b);
            if (!unfixable.isEmpty()) {
                throw new IOException("The PDF has " + unfixable.get(0) + ", more than PDF/A-1 allows, and it cannot "
                        + "be split; use PDF/A-2 or 3");
            }
        }
        if (b instanceof COSDictionary d) {
            List<Map.Entry<COSName, COSBase>> changes = null;
            for (Map.Entry<COSName, COSBase> e : d.entrySet()) {
                COSBase v = e.getValue();
                COSBase f = fix(v);
                if (f != v) {
                    if (changes == null) {
                        changes = new ArrayList<>();
                    }
                    changes.add(Map.entry(e.getKey(), f));
                }
            }
            if (changes != null) {
                for (Map.Entry<COSName, COSBase> c : changes) {
                    d.setItem(c.getKey(), c.getValue());
                }
            }
        } else if (b instanceof COSArray a) {
            for (int i = 0; i < a.size(); i++) {
                COSBase v = a.get(i);
                COSBase f = fix(v);
                if (f != v) {
                    a.set(i, f);
                }
            }
        }
    }

    private void pageTree(PDDocument doc, List<COSDictionary> pages) {
        COSDictionary root = ContentGraph.dict(doc.getDocumentCatalog().getCOSObject().getDictionaryObject(COSName.PAGES));
        if (root == null) {
            return;
        }
        boolean wide = false;
        List<COSDictionary> stack = new ArrayList<>();
        stack.add(root);
        while (!stack.isEmpty()) {
            COSDictionary n = stack.remove(stack.size() - 1);
            COSArray kids = ContentGraph.array(n.getDictionaryObject(COSName.KIDS));
            if (kids != null && kids.size() > MAX_KIDS) {
                wide = true;
            }
            if (kids != null) {
                for (int i = kids.size() - 1; i >= 0; i--) {
                    COSDictionary k = ContentGraph.dict(kids.getObject(i));
                    if (k != null && stack.size() < 1_000_000) {
                        stack.add(k);
                    }
                }
            }
        }
        if (!wide) {
            return;
        }
        for (COSDictionary p : pages) {
            inherit(p);
        }
        List<COSDictionary> level = pages;
        while (level.size() > NODE) {
            List<COSDictionary> up = new ArrayList<>();
            for (int i = 0; i < level.size(); i += NODE) {
                COSDictionary node = new COSDictionary();
                node.setItem(COSName.TYPE, COSName.PAGES);
                COSArray kids = new COSArray();
                int count = 0;
                for (COSDictionary k : level.subList(i, Math.min(level.size(), i + NODE))) {
                    kids.add(k);
                    k.setItem(COSName.PARENT, node);
                    count += COSName.PAGES.equals(k.getCOSName(COSName.TYPE)) ? k.getInt(COSName.COUNT) : 1;
                }
                node.setItem(COSName.KIDS, kids);
                node.setInt(COSName.COUNT, count);
                up.add(node);
            }
            level = up;
        }
        COSArray kids = new COSArray();
        int count = 0;
        for (COSDictionary k : level) {
            kids.add(k);
            k.setItem(COSName.PARENT, root);
            count += COSName.PAGES.equals(k.getCOSName(COSName.TYPE)) ? k.getInt(COSName.COUNT) : 1;
        }
        root.setItem(COSName.KIDS, kids);
        root.setInt(COSName.COUNT, count);
        report.warn("Split a page tree node with more than " + MAX_KIDS + " pages, which PDF/A-1 does not allow");
    }

    private static void inherit(COSDictionary page) {
        for (COSName key : new COSName[] {COSName.RESOURCES, COSName.MEDIA_BOX, COSName.CROP_BOX, COSName.ROTATE}) {
            if (page.getDictionaryObject(key) != null) {
                continue;
            }
            COSDictionary p = ContentGraph.dict(page.getDictionaryObject(COSName.PARENT));
            for (int i = 0; p != null && i < 64; i++) {
                COSBase v = p.getDictionaryObject(key);
                if (v != null) {
                    page.setItem(key, v);
                    break;
                }
                p = ContentGraph.dict(p.getDictionaryObject(COSName.PARENT));
            }
        }
    }
}
