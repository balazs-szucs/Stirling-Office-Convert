package stirling.software.officeconvert.topdf.docx;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import stirling.software.officeconvert.topdf.io.SecureXml;
import stirling.software.officeconvert.topdf.io.XmlElements;

final class ChartWorkbook {

    private static final String REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    private static final int MAX_BYTES = 32 * 1024 * 1024;

    private static final int MAX_PART_BYTES = 4 * 1024 * 1024;

    private static final int MAX_ENTRIES = 512;

    private static final int MAX_CELLS = 250_000;

    private static final int MAX_POINTS = 4096;

    private final Map<String, Map<Long, String>> sheets;

    private final Map<String, String> sheetsByLower;

    private ChartWorkbook(Map<String, Map<Long, String>> sheets) {
        this.sheets = sheets;
        this.sheetsByLower = new HashMap<>();
        for (String name : sheets.keySet()) {
            sheetsByLower.put(name.toLowerCase(Locale.ROOT), name);
        }
    }

    static ChartWorkbook read(byte[] xlsx) {
        if (xlsx == null || xlsx.length == 0 || xlsx.length > MAX_BYTES) {
            return null;
        }
        try {
            Map<String, byte[]> parts = new HashMap<>();
            long total = 0;
            int entries = 0;
            try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(xlsx), StandardCharsets.UTF_8)) {
                ZipEntry e;
                while ((e = zin.getNextEntry()) != null) {
                    if (++entries > MAX_ENTRIES) {
                        return null;
                    }
                    String name = normalize(e.getName());
                    if (name == null || e.isDirectory() || !needed(name)) {
                        continue;
                    }
                    byte[] bytes = zin.readNBytes(MAX_PART_BYTES + 1);
                    total += bytes.length;
                    if (bytes.length > MAX_PART_BYTES || total > MAX_BYTES) {
                        return null;
                    }
                    parts.put(name, bytes);
                }
            }
            Document workbook = parse(parts.get("xl/workbook.xml"));
            if (workbook == null) {
                return null;
            }
            Map<String, String> rels = relationships(parse(parts.get("xl/_rels/workbook.xml.rels")));
            List<String> shared = sharedStrings(parse(parts.get(first(parts, rels, "xl/sharedStrings.xml"))));
            Map<String, Map<Long, String>> sheets = new HashMap<>();
            for (Element sheet : descendants(workbook.getDocumentElement(), "sheet")) {
                String name = sheet.getAttribute("name");
                String rid = attr(sheet, "id");
                String target = rid == null ? null : resolve("xl", rels.get(rid));
                byte[] part = target == null ? null : parts.get(normalize(target));
                if (name == null || name.isBlank() || part == null) {
                    continue;
                }
                Map<Long, String> cells = cells(parse(part), shared);
                if (!cells.isEmpty()) {
                    sheets.put(name.strip(), cells);
                }
            }
            return sheets.isEmpty() ? null : new ChartWorkbook(sheets);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    List<String> strings(String formula) {
        return cells(formula);
    }

    String string(String formula) {
        List<String> cells = cells(formula);
        return cells.isEmpty() ? null : cells.get(0);
    }

    double[] numbers(String formula) {
        List<String> cells = cells(formula);
        double[] out = new double[cells.size()];
        for (int i = 0; i < cells.size(); i++) {
            try {
                double d = Double.parseDouble(cells.get(i).strip());
                out[i] = Double.isFinite(d) ? d : Double.NaN;
            } catch (RuntimeException e) {
                out[i] = Double.NaN;
            }
        }
        return out;
    }

    private List<String> cells(String formula) {
        if (formula == null || formula.isBlank()) {
            return List.of();
        }
        int bang = formula.lastIndexOf('!');
        if (bang < 0) {
            return List.of();
        }
        String sheet = sheetName(formula.substring(0, bang));
        Map<Long, String> cells = sheet == null ? null : sheets.get(sheet);
        String[] refs = formula.substring(bang + 1).strip().split(":");
        if (cells == null || refs.length == 0 || refs.length > 2) {
            return List.of();
        }
        int[] from = cell(refs[0]);
        int[] to = refs.length == 2 ? cell(refs[1]) : from;
        if (from == null || to == null || from[0] > to[0] || from[1] > to[1]) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        if (from[0] == to[0]) {
            for (int row = from[1]; row <= to[1] && out.size() < MAX_POINTS; row++) {
                out.add(cells.getOrDefault(key(from[0], row), ""));
            }
        } else if (from[1] == to[1]) {
            for (int col = from[0]; col <= to[0] && out.size() < MAX_POINTS; col++) {
                out.add(cells.getOrDefault(key(col, from[1]), ""));
            }
        } else {
            for (int row = from[1]; row <= to[1] && out.size() < MAX_POINTS; row++) {
                for (int col = from[0]; col <= to[0] && out.size() < MAX_POINTS; col++) {
                    out.add(cells.getOrDefault(key(col, row), ""));
                }
            }
        }
        return out;
    }

    private String sheetName(String raw) {
        String name = raw.strip();
        int colon = name.indexOf(':');
        if (colon >= 0) {
            name = name.substring(0, colon);
        }
        if (name.length() >= 2 && name.startsWith("'") && name.endsWith("'")) {
            name = name.substring(1, name.length() - 1).replace("''", "'");
        }
        if (sheets.containsKey(name)) {
            return name;
        }
        return sheetsByLower.get(name.toLowerCase(Locale.ROOT));
    }

    private static int[] cell(String ref) {
        String r = ref.strip().replace("$", "");
        int col = 0;
        int i = 0;
        while (i < r.length() && Character.isLetter(r.charAt(i))) {
            col = col * 26 + (Character.toUpperCase(r.charAt(i)) - 'A' + 1);
            i++;
        }
        if (col == 0 || i == r.length() || col > 16_384) {
            return null;
        }
        try {
            int row = Integer.parseInt(r.substring(i));
            return row >= 1 && row <= 1_048_576 ? new int[] {col, row} : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static long key(int col, int row) {
        return ((long) row << 32) | (long) col;
    }

    private static Map<Long, String> cells(Document sheet, List<String> shared) {
        Map<Long, String> out = new HashMap<>();
        if (sheet == null) {
            return out;
        }
        Element data = first(sheet.getDocumentElement(), "sheetData");
        if (data == null) {
            return out;
        }
        for (Element row : children(data, "row")) {
            for (Element cell : children(row, "c")) {
                if (out.size() >= MAX_CELLS) {
                    return out;
                }
                int[] at = cell(cell.getAttribute("r"));
                if (at == null) {
                    continue;
                }
                String value = value(cell, shared);
                if (value != null) {
                    out.put(key(at[0], at[1]), value);
                }
            }
        }
        return out;
    }

    private static String value(Element cell, List<String> shared) {
        String type = cell.getAttribute("t");
        Element inline = first(cell, "is");
        if (inline != null || "inlineStr".equals(type)) {
            return inline == null ? "" : textOf(inline);
        }
        Element v = first(cell, "v");
        if (v == null) {
            return "";
        }
        String raw = v.getTextContent().strip();
        if ("s".equals(type)) {
            try {
                int index = Integer.parseInt(raw);
                return index >= 0 && index < shared.size() ? shared.get(index) : "";
            } catch (NumberFormatException e) {
                return "";
            }
        }
        if ("e".equals(type)) {
            return "";
        }
        return "b".equals(type) ? ("1".equals(raw) ? "TRUE" : "FALSE") : raw;
    }

    private static List<String> sharedStrings(Document root) {
        List<String> out = new ArrayList<>();
        if (root == null || root.getDocumentElement() == null) {
            return out;
        }
        for (Element si : children(root.getDocumentElement(), "si")) {
            out.add(textOf(si));
        }
        return out;
    }

    private static String textOf(Element root) {
        StringBuilder sb = new StringBuilder();
        collectText(root, sb);
        return sb.toString();
    }

    private static void collectText(Element e, StringBuilder sb) {
        if ("t".equals(local(e))) {
            sb.append(e.getTextContent());
            return;
        }
        for (Element k : children(e)) {
            collectText(k, sb);
        }
    }

    private static Map<String, String> relationships(Document root) {
        Map<String, String> out = new HashMap<>();
        if (root == null || root.getDocumentElement() == null) {
            return out;
        }
        for (Element rel : children(root.getDocumentElement(), "Relationship")) {
            String id = rel.getAttribute("Id");
            String target = rel.getAttribute("Target");
            if (!id.isBlank() && !target.isBlank()) {
                out.put(id, target);
            }
        }
        return out;
    }

    private static String first(Map<String, byte[]> parts, Map<String, String> rels, String fallback) {
        for (String target : rels.values()) {
            String resolved = resolve("xl", target);
            String name = normalize(resolved);
            if (name != null && name.endsWith("sharedstrings.xml") && parts.containsKey(name)) {
                return name;
            }
        }
        return fallback;
    }

    private static String resolve(String base, String target) {
        if (target == null) {
            return null;
        }
        String t = target.strip();
        if (t.startsWith("/")) {
            return t.substring(1);
        }
        return base + "/" + t;
    }

    private static boolean needed(String name) {
        return name.equals("xl/workbook.xml") || name.equals("xl/_rels/workbook.xml.rels")
                || name.equals("xl/sharedstrings.xml") || name.startsWith("xl/worksheets/");
    }

    private static String normalize(String name) {
        if (name == null) {
            return null;
        }
        String n = name.strip().replace('\\', '/');
        while (n.startsWith("./")) {
            n = n.substring(2);
        }
        if (n.startsWith("/")) {
            n = n.substring(1);
        }
        return n.toLowerCase(Locale.ROOT);
    }

    private static Document parse(byte[] part) {
        if (part == null) {
            return null;
        }
        try (InputStream in = XmlElements.limit(new ByteArrayInputStream(part), "chart workbook part",
                XmlElements.MAX_PART)) {
            return SecureXml.parse(in);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static String local(Element e) {
        String name = e.getLocalName();
        if (name != null) {
            return name;
        }
        String node = e.getNodeName();
        int colon = node.indexOf(':');
        return colon >= 0 ? node.substring(colon + 1) : node;
    }

    private static String attr(Element e, String localName) {
        String v = e.getAttributeNS(REL_NS, localName);
        if (v == null || v.isBlank()) {
            v = e.getAttribute("r:" + localName);
        }
        if (v == null || v.isBlank()) {
            v = e.getAttribute(localName);
        }
        return v == null || v.isBlank() ? null : v;
    }

    private static List<Element> children(Element parent) {
        List<Element> out = new ArrayList<>();
        NodeList kids = parent.getChildNodes();
        for (int i = 0; i < kids.getLength(); i++) {
            if (kids.item(i) instanceof Element e) {
                out.add(e);
            }
        }
        return out;
    }

    private static List<Element> children(Element parent, String name) {
        List<Element> out = new ArrayList<>();
        for (Element e : children(parent)) {
            if (local(e).equals(name)) {
                out.add(e);
            }
        }
        return out;
    }

    private static Element first(Element root, String name) {
        if (root == null) {
            return null;
        }
        if (local(root).equals(name)) {
            return root;
        }
        for (Element k : children(root)) {
            Element found = first(k, name);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static List<Element> descendants(Element root, String name) {
        List<Element> out = new ArrayList<>();
        collect(root, name, out);
        return out;
    }

    private static void collect(Element e, String name, List<Element> into) {
        if (local(e).equals(name)) {
            into.add(e);
        }
        for (Element k : children(e)) {
            collect(k, name, into);
        }
    }
}
