package stirling.software.officeconvert.extract;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.StringReader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSDocument;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Dynamic XFA forms (the AcroForm {@code /XFA} template and datasets packets) are not rendered: evaluating an XFA
 * template against its data is far beyond a PDF appearance, and no XFA engine is bundled. What a viewer drew into
 * the widget appearance streams is converted like any other annotation appearance, so a dynamic form keeps its
 * static look and loses the values that only its datasets packet carries. That loss must not be silent (a widget
 * with no appearance at all would otherwise convert as an unexplained blank), so a document with an {@code /XFA}
 * entry is named once per conversion, with the field names harvested from its template. Full XFA rendering is out
 * of scope for this converter; this warning is the honest surface instead.
 */
public final class XfaForms {

    private static final Log LOG = LogFactory.getLog(XfaForms.class);

    private static final Map<COSDocument, Optional<String>> CHECKED =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final int MAX_PACKET = 8 << 20;
    private static final int MAX_PACKETS = 32;
    private static final int MAX_FIELDS = 500;
    private static final int SHOW_FIELDS = 20;
    private static final int MAX_NODES = 200_000;

    private XfaForms() {}

    /** Warns (once per document, then into each later conversion's sink) when the document carries dynamic XFA. */
    public static String check(PDDocument doc) throws IOException {
        COSDocument cos = doc.getDocument();
        Optional<String> earlier = CHECKED.get(cos);
        if (earlier != null) {
            earlier.ifPresent(Warnings::stillLeftOut);
            return earlier.orElse(null);
        }
        String message;
        try {
            message = message(doc);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            message = null;
        }
        CHECKED.put(cos, Optional.ofNullable(message));
        if (message != null) {
            Warnings.leftOut(LOG, message);
        }
        return message;
    }

    private static String message(PDDocument doc) throws IOException {
        COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
        if (!(catalog.getDictionaryObject(COSName.ACRO_FORM) instanceof COSDictionary acroForm)) {
            return null;
        }
        COSBase xfa = acroForm.getDictionaryObject(COSName.XFA);
        if (xfa == null || xfa instanceof COSArray array && array.size() == 0) {
            return null;
        }
        Set<String> fields = new LinkedHashSet<>();
        harvest(xfa, fields);
        StringBuilder message = new StringBuilder(
                "Dynamic XFA form content is not rendered; static appearance kept");
        if (!fields.isEmpty()) {
            List<String> all = new ArrayList<>(fields);
            message.append(" (fields: ");
            message.append(String.join(", ", all.subList(0, Math.min(SHOW_FIELDS, all.size()))));
            if (all.size() > SHOW_FIELDS) {
                message.append(", and ").append(all.size() - SHOW_FIELDS).append(" more");
            }
            message.append(')');
        }
        message.append("; full XFA rendering is not supported");
        return message.toString();
    }

    private static void harvest(COSBase xfa, Set<String> fields) throws IOException {
        if (xfa instanceof COSStream stream) {
            addFields(stream, fields);
        } else if (xfa instanceof COSArray array) {
            List<COSStream> unnamed = new ArrayList<>();
            boolean sawTemplate = false;
            for (int i = 0; i + 1 < array.size() && i / 2 < MAX_PACKETS; i += 2) {
                PdfFiles.stopIfInterrupted();
                if (!(array.getObject(i + 1) instanceof COSStream stream)) {
                    continue;
                }
                String packet = array.getObject(i) instanceof COSString name ? name.getString() : "";
                if ("template".equalsIgnoreCase(packet.trim())) {
                    sawTemplate = true;
                    addFields(stream, fields);
                } else {
                    unnamed.add(stream);
                }
            }
            if (!sawTemplate) {
                for (COSStream stream : unnamed) {
                    addFields(stream, fields);
                }
            }
        }
    }

    private static void addFields(COSStream stream, Set<String> fields) throws IOException {
        byte[] packet = read(stream);
        if (packet != null) {
            fields.addAll(templateFields(packet, fields.size()));
        }
    }

    private static byte[] read(COSStream stream) throws IOException {
        try (InputStream in = stream.createInputStream()) {
            byte[] data = in.readNBytes(MAX_PACKET + 1);
            return data.length <= MAX_PACKET ? data : null;
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** Field names from a template (or XDP) packet, qualified by their ancestor subforms; best effort only. */
    static Set<String> templateFields(byte[] packet, int alreadyFound) {
        Set<String> fields = new LinkedHashSet<>();
        Document document = parse(packet);
        if (document == null || document.getDocumentElement() == null) {
            return fields;
        }
        for (Element template : elements(document.getDocumentElement(), "template")) {
            for (Element field : elements(template, "field")) {
                if (alreadyFound + fields.size() >= MAX_FIELDS) {
                    return fields;
                }
                String name = qualified(field, template);
                if (name != null) {
                    fields.add(name);
                }
            }
        }
        return fields;
    }

    private static String qualified(Element field, Element template) {
        String own = name(field);
        if (own == null) {
            return null;
        }
        List<String> ancestors = new ArrayList<>();
        for (Node p = field.getParentNode(); p != null && p != template && ancestors.size() < 64; p = p.getParentNode()) {
            if (p instanceof Element element && "subform".equals(local(element))) {
                String subform = name(element);
                if (subform != null) {
                    ancestors.add(0, subform);
                }
            }
        }
        return ancestors.isEmpty() ? own : String.join(".", ancestors) + "." + own;
    }

    private static String name(Element element) {
        String raw = element.getAttribute("name");
        if (raw == null) {
            return null;
        }
        StringBuilder cleaned = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c >= 0x20 && c != 0x7f) {
                cleaned.append(c);
            }
        }
        String name = cleaned.toString().trim();
        if (name.isEmpty()) {
            return null;
        }
        return name.length() <= 128 ? name : name.substring(0, 128);
    }

    /** Elements at or below {@code root} with this local name, in document order, without recursing. */
    private static List<Element> elements(Element root, String local) {
        List<Element> out = new ArrayList<>();
        Deque<Node> todo = new ArrayDeque<>();
        todo.push(root);
        int visited = 0;
        while (!todo.isEmpty() && visited++ < MAX_NODES) {
            Node node = todo.pop();
            if (node instanceof Element element && local.equals(local(element))) {
                out.add(element);
            }
            List<Node> children = new ArrayList<>();
            for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
                children.add(child);
            }
            for (int i = children.size() - 1; i >= 0; i--) {
                todo.push(children.get(i));
            }
        }
        return out;
    }

    private static String local(Node node) {
        String local = node.getLocalName();
        if (local != null) {
            return local.toLowerCase(Locale.ROOT);
        }
        String name = node.getNodeName();
        int colon = name.indexOf(':');
        return (colon >= 0 ? name.substring(colon + 1) : name).toLowerCase(Locale.ROOT);
    }

    private static Document parse(byte[] packet) {
        if (packet == null || packet.length == 0) {
            return null;
        }
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            factory.setNamespaceAware(true);
            var builder = factory.newDocumentBuilder();
            builder.setErrorHandler(new DefaultHandler());
            builder.setEntityResolver((publicId, systemId) -> new InputSource(new StringReader("")));
            return builder.parse(new ByteArrayInputStream(packet));
        } catch (IOException | RuntimeException | javax.xml.parsers.ParserConfigurationException
                | org.xml.sax.SAXException | StackOverflowError e) {
            return null;
        }
    }
}
