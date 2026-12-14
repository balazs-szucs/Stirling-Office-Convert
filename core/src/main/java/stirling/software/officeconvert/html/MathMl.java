package stirling.software.officeconvert.html;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * Office MathML (the fragment stored on a math run) as MathML for HTML/EPUB.
 * Anything the converter does not understand degrades to its children; a
 * fragment that is not well-formed XML yields {@code null} so the caller keeps
 * the equation's plain runs instead of dropping them.
 */
final class MathMl {

    private static final int MAX_OMML = 200_000;

    private MathMl() {}

    /** The {@code <math>} element for one equation, or {@code null} to keep the plain runs. */
    static String of(String omml, String altText) {
        if (omml == null || omml.length() > MAX_OMML || omml.isBlank()) {
            return null;
        }
        Element root;
        try {
            Document doc = parse(omml);
            root = doc.getDocumentElement();
        } catch (Exception | StackOverflowError e) {
            return null;
        }
        StringBuilder sb = new StringBuilder(omml.length() + 128);
        sb.append("<math xmlns=\"http://www.w3.org/1998/Math/MathML\"");
        if (altText != null && !altText.isBlank()) {
            sb.append(" alttext=\"");
            HtmlText.escape(sb, altText.strip());
            sb.append('"');
        }
        sb.append("><mrow>");
        try {
            element(sb, root);
        } catch (RuntimeException | StackOverflowError e) {
            return null;
        }
        sb.append("</mrow></math>");
        return sb.toString();
    }

    private static Document parse(String omml) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        f.setFeature("http://xml.org/sax/features/external-general-entities", false);
        f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        f.setXIncludeAware(false);
        f.setExpandEntityReferences(false);
        try {
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        } catch (IllegalArgumentException ignored) {
            // the features above already forbid external access
        }
        String wrapped = omml.contains(":oMath") || omml.strip().startsWith("<m:oMath")
                ? omml
                : "<m:oMath xmlns:m=\"http://schemas.openxmlformats.org/officeDocument/2006/math\" "
                        + "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" + omml + "</m:oMath>";
        var builder = f.newDocumentBuilder();
        builder.setEntityResolver((publicId, systemId) -> new InputSource(new StringReader("")));
        return builder.parse(new InputSource(new StringReader(wrapped)));
    }

    private static String local(Node n) {
        String name = n.getLocalName();
        if (name != null) {
            return name;
        }
        String node = n.getNodeName();
        int colon = node.indexOf(':');
        return colon >= 0 ? node.substring(colon + 1) : node;
    }

    private static List<Element> children(Element e, String name) {
        List<Element> out = new ArrayList<>();
        if (e == null) {
            return out;
        }
        NodeList kids = e.getChildNodes();
        for (int i = 0; i < kids.getLength(); i++) {
            Node k = kids.item(i);
            if (k instanceof Element el && (name == null || name.equals(local(el)))) {
                out.add(el);
            }
        }
        return out;
    }

    private static Element child(Element e, String name) {
        for (Element el : children(e, name)) {
            return el;
        }
        return null;
    }

    private static String attr(Element e, String name) {
        if (e == null) {
            return null;
        }
        NamedNodeMap attrs = e.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node a = attrs.item(i);
            String n = a.getNodeName();
            if (n.equals(name) || n.endsWith(":" + name) || name.equals(a.getLocalName())) {
                return a.getNodeValue();
            }
        }
        return null;
    }

    /** One OMML element as MathML. Property elements ({@code *Pr}) carry no content of their own. */
    private static void element(StringBuilder sb, Element e) {
        switch (local(e)) {
            case "oMath" -> kids(sb, e);
            case "r" -> run(sb, e);
            case "t" -> leaf(sb, e.getTextContent(), false);
            case "f" -> {
                sb.append("<mfrac>");
                row(sb, child(e, "num"));
                row(sb, child(e, "den"));
                sb.append("</mfrac>");
            }
            case "rad" -> {
                Element deg = child(e, "deg");
                boolean hidden = child(e, "radPr") != null && child(child(e, "radPr"), "degHide") != null;
                if (hidden || deg == null || deg.getTextContent().isBlank()) {
                    sb.append("<msqrt>");
                    row(sb, child(e, "e"));
                    sb.append("</msqrt>");
                } else {
                    sb.append("<mroot>");
                    row(sb, child(e, "e"));
                    row(sb, deg);
                    sb.append("</mroot>");
                }
            }
            case "sSup" -> script(sb, "msup", e, true, false);
            case "sSub" -> script(sb, "msub", e, false, true);
            case "sSubSup" -> script(sb, "msubsup", e, true, true);
            case "nary" -> nary(sb, e);
            case "limLow" -> {
                sb.append("<munder>");
                row(sb, child(e, "e"));
                row(sb, child(e, "lim"));
                sb.append("</munder>");
            }
            case "limUpp" -> {
                sb.append("<mover>");
                row(sb, child(e, "e"));
                row(sb, child(e, "lim"));
                sb.append("</mover>");
            }
            case "eqArr" -> {
                sb.append("<mtable>");
                for (Element rowEl : children(e, "e")) {
                    sb.append("<mtr><mtd>");
                    row(sb, rowEl);
                    sb.append("</mtd></mtr>");
                }
                sb.append("</mtable>");
            }
            case "d" -> {
                Element pr = child(e, "dPr");
                String beg = attr(child(pr, "begChr"), "val");
                String end = attr(child(pr, "endChr"), "val");
                sb.append("<mrow>");
                if (beg != null && !beg.isEmpty()) {
                    fence(sb, beg);
                }
                row(sb, child(e, "e"));
                if (end != null && !end.isEmpty()) {
                    fence(sb, end);
                }
                sb.append("</mrow>");
            }
            case "e", "num", "den", "sub", "sup", "lim", "deg" -> row(sb, e);
            default -> {
                if (!local(e).endsWith("Pr")) {
                    kids(sb, e);
                }
            }
        }
    }

    private static void kids(StringBuilder sb, Element e) {
        for (Element kid : children(e, null)) {
            element(sb, kid);
        }
    }

    /** A content element ({@code e}, {@code num}, …) as one {@code <mrow>}. */
    private static void row(StringBuilder sb, Element e) {
        sb.append("<mrow>");
        if (e != null) {
            kids(sb, e);
        }
        sb.append("</mrow>");
    }

    private static void script(StringBuilder sb, String tag, Element e, boolean sup, boolean sub) {
        sb.append('<').append(tag).append('>');
        row(sb, child(e, "e"));
        if (sub) {
            row(sb, child(e, "sub"));
        }
        if (sup) {
            row(sb, child(e, "sup"));
        }
        sb.append("</").append(tag).append('>');
    }

    private static void nary(StringBuilder sb, Element e) {
        Element pr = child(e, "naryPr");
        String chr = attr(child(pr, "chr"), "val");
        boolean subHide = child(pr, "subHide") != null;
        boolean supHide = child(pr, "supHide") != null;
        sb.append("<mrow>");
        if (!subHide || !supHide) {
            String tag = subHide ? "mover" : supHide ? "munder" : "munderover";
            sb.append('<').append(tag).append('>');
            sb.append("<mo>");
            HtmlText.escape(sb, chr == null || chr.isEmpty() ? "∑" : chr);
            sb.append("</mo>");
            if (!subHide) {
                row(sb, child(e, "sub"));
            }
            if (!supHide) {
                row(sb, child(e, "sup"));
            }
            sb.append("</").append(tag).append('>');
        } else {
            sb.append("<mo>");
            HtmlText.escape(sb, chr == null || chr.isEmpty() ? "∑" : chr);
            sb.append("</mo>");
        }
        row(sb, child(e, "e"));
        sb.append("</mrow>");
    }

    private static void fence(StringBuilder sb, String text) {
        sb.append("<mo>");
        HtmlText.escape(sb, text);
        sb.append("</mo>");
    }

    private static void run(StringBuilder sb, Element e) {
        Element pr = child(e, "rPr");
        Element sty = child(pr, "sty");
        String val = sty == null ? null : attr(sty, "val");
        boolean bold = "b".equals(val) || "bi".equals(val);
        StringBuilder text = new StringBuilder();
        for (Element t : children(e, "t")) {
            text.append(t.getTextContent());
        }
        leaf(sb, text.toString(), bold);
    }

    /** Run text split into identifiers, numbers and operators. */
    private static void leaf(StringBuilder sb, String text, boolean bold) {
        int i = 0;
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            int kind = kind(cp);
            int j = i + Character.charCount(cp);
            while (j < text.length() && kind(text.codePointAt(j)) == kind) {
                j += Character.charCount(text.codePointAt(j));
            }
            String token = text.substring(i, j);
            switch (kind) {
                case 0 -> {
                    sb.append("<mi");
                    if (bold) {
                        sb.append(" mathvariant=\"bold\"");
                    }
                    sb.append('>');
                    HtmlText.escape(sb, token);
                    sb.append("</mi>");
                }
                case 1 -> {
                    sb.append("<mn");
                    if (bold) {
                        sb.append(" mathvariant=\"bold\"");
                    }
                    sb.append('>');
                    HtmlText.escape(sb, token);
                    sb.append("</mn>");
                }
                case 3 -> sb.append("<mtext> </mtext>");
                default -> {
                    sb.append("<mo");
                    if (bold) {
                        sb.append(" mathvariant=\"bold\"");
                    }
                    sb.append('>');
                    HtmlText.escape(sb, token);
                    sb.append("</mo>");
                }
            }
            i = j;
        }
    }

    private static int kind(int cp) {
        if (Character.isLetter(cp)) {
            return 0;
        }
        if (Character.isDigit(cp) || cp == '.' || cp == ',') {
            return 1;
        }
        if (Character.isWhitespace(cp)) {
            return 3;
        }
        return 2;
    }
}
