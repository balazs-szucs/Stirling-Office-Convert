package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AcroFormPruneTest {

    @TempDir
    Path dir;

    private static final String TRIO = "/synth/acroform-prune/";

    private static final Set<String> KEPT_TEXT = Set.of("live", "live2", "mergedlive", "hiddenlive", "group.live",
            "nowidget");

    private static final Set<String> PRUNED = Set.of("orphan", "orphanmerged", "orphanpage", "group.orphan");

    @Test
    void orphanFieldsArePrunedAndWidgetBackedFieldsKeepTheirValues() throws Exception {
        Path in = fixture("input.pdf");
        Map<String, String> before = values(in);
        assertEquals(Set.of("LIVE-VALUE", "LIVE2-VALUE", "MERGED-LIVE", "HIDDEN-LIVE", "GROUP-LIVE",
                "NOWIDGET-VALUE"), Set.copyOf(before.values()));

        Path out = dir.resolve("optimized.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out,
                PdfOptimizer.Options.defaults().alwaysRewrite(true));

        assertTrue(result.rewritten());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("Dropped 4 orphan AcroForm fields")),
                "the warning must carry the dropped-field count: " + result.warnings());
        // Measured on this fixture: 9,862 bytes with the orphan fields kept, 1,214 with them pruned.
        assertTrue(Files.size(out) < 3_000, Files.size(out) + " vs input " + Files.size(in));
        assertEquals(before, values(out));
        assertEquals(5, annotWidgets(out, 0));
        assertEquals(1, annotWidgets(out, 1));

        Map<String, String> fields = fieldValues(out);
        for (String kept : KEPT_TEXT) {
            assertTrue(fields.containsKey(kept), "kept field missing: " + kept + " in " + fields.keySet());
        }
        assertTrue(fields.containsKey("sigfield"), "widgetless signature field kept: " + fields.keySet());
        for (String gone : PRUNED) {
            assertFalse(fields.containsKey(gone), "orphan field survived: " + gone);
        }
        assertTrue(parentOnlyValue(out).equals("PARENT-ONLY-VALUE"),
                "field named only by a page widget's /Parent must be kept");
        assertFalse(rawContains(out, "ORPHANMERGED-"), "orphan merged field value still in file");
        assertFalse(rawContains(out, "GROUP-ORPHAN-"), "orphan subfield value still in file");
    }

    @Test
    void trioOutputMatchesAFreshOptimize() throws Exception {
        Path in = fixture("input.pdf");
        Path trio = fixture("output.pdf");
        assertTrue(Files.size(trio) < Files.size(in), Files.size(trio) + " vs input " + Files.size(in));

        Path out = dir.resolve("fresh.pdf");
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults().alwaysRewrite(true));
        assertEquals(Files.size(trio), Files.size(out));
        assertEquals(-1, Files.mismatch(trio, out));
        assertEquals(values(in), values(trio));
        Map<String, String> fields = fieldValues(trio);
        for (String gone : PRUNED) {
            assertFalse(fields.containsKey(gone), "trio output kept orphan: " + gone);
        }
        for (String kept : KEPT_TEXT) {
            assertTrue(fields.containsKey(kept), "trio output lost field: " + kept);
        }
    }

    @Test
    void fieldsStayWhenAnXfaStreamMightNameThem() throws Exception {
        Path in = rawForm(true, false);
        Path out = dir.resolve("xfa-out.pdf");
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults().alwaysRewrite(true));
        assertTrue(fieldValues(out).containsKey("orphan"), "XFA forms are never pruned");
    }

    @Test
    void fieldsStayWhenPageAnnotationsCannotBeFollowed() throws Exception {
        Path in = rawForm(false, true);
        Path out = dir.resolve("broken-annots-out.pdf");
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults().alwaysRewrite(true));
        assertTrue(fieldValues(out).containsKey("orphan"), "unreadable page annotations keep every field");
    }

    private Path rawForm(boolean xfa, boolean brokenAnnots) throws Exception {
        RawPdf r = new RawPdf();
        r.add("<</Type/Catalog/Pages 2 0 R/AcroForm 9 0 R>>");
        r.add("<</Type/Pages/Kids[3 0 R]/Count 1>>");
        r.add(brokenAnnots ? "<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]/Annots[5 0 R 7]>>"
                : "<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]/Annots[5 0 R]>>");
        r.add(RawPdf.stream("", " "));
        r.add("<</Type/Annot/Subtype/Widget/Rect[0 0 50 20]/Parent 6 0 R/P 3 0 R>>");
        r.add("<</FT/Tx/T(live)/V(LIVE)/Kids[5 0 R]>>");
        r.add("<</FT/Tx/T(orphan)/V(ORPHAN)/Kids[8 0 R]>>");
        r.add("<</Type/Annot/Subtype/Widget/Rect[0 0 50 20]/Parent 7 0 R>>");
        r.add(xfa ? "<</Fields[6 0 R 7 0 R]/XFA[(xdp) 10 0 R]>>" : "<</Fields[6 0 R 7 0 R]>>");
        r.add(RawPdf.stream("", "<xdp/>"));
        return r.write(dir, xfa ? "xfa" : "direct");
    }

    private Path fixture(String name) throws Exception {
        Path target = dir.resolve(name);
        try (InputStream in = AcroFormPruneTest.class.getResourceAsStream(TRIO + name)) {
            assertNotNull(in, "missing fixture " + TRIO + name);
            Files.copy(in, target);
        }
        return target;
    }

    private static Map<String, String> values(Path pdf) throws Exception {
        Map<String, String> found = new TreeMap<>();
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDAcroForm form = doc.getDocumentCatalog().getAcroForm();
            assertNotNull(form, "AcroForm");
            for (String name : KEPT_TEXT) {
                var field = form.getField(name);
                assertNotNull(field, "field " + name);
                found.put(name, String.valueOf(((PDTextField) field).getValue()));
            }
        }
        return found;
    }

    private static int annotWidgets(Path pdf, int page) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            COSArray annots = doc.getPage(page).getCOSObject().getCOSArray(COSName.ANNOTS);
            return annots == null ? 0 : annots.size();
        }
    }

    private static boolean rawContains(Path pdf, String needle) throws Exception {
        return new String(Files.readAllBytes(pdf), java.nio.charset.StandardCharsets.ISO_8859_1).contains(needle);
    }

    private static Map<String, String> fieldValues(Path pdf) throws Exception {
        Map<String, String> found = new LinkedHashMap<>();
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
            COSDictionary acro = resolved(catalog.getItem(COSName.ACRO_FORM));
            if (acro == null) {
                return found;
            }
            COSArray fields = resolvedArray(acro.getItem(COSName.FIELDS));
            if (fields != null) {
                for (COSBase f : fields) {
                    walkField(resolved(f), "", found, new ArrayDeque<>());
                }
            }
        }
        return found;
    }

    private static void walkField(COSDictionary field, String prefix, Map<String, String> found,
            ArrayDeque<COSDictionary> path) {
        if (field == null || path.contains(field)) {
            return;
        }
        path.add(field);
        String name = field.getString(COSName.T);
        String fq = name == null || name.isEmpty() ? prefix : prefix.isEmpty() ? name : prefix + "." + name;
        COSBase v = field.getItem(COSName.V);
        if (v instanceof COSString s && !fq.isEmpty()) {
            found.put(fq, s.getString());
        } else if (fq != null && !fq.isEmpty() && field.containsKey(COSName.T)) {
            // Widgetless fields (e.g. an unsigned signature field) have no /V yet are still fields.
            found.putIfAbsent(fq, "");
        }
        COSArray kids = resolvedArray(field.getItem(COSName.KIDS));
        if (kids != null) {
            for (COSBase kid : kids) {
                COSDictionary k = resolved(kid);
                if (k != null && !COSName.WIDGET.equals(k.getCOSName(COSName.SUBTYPE))) {
                    walkField(k, fq, found, path);
                }
            }
        }
        path.removeLast();
    }

    private static String parentOnlyValue(Path pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            for (var ref : doc.getDocument().getXrefTable().keySet()) {
                COSBase b = doc.getDocument().getObjectFromPool(ref).getObject();
                if (b instanceof COSDictionary d && "parentonly".equals(d.getString(COSName.T))) {
                    return d.getString(COSName.V);
                }
            }
        }
        return null;
    }

    private static COSDictionary resolved(COSBase b) {
        COSBase v = b instanceof COSObject o ? o.getObject() : b;
        return v instanceof COSDictionary d && !(v instanceof org.apache.pdfbox.cos.COSStream) ? d : null;
    }

    private static COSArray resolvedArray(COSBase b) {
        COSBase v = b instanceof COSObject o ? o.getObject() : b;
        return v instanceof COSArray a ? a : null;
    }
}
