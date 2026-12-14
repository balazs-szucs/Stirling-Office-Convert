package stirling.software.officeconvert.topdf.docx;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import stirling.software.officeconvert.topdf.io.ActiveContent;
import stirling.software.officeconvert.topdf.io.OfficeZip;
import stirling.software.officeconvert.topdf.io.Relationship;

// The custom XML data stores a dataBinding reads: word/customXml/itemN.xml, keyed by the
// datastore item ID its itemProps part declares
final class CustomXmlStore {

    static final CustomXmlStore NONE = new CustomXmlStore(Map.of(), List.of());

    private static final int MAX_STORES = 64;

    private static final int MAX_VALUE = 100_000;

    private static final int MAX_NODES = 10_000;

    private static final Pattern PREFIX = Pattern.compile(
            "xmlns:([A-Za-z_][A-Za-z0-9_.-]*)\\s*=\\s*(?:'([^']*)'|\"([^\"]*)\")");

    private final Map<String, Element> byId;

    private final List<Element> roots;

    private CustomXmlStore(Map<String, Element> byId, List<Element> roots) {
        this.byId = byId;
        this.roots = roots;
    }

    static CustomXmlStore read(OfficeZip zip, String main) {
        Map<String, Element> byId = new LinkedHashMap<>();
        List<Element> roots = new ArrayList<>();
        Set<String> parts = new LinkedHashSet<>();
        collect(zip, main, byId, roots, parts);
        collect(zip, null, byId, roots, parts);
        // Relationships are the rule, but a store with no link to the document is still a store
        if (roots.size() < MAX_STORES) {
            for (String part : zip.partNames()) {
                String name = OfficeZip.canonical(part);
                String file = name.substring(name.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
                if (!name.toLowerCase(Locale.ROOT).contains("/customxml/") || file.startsWith("itemprops")
                        || !file.endsWith(".xml") || parts.contains(name)) {
                    continue;
                }
                add(zip, name, byId, roots, parts);
                if (roots.size() >= MAX_STORES) {
                    break;
                }
            }
        }
        return roots.isEmpty() ? NONE : new CustomXmlStore(Map.copyOf(byId), List.copyOf(roots));
    }

    private static void collect(OfficeZip zip, String source, Map<String, Element> byId, List<Element> roots,
            Set<String> parts) {
        try {
            for (Relationship r : zip.relationships(source).ofType("customXml")) {
                if (roots.size() >= MAX_STORES) {
                    return;
                }
                if (r.part() != null && ActiveContent.mayFollow(r)) {
                    add(zip, r.part(), byId, roots, parts);
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // an unreadable relationship list leaves the stored tag text as the only source
        }
    }

    private static void add(OfficeZip zip, String part, Map<String, Element> byId, List<Element> roots,
            Set<String> parts) {
        String name = OfficeZip.canonical(part);
        if (!parts.add(name) || !zip.exists(name)) {
            return;
        }
        Element root;
        try {
            root = zip.xml(name).getDocumentElement();
        } catch (IOException | RuntimeException e) {
            return;
        }
        if (root == null) {
            return;
        }
        roots.add(root);
        String id = itemIdFor(zip, name);
        if (id != null) {
            byId.put(normalize(id), root);
        }
    }

    private static String itemIdFor(OfficeZip zip, String itemPart) {
        try {
            for (Relationship r : zip.relationships(itemPart).ofType("customXmlProps")) {
                if (r.part() != null && ActiveContent.mayFollow(r)) {
                    String id = itemId(zip, r.part());
                    if (id != null) {
                        return id;
                    }
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // fall through to the paired part
        }
        return pairedItemId(zip, itemPart);
    }

    private static String pairedItemId(OfficeZip zip, String itemPart) {
        String dir = itemPart.substring(0, itemPart.lastIndexOf('/') + 1);
        String file = itemPart.substring(itemPart.lastIndexOf('/') + 1);
        Matcher m = Pattern.compile("(?i)item(\\d+)\\.xml").matcher(file);
        if (!m.matches()) {
            return null;
        }
        String props = dir + "itemProps" + m.group(1) + ".xml";
        return zip.exists(props) ? itemId(zip, props) : null;
    }

    private static String itemId(OfficeZip zip, String propsPart) {
        try {
            Element root = zip.xml(OfficeZip.canonical(propsPart)).getDocumentElement();
            if (root == null) {
                return null;
            }
            for (int i = 0; i < root.getAttributes().getLength(); i++) {
                Node a = root.getAttributes().item(i);
                if ("itemID".equals(a.getLocalName()) || "itemID".equals(a.getNodeName())
                        || a.getNodeName().endsWith(":itemID")) {
                    return a.getNodeValue();
                }
            }
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
        return null;
    }

    private static String normalize(String id) {
        String s = id.strip().toLowerCase(Locale.ROOT);
        if (s.startsWith("{") && s.endsWith("}")) {
            s = s.substring(1, s.length() - 1).strip();
        }
        return s;
    }

    // The bound value, or null when no store or no node matches: the stored tag text then stands
    String value(XEl binding) {
        if (binding == null || roots.isEmpty()) {
            return null;
        }
        String id = binding.attr("storeItemID");
        Element root = null;
        if (id != null && !id.isBlank()) {
            root = byId.get(normalize(id));
            if (root == null) {
                return null;
            }
        } else if (roots.size() == 1) {
            root = roots.get(0);
        } else {
            return null;
        }
        String xpath = binding.attr("xpath");
        if (xpath == null || xpath.isBlank()) {
            return null;
        }
        return evaluate(root, xpath.strip(), prefixes(binding.attr("prefixMappings")));
    }

    private static Map<String, String> prefixes(String mappings) {
        Map<String, String> out = new HashMap<>();
        if (mappings == null) {
            return out;
        }
        Matcher m = PREFIX.matcher(mappings);
        while (m.find()) {
            out.put(m.group(1), m.group(2) != null ? m.group(2) : m.group(3));
        }
        return out;
    }

    private record Step(boolean descendant, String name, Integer ordinal, String attrName, String attrValue) {}

    private static List<Step> steps(String xpath) {
        if (xpath.startsWith("(")) {
            return null;
        }
        List<Step> out = new ArrayList<>();
        int i = 0;
        boolean descendant = false;
        if (xpath.startsWith("//")) {
            descendant = true;
            i = 2;
        } else if (xpath.startsWith("/")) {
            i = 1;
        } else {
            return null;
        }
        while (i < xpath.length()) {
            int slash = -1;
            boolean quoted = false;
            char quote = 0;
            int bracket = 0;
            for (int j = i; j < xpath.length(); j++) {
                char c = xpath.charAt(j);
                if (quoted) {
                    if (c == quote) {
                        quoted = false;
                    }
                } else if (c == '\'' || c == '"') {
                    quoted = true;
                    quote = c;
                } else if (c == '[') {
                    bracket++;
                } else if (c == ']') {
                    bracket--;
                } else if (c == '/' && bracket == 0) {
                    slash = j;
                    break;
                }
            }
            String token = (slash < 0 ? xpath.substring(i) : xpath.substring(i, slash)).strip();
            if (token.isEmpty()) {
                return null;
            }
            Step step = step(descendant, token);
            if (step == null) {
                return null;
            }
            out.add(step);
            descendant = false;
            if (slash < 0) {
                break;
            }
            if (xpath.startsWith("//", slash)) {
                descendant = true;
                i = slash + 2;
            } else {
                i = slash + 1;
            }
            if (i >= xpath.length()) {
                return null;
            }
        }
        return out.isEmpty() ? null : out;
    }

    private static Step step(boolean descendant, String token) {
        Integer ordinal = null;
        String attrName = null;
        String attrValue = null;
        int open = token.indexOf('[');
        String name = token;
        if (open >= 0) {
            if (!token.endsWith("]")) {
                return null;
            }
            String pred = token.substring(open + 1, token.length() - 1).strip();
            name = token.substring(0, open).strip();
            if (pred.matches("\\d+")) {
                ordinal = Integer.parseInt(pred);
                if (ordinal < 1) {
                    return null;
                }
            } else {
                Matcher m = Pattern.compile(
                        "@([A-Za-z_][A-Za-z0-9_.-]*(?::[A-Za-z_][A-Za-z0-9_.-]*)?)\\s*=\\s*(?:'([^']*)'|\"([^\"]*)\")")
                        .matcher(pred);
                if (!m.matches()) {
                    return null;
                }
                attrName = m.group(1);
                attrValue = m.group(2) != null ? m.group(2) : m.group(3);
            }
        }
        if (name.isEmpty()) {
            return null;
        }
        return new Step(descendant, name, ordinal, attrName, attrValue);
    }

    private static String evaluate(Element root, String xpath, Map<String, String> prefixes) {
        List<Step> steps = steps(xpath);
        if (steps == null) {
            return null;
        }
        List<Node> current = new ArrayList<>();
        Document doc = root.getOwnerDocument();
        current.add(doc != null ? doc : root);
        for (Step step : steps) {
            if (step.name().equals("text()") || step.name().equals(".")) {
                String text = current.isEmpty() ? null : nodeText(elementOf(current.get(0)));
                return text != null && text.length() <= MAX_VALUE ? text : null;
            }
            if (step.name().startsWith("@")) {
                Element e = elementOf(current.get(0));
                return e == null ? null : attribute(e, step.name().substring(1), prefixes);
            }
            List<Element> found = new ArrayList<>();
            for (Node node : current) {
                if (step.descendant()) {
                    descendants(node, step, prefixes, found);
                } else {
                    children(node, step, prefixes, found);
                }
                if (found.size() > MAX_NODES) {
                    break;
                }
            }
            if (step.attrName() != null) {
                String wanted = step.attrValue();
                found.removeIf(e -> !wanted.equals(attribute(e, step.attrName(), prefixes)));
            }
            if (step.ordinal() != null) {
                if (step.ordinal() > found.size()) {
                    return null;
                }
                found = List.of(found.get(step.ordinal() - 1));
            }
            if (found.isEmpty()) {
                return null;
            }
            current = new ArrayList<>(found);
        }
        Element last = elementOf(current.get(0));
        String text = last == null ? null : nodeText(last);
        return text != null && text.length() <= MAX_VALUE ? text : null;
    }

    private static Element elementOf(Node node) {
        if (node instanceof Element e) {
            return e;
        }
        if (node instanceof Document d) {
            return d.getDocumentElement();
        }
        return null;
    }

    private static boolean matches(Element e, String name, Map<String, String> prefixes) {
        if (name.equals("*")) {
            return true;
        }
        int colon = name.indexOf(':');
        if (colon >= 0) {
            String uri = prefixes.get(name.substring(0, colon));
            String local = name.substring(colon + 1);
            if (uri != null) {
                return local.equals(e.getLocalName()) && uri.equals(e.getNamespaceURI());
            }
            return local.equals(e.getLocalName());
        }
        return name.equals(e.getLocalName());
    }

    private static void children(Node node, Step step, Map<String, String> prefixes, List<Element> into) {
        for (Node c = node.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c instanceof Element e && matches(e, step.name(), prefixes)) {
                into.add(e);
            }
        }
    }

    private static void descendants(Node node, Step step, Map<String, String> prefixes, List<Element> into) {
        int[] budget = {MAX_NODES};
        collect(node, step, prefixes, into, budget);
    }

    private static void collect(Node node, Step step, Map<String, String> prefixes, List<Element> into,
            int[] budget) {
        if (budget[0]-- < 0) {
            return;
        }
        for (Node c = node.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c instanceof Element e && matches(e, step.name(), prefixes) && !into.contains(e)) {
                into.add(e);
            }
            if (c.getNodeType() == Node.ELEMENT_NODE) {
                collect(c, step, prefixes, into, budget);
            }
        }
    }

    private static String attribute(Element e, String name, Map<String, String> prefixes) {
        int colon = name.indexOf(':');
        if (colon >= 0) {
            String uri = prefixes.get(name.substring(0, colon));
            String local = name.substring(colon + 1);
            if (uri != null) {
                String v = e.getAttributeNS(uri, local);
                return v == null || v.isEmpty() && !e.hasAttributeNS(uri, local) ? byLocal(e, local) : v;
            }
            return byLocal(e, local);
        }
        return e.hasAttribute(name) ? e.getAttribute(name) : byLocal(e, name);
    }

    private static String byLocal(Element e, String local) {
        for (int i = 0; i < e.getAttributes().getLength(); i++) {
            Node a = e.getAttributes().item(i);
            if (local.equals(a.getLocalName()) || local.equals(a.getNodeName())) {
                return a.getNodeValue();
            }
        }
        return null;
    }

    private static String nodeText(Element e) {
        if (e == null) {
            return null;
        }
        if (!e.hasChildNodes() || onlyText(e)) {
            return e.getTextContent();
        }
        StringBuilder sb = new StringBuilder();
        appendText(e, sb);
        return sb.toString();
    }

    private static boolean onlyText(Element e) {
        for (Node c = e.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c.getNodeType() == Node.ELEMENT_NODE) {
                return false;
            }
        }
        return true;
    }

    private static void appendText(Node node, StringBuilder sb) {
        for (Node c = node.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c.getNodeType() == Node.TEXT_NODE || c.getNodeType() == Node.CDATA_SECTION_NODE) {
                String text = c.getNodeValue();
                if (!text.isBlank()) {
                    sb.append(text);
                }
            } else if (c.getNodeType() == Node.ELEMENT_NODE) {
                appendText(c, sb);
            }
        }
    }
}
