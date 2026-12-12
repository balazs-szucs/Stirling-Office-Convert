package stirling.software.officeconvert.optimize;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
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

    record Removal(Object[] path, Set<COSName> keys) {}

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
        // A dead page can be reached through several hops (holder -> indirect
        // action -> Next action -> page), so candidates are every object that
        // can reach an orphan, not only its direct referrers.
        Set<Integer> targets = new HashSet<>(orphans);
        boolean grew = true;
        while (grew) {
            grew = false;
            for (int id = 0; id < index.size(); id++) {
                if ((id & 4095) == 0) {
                    PdfFiles.stopIfInterrupted();
                }
                if (!targets.contains(id) && refersTo(index, id, targets)) {
                    targets.add(id);
                    grew = true;
                }
            }
        }
        Map<Integer, List<Removal>> all = new HashMap<>(removals);
        for (int id = 0; id < index.size(); id++) {
            if ((id & 4095) == 0) {
                PdfFiles.stopIfInterrupted();
            }
            if (orphans.contains(id) || !targets.contains(id)
                    || !(source.load(index.key(id)) instanceof COSDictionary d) || d instanceof COSStream) {
                continue;
            }
            Set<COSName> dead = new HashSet<>();
            if (deadTarget(deref(index, source, d.getItem(COSName.DEST)), index, orphans)) {
                dead.add(COSName.DEST);
            }
            Resolved action = resolveDict(index, source, id, new Object[] {COSName.A}, d.getItem(COSName.A));
            if (action != null && deadGoTo(index, source, action.dict, orphans)) {
                dead.add(COSName.A);
            } else if (action != null) {
                stripDeadNext(all, index, source, action, orphans, 0);
            }
            Resolved aa = resolveDict(index, source, id, new Object[] {AA}, d.getItem(AA));
            if (aa != null) {
                for (Map.Entry<COSName, COSBase> e : aa.dict.entrySet()) {
                    Resolved step = resolveDict(index, source, aa.holder, child(aa.path, e.getKey()), e.getValue());
                    if (step != null && deadGoTo(index, source, step.dict, orphans)) {
                        addRemoval(all, aa.holder, aa.path, e.getKey());
                    } else if (step != null) {
                        stripDeadNext(all, index, source, step, orphans, 0);
                    }
                }
            }
            if (id == root) {
                Resolved open = resolveDict(index, source, id, new Object[] {COSName.OPEN_ACTION},
                        d.getItem(COSName.OPEN_ACTION));
                if (open != null && deadGoTo(index, source, open.dict, orphans)) {
                    dead.add(COSName.OPEN_ACTION);
                } else if (open != null) {
                    stripDeadNext(all, index, source, open, orphans, 0);
                } else if (deadTarget(deref(index, source, d.getItem(COSName.OPEN_ACTION)), index, orphans)) {
                    dead.add(COSName.OPEN_ACTION);
                }
            }
            if (!dead.isEmpty()) {
                all.computeIfAbsent(id, k -> new ArrayList<>()).add(new Removal(new Object[0], dead));
            }
        }
        return all;
    }

    private static final COSName NEXT = COSName.getPDFName("Next");

    private static final COSName AA = COSName.getPDFName("AA");

    private record Resolved(int holder, Object[] path, COSDictionary dict) {}

    private static Object[] child(Object[] path, Object step) {
        Object[] p = java.util.Arrays.copyOf(path, path.length + 1);
        p[path.length] = step;
        return p;
    }

    private static COSBase deref(Index index, Source source, COSBase v) throws IOException {
        if (v instanceof COSObject o && o.getKey() != null) {
            int id = index.find(o.getKey());
            return id >= 0 ? source.load(index.key(id)) : null;
        }
        return v;
    }

    private static Resolved resolveDict(Index index, Source source, int holder, Object[] path, COSBase v)
            throws IOException {
        if (v instanceof COSObject o && o.getKey() != null) {
            int id = index.find(o.getKey());
            if (id < 0) {
                return null;
            }
            COSBase loaded = source.load(index.key(id));
            return loaded instanceof COSDictionary d && !(loaded instanceof COSStream)
                    ? new Resolved(id, new Object[0], d) : null;
        }
        return v instanceof COSDictionary d && !(v instanceof COSStream) ? new Resolved(holder, path, d) : null;
    }

    private static boolean deadGoTo(Index index, Source source, COSDictionary action, Set<Integer> orphans)
            throws IOException {
        return GO_TO.equals(action.getCOSName(COSName.S))
                && deadTarget(deref(index, source, action.getItem(COSName.D)), index, orphans);
    }

    private static void addRemoval(Map<Integer, List<Removal>> all, int holder, Object[] path, COSName key) {
        all.computeIfAbsent(holder, k -> new ArrayList<>()).add(new Removal(path, Set.of(key)));
    }

    private static void stripDeadNext(Map<Integer, List<Removal>> all, Index index, Source source,
            Resolved action, Set<Integer> orphans, int depth) throws IOException {
        if (depth > 32) {
            return;
        }
        COSBase next = action.dict.getItem(NEXT);
        if (next instanceof COSArray array) {
            for (int i = 0; i < array.size(); i++) {
                Resolved step = resolveDict(index, source, action.holder,
                        child(child(action.path, NEXT), i), array.get(i));
                if (step != null && deadGoTo(index, source, step.dict, orphans)) {
                    addRemoval(all, step.holder, step.path, COSName.D);
                } else if (step != null) {
                    stripDeadNext(all, index, source, step, orphans, depth + 1);
                }
            }
            return;
        }
        Resolved step = resolveDict(index, source, action.holder, child(action.path, NEXT), next);
        if (step != null && deadGoTo(index, source, step.dict, orphans)) {
            addRemoval(all, action.holder, action.path, NEXT);
        } else if (step != null) {
            stripDeadNext(all, index, source, step, orphans, depth + 1);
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
