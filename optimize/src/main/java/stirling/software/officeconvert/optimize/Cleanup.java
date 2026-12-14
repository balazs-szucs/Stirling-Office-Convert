package stirling.software.officeconvert.optimize;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;

import stirling.software.officeconvert.extract.BrotliBudget;
import stirling.software.officeconvert.extract.PdfFiles;

final class Cleanup {

    static final COSName PIECE_INFO = COSName.getPDFName("PieceInfo");

    private static final COSName BEADS = COSName.getPDFName("B");

    private static final COSName GO_TO = COSName.getPDFName("GoTo");

    private static final Set<COSName> DEFAULT_SPACES = Set.of(COSName.getPDFName("DefaultGray"),
            COSName.getPDFName("DefaultRGB"), COSName.getPDFName("DefaultCMYK"));

    record Removal(Object[] path, Set<COSName> keys, Set<Integer> indexes) {

        Removal(Object[] path, Set<COSName> keys) {
            this(path, keys, Set.of());
        }
    }

    private static final COSName JAVASCRIPT = COSName.getPDFName("JavaScript");

    record Sub(Roles.Loc loc, COSDictionary dict) {}

    private Cleanup() {}

    static Map<Integer, List<Removal>> unusedResources(Roles roles, Resolver resolver, Source source, Index index,
            Roles.Loc dr, BrotliBudget budget) throws IOException {
        Map<List<Integer>, Content.Usage> scanned = new HashMap<>();
        Map<Roles.Loc, Set<COSName>> used = new HashMap<>();
        Map<Roles.Loc, Content.Category> categories = new HashMap<>();
        Map<Roles.Loc, COSDictionary> subs = new HashMap<>();
        Set<Roles.Loc> unsafe = new HashSet<>();
        Set<Roles.Loc> known = new HashSet<>();
        int count = 0;
        for (Roles.Context c : roles.contexts) {
            if ((++count & 255) == 0) {
                PdfFiles.stopIfInterrupted();
            }
            List<Integer> streams = java.util.Arrays.stream(c.streams()).boxed().toList();
            Content.Usage usage = scanned.get(streams);
            if (usage == null) {
                usage = scan(source, index, c.streams(), budget);
                scanned.put(streams, usage);
            }
            Resolver.Found r = c.resources() == null ? null : resolver.find(c.resources());
            if (r == null || !(r.value() instanceof COSDictionary res)) {
                if (!usage.complete() || usage.any()) {
                    return Map.of();
                }
                continue;
            }
            known.add(r.loc());
            for (Content.Category category : Content.Category.values()) {
                Sub sub = sub(resolver, index, r.loc(), res, category.key);
                if (sub == null) {
                    continue;
                }
                subs.put(sub.loc, sub.dict);
                Content.Category previous = categories.putIfAbsent(sub.loc, category);
                if (previous != null && previous != category || !usage.complete()) {
                    unsafe.add(sub.loc);
                }
                used.computeIfAbsent(sub.loc, k -> new HashSet<>())
                        .addAll(usage.names().getOrDefault(category, Set.of()));
            }
        }
        List<Roles.Loc> outside = new ArrayList<>();
        if (dr != null) {
            outside.add(dr);
        }
        outside.addAll(roles.resourceDicts);
        for (Roles.Loc loc : outside) {
            Resolver.Found r = resolver.find(loc);
            if (r == null || !(r.value() instanceof COSDictionary res) || known.contains(r.loc()) && loc != dr) {
                continue;
            }
            for (Content.Category category : Content.Category.values()) {
                Sub sub = sub(resolver, index, r.loc(), res, category.key);
                if (sub != null) {
                    unsafe.add(sub.loc);
                }
            }
        }
        Map<Integer, List<Removal>> removals = new HashMap<>();
        for (Map.Entry<Roles.Loc, Set<COSName>> e : used.entrySet()) {
            Roles.Loc loc = e.getKey();
            if (unsafe.contains(loc)) {
                continue;
            }
            boolean colourSpaces = categories.get(loc) == Content.Category.COLOR_SPACE;
            Set<COSName> drop = new HashSet<>();
            for (COSName key : subs.get(loc).keySet()) {
                if (!e.getValue().contains(key) && !(colourSpaces && DEFAULT_SPACES.contains(key))) {
                    drop.add(key);
                }
            }
            if (!drop.isEmpty()) {
                removals.computeIfAbsent(loc.holder(), k -> new ArrayList<>()).add(new Removal(loc.path(), drop));
            }
        }
        return removals;
    }

    static Sub sub(Resolver resolver, Index index, Roles.Loc at, COSDictionary res, COSName key)
            throws IOException {
        COSBase v = res.getItem(key);
        if (v instanceof COSObject o && o.getKey() != null) {
            int id = index.id(o.getKey());
            return resolver.load(id) instanceof COSDictionary d && !(d instanceof COSStream)
                    ? new Sub(new Roles.Loc(id, new Object[0]), d) : null;
        }
        return v instanceof COSDictionary d && !(d instanceof COSStream) ? new Sub(at.child(key), d) : null;
    }

    static Map<Integer, List<Removal>> withoutBeads(Map<Integer, List<Removal>> removals, Roles roles) {
        if (roles.beaded.isEmpty()) {
            return removals;
        }
        Map<Integer, List<Removal>> all = new HashMap<>(removals);
        for (int page : roles.beaded) {
            all.computeIfAbsent(page, k -> new ArrayList<>()).add(new Removal(new Object[0], Set.of(BEADS)));
        }
        return all;
    }

    static Map<Integer, List<Removal>> withoutDeadDestinations(Map<Integer, List<Removal>> removals, Roles roles,
            Index index, Source source, int root) throws IOException {
        Set<Integer> inTree = pagesInTree(index, source, root);
        if (inTree.isEmpty()) {
            return removals;
        }
        Set<Integer> orphans = new HashSet<>(roles.pageObjects());
        orphans.removeAll(inTree);
        if (orphans.isEmpty()) {
            return removals;
        }
        Map<Integer, List<Removal>> all = new HashMap<>(removals);
        for (int id = 0; id < index.size(); id++) {
            if ((id & 4095) == 0) {
                PdfFiles.stopIfInterrupted();
            }
            if (orphans.contains(id) || !refersTo(index, id, orphans)
                    || !(source.load(index.key(id)) instanceof COSDictionary d) || d instanceof COSStream) {
                continue;
            }
            Set<COSName> dead = new HashSet<>();
            if (deadTarget(d.getItem(COSName.DEST), index, orphans)) {
                dead.add(COSName.DEST);
            }
            if (d.getDictionaryObject(COSName.A) instanceof COSDictionary action && !(d.getItem(COSName.A)
                    instanceof COSObject) && GO_TO.equals(action.getCOSName(COSName.S))
                    && deadTarget(action.getItem(COSName.D), index, orphans)) {
                dead.add(COSName.A);
            }
            if (id == root && deadTarget(d.getItem(COSName.OPEN_ACTION), index, orphans)) {
                dead.add(COSName.OPEN_ACTION);
            }
            if (!dead.isEmpty()) {
                all.computeIfAbsent(id, k -> new ArrayList<>()).add(new Removal(new Object[0], dead));
            }
        }
        return all;
    }

    /**
     * Drops AcroForm field entries whose whole subtree has widget annotations but none of them is an
     * annotation of a page in the page tree. Anything the reachability walk cannot prove is kept: a
     * form with XFA or document JavaScript, a page tree that cannot be followed exactly, a widget
     * named only through a page annotation's /Parent chain, a field subtree that also holds a
     * signature field or additional actions, a shared field or widget node, or a field/widget that
     * other objects reference beyond the places this walk accounts for. Fields with no widget at all
     * are kept too: an invisible value can still be read programmatically. The dropped count is
     * the number of /Fields or /Kids entries removed (a pruned subtree root counts once, with
     * its descendants).
     */
    record OrphanPrune(Map<Integer, List<Removal>> removals, int droppedFields) {}

    static OrphanPrune withoutOrphanAcroFormFields(Map<Integer, List<Removal>> removals,
            Collection<Integer> allPages, Index index, Source source, int root) throws IOException {
        try {
            Map<Integer, List<Removal>> all = new HashMap<>(removals);
            int dropped = new OrphanFields(index, source, root, allPages).run(all);
            return new OrphanPrune(all, dropped);
        } catch (OrphanFields.Bail bail) {
            return new OrphanPrune(removals, 0);
        }
    }

    private static final class OrphanFields {

        private static final class Bail extends RuntimeException {
            private static final long serialVersionUID = 1L;
        }

        private record Drop(int holder, Object[] path, int index) {}

        private static final class Info {
            final Set<Integer> widgets = new HashSet<>();

            final Set<Integer> fields = new HashSet<>();

            final Map<Integer, Integer> parentPointers = new HashMap<>();

            final List<Drop> pending = new ArrayList<>();

            boolean hasWidget;

            boolean pageBacked;

            boolean ambiguous;
        }

        private final Index index;

        private final Source source;

        private final int root;

        private final int[] refs;

        private final Map<Integer, Integer> annots = new HashMap<>();

        private final Map<Integer, Integer> annotsAnywhere = new HashMap<>();

        private final Collection<Integer> allPages;

        private final Set<Integer> parentFields = new HashSet<>();

        private final Set<Integer> seenFields = new HashSet<>();

        private final Set<Integer> seenWidgets = new HashSet<>();

        OrphanFields(Index index, Source source, int root, Collection<Integer> allPages) {
            this.index = index;
            this.source = source;
            this.root = root;
            this.allPages = allPages;
            refs = new int[index.size()];
            for (int i = 0; i < index.size(); i++) {
                for (int k = 0; k < index.holeCount(i); k++) {
                    if (index.holeRef(i, k) >= 0) {
                        refs[index.holeRef(i, k)]++;
                    }
                }
            }
        }

        int run(Map<Integer, List<Removal>> all) throws IOException {
            COSDictionary catalog = dict(root);
            if (catalog == null) {
                throw new Bail();
            }
            COSDictionary names = resolved(catalog.getItem(COSName.NAMES), -1);
            if (names != null && names.containsKey(JAVASCRIPT)) {
                throw new Bail();
            }
            int acroHolder;
            Object[] acroPath;
            COSDictionary acro;
            COSBase acroItem = catalog.getItem(COSName.ACRO_FORM);
            if (acroItem instanceof COSObject o && o.getKey() != null) {
                acroHolder = find(o);
                if (acroHolder < 0 || refs[acroHolder] != 1) {
                    throw new Bail();
                }
                acro = dict(acroHolder);
                if (acro == null) {
                    throw new Bail();
                }
                acroPath = new Object[0];
            } else if (acroItem instanceof COSDictionary d && !(acroItem instanceof COSStream)) {
                acroHolder = root;
                acroPath = new Object[] {COSName.ACRO_FORM};
                acro = d;
            } else {
                return 0;
            }
            if (acro.containsKey(COSName.XFA)) {
                throw new Bail();
            }
            int fieldsHolder;
            Object[] fieldsPath;
            COSArray fields;
            COSBase fieldsItem = acro.getItem(COSName.FIELDS);
            if (fieldsItem == null || fieldsItem instanceof org.apache.pdfbox.cos.COSNull) {
                return 0;
            } else if (fieldsItem instanceof COSObject o && o.getKey() != null) {
                fieldsHolder = find(o);
                fields = fieldsHolder < 0 || refs[fieldsHolder] != 1 ? null : array(fieldsHolder);
                if (fields == null) {
                    throw new Bail();
                }
                fieldsPath = new Object[0];
            } else if (fieldsItem instanceof COSArray a) {
                fieldsHolder = acroHolder;
                fieldsPath = append(acroPath, COSName.FIELDS);
                fields = a;
            } else {
                throw new Bail();
            }
            pageAnnots();
            Map<String, Drop> locations = new LinkedHashMap<>();
            Map<String, Set<Integer>> drops = new HashMap<>();
            for (int i = 0; i < fields.size(); i++) {
                if ((i & 255) == 0) {
                    PdfFiles.stopIfInterrupted();
                }
                Info info = entry(fields.get(i), 0, new ArrayDeque<>());
                if (pruneable(info)) {
                    addDrop(locations, drops, new Drop(fieldsHolder, fieldsPath, i));
                } else {
                    for (Drop drop : info.pending) {
                        addDrop(locations, drops, drop);
                    }
                }
            }
            int dropped = 0;
            for (Map.Entry<String, Set<Integer>> e : drops.entrySet()) {
                Drop at = locations.get(e.getKey());
                all.computeIfAbsent(at.holder(), k -> new ArrayList<>())
                        .add(new Removal(at.path(), Set.of(), Set.copyOf(e.getValue())));
                dropped += e.getValue().size();
            }
            return dropped;
        }

        private static void addDrop(Map<String, Drop> locations, Map<String, Set<Integer>> drops, Drop drop) {
            String key = drop.holder() + "|" + java.util.Arrays.toString(drop.path());
            locations.putIfAbsent(key, drop);
            drops.computeIfAbsent(key, k -> new HashSet<>()).add(drop.index());
        }

        private void pageAnnots() throws IOException {
            Set<Integer> pages = pagesInTreeStrict();
            if (pages == null || pages.isEmpty()) {
                throw new Bail();
            }
            for (int page : pages) {
                COSDictionary pageDict = dict(page);
                if (pageDict == null) {
                    throw new Bail();
                }
                COSBase item = pageDict.getItem(COSName.ANNOTS);
                if (item == null || item instanceof org.apache.pdfbox.cos.COSNull) {
                    continue;
                }
                COSArray annotsArray = item instanceof COSObject o && o.getKey() != null
                        ? array(find(o))
                        : item instanceof COSArray a ? a : null;
                if (annotsArray == null) {
                    throw new Bail();
                }
                for (COSBase entry : annotsArray) {
                    int ref = -1;
                    COSDictionary annot;
                    if (entry instanceof COSObject o && o.getKey() != null) {
                        ref = find(o);
                        annot = ref < 0 ? null : dict(ref);
                        if (annot == null) {
                            throw new Bail();
                        }
                        annots.merge(ref, 1, Integer::sum);
                    } else if (entry instanceof COSDictionary d && !(entry instanceof COSStream)) {
                        annot = d;
                    } else {
                        throw new Bail();
                    }
                    parentChain(annot);
                }
            }
            // Reference accounting also counts annotations on pages outside the tree (their widgets
            // are exactly the orphans this pass drops), so collect those occurrences separately.
            for (int page : allPages) {
                COSDictionary pageDict = dict(page);
                if (pageDict == null) {
                    continue;
                }
                COSBase item = pageDict.getItem(COSName.ANNOTS);
                if (item == null || item instanceof org.apache.pdfbox.cos.COSNull) {
                    continue;
                }
                COSArray annotsArray = item instanceof COSObject o && o.getKey() != null
                        ? array(find(o))
                        : item instanceof COSArray a ? a : null;
                if (annotsArray == null) {
                    throw new Bail();
                }
                for (COSBase entry : annotsArray) {
                    if (entry instanceof COSObject o && o.getKey() != null) {
                        int ref = find(o);
                        if (ref >= 0) {
                            annotsAnywhere.merge(ref, 1, Integer::sum);
                        }
                    }
                }
            }
        }

        private void parentChain(COSDictionary annot) throws IOException {
            COSDictionary cur = annot;
            Set<Integer> seen = new HashSet<>();
            COSBase p;
            while ((p = cur.getItem(COSName.PARENT)) != null && !(p instanceof org.apache.pdfbox.cos.COSNull)) {
                if (!(p instanceof COSObject o) || o.getKey() == null) {
                    throw new Bail();
                }
                int id = find(o);
                if (id < 0 || !seen.add(id)) {
                    if (id < 0) {
                        throw new Bail();
                    }
                    break;
                }
                parentFields.add(id);
                cur = dict(id);
                if (cur == null) {
                    throw new Bail();
                }
            }
        }

        private Set<Integer> pagesInTreeStrict() throws IOException {
            COSDictionary catalog = dict(root);
            COSBase topItem = catalog == null ? null : catalog.getItem(COSName.PAGES);
            if (!(topItem instanceof COSObject o) || o.getKey() == null) {
                return null;
            }
            int top = find(o);
            if (top < 0) {
                return null;
            }
            Set<Integer> pages = new HashSet<>();
            Set<Integer> seen = new HashSet<>();
            ArrayDeque<Integer> queue = new ArrayDeque<>();
            queue.add(top);
            Integer declared = null;
            COSDictionary topDict = dict(top);
            if (topDict != null && topDict.containsKey(COSName.COUNT)) {
                declared = topDict.getInt(COSName.COUNT, -1);
            }
            int scanned = 0;
            while (!queue.isEmpty()) {
                if ((++scanned & 255) == 0) {
                    PdfFiles.stopIfInterrupted();
                }
                int node = queue.poll();
                if (!seen.add(node)) {
                    return null;
                }
                COSDictionary d = dict(node);
                if (d == null) {
                    return null;
                }
                COSBase kidsItem = d.getItem(COSName.KIDS);
                boolean typedPage = COSName.PAGE.equals(d.getCOSName(COSName.TYPE));
                if (kidsItem == null || kidsItem instanceof org.apache.pdfbox.cos.COSNull) {
                    if (typedPage || !d.containsKey(COSName.KIDS)) {
                        pages.add(node);
                        continue;
                    }
                    return null;
                }
                if (typedPage) {
                    return null;
                }
                COSArray kids = kidsItem instanceof COSObject ko && ko.getKey() != null
                        ? array(find(ko))
                        : kidsItem instanceof COSArray a ? a : null;
                if (kids == null) {
                    return null;
                }
                for (COSBase kid : kids) {
                    if (!(kid instanceof COSObject ko) || ko.getKey() == null) {
                        return null;
                    }
                    int id = find(ko);
                    if (id < 0) {
                        return null;
                    }
                    queue.add(id);
                }
            }
            if (declared != null && declared != pages.size()) {
                return null;
            }
            return pages;
        }

        private Info entry(COSBase item, int depth, ArrayDeque<Integer> path) throws IOException {
            if (!(item instanceof COSObject o) || o.getKey() == null) {
                Info info = new Info();
                info.ambiguous = true;
                return info;
            }
            int id = find(o);
            if (id < 0) {
                Info info = new Info();
                info.ambiguous = true;
                return info;
            }
            COSDictionary d = dict(id);
            if (d == null) {
                Info info = new Info();
                info.ambiguous = true;
                return info;
            }
            boolean pureWidget = COSName.WIDGET.equals(d.getCOSName(COSName.SUBTYPE)) && !d.containsKey(COSName.T)
                    && !d.containsKey(COSName.FT) && !d.containsKey(COSName.KIDS);
            if (pureWidget) {
                if (!seenWidgets.add(id)) {
                    throw new Bail();
                }
                Info info = new Info();
                info.widgets.add(id);
                info.hasWidget = true;
                info.pageBacked = annots.containsKey(id) || parentFields.contains(id);
                if (d.containsKey(COSName.AA)) {
                    info.ambiguous = true;
                }
                return info;
            }
            return field(id, d, depth, path);
        }

        private Info field(int id, COSDictionary d, int depth, ArrayDeque<Integer> path) throws IOException {
            if (!seenFields.add(id)) {
                throw new Bail();
            }
            Info info = new Info();
            info.fields.add(id);
            if (depth > 64 || path.contains(id)) {
                info.ambiguous = true;
                return info;
            }
            if (COSName.SIG.equals(d.getCOSName(COSName.FT)) || d.containsKey(COSName.AA)) {
                info.ambiguous = true;
            }
            if (annots.containsKey(id) || parentFields.contains(id)) {
                info.pageBacked = true;
            }
            if (COSName.WIDGET.equals(d.getCOSName(COSName.SUBTYPE))) {
                info.hasWidget = true;
                info.widgets.add(id);
            }
            COSBase kidsItem = d.getItem(COSName.KIDS);
            if (kidsItem == null || kidsItem instanceof org.apache.pdfbox.cos.COSNull) {
                return info;
            }
            int kidsHolder;
            Object[] kidsPath;
            COSArray kids;
            if (kidsItem instanceof COSObject o && o.getKey() != null) {
                kidsHolder = find(o);
                if (kidsHolder < 0 || refs[kidsHolder] != 1) {
                    info.ambiguous = true;
                    return info;
                }
                kids = array(kidsHolder);
                if (kids == null) {
                    throw new Bail();
                }
                kidsPath = new Object[0];
            } else if (kidsItem instanceof COSArray a) {
                kidsHolder = id;
                kidsPath = new Object[] {COSName.KIDS};
                kids = a;
            } else {
                throw new Bail();
            }
            path.addLast(id);
            for (int i = 0; i < kids.size(); i++) {
                COSBase kidItem = kids.get(i);
                countParent(resolved(kidItem, -1), info);
                Info child = entry(kidItem, depth + 1, path);
                info.fields.addAll(child.fields);
                info.widgets.addAll(child.widgets);
                child.parentPointers.forEach((k, v) -> info.parentPointers.merge(k, v, Integer::sum));
                info.hasWidget |= child.hasWidget;
                info.pageBacked |= child.pageBacked;
                info.ambiguous |= child.ambiguous;
                if (pruneable(child)) {
                    info.pending.add(new Drop(kidsHolder, kidsPath, i));
                } else {
                    info.pending.addAll(child.pending);
                }
            }
            path.removeLast();
            return info;
        }

        private void countParent(COSDictionary kid, Info info) {
            if (kid == null) {
                return;
            }
            COSBase p = kid.getItem(COSName.PARENT);
            if (p instanceof COSObject o && o.getKey() != null) {
                int id = find(o);
                if (id >= 0) {
                    info.parentPointers.merge(id, 1, Integer::sum);
                }
            }
        }

        private boolean pruneable(Info info) {
            if (!info.hasWidget || info.pageBacked || info.ambiguous) {
                return false;
            }
            for (int widget : info.widgets) {
                if (refs[widget] != 1 + annotsAnywhere.getOrDefault(widget, 0)) {
                    return false;
                }
            }
            for (int field : info.fields) {
                int expected = 1 + info.parentPointers.getOrDefault(field, 0)
                        + annotsAnywhere.getOrDefault(field, 0);
                if (refs[field] != expected) {
                    return false;
                }
            }
            return true;
        }

        private COSDictionary dict(int id) throws IOException {
            if (id < 0 || id >= index.size()) {
                return null;
            }
            return source.load(index.key(id)) instanceof COSDictionary d && !(d instanceof COSStream) ? d : null;
        }

        private COSArray array(int id) throws IOException {
            if (id < 0 || id >= index.size()) {
                return null;
            }
            return source.load(index.key(id)) instanceof COSArray a ? a : null;
        }

        private COSDictionary resolved(COSBase b, int unused) throws IOException {
            if (b instanceof COSObject o && o.getKey() != null) {
                return dict(find(o));
            }
            return b instanceof COSDictionary d && !(b instanceof COSStream) ? d : null;
        }

        private int find(COSObject o) {
            return index.find(o.getKey());
        }

        private static Object[] append(Object[] path, COSName key) {
            Object[] next = java.util.Arrays.copyOf(path, path.length + 1);
            next[path.length] = key;
            return next;
        }
    }

    private static boolean refersTo(Index index, int id, Set<Integer> targets) {
        for (int k = 0; k < index.holeCount(id); k++) {
            if (targets.contains(index.holeRef(id, k))) {
                return true;
            }
        }
        return false;
    }

    private static boolean deadTarget(COSBase destination, Index index, Set<Integer> orphans) {
        return destination instanceof COSArray array && array.size() > 0
                && array.get(0) instanceof COSObject page && page.getKey() != null
                && orphans.contains(index.find(page.getKey()));
    }

    private static Set<Integer> pagesInTree(Index index, Source source, int root) throws IOException {
        Set<Integer> found = new HashSet<>();
        if (!(source.load(index.key(root)) instanceof COSDictionary catalog)
                || !(catalog.getItem(COSName.PAGES) instanceof COSObject top)
                || top.getKey() == null) {
            return found;
        }
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        Set<Integer> seen = new HashSet<>();
        queue.add(index.find(top.getKey()));
        while (!queue.isEmpty()) {
            int node = queue.poll();
            if (node < 0 || !seen.add(node) || !(source.load(index.key(node)) instanceof COSDictionary d)) {
                continue;
            }
            if (d.getDictionaryObject(COSName.KIDS) instanceof COSArray kids) {
                for (COSBase kid : kids) {
                    if (kid instanceof COSObject ref && ref.getKey() != null) {
                        queue.add(index.find(ref.getKey()));
                    }
                }
            } else {
                found.add(node);
            }
        }
        return found;
    }

    static void apply(COSBase holder, List<Removal> removals) {
        for (Removal r : removals) {
            COSBase v = holder;
            for (Object step : r.path()) {
                if (step instanceof COSName key && v instanceof COSDictionary d) {
                    v = d.getItem(key);
                } else if (step instanceof Integer i && v instanceof COSArray a && i < a.size()) {
                    v = a.get(i);
                } else {
                    v = null;
                }
            }
            if (v instanceof COSDictionary d) {
                for (COSName key : r.keys()) {
                    d.removeItem(key);
                }
            }
            if (v instanceof COSArray a && !r.indexes().isEmpty()) {
                List<Integer> drop = new ArrayList<>(r.indexes());
                drop.sort(java.util.Comparator.reverseOrder());
                for (int i : drop) {
                    if (i >= 0 && i < a.size()) {
                        a.remove(i);
                    }
                }
            }
        }
    }

    private static Content.Usage scan(Source source, Index index, int[] streams, BrotliBudget budget)
            throws IOException {
        byte[] data = content(source, index, streams, budget);
        return data == null ? Content.Usage.unknown() : Content.scan(data);
    }

    static byte[] content(Source source, Index index, int[] streams, BrotliBudget budget) throws IOException {
        if (streams.length == 1) {
            return decoded(source.load(index.key(streams[0])), budget);
        }
        Bytes joined = new Bytes(1 << 12);
        for (int stream : streams) {
            byte[] data = decoded(source.load(index.key(stream)), budget);
            if (data == null || joined.size() + (long) data.length + 1 > Recoder.MAX_DECODED_BYTES) {
                return null;
            }
            joined.write(data);
            joined.write('\n');
        }
        return joined.toByteArray();
    }

    private static byte[] decoded(COSBase s, BrotliBudget budget) {
        if (!(s instanceof COSStream stream)) {
            return null;
        }
        try {
            return Recoder.decoded(stream, budget);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
