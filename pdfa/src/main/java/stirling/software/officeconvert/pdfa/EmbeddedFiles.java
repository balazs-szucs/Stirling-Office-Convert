package stirling.software.officeconvert.pdfa;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode;
import org.apache.pdfbox.pdmodel.PDPage;

final class EmbeddedFiles {

    private static final COSName FILE_ATTACHMENT = COSName.getPDFName("FileAttachment");

    private static final COSName AF = COSName.getPDFName("AF");

    private static final COSName AF_RELATIONSHIP = COSName.getPDFName("AFRelationship");

    private static final COSName UNSPECIFIED = COSName.getPDFName("Unspecified");

    private static final Map<String, String> MIME = Map.ofEntries(Map.entry("pdf", "application/pdf"),
            Map.entry("xml", "application/xml"), Map.entry("txt", "text/plain"), Map.entry("csv", "text/csv"),
            Map.entry("json", "application/json"), Map.entry("png", "image/png"), Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"), Map.entry("htm", "text/html"), Map.entry("html", "text/html"),
            Map.entry("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"));

    private final PDDocument doc;

    private final PdfALevel level;

    private final Report report;

    private final List<COSDictionary> associated = new ArrayList<>();

    private final Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());

    private final Map<COSDictionary, Boolean> decisions = new IdentityHashMap<>();

    private final Map<COSStream, Boolean> compatible = new IdentityHashMap<>();

    private final AttachedPdfA.Budget budget = new AttachedPdfA.Budget();

    private final List<COSDictionary> retained = new ArrayList<>();

    private EmbeddedFiles(PDDocument doc, PdfALevel level, Report report) {
        this.doc = doc;
        this.level = level;
        this.report = report;
    }

    static Set<COSStream> run(PDDocument doc, PdfALevel level, Report report) throws IOException {
        EmbeddedFiles files = new EmbeddedFiles(doc, level, report);
        files.run();
        Set<COSStream> payloads = Collections.newSetFromMap(new IdentityHashMap<>());
        for (COSDictionary spec : files.retained) {
            COSDictionary ef = ContentGraph.dict(spec.getDictionaryObject(COSName.EF));
            for (COSBase value : ef.getValues()) {
                COSBase actual = value instanceof COSObject object ? object.getObject() : value;
                if (actual instanceof COSStream stream) {
                    payloads.add(stream);
                }
            }
        }
        return payloads;
    }

    private void run() throws IOException {
        COSDictionary cat = doc.getDocumentCatalog().getCOSObject();
        List<COSDictionary> specifications = new ArrayList<>();
        List<COSDictionary> associations = new ArrayList<>();
        List<COSDictionary> associationOwners = new ArrayList<>();
        CosWalk.walk(doc, b -> {
            if (b instanceof COSDictionary d) {
                if (level.part() < 3) {
                    associations.add(d);
                }
                if (level.part() == 4 && d.containsKey(AF)) {
                    associationOwners.add(d);
                }
                if (d.containsKey(COSName.EF)) {
                    specifications.add(d);
                } else if (level.part() == 3 && COSName.FILESPEC.equals(d.getCOSName(COSName.TYPE))) {
                    d.removeItem(COSName.TYPE);
                }
            }
        });
        for (COSDictionary owner : associations) {
            owner.removeItem(AF);
        }
        for (COSDictionary fs : specifications) {
            if (!keep(fs)) {
                fs.removeItem(COSName.EF);
                if (level.part() == 3) {
                    fs.removeItem(COSName.TYPE);
                }
                report.warn("Removed an embedded file that could not be retained safely for " + level.label());
            } else {
                retained.add(fs);
            }
        }
        COSDictionary names = ContentGraph.dict(cat.getDictionaryObject(COSName.NAMES));
        if (names != null && names.getDictionaryObject(COSName.EMBEDDED_FILES) != null) {
            COSDictionary tree = ContentGraph.dict(names.getDictionaryObject(COSName.EMBEDDED_FILES));
            if (level.part() == 1) {
                names.removeItem(COSName.EMBEDDED_FILES);
                report.warn("Removed the embedded files, which PDF/A-1 does not allow");
            } else if (tree != null) {
                prune(tree, new Visits(), 0);
                // An EmbeddedFiles tree emptied by pruning is removed, except at PDF/A-4f where
                // ensureEmbeddedFilesNameTree() below requires the key to stay present (empty).
                if (!(level.part() == 4 && "F".equals(level.conformance()))) {
                    COSArray pairs = ContentGraph.array(tree.getDictionaryObject(COSName.NAMES));
                    COSArray kids = ContentGraph.array(tree.getDictionaryObject(COSName.KIDS));
                    if (pairs != null && pairs.size() == 0 && (kids == null || kids.size() == 0)) {
                        names.removeItem(COSName.EMBEDDED_FILES);
                    }
                }
            }
        }
        for (PDPage page : doc.getPages()) {
            COSArray annots = ContentGraph.array(page.getCOSObject().getDictionaryObject(COSName.ANNOTS));
            if (annots == null) {
                continue;
            }
            COSArray kept = new COSArray();
            for (int i = 0; i < annots.size(); i++) {
                COSDictionary a = ContentGraph.dict(annots.getObject(i));
                if (a != null && FILE_ATTACHMENT.equals(a.getCOSName(COSName.SUBTYPE))) {
                    COSDictionary fs = ContentGraph.dict(a.getDictionaryObject(COSName.FS));
                    if (fs == null || !keep(fs)) {
                        report.warn("Removed a file attachment annotation, as " + level.label()
                                + " allows only " + (level.part() >= 3 ? "attached files with a file specification"
                                : "PDF/A attachments"));
                        continue;
                    }
                }
                kept.add(annots.get(i));
            }
            if (kept.size() != annots.size()) {
                page.getCOSObject().setItem(COSName.ANNOTS, kept);
            }
        }
        if (level.part() == 3 && !associated.isEmpty()) {
            COSArray af = ContentGraph.array(cat.getDictionaryObject(AF));
            if (af == null) {
                af = new COSArray();
                cat.setItem(AF, af);
            }
            Set<COSDictionary> have = Collections.newSetFromMap(new IdentityHashMap<>());
            for (int i = 0; i < af.size(); i++) {
                COSDictionary d = ContentGraph.dict(af.getObject(i));
                if (d != null) {
                    have.add(d);
                }
            }
            for (COSDictionary fs : associated) {
                if (have.add(fs)) {
                    af.add(fs);
                }
            }
        } else if (level.part() < 3) {
            cat.removeItem(AF);
        }
        if (level.part() == 4) {
            // An association must not outlive the embedded file it points to.
            Set<COSDictionary> keptSpecs = Collections.newSetFromMap(new IdentityHashMap<>());
            keptSpecs.addAll(retained);
            for (COSDictionary owner : associationOwners) {
                COSArray af = ContentGraph.array(owner.getDictionaryObject(AF));
                if (af == null) {
                    continue;
                }
                COSArray keptAf = new COSArray();
                for (int i = 0; i < af.size(); i++) {
                    COSDictionary d = ContentGraph.dict(af.getObject(i));
                    if (d != null && keptSpecs.contains(d)) {
                        keptAf.add(af.get(i));
                    }
                }
                if (keptAf.size() == 0) {
                    owner.removeItem(AF);
                } else if (keptAf.size() != af.size()) {
                    owner.setItem(AF, keptAf);
                }
            }
        }
        if (level.part() == 4 && "F".equals(level.conformance())) {
            ensureEmbeddedFilesNameTree();
        }
        if (level.part() > 1) {
            AttachmentNames.retain(doc, retained);
        }
    }

    /** PDF/A-4f requires the EmbeddedFiles name tree key even when no file is retained. */
    private void ensureEmbeddedFilesNameTree() throws IOException {
        PDDocumentNameDictionary names = doc.getDocumentCatalog().getNames();
        if (names == null) {
            names = new PDDocumentNameDictionary(doc.getDocumentCatalog());
        }
        if (names.getEmbeddedFiles() == null) {
            PDEmbeddedFilesNameTreeNode tree = new PDEmbeddedFilesNameTreeNode();
            tree.setNames(Map.of());
            names.setEmbeddedFiles(tree);
            doc.getDocumentCatalog().setNames(names);
        }
    }

    private void prune(COSDictionary node, Visits visits, int depth) throws IOException {
        if (depth > 64 || !visits.first(node)) {
            return;
        }
        COSArray pairs = ContentGraph.array(node.getDictionaryObject(COSName.NAMES));
        if (pairs != null) {
            COSArray out = new COSArray();
            for (int i = 0; i + 1 < pairs.size(); i += 2) {
                COSDictionary fs = ContentGraph.dict(pairs.getObject(i + 1));
                if (fs != null && keep(fs)) {
                    out.add(pairs.get(i));
                    out.add(pairs.get(i + 1));
                } else {
                    report.warn("Removed an embedded file, as " + level.label() + " allows only "
                            + (level.part() == 3 ? "files with a file specification" : "PDF/A attachments"));
                }
            }
            node.setItem(COSName.NAMES, out);
        }
        COSArray kids = ContentGraph.array(node.getDictionaryObject(COSName.KIDS));
        if (kids != null) {
            for (int i = 0; i < kids.size(); i++) {
                COSDictionary k = ContentGraph.dict(kids.getObject(i));
                if (k != null) {
                    prune(k, visits, depth + 1);
                }
            }
        }
    }

    private boolean keep(COSDictionary fs) throws IOException {
        Boolean known = decisions.get(fs);
        if (known != null) {
            return known;
        }
        boolean allowed = specification(fs);
        decisions.put(fs, allowed);
        return allowed;
    }

    private boolean specification(COSDictionary fs) throws IOException {
        COSDictionary ef = ContentGraph.dict(fs.getDictionaryObject(COSName.EF));
        if (level.part() == 1) {
            return false;
        }
        if (ef == null) {
            return false;
        }
        if (level.part() == 2 || level.part() == 4 && level.conformance().isEmpty()) {
            for (COSName key : new ArrayList<>(ef.keySet())) {
                COSBase embedded = ef.getDictionaryObject(key);
                if (!(embedded instanceof COSStream stream) || !compatible(stream)) {
                    ef.removeItem(key);
                    report.warn("Removed an embedded file variant that is not a verified PDF/A attachment for "
                            + level.label());
                }
            }
        }
        COSStream file = null;
        for (COSName key : List.of(COSName.UF, COSName.F, COSName.UNIX, COSName.DOS, COSName.MAC)) {
            if (ef.getDictionaryObject(key) instanceof COSStream stream) {
                file = stream;
                break;
            }
        }
        if (file == null) {
            for (COSBase value : ef.getValues()) {
                COSBase actual = value instanceof COSObject object ? object.getObject() : value;
                if (actual instanceof COSStream stream) {
                    file = stream;
                    break;
                }
            }
        }
        if (file == null) {
            return false;
        }
        if (!(ef.getDictionaryObject(COSName.F) instanceof COSStream)) {
            ef.setItem(COSName.F, file);
        }
        if (!(ef.getDictionaryObject(COSName.UF) instanceof COSStream)) {
            ef.setItem(COSName.UF, file);
        }
        fs.setItem(COSName.TYPE, COSName.FILESPEC);
        String name = fileName(fs);
        if (!(fs.getDictionaryObject(COSName.F) instanceof COSString f) || f.getString().isBlank()) {
            fs.setString(COSName.F, name);
        }
        if (!(fs.getDictionaryObject(COSName.UF) instanceof COSString uf) || uf.getString().isBlank()) {
            fs.setString(COSName.UF, name);
        }
        if (level.part() >= 3) {
            if (!(fs.getDictionaryObject(AF_RELATIONSHIP) instanceof COSName)) {
                fs.setItem(AF_RELATIONSHIP, UNSPECIFIED);
            }
            for (COSBase value : ef.getValues()) {
                COSBase embedded = value instanceof COSObject object ? object.getObject() : value;
                if (embedded instanceof COSStream stream) {
                    if (!(stream.getDictionaryObject(COSName.SUBTYPE) instanceof COSName mime)
                            || !mime.getName().matches("[-\\w+.]+/[-\\w+.]+")) {
                        stream.setItem(COSName.SUBTYPE, COSName.getPDFName(mime(name)));
                    }
                    if (level.part() == 3) {
                        modificationDate(stream);
                    }
                }
            }
            if (level.part() == 4) {
                return true;
            }
            if (seen.add(fs)) {
                associated.add(fs);
            }
        }
        return true;
    }

    private boolean compatible(COSStream stream) throws IOException {
        Boolean known = compatible.get(stream);
        if (known == null) {
            try {
                known = AttachedPdfA.check(stream, level.part() == 4, budget);
            } catch (AttachedPdfA.Spent e) {
                known = false;
            }
            compatible.put(stream, known);
        }
        return known;
    }

    private static void modificationDate(COSStream stream) {
        COSDictionary params = ContentGraph.dict(stream.getDictionaryObject(COSName.PARAMS));
        if (params == null) {
            params = new COSDictionary();
            stream.setItem(COSName.PARAMS, params);
        }
        if (params.getDictionaryObject(COSName.MOD_DATE) == null) {
            params.setDate(COSName.MOD_DATE, java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")));
        }
    }

    static String fileName(COSDictionary fs) {
        for (COSName k : List.of(COSName.UF, COSName.F, COSName.UNIX, COSName.DOS, COSName.MAC)) {
            COSBase v = fs.getDictionaryObject(k);
            if (v instanceof COSString s && !s.getString().isBlank()) {
                return s.getString();
            }
        }
        return "attachment";
    }

    private static String mime(String name) {
        int dot = name.lastIndexOf('.');
        String ext = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        return MIME.getOrDefault(ext, "application/octet-stream");
    }
}
