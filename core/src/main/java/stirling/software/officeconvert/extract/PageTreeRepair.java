package stirling.software.officeconvert.extract;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSDocument;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSObjectKey;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;

public final class PageTreeRepair {

    private static final int NODE = 1024;

    private static final int MAX_DEPTH = 64;

    private static final int MAX_PAGES = 1_000_000;

    private record Slot(int at, COSDictionary node, COSBase[] above) {}

    private final List<COSDictionary> pages = new ArrayList<>();

    private final Set<COSDictionary> reached = identitySet();

    private final Set<COSDictionary> nodes = identitySet();

    private final Set<COSDictionary> path = identitySet();

    private final List<Slot> slots = new ArrayList<>();

    private boolean damaged;

    private int declared;

    private int walks;

    private PageTreeRepair() {}

    public static boolean run(PDDocument doc) {
        COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
        COSDictionary root = dict(catalog.getDictionaryObject(COSName.PAGES));
        List<COSDictionary> boxless = new ArrayList<>();
        List<COSDictionary> cropless = new ArrayList<>();
        if (root != null && sound(root, null, null, null, 0, identitySet(), new int[1], boxless, cropless)) {
            boxless.forEach(PageTreeRepair::defaultBox);
            cropless.forEach(PageTreeRepair::fixCrop);
            return false;
        }
        PageTreeRepair tree = new PageTreeRepair();
        tree.damaged = root == null;
        if (root != null) {
            tree.declared = Math.clamp(root.getInt(COSName.COUNT, 0), 0, MAX_PAGES);
            tree.collect(root, 0, new COSBase[PageNodes.INHERITED.size()]);
        }
        if (!tree.slots.isEmpty() || tree.pages.isEmpty() && tree.damaged) {
            tree.recover(scan(doc.getDocument()));
        }
        for (COSDictionary p : tree.pages) {
            p.setItem(COSName.TYPE, COSName.PAGE);
            if (!usableBox(p.getDictionaryObject(COSName.MEDIA_BOX))) {
                defaultBox(p);
            }
            if (p.getDictionaryObject(COSName.CROP_BOX) != null) {
                fixCrop(p);
            }
        }
        boolean reuse = root != null && !(root instanceof COSStream)
                && !COSName.PAGE.equals(root.getCOSName(COSName.TYPE)) && tree.pages.stream().noneMatch(p -> p == root);
        COSDictionary top = reuse ? root : new COSDictionary();
        top.clear();
        top.setItem(COSName.TYPE, COSName.PAGES);
        List<COSDictionary> level = tree.pages;
        while (level.size() > NODE) {
            List<COSDictionary> up = new ArrayList<>();
            for (int i = 0; i < level.size(); i += NODE) {
                COSDictionary node = new COSDictionary();
                node.setItem(COSName.TYPE, COSName.PAGES);
                link(node, level.subList(i, Math.min(level.size(), i + NODE)));
                up.add(node);
            }
            level = up;
        }
        link(top, level);
        catalog.setItem(COSName.PAGES, top);
        return true;
    }

    private static boolean sound(COSDictionary node, COSDictionary parent, COSBase box, COSBase crop,
            int depth, Set<COSDictionary> seen, int[] count, List<COSDictionary> boxless,
            List<COSDictionary> cropless) {
        if (depth > MAX_DEPTH || !seen.add(node) || !COSName.PAGES.equals(node.getCOSName(COSName.TYPE))
                || parent != null && dict(node.getDictionaryObject(COSName.PARENT)) != parent) {
            return false;
        }
        COSArray kids = array(node.getDictionaryObject(COSName.KIDS));
        if (kids == null) {
            return false;
        }
        COSBase own = node.getDictionaryObject(COSName.MEDIA_BOX);
        COSBase here = own != null ? own : box;
        COSBase ownCrop = node.getDictionaryObject(COSName.CROP_BOX);
        COSBase hereCrop = ownCrop != null ? ownCrop : crop;
        int before = count[0];
        for (int i = 0; i < kids.size(); i++) {
            COSDictionary kid = dict(kids.getObject(i));
            if (kid == null || kid instanceof COSStream) {
                return false;
            }
            if (COSName.PAGE.equals(kid.getCOSName(COSName.TYPE))) {
                if (!seen.add(kid) || dict(kid.getDictionaryObject(COSName.PARENT)) != node
                        || kid.getDictionaryObject(COSName.KIDS) != null) {
                    return false;
                }
                COSBase pageBox = kid.getDictionaryObject(COSName.MEDIA_BOX);
                COSBase effective = pageBox != null ? pageBox : here;
                if (effective != null && !usableBox(effective)) {
                    boxless.add(kid);
                }
                COSBase pageCrop = kid.getDictionaryObject(COSName.CROP_BOX);
                COSBase effectiveCrop = pageCrop != null ? pageCrop : hereCrop;
                if (effectiveCrop != null && !usableCrop(effectiveCrop, effective)) {
                    cropless.add(kid);
                }
                count[0]++;
            } else if (!sound(kid, node, here, hereCrop, depth + 1, seen, count, boxless, cropless)) {
                return false;
            }
        }
        return node.getInt(COSName.COUNT, -1) == count[0] - before;
    }

    private void collect(COSDictionary node, int depth, COSBase[] above) {
        if (depth > MAX_DEPTH || !path.add(node)) {
            damaged = true;
            return;
        }
        nodes.add(node);
        walks++;
        COSArray kids = array(node.getDictionaryObject(COSName.KIDS));
        if (kids == null) {
            damaged = true;
            path.remove(node);
            return;
        }
        COSBase[] here = above.clone();
        for (int k = 0; k < PageNodes.INHERITED.size(); k++) {
            COSBase value = usable(PageNodes.INHERITED.get(k), node.getDictionaryObject(PageNodes.INHERITED.get(k)));
            if (value != null) {
                here[k] = value;
            }
        }
        for (int i = 0; i < kids.size() && pages.size() < MAX_PAGES; i++) {
            COSDictionary kid = dict(kids.getObject(i));
            boolean usable = kid != null && !(kid instanceof COSStream);
            if (usable && PageNodes.intermediate(kid)) {
                if (path.contains(kid) || depth + 1 > MAX_DEPTH) {
                    damaged = true;
                    if (pages.size() < declared) {
                        slot(node, here);
                    }
                } else if (!nodes.contains(kid) || pages.size() < declared && walks < MAX_PAGES) {
                    collect(kid, depth + 1, here);
                } else {
                    damaged = true;
                }
            } else if (usable && PageNodes.leaf(kid) && !reached.contains(kid)) {
                inherit(kid, here);
                reached.add(kid);
                pages.add(kid);
            } else if (usable && PageNodes.leaf(kid)) {
                damaged = true;
                if (pages.size() < declared) {
                    COSDictionary again = repeated(kid);
                    inherit(again, here);
                    pages.add(again);
                }
            } else {
                damaged = true;
                slot(node, here);
            }
        }
        path.remove(node);
    }

    private void slot(COSDictionary node, COSBase[] here) {
        slots.add(new Slot(pages.size(), node, here));
        pages.add(placeholder(here));
    }

    private static COSDictionary repeated(COSDictionary page) {
        COSDictionary again = new COSDictionary(page);
        if (page.getDictionaryObject(COSName.ANNOTS) instanceof COSArray annots) {
            COSArray own = new COSArray();
            for (int i = 0; i < annots.size(); i++) {
                own.add(annots.get(i));
            }
            again.setItem(COSName.ANNOTS, own);
        }
        return again;
    }

    private void recover(List<COSDictionary> found) {
        List<COSDictionary> orphans = new ArrayList<>();
        for (COSDictionary page : found) {
            if (!reached.contains(page)) {
                orphans.add(page);
            }
        }
        if (pages.isEmpty()) {
            for (COSDictionary page : orphans) {
                inherit(page, new COSBase[PageNodes.INHERITED.size()]);
            }
            pages.addAll(orphans);
            return;
        }
        boolean[] used = new boolean[orphans.size()];
        for (int pass = 0; pass < 2; pass++) {
            for (Slot slot : slots) {
                if (reached.contains(pages.get(slot.at()))) {
                    continue;
                }
                for (int k = 0; k < orphans.size(); k++) {
                    COSDictionary parent = dict(orphans.get(k).getDictionaryObject(COSName.PARENT));
                    if (!used[k] && (pass == 0 ? parent == slot.node() : parent == null || !nodes.contains(parent))) {
                        used[k] = true;
                        inherit(orphans.get(k), slot.above());
                        reached.add(orphans.get(k));
                        pages.set(slot.at(), orphans.get(k));
                        break;
                    }
                }
            }
        }
        for (int k = 0; k < orphans.size(); k++) {
            COSDictionary parent = dict(orphans.get(k).getDictionaryObject(COSName.PARENT));
            if (!used[k] && parent != null && nodes.contains(parent)) {
                inherit(orphans.get(k), new COSBase[PageNodes.INHERITED.size()]);
                pages.add(orphans.get(k));
            }
        }
    }

    private static COSDictionary placeholder(COSBase[] above) {
        COSDictionary page = new COSDictionary();
        page.setItem(COSName.TYPE, COSName.PAGE);
        inherit(page, above);
        if (page.getDictionaryObject(COSName.RESOURCES) == null) {
            page.setItem(COSName.RESOURCES, new COSDictionary());
        }
        return page;
    }

    private static List<COSDictionary> scan(COSDocument document) {
        List<Map.Entry<COSObjectKey, Long>> entries = new ArrayList<>(document.getXrefTable().entrySet());
        entries.sort(Comparator.comparingLong((Map.Entry<COSObjectKey, Long> e) -> e.getValue() < 0 ? 1 : 0)
                .thenComparingLong(e -> e.getValue() < 0 ? e.getKey().getNumber() : e.getValue()));
        List<COSDictionary> found = new ArrayList<>();
        Set<COSDictionary> seen = identitySet();
        for (Map.Entry<COSObjectKey, Long> e : entries) {
            if (found.size() >= MAX_PAGES) {
                break;
            }
            COSBase value;
            try {
                value = document.getObjectFromPool(e.getKey()).getObject();
            } catch (RuntimeException unreadable) {
                continue;
            }
            if (value instanceof COSDictionary d && !(value instanceof COSStream)
                    && COSName.PAGE.equals(d.getCOSName(COSName.TYPE)) && !d.containsKey(COSName.KIDS)
                    && seen.add(d)) {
                found.add(d);
            }
        }
        return found;
    }

    private static void inherit(COSDictionary page, COSBase[] above) {
        for (int k = 0; k < PageNodes.INHERITED.size(); k++) {
            COSName key = PageNodes.INHERITED.get(k);
            if (usable(key, page.getDictionaryObject(key)) != null) {
                continue;
            }
            COSBase value = above[k];
            COSDictionary p = dict(page.getDictionaryObject(COSName.PARENT));
            Set<COSDictionary> visited = identitySet();
            for (int i = 0; value == null && p != null && i < MAX_DEPTH && visited.add(p); i++) {
                value = usable(key, p.getDictionaryObject(key));
                p = dict(p.getDictionaryObject(COSName.PARENT));
            }
            if (value != null) {
                page.setItem(key, value);
            }
        }
    }

    private static void defaultBox(COSDictionary page) {
        COSBase crop = page.getDictionaryObject(COSName.CROP_BOX);
        if (usableBox(crop)) {
            page.setItem(COSName.MEDIA_BOX, crop);
            return;
        }
        page.setItem(COSName.MEDIA_BOX, letter());
    }

    private static COSArray letter() {
        COSArray letter = new COSArray();
        letter.add(COSInteger.ZERO);
        letter.add(COSInteger.ZERO);
        letter.add(COSInteger.get(612));
        letter.add(COSInteger.get(792));
        return letter;
    }

    /**
     * A CropBox keeps the page visible only when it is a rectangle with positive area
     * against the MediaBox: PDFBox clips the crop to the media box, so a degenerate or
     * disjoint crop leaves a zero-size page instead of falling back to the media box.
     */
    private static boolean usableCrop(COSBase crop, COSBase media) {
        float[] c = boxValues(crop);
        if (c == null || c[2] == c[0] || c[3] == c[1]) {
            return false;
        }
        float[] m = boxValues(media);
        if (m == null) {
            m = new float[] {0, 0, 612, 792};
        }
        double width = Math.min(Math.max(c[0], c[2]), Math.max(m[0], m[2]))
                - Math.max(Math.min(c[0], c[2]), Math.min(m[0], m[2]));
        double height = Math.min(Math.max(c[1], c[3]), Math.max(m[1], m[3]))
                - Math.max(Math.min(c[1], c[3]), Math.min(m[1], m[3]));
        return width > 0 && height > 0;
    }

    private static void fixCrop(COSDictionary page) {
        COSBase media = mediaOf(page);
        COSBase own = page.getDictionaryObject(COSName.CROP_BOX);
        if (usableCrop(own, media)) {
            return;
        }
        page.removeItem(COSName.CROP_BOX);
        COSDictionary p = dict(page.getDictionaryObject(COSName.PARENT));
        Set<COSDictionary> visited = identitySet();
        for (int i = 0; p != null && i < MAX_DEPTH && visited.add(p); i++) {
            if (usableCrop(p.getDictionaryObject(COSName.CROP_BOX), media)) {
                return;
            }
            p = dict(p.getDictionaryObject(COSName.PARENT));
        }
        page.setItem(COSName.CROP_BOX, media != null ? media : letter());
    }

    private static COSBase mediaOf(COSDictionary page) {
        COSDictionary node = page;
        Set<COSDictionary> visited = identitySet();
        for (int i = 0; node != null && i < MAX_DEPTH && visited.add(node); i++) {
            COSBase media = node.getDictionaryObject(COSName.MEDIA_BOX);
            if (usableBox(media)) {
                return media;
            }
            node = dict(node.getDictionaryObject(COSName.PARENT));
        }
        return null;
    }

    private static COSBase usable(COSName key, COSBase value) {
        if (COSName.MEDIA_BOX.equals(key) || COSName.CROP_BOX.equals(key)) {
            return usableBox(value) ? value : null;
        }
        if (COSName.RESOURCES.equals(key)) {
            return value instanceof COSDictionary r && !(value instanceof COSStream) ? r : null;
        }
        return value instanceof COSNumber ? value : null;
    }

    private static boolean usableBox(COSBase value) {
        float[] v = boxValues(value);
        return v != null && v[2] != v[0] && v[3] != v[1];
    }

    private static float[] boxValues(COSBase value) {
        if (!(value instanceof COSArray a) || a.size() != 4) {
            return null;
        }
        float[] v = new float[4];
        for (int i = 0; i < 4; i++) {
            if (!(a.getObject(i) instanceof COSNumber n) || !Float.isFinite(n.floatValue())) {
                return null;
            }
            v[i] = n.floatValue();
        }
        return v;
    }

    private static void link(COSDictionary node, List<COSDictionary> kids) {
        COSArray array = new COSArray();
        int count = 0;
        for (COSDictionary k : kids) {
            array.add(k);
            k.setItem(COSName.PARENT, node);
            count += COSName.PAGES.equals(k.getCOSName(COSName.TYPE)) ? k.getInt(COSName.COUNT) : 1;
        }
        node.setItem(COSName.KIDS, array);
        node.setInt(COSName.COUNT, count);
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

    private static Set<COSDictionary> identitySet() {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }
}
