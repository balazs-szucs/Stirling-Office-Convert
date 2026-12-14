package stirling.software.officeconvert.pdfa;

import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;

final class OptionalContent {

    private static final COSName AS = COSName.getPDFName("AS");

    private static final COSName CONFIGS = COSName.getPDFName("Configs");

    private static final COSName ORDER = COSName.getPDFName("Order");

    private static final COSName EVENT = COSName.getPDFName("Event");

    private static final COSName CATEGORY = COSName.getPDFName("Category");

    private static final COSName ON = COSName.getPDFName("ON");

    private static final COSName OFF = COSName.getPDFName("OFF");

    private static final COSName USAGE = COSName.getPDFName("Usage");

    private static final COSName VIEW = COSName.getPDFName("View");

    private static final COSName VIEW_STATE = COSName.getPDFName("ViewState");

    private OptionalContent() {}

    static void configure(PDDocument doc, PdfALevel level) throws InterruptedIOException {
        COSDictionary oc = ContentGraph.dict(doc.getDocumentCatalog().getCOSObject().getDictionaryObject(COSName.OCPROPERTIES));
        if (oc == null) {
            return;
        }
        COSArray groups = ContentGraph.array(oc.getDictionaryObject(COSName.OCGS));
        for (int i = 0; groups != null && i < groups.size(); i++) {
            COSDictionary group = ContentGraph.dict(groups.getObject(i));
            if (group != null && !(group.getDictionaryObject(COSName.NAME) instanceof COSString)) {
                group.setString(COSName.NAME, "Layer " + (i + 1));
            }
        }
        Set<String> names = new HashSet<>();
        COSDictionary d = ContentGraph.dict(oc.getDictionaryObject(COSName.D));
        if (d == null) {
            d = new COSDictionary();
            oc.setItem(COSName.D, d);
        }
        COSArray configs = ContentGraph.array(oc.getDictionaryObject(CONFIGS));
        groups = completeGroups(oc, groups, d, configs);
        config(d, groups, names, "Default", level);
        if (configs != null) {
            for (int i = 0; i < configs.size(); i++) {
                COSDictionary c = ContentGraph.dict(configs.getObject(i));
                if (c != null) {
                    config(c, groups, names, "Configuration " + (i + 1), level);
                }
            }
        }
    }

    // Groups the configurations refer to but /OCGs does not list are unregistered:
    // viewers key group state off that list alone, so the output would resurrect
    // layers the config turns off. Register every referenced group.
    private static COSArray completeGroups(COSDictionary oc, COSArray groups, COSDictionary d, COSArray configs)
            throws InterruptedIOException {
        List<COSDictionary> all = new ArrayList<>();
        all.add(d);
        if (configs != null) {
            for (int i = 0; i < configs.size(); i++) {
                COSDictionary c = ContentGraph.dict(configs.getObject(i));
                if (c != null) {
                    all.add(c);
                }
            }
        }
        List<COSDictionary> dicts = new ArrayList<>();
        List<COSBase> refs = new ArrayList<>();
        Set<COSBase> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Visits visits = new Visits();
        for (COSDictionary c : all) {
            collectList(c.getDictionaryObject(ON), dicts, refs, seen);
            collectList(c.getDictionaryObject(OFF), dicts, refs, seen);
            collectOrderRefs(c.getDictionaryObject(ORDER), dicts, refs, seen, visits,
                    Collections.newSetFromMap(new IdentityHashMap<>()), 0);
            COSArray auto = ContentGraph.array(c.getDictionaryObject(AS));
            if (auto != null) {
                for (int i = 0; i < auto.size(); i++) {
                    COSDictionary entry = ContentGraph.dict(auto.getObject(i));
                    if (entry != null) {
                        collectList(entry.getDictionaryObject(COSName.OCGS), dicts, refs, seen);
                    }
                }
            }
        }
        if (dicts.isEmpty()) {
            return groups;
        }
        if (groups == null) {
            groups = new COSArray();
            oc.setItem(COSName.OCGS, groups);
        }
        Set<COSBase> listed = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int i = 0; i < groups.size(); i++) {
            COSDictionary group = ContentGraph.dict(groups.getObject(i));
            if (group != null) {
                listed.add(group);
            }
        }
        for (int i = 0; i < dicts.size(); i++) {
            if (listed.add(dicts.get(i))) {
                groups.add(refs.get(i));
            }
        }
        return groups;
    }

    private static void collectList(COSBase value, List<COSDictionary> dicts, List<COSBase> refs, Set<COSBase> seen) {
        COSArray list = ContentGraph.array(value);
        if (list == null) {
            COSDictionary group = ContentGraph.dict(value);
            if (group != null && seen.add(group)) {
                dicts.add(group);
                refs.add(value);
            }
            return;
        }
        for (int i = 0; i < list.size(); i++) {
            COSDictionary group = ContentGraph.dict(list.getObject(i));
            if (group != null && seen.add(group)) {
                dicts.add(group);
                refs.add(list.get(i));
            }
        }
    }

    private static void collectOrderRefs(COSBase value, List<COSDictionary> dicts, List<COSBase> refs,
            Set<COSBase> seen, Visits visits, Set<COSBase> path, int depth) throws InterruptedIOException {
        COSArray array = ContentGraph.array(value);
        if (array == null) {
            COSDictionary group = ContentGraph.dict(value);
            if (group != null && seen.add(group)) {
                dicts.add(group);
                refs.add(value);
            }
            return;
        }
        if (depth > 64 || path.contains(array) || !visits.first(array)) {
            return;
        }
        path.add(array);
        for (int i = 0; i < array.size(); i++) {
            COSBase entry = array.getObject(i);
            if (entry instanceof COSArray) {
                collectOrderRefs(entry, dicts, refs, seen, visits, path, depth + 1);
            } else if (entry instanceof COSDictionary group && seen.add(group)) {
                dicts.add(group);
                refs.add(array.get(i));
            }
        }
        path.remove(array);
    }

    private static void config(COSDictionary c, COSArray groups, Set<String> names, String fallback,
            PdfALevel level) throws InterruptedIOException {
        if (level.part() < 4) {
            foldAsOff(c);
            c.removeItem(AS);
        }
        normalizeOnOff(c);
        String name = c.getDictionaryObject(COSName.NAME) instanceof COSString s ? s.getString().strip() : "";
        if (name.isEmpty() || !names.add(name)) {
            String n = fallback;
            for (int k = 2; !names.add(n); k++) {
                n = fallback + " " + k;
            }
            c.setString(COSName.NAME, n);
        }
        COSArray order = ContentGraph.array(c.getDictionaryObject(ORDER));
        if (order == null || groups == null) {
            return;
        }
        Set<COSBase> listed = Collections.newSetFromMap(new IdentityHashMap<>());
        boolean cyclic = collect(order, listed, new Visits(),
                Collections.newSetFromMap(new IdentityHashMap<>()), 0);
        if (cyclic) {
            // A cyclic /Order is not a tree other viewers can walk; rebuild it flat
            // from the registered groups.
            COSArray flat = new COSArray();
            for (int i = 0; i < groups.size(); i++) {
                if (groups.getObject(i) instanceof COSDictionary) {
                    flat.add(groups.get(i));
                }
            }
            c.setItem(ORDER, flat);
            return;
        }
        for (int i = 0; i < groups.size(); i++) {
            COSBase g = groups.getObject(i);
            if (g instanceof COSDictionary && !listed.contains(g)) {
                order.add(groups.get(i));
            }
        }
    }

    // /AS is dropped below PDF/A-4, so bake its View-state choices into the config
    // first: a group an AS entry turns off for viewing must stay off in /OFF (and
    // leave /ON), or dropping /AS resurrects it. An /AS /ON never clears /OFF.
    private static void foldAsOff(COSDictionary c) {
        COSArray auto = ContentGraph.array(c.getDictionaryObject(AS));
        if (auto == null) {
            return;
        }
        List<COSDictionary> dicts = new ArrayList<>();
        List<COSBase> refs = new ArrayList<>();
        Set<COSBase> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int i = 0; i < auto.size(); i++) {
            COSDictionary entry = ContentGraph.dict(auto.getObject(i));
            if (entry == null || !VIEW.equals(entry.getCOSName(EVENT))
                    || !OptionalContentRemoval.namesView(entry.getDictionaryObject(CATEGORY))) {
                continue;
            }
            COSArray groups = ContentGraph.array(entry.getDictionaryObject(COSName.OCGS));
            if (groups == null) {
                continue;
            }
            for (int g = 0; g < groups.size(); g++) {
                COSDictionary group = ContentGraph.dict(groups.getObject(g));
                COSDictionary usage = group == null ? null : ContentGraph.dict(group.getDictionaryObject(USAGE));
                COSDictionary view = usage == null ? null : ContentGraph.dict(usage.getDictionaryObject(VIEW));
                if (view != null && OFF.equals(view.getCOSName(VIEW_STATE)) && seen.add(group)) {
                    dicts.add(group);
                    refs.add(groups.get(g));
                }
            }
        }
        if (dicts.isEmpty()) {
            return;
        }
        removeListed(c, ON, seen);
        COSArray off = ContentGraph.array(c.getDictionaryObject(OFF));
        if (off == null) {
            off = new COSArray();
            c.setItem(OFF, off);
        }
        Set<COSBase> listed = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int i = 0; i < off.size(); i++) {
            COSDictionary group = ContentGraph.dict(off.getObject(i));
            if (group != null) {
                listed.add(group);
            }
        }
        for (int i = 0; i < dicts.size(); i++) {
            if (listed.add(dicts.get(i))) {
                off.add(refs.get(i));
            }
        }
    }

    // A group listed in both /ON and /OFF is ambiguous; every viewer that applies
    // /OFF last treats it as off, so drop it from /ON.
    private static void normalizeOnOff(COSDictionary c) {
        COSArray off = ContentGraph.array(c.getDictionaryObject(OFF));
        if (off == null) {
            return;
        }
        Set<COSBase> offGroups = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int i = 0; i < off.size(); i++) {
            COSDictionary group = ContentGraph.dict(off.getObject(i));
            if (group != null) {
                offGroups.add(group);
            }
        }
        if (!offGroups.isEmpty()) {
            removeListed(c, ON, offGroups);
        }
    }

    private static void removeListed(COSDictionary c, COSName key, Set<COSBase> dicts) {
        COSArray list = ContentGraph.array(c.getDictionaryObject(key));
        if (list == null) {
            return;
        }
        COSArray kept = new COSArray();
        for (int i = 0; i < list.size(); i++) {
            COSDictionary group = ContentGraph.dict(list.getObject(i));
            if (group == null || !dicts.contains(group)) {
                kept.add(list.get(i));
            }
        }
        c.setItem(key, kept);
    }

    private static boolean collect(COSArray order, Set<COSBase> listed, Visits visits, Set<COSBase> path, int depth)
            throws InterruptedIOException {
        if (path.contains(order)) {
            return true;
        }
        if (depth > 32 || !visits.first(order)) {
            return false;
        }
        path.add(order);
        boolean cyclic = false;
        for (int i = 0; i < order.size(); i++) {
            COSBase b = order.getObject(i);
            if (b instanceof COSArray a) {
                cyclic |= collect(a, listed, visits, path, depth + 1);
            } else if (b instanceof COSDictionary) {
                listed.add(b);
            }
        }
        path.remove(order);
        return cyclic;
    }
}
