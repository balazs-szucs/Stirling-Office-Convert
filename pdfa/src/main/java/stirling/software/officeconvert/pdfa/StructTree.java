package stirling.software.officeconvert.pdfa;

import java.io.InterruptedIOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNull;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;

import stirling.software.officeconvert.extract.PdfFiles;

// One index of the structure tree for a conversion, built by a single walk. The walk records, in the
// same pass, the data the tagging, structure-check, wide-grouping and slimming passes each need:
// elements by raw and role-resolved type, each element's parent, marked-content and object references,
// figures without alternative text, languages, and the elements reachable through a direct K entry
// (the set the wide-grouping and slimming passes visit). Tagging mode additionally records every
// dictionary its old walk visited, in visit order, and treats an element whose type Tagging will fix
// to NonStruct as that type, so the fixes can be applied from the index instead of a second walk.
//
// The index is a snapshot: it must be rebuilt after anything rewrites the tree (a type or role-map
// fix, moving a page into a form, renaming long names, or grouping wide K arrays). Role-resolved
// data can instead be recomputed from the recorded elements with refresh() after a role-map change.
final class StructTree {

    record Mcr(COSDictionary owner, int mcid, COSDictionary element) {}

    record Objr(COSDictionary object, COSDictionary element) {}

    private record Frame(COSBase base, COSDictionary parent, COSDictionary page, boolean structActive,
            boolean tagActive, boolean wideParent, int via) {}

    private static final COSName ROLE_MAP = COSName.getPDFName("RoleMap");

    private static final COSName MCR = COSName.getPDFName("MCR");

    private static final COSName OBJR = COSName.getPDFName("OBJR");

    private static final COSName STM = COSName.getPDFName("Stm");

    private static final COSName OBJ = COSName.getPDFName("Obj");

    private static final COSName ALT = COSName.getPDFName("Alt");

    private static final COSName ACTUAL_TEXT = COSName.getPDFName("ActualText");

    private static final COSName PARENT_TREE_NEXT_KEY = COSName.getPDFName("ParentTreeNextKey");

    private static final int MAX_ELEMENTS = 2_000_000;

    private static final AtomicLong INDEX_BUILDS = new AtomicLong();

    final List<Mcr> mcrs = new ArrayList<>();

    final List<Objr> objrs = new ArrayList<>();

    final List<COSDictionary> figuresWithoutAlt = new ArrayList<>();

    final Map<String, Integer> languages = new HashMap<>();

    final List<COSDictionary> elements = new ArrayList<>();

    final List<COSDictionary> directElements = new ArrayList<>();

    final List<COSDictionary> taggedDicts = new ArrayList<>();

    final Map<COSDictionary, COSDictionary> parents = new IdentityHashMap<>();

    final Map<String, List<COSDictionary>> byType = new LinkedHashMap<>();

    final Map<String, List<COSDictionary>> byResolvedType = new LinkedHashMap<>();

    final Set<String> types = new HashSet<>();

    private final List<String> elementTypes = new ArrayList<>();

    private final Map<String, String> resolvedCache = new HashMap<>();

    private final COSDictionary root;

    private COSDictionary roles;

    private StructTree(COSDictionary root) {
        this.root = root;
        this.roles = ContentGraph.dict(root.getDictionaryObject(ROLE_MAP));
    }

    static StructTree read(COSDictionary root) throws InterruptedIOException {
        return build(root, false);
    }

    static StructTree readForTagging(COSDictionary root) throws InterruptedIOException {
        return build(root, true);
    }

    private static StructTree build(COSDictionary root, boolean tagging) throws InterruptedIOException {
        INDEX_BUILDS.incrementAndGet();
        StructTree t = new StructTree(root);
        t.walk(tagging);
        return t;
    }

    static long indexBuilds() {
        return INDEX_BUILDS.get();
    }

    COSDictionary rootDictionary() {
        return root;
    }

    String type(COSDictionary element) {
        String t = element.getDictionaryObject(COSName.S) instanceof COSName n ? n.getName() : "";
        return resolve(t);
    }

    private String resolve(String raw) {
        return resolvedCache.computeIfAbsent(raw, t -> {
            String resolved = t;
            Set<String> seen = new HashSet<>();
            while (!Tagging.STANDARD.contains(resolved) && roles != null && seen.add(resolved)
                    && roles.getDictionaryObject(COSName.getPDFName(resolved)) instanceof COSName next) {
                resolved = next.getName();
            }
            return resolved;
        });
    }

    // Recompute the role-resolved views (and figures and languages) from the recorded elements, after
    // Tagging has pruned the role map or applied its type and language fixes. No tree walk is needed:
    // the element list and each element's raw type were recorded during the build walk.
    void refresh() {
        roles = ContentGraph.dict(root.getDictionaryObject(ROLE_MAP));
        resolvedCache.clear();
        byResolvedType.clear();
        figuresWithoutAlt.clear();
        languages.clear();
        for (int i = 0; i < elements.size(); i++) {
            COSDictionary element = elements.get(i);
            String resolved = resolve(elementTypes.get(i));
            byResolvedType.computeIfAbsent(resolved, k -> new ArrayList<>()).add(element);
            if ("Figure".equals(resolved) && !text(element, ALT) && !text(element, ACTUAL_TEXT)) {
                figuresWithoutAlt.add(element);
            }
            if (element.getDictionaryObject(COSName.LANG) instanceof COSString s && !s.getString().isBlank()) {
                languages.merge(s.getString().strip(), 1, Integer::sum);
            }
        }
    }

    private void walk(boolean tagging) throws InterruptedIOException {
        Set<COSBase> structSeen = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<COSBase> tagSeen = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<COSBase> wideSeen = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<Frame> stack = new ArrayDeque<>();
        stack.push(new Frame(root.getDictionaryObject(COSName.K), null, null, true, tagging, true, 0));
        long processed = 0;
        while (!stack.isEmpty() && structSeen.size() < MAX_ELEMENTS && tagSeen.size() < MAX_ELEMENTS
                && wideSeen.size() < 2_000_000) {
            Frame f = stack.pop();
            if ((processed++ & 0xFFF) == 0) {
                PdfFiles.stopIfInterrupted();
            }
            COSBase b = f.base();
            if (b == null) {
                continue;
            }
            if (b instanceof COSArray a) {
                boolean doStruct = f.structActive() && structSeen.add(a);
                boolean doTag = f.tagActive() && tagSeen.add(a);
                boolean doWide = f.wideParent() && f.via() == 0 && wideSeen.add(a);
                if (!doStruct && !doTag && !doWide) {
                    continue;
                }
                int via = f.via() == 0 ? 1 : 2;
                for (int i = a.size() - 1; i >= 0; i--) {
                    stack.push(new Frame(a.getObject(i), f.parent(), f.page(), doStruct, doTag,
                            f.wideParent(), via));
                }
                continue;
            }
            if (b instanceof COSNumber n) {
                if (f.structActive() && f.parent() != null && f.page() != null) {
                    mcrs.add(new Mcr(f.page(), n.intValue(), f.parent()));
                }
                continue;
            }
            COSDictionary d = ContentGraph.dict(b);
            if (d == null) {
                continue;
            }
            boolean doTag = f.tagActive() && tagSeen.add(d);
            boolean doStruct = f.structActive() && structSeen.add(d);
            if (doTag) {
                taggedDicts.add(d);
            }
            boolean mcr = MCR.equals(d.getCOSName(COSName.TYPE));
            boolean objr = !mcr && OBJR.equals(d.getCOSName(COSName.TYPE));
            COSBase s = d.getDictionaryObject(COSName.S);
            boolean fixable = tagging && COSName.STRUCT_ELEM.equals(d.getCOSName(COSName.TYPE))
                    && !(s instanceof COSName);
            if (doTag) {
                if (fixable) {
                    types.add("NonStruct");
                } else if (s instanceof COSName sn) {
                    types.add(sn.getName());
                }
            }
            boolean doWide = f.wideParent() && f.via() <= 1 && d.containsKey(COSName.S) && wideSeen.add(d);
            if (doWide) {
                directElements.add(d);
            }
            COSDictionary pg = ContentGraph.dict(d.getDictionaryObject(COSName.PG));
            COSDictionary here = pg != null ? pg : f.page();
            boolean structElem = false;
            if (mcr) {
                if (doStruct) {
                    COSDictionary owner = d.getDictionaryObject(STM) instanceof COSStream stream ? stream : here;
                    if (f.parent() != null && owner != null
                            && d.getDictionaryObject(COSName.MCID) instanceof COSNumber n) {
                        mcrs.add(new Mcr(owner, n.intValue(), f.parent()));
                    }
                }
            } else if (objr) {
                if (doStruct) {
                    COSDictionary obj = ContentGraph.dict(d.getDictionaryObject(OBJ));
                    if (f.parent() != null && obj != null) {
                        objrs.add(new Objr(obj, f.parent()));
                    }
                }
            } else if (s != null || fixable) {
                structElem = true;
                if (doStruct) {
                    String raw = fixable ? "NonStruct" : s instanceof COSName sn ? sn.getName() : "";
                    elements.add(d);
                    elementTypes.add(raw);
                    parents.put(d, f.parent() != null ? f.parent() : root);
                    byType.computeIfAbsent(raw, k -> new ArrayList<>()).add(d);
                    String resolved = resolve(raw);
                    byResolvedType.computeIfAbsent(resolved, k -> new ArrayList<>()).add(d);
                    if ("Figure".equals(resolved) && !text(d, ALT) && !text(d, ACTUAL_TEXT)) {
                        figuresWithoutAlt.add(d);
                    }
                    if (d.getDictionaryObject(COSName.LANG) instanceof COSString ls
                            && !ls.getString().isBlank()) {
                        languages.merge(ls.getString().strip(), 1, Integer::sum);
                    }
                }
            }
            COSBase k = d.getDictionaryObject(COSName.K);
            boolean pushStruct = doStruct && structElem;
            if (k != null && (pushStruct || doTag || doWide)) {
                stack.push(new Frame(k, pushStruct ? d : null, pushStruct ? here : null, pushStruct, doTag,
                        doWide, 0));
            }
        }
    }

    private static boolean text(COSDictionary d, COSName key) {
        return d.getDictionaryObject(key) instanceof COSString s && !s.getString().isBlank();
    }

    String rootLanguage() {
        COSBase k = root.getDictionaryObject(COSName.K);
        COSDictionary first = k instanceof COSArray a && a.size() == 1 ? ContentGraph.dict(a.getObject(0))
                : ContentGraph.dict(k);
        if (first != null && first.getDictionaryObject(COSName.LANG) instanceof COSString s && !s.getString().isBlank()) {
            return s.getString().strip();
        }
        return languages.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
    }

    Map<COSDictionary, Set<Integer>> mcidsByOwner() {
        Map<COSDictionary, Set<Integer>> out = new IdentityHashMap<>();
        for (Mcr m : mcrs) {
            out.computeIfAbsent(m.owner(), k -> new HashSet<>()).add(m.mcid());
        }
        return out;
    }

    boolean parentTreeMatches() throws InterruptedIOException {
        COSDictionary pt = ContentGraph.dict(root.getDictionaryObject(COSName.PARENT_TREE));
        if (pt == null) {
            return mcrs.isEmpty() && objrs.isEmpty();
        }
        Map<Integer, COSBase> tree = new HashMap<>();
        numbers(pt, tree, new Visits(), 0);
        for (Mcr m : mcrs) {
            if (!(m.owner().getDictionaryObject(COSName.STRUCT_PARENTS) instanceof COSNumber key)
                    || !(tree.get(key.intValue()) instanceof COSArray a) || m.mcid() < 0 || m.mcid() >= a.size()
                    || ContentGraph.dict(a.get(m.mcid())) != m.element()) {
                return false;
            }
        }
        for (Objr o : objrs) {
            if (!(o.object().getDictionaryObject(COSName.STRUCT_PARENT) instanceof COSNumber key)
                    || ContentGraph.dict(tree.get(key.intValue())) != o.element()) {
                return false;
            }
        }
        return true;
    }

    private static void numbers(COSDictionary node, Map<Integer, COSBase> out, Visits visits, int depth)
            throws InterruptedIOException {
        if (depth > 64 || !visits.first(node)) {
            return;
        }
        COSArray nums = ContentGraph.array(node.getDictionaryObject(COSName.NUMS));
        for (int i = 0; nums != null && i + 1 < nums.size(); i += 2) {
            if (nums.getObject(i) instanceof COSNumber n) {
                out.put(n.intValue(), nums.getObject(i + 1));
            }
        }
        COSArray kids = ContentGraph.array(node.getDictionaryObject(COSName.KIDS));
        for (int i = 0; kids != null && i < kids.size(); i++) {
            COSDictionary kid = ContentGraph.dict(kids.getObject(i));
            if (kid != null) {
                numbers(kid, out, visits, depth + 1);
            }
        }
    }

    void rebuildParentTree() {
        int next = 0;
        Set<COSDictionary> owners = Collections.newSetFromMap(new LinkedHashMap<>());
        for (Mcr m : mcrs) {
            owners.add(m.owner());
        }
        Set<COSDictionary> keyed = Collections.newSetFromMap(new LinkedHashMap<>());
        keyed.addAll(owners);
        for (Objr o : objrs) {
            keyed.add(o.object());
        }
        for (COSDictionary d : keyed) {
            COSName key = owners.contains(d) ? COSName.STRUCT_PARENTS : COSName.STRUCT_PARENT;
            if (d.getDictionaryObject(key) instanceof COSNumber n) {
                next = Math.max(next, n.intValue() + 1);
            }
        }
        Map<COSDictionary, Integer> keys = new LinkedHashMap<>();
        Set<Integer> used = new HashSet<>();
        for (COSDictionary d : keyed) {
            COSName key = owners.contains(d) ? COSName.STRUCT_PARENTS : COSName.STRUCT_PARENT;
            int k = d.getDictionaryObject(key) instanceof COSNumber n && used.add(n.intValue()) ? n.intValue() : next++;
            d.setInt(key, k);
            used.add(k);
            keys.put(d, k);
        }
        TreeMap<Integer, COSBase> values = new TreeMap<>();
        Map<COSDictionary, TreeMap<Integer, COSDictionary>> arrays = new IdentityHashMap<>();
        for (Mcr m : mcrs) {
            if (m.mcid() >= 0 && m.mcid() < 1_000_000) {
                arrays.computeIfAbsent(m.owner(), k -> new TreeMap<>()).putIfAbsent(m.mcid(), m.element());
            }
        }
        for (Map.Entry<COSDictionary, TreeMap<Integer, COSDictionary>> e : arrays.entrySet()) {
            COSArray a = new COSArray();
            for (int i = 0; i <= e.getValue().lastKey(); i++) {
                COSDictionary el = e.getValue().get(i);
                a.add(el == null ? COSNull.NULL : el);
            }
            values.put(keys.get(e.getKey()), a);
        }
        for (Objr o : objrs) {
            values.putIfAbsent(keys.get(o.object()), o.element());
        }
        COSArray nums = new COSArray();
        for (Map.Entry<Integer, COSBase> e : values.entrySet()) {
            nums.add(COSInteger.get(e.getKey()));
            nums.add(e.getValue());
        }
        COSDictionary tree = new COSDictionary();
        tree.setItem(COSName.NUMS, nums);
        root.setItem(COSName.PARENT_TREE, tree);
        root.setInt(PARENT_TREE_NEXT_KEY, next);
    }
}
