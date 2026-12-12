package stirling.software.officeconvert.topdf.io;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

// POI cannot draw a slide without its layout and master. As PowerPoint repairs a deck, a lost master or layout is
// replaced by an empty one, and a slide or layout that lost its link is linked to one that is left
final class SlideLinks {

    private static final String PACKAGE_RELS = "http://schemas.openxmlformats.org/package/2006/relationships";

    private static final String NS = "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\""
            + "http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\""
            + "http://schemas.openxmlformats.org/presentationml/2006/main\"";

    private static final String TREE = "<p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/>"
            + "<p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld>";

    static final String EMPTY_MASTER = "<p:sldMaster " + NS + ">" + TREE + "<p:clrMap bg1=\"lt1\" tx1=\"dk1\""
            + " bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\""
            + " accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/></p:sldMaster>";

    static final String EMPTY_LAYOUT = "<p:sldLayout " + NS + ">" + TREE
            + "<p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>";

    private final OfficeZip zip;

    private final Map<String, byte[]> out = new LinkedHashMap<>();

    private SlideLinks(OfficeZip zip) {
        this.zip = zip;
    }

    // Parts to read instead of the stored ones, by lower-case part name
    static Map<String, byte[]> repairs(OfficeZip zip) throws InterruptedIOException {
        SlideLinks links = new SlideLinks(zip);
        try {
            links.repair();
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            links.out.clear();
        }
        return links.out;
    }

    private void repair() throws IOException {
        String main = zip.mainPart();
        String type = String.valueOf(zip.contentType(main)).toLowerCase(Locale.ROOT);
        if (!type.contains("presentationml") && !type.startsWith("application/vnd.ms-powerpoint.")
                && !"/ppt/presentation.xml".equalsIgnoreCase(main)) {
            return;
        }
        Relationships presentation = presentationRels(main);
        List<String> masters = new ArrayList<>();
        String ns = null;
        for (Relationship r : presentation.ofType("slideMaster")) {
            if (!ActiveContent.mayFollow(r)) {
                continue;
            }
            if (!zip.exists(r.part()) && zip.contentType(r.part()) != null) {
                replace(r.part(), EMPTY_MASTER, "slide master");
            }
            if (present(r.part())) {
                masters.add(r.part());
                ns = r.type().substring(0, r.type().length() - "slideMaster".length());
            }
        }
        if (masters.isEmpty()) {
            return;
        }
        for (String part : zip.partNames()) {
            String t = zip.contentType(part);
            Relationships rels = t != null && t.toLowerCase(Locale.ROOT).endsWith(".slidelayout+xml")
                    ? readable(part) : null;
            if (rels != null && !linked(rels, "slideMaster")) {
                link(part, rels, ns + "slideMaster", masters.get(0), "slide master");
            }
        }
        String layout = null;
        for (Relationship r : presentation.ofType("slide")) {
            Relationships rels = ActiveContent.mayFollow(r) && zip.exists(r.part()) ? readable(r.part()) : null;
            if (rels == null || linked(rels, "slideLayout")) {
                continue;
            }
            Relationship lost = lostLayout(rels);
            if (lost != null) {
                replace(lost.part(), EMPTY_LAYOUT, "slide layout");
                link(lost.part(), Relationships.NONE, ns + "slideMaster", masters.get(0), null);
                continue;
            }
            layout = layout != null ? layout : layout(masters.get(0));
            if (layout != null) {
                link(r.part(), rels, ns + "slideLayout", layout, "slide layout");
            }
        }
    }

    private Relationships presentationRels(String main) throws IOException {
        Relationships rels = null;
        try {
            rels = zip.relationships(main);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            rels = null;
        }
        List<String> slides = numbered("/ppt/slides/slide", ".xml");
        List<String> masters = numbered("/ppt/slideMasters/slideMaster", ".xml");
        boolean hasSlides = rels != null && rels.ofType("slide").stream().anyMatch(ActiveContent::mayFollow);
        boolean hasMaster = rels != null && rels.ofType("slideMaster").stream().anyMatch(ActiveContent::mayFollow);
        if (rels != null && (slides.isEmpty() || hasSlides) && (masters.isEmpty() || hasMaster)) {
            return rels;
        }
        if (slides.isEmpty() && masters.isEmpty()) {
            return rels == null ? Relationships.NONE : rels;
        }
        List<Relationship> all = new ArrayList<>(rels == null ? List.<Relationship>of() : rels.all());
        Set<String> ids = new HashSet<>();
        Set<String> linked = new HashSet<>();
        String base = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";
        for (Relationship r : all) {
            ids.add(r.id());
            if (r.part() != null) {
                linked.add(r.part().toLowerCase(Locale.ROOT));
            }
            if (r.is("slideMaster")) {
                base = r.type().substring(0, r.type().length() - "slideMaster".length());
            }
        }
        String dir = main.substring(0, main.lastIndexOf('/') + 1);
        java.util.Deque<String> freeMasters = freeIds(relIdsOf(main, "sldMasterId"), ids);
        java.util.Deque<String> freeSlides = freeIds(relIdsOf(main, "sldId"), ids);
        List<String> synthMasters = masters.isEmpty() && !slides.isEmpty()
                ? List.of("/ppt/slideMasters/slideMaster1.xml") : masters;
        for (String master : synthMasters) {
            addSynth(all, ids, linked, master, base + "slideMaster", dir, freeMasters.poll());
        }
        for (String slide : slides) {
            addSynth(all, ids, linked, slide, base + "slide", dir, freeSlides.poll());
        }
        StringBuilder xml = relationships(all).append("</Relationships>");
        out.put(OfficeZip.relsPartFor(main).toLowerCase(Locale.ROOT), xml.toString().getBytes(StandardCharsets.UTF_8));
        zip.relationshipsRepaired(main);
        zip.note("The presentation relationships were lost or damaged; they were made again from the parts"
                + " in the package");
        return new Relationships(all);
    }

    private static java.util.Deque<String> freeIds(List<String> wanted, Set<String> taken) {
        java.util.Deque<String> free = new java.util.ArrayDeque<>();
        for (String id : wanted) {
            if (!taken.contains(id) && !free.contains(id)) {
                free.addLast(id);
            }
        }
        return free;
    }

    private List<String> relIdsOf(String main, String localName) {
        List<String> ids = new ArrayList<>();
        try {
            collectIds(zip.xml(main).getDocumentElement(), localName, ids);
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
        return ids;
    }

    private static void collectIds(org.w3c.dom.Element element, String localName, List<String> ids) {
        if (element == null) {
            return;
        }
        if (localName.equals(element.getLocalName())) {
            String id = element.getAttributeNS(
                    "http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id");
            if (id.isEmpty()) {
                id = element.getAttribute("r:id");
            }
            if (!id.isEmpty()) {
                ids.add(id);
            }
        }
        for (org.w3c.dom.Node n = element.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof org.w3c.dom.Element child) {
                collectIds(child, localName, ids);
            }
        }
    }

    private static void addSynth(List<Relationship> all, Set<String> ids, Set<String> linked, String part,
            String type, String dir, String preferredId) {
        if (linked.contains(part.toLowerCase(Locale.ROOT))) {
            return;
        }
        String id = preferredId != null && !ids.contains(preferredId) ? preferredId : "rIdSynth1";
        if (preferredId == null) {
            for (int n = 1; ids.contains(id); n++) {
                id = "rIdSynth" + (n + 1);
            }
        }
        ids.add(id);
        String target = part.regionMatches(true, 0, dir, 0, dir.length()) ? part.substring(dir.length())
                : part.substring(1);
        all.add(new Relationship(id, type, target, false, part));
        linked.add(part.toLowerCase(Locale.ROOT));
    }

    private List<String> numbered(String prefix, String suffix) {
        String pfx = prefix.toLowerCase(Locale.ROOT);
        String sfx = suffix.toLowerCase(Locale.ROOT);
        List<String> found = new ArrayList<>();
        for (String part : zip.partNames()) {
            String lower = part.toLowerCase(Locale.ROOT);
            if (lower.startsWith(pfx) && lower.endsWith(sfx)) {
                String middle = lower.substring(pfx.length(), lower.length() - sfx.length());
                if (!middle.isEmpty() && middle.chars().allMatch(Character::isDigit)) {
                    found.add(part);
                }
            }
        }
        found.sort((a, b) -> {
            int na = number(a, pfx, sfx);
            int nb = number(b, pfx, sfx);
            return na != nb ? Integer.compare(na, nb) : a.compareToIgnoreCase(b);
        });
        return found;
    }

    private static int number(String part, String prefix, String suffix) {
        String lower = part.toLowerCase(Locale.ROOT);
        try {
            return Integer.parseInt(lower.substring(prefix.length(), lower.length() - suffix.length()));
        } catch (NumberFormatException e) {
            return Integer.MAX_VALUE;
        }
    }

    private boolean present(String part) {
        return zip.exists(part) || out.containsKey(part.toLowerCase(Locale.ROOT));
    }

    // Null when the relationships part is damaged: the conversion then leaves it out with its source
    private Relationships readable(String part) throws InterruptedIOException {
        try {
            return zip.relationships(part);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException e) {
            return null;
        }
    }

    private boolean linked(Relationships rels, String typeName) {
        for (Relationship r : rels.ofType(typeName)) {
            if (ActiveContent.mayFollow(r) && present(r.part())) {
                return true;
            }
        }
        return false;
    }

    // A layout the slide names that is missing or damaged, when the package still says what type such a part has
    private Relationship lostLayout(Relationships rels) {
        for (Relationship r : rels.ofType("slideLayout")) {
            if (ActiveContent.mayFollow(r) && !zip.exists(r.part()) && zip.contentType(r.part()) != null) {
                return r;
            }
        }
        return null;
    }

    // The master's "Title and Content" layout keeps the usual places of a slide's title and body
    private String layout(String master) throws IOException {
        String first = null;
        for (Relationship r : zip.relationships(master).ofType("slideLayout")) {
            if (!ActiveContent.mayFollow(r) || !zip.exists(r.part())) {
                continue;
            }
            first = first == null ? r.part() : first;
            try {
                if ("obj".equals(zip.xml(r.part()).getDocumentElement().getAttribute("type"))) {
                    return r.part();
                }
            } catch (OfficeZip.DamagedPart e) {
                // a damaged layout is no better than none
            }
        }
        return first;
    }

    private void replace(String part, String xml, String what) {
        out.put(part.toLowerCase(Locale.ROOT), xml.getBytes(StandardCharsets.UTF_8));
        zip.note("The " + what + " " + part + " is missing or damaged; the slides were drawn without it");
    }

    private void link(String source, Relationships rels, String type, String target, String what) {
        Set<String> ids = new HashSet<>();
        for (Relationship r : rels.all()) {
            ids.add(r.id());
        }
        StringBuilder xml = relationships(rels.all());
        String id = "rIdRepaired";
        for (int n = 2; ids.contains(id); n++) {
            id = "rIdRepaired" + n;
        }
        xml.append("<Relationship Id=\"").append(id).append("\" Type=\"").append(escape(type)).append("\" Target=\"")
                .append(escape(target)).append("\"/></Relationships>");
        out.put(OfficeZip.relsPartFor(source).toLowerCase(Locale.ROOT), xml.toString().getBytes(StandardCharsets.UTF_8));
        if (what != null) {
            zip.note("The part " + source + " had lost its " + what + "; it was drawn with " + target);
        }
    }

    static StringBuilder relationships(List<Relationship> rels) {
        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"" + PACKAGE_RELS + "\">");
        for (Relationship r : rels) {
            xml.append("<Relationship Id=\"").append(escape(r.id())).append("\" Type=\"").append(escape(r.type()))
                    .append("\" Target=\"").append(escape(r.target())).append('"')
                    .append(r.external() ? " TargetMode=\"External\"/>" : "/>");
        }
        return xml;
    }

    private static String escape(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> b.append("&amp;");
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                case '"' -> b.append("&quot;");
                default -> {
                    if (c >= 0x20 || c == '\t') {
                        b.append(c);
                    }
                }
            }
        }
        return b.toString();
    }
}
