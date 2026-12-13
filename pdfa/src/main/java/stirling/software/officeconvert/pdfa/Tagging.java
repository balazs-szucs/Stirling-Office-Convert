package stirling.software.officeconvert.pdfa;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;

final class Tagging {

    static final Set<String> STANDARD = Set.of("Document", "Part", "Art", "Sect", "Div", "BlockQuote", "Caption",
            "TOC", "TOCI", "Index", "NonStruct", "Private", "P", "H", "H1", "H2", "H3", "H4", "H5", "H6", "L", "LI",
            "Lbl", "LBody", "Table", "TR", "TH", "TD", "THead", "TBody", "TFoot", "Span", "Quote", "Note", "Reference",
            "BibEntry", "Code", "Link", "Annot", "Ruby", "RB", "RT", "RP", "Warichu", "WT", "WP", "Figure", "Formula",
            "Form");

    private static final Set<String> SINCE_PDF_15 = Set.of("THead", "TBody", "TFoot", "Annot", "Ruby", "RB", "RT",
            "RP", "Warichu", "WT", "WP");

    private static final Pattern LANGUAGE = Pattern.compile("[A-Za-z]{1,8}(-[A-Za-z0-9]{1,8})*");

    private static final COSName ROLE_MAP = COSName.getPDFName("RoleMap");

    private static final COSName MARKED = COSName.getPDFName("Marked");

    private Tagging() {}

    static Set<String> standard(PdfALevel level) {
        if (level.part() > 1) {
            return STANDARD;
        }
        Set<String> s = new HashSet<>(STANDARD);
        s.removeAll(SINCE_PDF_15);
        return s;
    }

    static StructTree run(PDDocument doc, PdfALevel level, Report report) throws IOException {
        Set<String> standard = standard(level);
        COSDictionary cat = doc.getDocumentCatalog().getCOSObject();
        COSDictionary root = ContentGraph.dict(cat.getDictionaryObject(COSName.STRUCT_TREE_ROOT));
        if (root == null) {
            throw new LevelANotMet("The PDF has no tagged structure, which PDF/A level a needs; use level b or u");
        }
        COSDictionary mark = ContentGraph.dict(cat.getDictionaryObject(COSName.MARK_INFO));
        if (mark == null) {
            mark = new COSDictionary();
            cat.setItem(COSName.MARK_INFO, mark);
        }
        mark.setBoolean(MARKED, true);
        language(cat, report);
        CosWalk.walk(doc, b -> {
            if (b instanceof COSDictionary dictionary) {
                language(dictionary, report);
            }
        });
        StructTree tree = StructTree.readForTagging(root);
        boolean refreshed = false;
        for (COSDictionary e : tree.taggedDicts) {
            if (!(e.getDictionaryObject(COSName.S) instanceof COSName)
                    && COSName.STRUCT_ELEM.equals(e.getCOSName(COSName.TYPE))) {
                e.setName(COSName.S, "NonStruct");
                report.warn("Gave a structure element without a valid type the NonStruct type");
            }
            COSBase lang = e.getDictionaryObject(COSName.LANG);
            language(e, report);
            refreshed |= lang != null && e.getDictionaryObject(COSName.LANG) == null;
        }
        Set<String> types = tree.types;
        COSDictionary roles = ContentGraph.dict(root.getDictionaryObject(ROLE_MAP));
        if (roles == null) {
            roles = new COSDictionary();
            root.setItem(ROLE_MAP, roles);
            refreshed = true;
        }
        for (COSName k : new ArrayList<>(roles.keySet())) {
            if (standard.contains(k.getName())) {
                roles.removeItem(k);
                refreshed = true;
            }
        }
        for (String type : types) {
            if (!standard.contains(type) && !resolves(roles, type, standard)) {
                roles.setName(type, "NonStruct");
                refreshed = true;
                report.warn("Mapped the structure type %s, which has no standard meaning in " + level.label()
                        + ", to NonStruct", type);
            }
        }
        // The index recorded each element under the type Tagging's fixes above give it, so only a
        // role-map change (or a language removal the whole-document pass missed) can stale the
        // role-resolved views; refresh() recomputes those from the recorded elements.
        if (refreshed) {
            tree.refresh();
        }
        return tree;
    }

    private static boolean resolves(COSDictionary roles, String type, Set<String> standard) {
        Set<String> visited = new HashSet<>();
        String t = type;
        while (visited.add(t)) {
            if (standard.contains(t)) {
                return true;
            }
            if (!(roles.getDictionaryObject(COSName.getPDFName(t)) instanceof COSName next)) {
                return false;
            }
            t = next.getName();
        }
        return false;
    }

    static void language(COSDictionary d, Report report) {
        COSBase lang = d.getDictionaryObject(COSName.LANG);
        if (lang == null) {
            return;
        }
        if (!(lang instanceof COSString s) || !LANGUAGE.matcher(s.getString().strip()).matches()) {
            d.removeItem(COSName.LANG);
            report.warn("Removed a language tag that is not a valid language identifier");
        }
    }
}
