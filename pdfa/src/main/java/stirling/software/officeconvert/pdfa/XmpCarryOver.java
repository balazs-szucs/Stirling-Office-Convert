package stirling.software.officeconvert.pdfa;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

final class XmpCarryOver {

    static final String RDF = "http://www.w3.org/1999/02/22-rdf-syntax-ns#";

    private static final String EXTENSION = "http://www.aiim.org/pdfa/ns/extension/";

    private static final String RIGHTS = "http://ns.adobe.com/xap/1.0/rights/";

    private static final String MM = "http://ns.adobe.com/xap/1.0/mm/";

    private static final Map<String, String> KEPT = Map.ofEntries(
            Map.entry(RIGHTS + "Marked", ""), Map.entry(RIGHTS + "WebStatement", ""),
            Map.entry(RIGHTS + "UsageTerms", "Alt"), Map.entry(RIGHTS + "Owner", "Bag"),
            Map.entry(RIGHTS + "Certificate", ""), Map.entry(MM + "DocumentID", ""),
            Map.entry(MM + "InstanceID", ""), Map.entry(MM + "VersionID", ""));

    private XmpCarryOver() {}

    static List<String> descriptions(byte[] xmp) {
        Document doc = parse(xmp);
        if (doc == null) {
            return List.of();
        }
        List<Element> descriptions = new ArrayList<>();
        for (Node n : elements(doc.getDocumentElement())) {
            if (RDF.equals(n.getNamespaceURI()) && "Description".equals(n.getLocalName())) {
                descriptions.add((Element) n);
            }
        }
        Element schemas = null;
        Map<String, Element> kept = new LinkedHashMap<>();
        Map<String, String> attributes = new LinkedHashMap<>();
        Map<String, String> prefixes = new HashMap<>();
        for (Element d : descriptions) {
            for (Node p : children(d)) {
                String key = p.getNamespaceURI() + p.getLocalName();
                if (EXTENSION.equals(p.getNamespaceURI()) && "schemas".equals(p.getLocalName())) {
                    schemas = (Element) p;
                } else if (KEPT.containsKey(key) && typed((Element) p, KEPT.get(key))) {
                    kept.putIfAbsent(key, (Element) p);
                }
            }
        }
        Map<String, String> described = schemas == null ? Map.of() : XmpExtensions.declared(schemas);
        for (Element d : descriptions) {
            for (Node p : children(d)) {
                String key = p.getNamespaceURI() + p.getLocalName();
                if (described.containsKey(key) && XmpExtensions.typed((Element) p, described.get(key))) {
                    kept.putIfAbsent(key, (Element) p);
                }
            }
            NamedNodeMap attrs = d.getAttributes();
            for (int i = 0; i < attrs.getLength(); i++) {
                Attr a = (Attr) attrs.item(i);
                String key = a.getNamespaceURI() + a.getLocalName();
                String type = described.get(key);
                if (type == null && KEPT.containsKey(key) && KEPT.get(key).isEmpty()) {
                    type = key.equals(RIGHTS + "Marked") ? "Boolean" : "Text";
                }
                if (a.getNamespaceURI() != null && a.getPrefix() != null && type != null
                        && XmpExtensions.scalar(a.getValue(), type)) {
                    attributes.putIfAbsent(key, a.getValue());
                    prefixes.put(key, a.getPrefix() + ":" + a.getLocalName());
                }
            }
        }
        List<String> out = new ArrayList<>();
        try {
            if (schemas != null && !described.isEmpty()) {
                out.add(serialise(List.of(schemas), Map.of(), Map.of()));
            }
            if (!kept.isEmpty() || !attributes.isEmpty()) {
                out.add(serialise(new ArrayList<>(kept.values()), attributes, prefixes));
            }
        } catch (RuntimeException e) {
            return List.of();
        }
        return out;
    }

    static String value(Node n, String ns, String local) {
        if (!(n instanceof Element e)) {
            return null;
        }
        if (e.hasAttributeNS(ns, local)) {
            return e.getAttributeNS(ns, local).strip();
        }
        for (Node c : children(e)) {
            if (ns.equals(c.getNamespaceURI()) && local.equals(c.getLocalName())) {
                return c.getTextContent().strip();
            }
        }
        return null;
    }

    private static boolean typed(Element p, String container) {
        String type = container.isEmpty() ? RIGHTS.equals(p.getNamespaceURI()) && "Marked".equals(p.getLocalName())
                ? "Boolean" : "Text" : container + " Text";
        return XmpExtensions.typed(p, type);
    }

    static String serialise(List<Element> properties, Map<String, String> attributes,
            Map<String, String> qualified) {
        Map<String, String> declared = new LinkedHashMap<>();
        declared.put("rdf", RDF);
        StringBuilder body = new StringBuilder();
        for (Element p : properties) {
            namespaces(p, declared);
            write(p, body);
        }
        for (Map.Entry<String, String> a : attributes.entrySet()) {
            String q = qualified.get(a.getKey());
            String prefix = q.substring(0, q.indexOf(':'));
            declared.putIfAbsent(prefix, a.getKey().substring(0, a.getKey().length() - q.length() + prefix.length() + 1));
            body.append('<').append(q).append('>').append(escape(a.getValue())).append("</").append(q).append('>');
        }
        StringBuilder out = new StringBuilder("<rdf:Description rdf:about=\"\"");
        for (Map.Entry<String, String> e : declared.entrySet()) {
            out.append(" xmlns:").append(e.getKey()).append("=\"").append(escape(e.getValue())).append('"');
        }
        return out.append('>').append(body).append("</rdf:Description>").toString();
    }

    static String serialise(Element root) {
        StringBuilder out = new StringBuilder();
        write(root, out);
        return out.toString();
    }

    private static void write(Node n, StringBuilder out) {
        if (n.getNodeType() == Node.TEXT_NODE || n.getNodeType() == Node.CDATA_SECTION_NODE) {
            out.append(escape(n.getNodeValue()));
            return;
        }
        if (n.getNodeType() != Node.ELEMENT_NODE) {
            return;
        }
        out.append('<').append(n.getNodeName());
        NamedNodeMap attrs = n.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node a = attrs.item(i);
            out.append(' ').append(a.getNodeName()).append("=\"").append(escape(a.getNodeValue())).append('"');
        }
        out.append('>');
        for (Node c = n.getFirstChild(); c != null; c = c.getNextSibling()) {
            write(c, out);
        }
        out.append("</").append(n.getNodeName()).append('>');
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static void namespaces(Node n, Map<String, String> declared) {
        if (n.getPrefix() != null && n.getNamespaceURI() != null) {
            declared.putIfAbsent(n.getPrefix(), n.getNamespaceURI());
        }
        NamedNodeMap attrs = n.getAttributes();
        for (int i = 0; attrs != null && i < attrs.getLength(); i++) {
            Node a = attrs.item(i);
            if (a.getPrefix() != null && !"xmlns".equals(a.getPrefix()) && a.getNamespaceURI() != null) {
                declared.putIfAbsent(a.getPrefix(), a.getNamespaceURI());
            }
        }
        for (Node c : children(n)) {
            namespaces(c, declared);
        }
    }

    static List<Node> children(Node n) {
        List<Node> out = new ArrayList<>();
        for (Node c = n.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c.getNodeType() == Node.ELEMENT_NODE) {
                out.add(c);
            }
        }
        return out;
    }

    private static List<Node> elements(Node root) {
        List<Node> out = new ArrayList<>();
        List<Node> todo = new ArrayList<>(children(root));
        while (!todo.isEmpty() && out.size() < 100_000) {
            Node n = todo.remove(todo.size() - 1);
            out.add(n);
            todo.addAll(children(n));
        }
        return out;
    }

    static Document parse(byte[] xmp) {
        Document document = parseStrict(xmp);
        if (document != null) {
            return document;
        }
        byte[] repaired = packet(xmp);
        return repaired == null || java.util.Arrays.equals(repaired, xmp) ? null : parseStrict(repaired);
    }

    private static Document parseStrict(byte[] xmp) {
        if (!XmpBounds.allows(xmp)) {
            return null;
        }
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            f.setNamespaceAware(true);
            var builder = f.newDocumentBuilder();
            builder.setErrorHandler(new DefaultHandler());
            builder.setEntityResolver((publicId, systemId) -> new InputSource(new StringReader("")));
            return builder.parse(new ByteArrayInputStream(xmp));
        } catch (IOException | RuntimeException | javax.xml.parsers.ParserConfigurationException
                | org.xml.sax.SAXException e) {
            return null;
        }
    }

    /**
     * Extracts the first XMP packet from bytes whose framing is damaged: junk or padding around the
     * packet, a broken {@code <?xpacket?>} instruction, a second packet, or a packet cut short (the
     * elements still open at the cut are closed). Returns {@code null} when no packet can be found or
     * the bytes carry a DOCTYPE, which stays rejected. The result is only ever used behind the same
     * strict bounds and DOM checks as the original bytes, so a repair that stays malformed is dropped.
     */
    static byte[] packet(byte[] xmp) {
        if (xmp == null || xmp.length == 0) {
            return null;
        }
        String fixed;
        byte[] out;
        if (utf16(xmp)) {
            fixed = packet(new String(xmp, java.nio.charset.StandardCharsets.UTF_16));
            out = fixed == null ? null : fixed.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        } else {
            // ISO-8859-1 maps bytes to chars one-to-one, so slicing keeps the original bytes intact.
            fixed = packet(new String(xmp, java.nio.charset.StandardCharsets.ISO_8859_1));
            out = fixed == null ? null
                    : fixed.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        }
        return out;
    }

    private static boolean utf16(byte[] b) {
        if (b.length >= 2 && (b[0] == '<' && b[1] == 0 || b[0] == 0 && b[1] == '<')) {
            return true;
        }
        return b.length >= 4 && (b[0] & 0xFF) == 0xFE && (b[1] & 0xFF) == 0xFF
                || b.length >= 4 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xFE;
    }

    static String packet(String text) {
        if (text.contains("<!DOCTYPE") || text.contains("<!ENTITY")) {
            return null;
        }
        int start = packetStart(text);
        if (start < 0) {
            return null;
        }
        int tagEnd = tagEnd(text, start);
        boolean metaRoot = tagEnd >= 0 && text.substring(start, tagEnd).contains("xmpmeta");
        int metaEnd = metaRoot ? text.indexOf("</x:xmpmeta>", start) : -1;
        if (metaEnd >= 0) {
            return text.substring(start, metaEnd + "</x:xmpmeta>".length()) + "<?xpacket end=\"w\"?>";
        }
        return closeOpen(text, start);
    }

    private static int packetStart(String text) {
        int start = text.indexOf("<x:xmpmeta");
        if (start < 0) {
            int at = text.indexOf(":xmpmeta");
            if (at >= 0) {
                int lt = text.lastIndexOf('<', at);
                if (lt >= 0 && lt + 1 < text.length() && text.charAt(lt + 1) != '/') {
                    start = lt;
                }
            }
        }
        if (start < 0) {
            start = text.indexOf("<rdf:RDF");
        }
        if (start < 0) {
            int at = text.indexOf(":RDF");
            if (at >= 0) {
                int lt = text.lastIndexOf('<', at);
                if (lt >= 0 && lt + 1 < text.length() && text.charAt(lt + 1) != '/') {
                    start = lt;
                }
            }
        }
        return start;
    }

    /** Keeps the packet up to the cut (or to the end of its root element) and closes what is open. */
    private static String closeOpen(String text, int start) {
        List<String> stack = new ArrayList<>();
        int cut = text.length();
        int i = start;
        while (i < text.length()) {
            int lt = text.indexOf('<', i);
            if (lt < 0) {
                break;
            }
            int after;
            if (text.startsWith("<?", lt)) {
                after = text.indexOf("?>", lt + 2);
            } else if (text.startsWith("<!--", lt)) {
                int e = text.indexOf("-->", lt + 4);
                after = e < 0 ? -1 : e + 2;
            } else if (text.startsWith("<![CDATA[", lt)) {
                int e = text.indexOf("]]>", lt + 9);
                after = e < 0 ? -1 : e + 2;
            } else if (text.startsWith("<!", lt)) {
                after = text.indexOf('>', lt + 2);
            } else {
                after = tagEnd(text, lt);
                if (after >= 0 && text.charAt(lt + 1) == '/') {
                    String name = tagName(text, lt + 2, after);
                    if (stack.isEmpty() || !stack.getLast().equals(name)) {
                        cut = lt;
                        break;
                    }
                    stack.removeLast();
                    if (stack.isEmpty()) {
                        cut = after + 1;
                        break;
                    }
                } else if (after >= 0) {
                    String name = tagName(text, lt + 1, after);
                    if (name.isEmpty()) {
                        cut = lt;
                        break;
                    }
                    if (after == lt + 1 || text.charAt(after - 1) != '/') {
                        stack.add(name);
                    }
                }
            }
            if (after < 0) {
                cut = lt;
                break;
            }
            i = after + 1;
        }
        if (cut <= start || stack.isEmpty() && cut == text.length()) {
            return stack.isEmpty() && cut > start ? text.substring(start, cut) : null;
        }
        StringBuilder out = new StringBuilder(text.substring(start, cut));
        for (int s = stack.size() - 1; s >= 0; s--) {
            out.append("</").append(stack.get(s)).append('>');
        }
        if (text.substring(start, Math.min(text.length(), start + 64)).contains("xmpmeta")) {
            out.append("<?xpacket end=\"w\"?>");
        }
        return out.toString();
    }

    private static int tagEnd(String text, int lt) {
        char quote = 0;
        for (int i = lt + 1; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '>') {
                return i;
            }
        }
        return -1;
    }

    private static String tagName(String text, int from, int to) {
        int i = from;
        while (i < to && !Character.isWhitespace(text.charAt(i)) && text.charAt(i) != '/') {
            i++;
        }
        return text.substring(from, i);
    }
}
