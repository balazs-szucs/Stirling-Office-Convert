package stirling.software.officeconvert.pdfa;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.DefaultResourceCache;
import org.apache.pdfbox.pdmodel.PDDocument;

import stirling.software.officeconvert.extract.PdfFiles;

final class Conversion {

    private Conversion() {}

    static PdfToPdfA.Result run(PDDocument doc, OutputStream out, PdfToPdfA.Options options) throws IOException {
        try {
            return convert(doc, out, options);
        } catch (RuntimeException e) {
            PdfFiles.stopIfInterrupted();
            throw new IOException("The PDF could not be made PDF/A: " + e, e);
        }
    }

    private static PdfToPdfA.Result convert(PDDocument doc, OutputStream out, PdfToPdfA.Options options)
            throws IOException {
        PdfALevel level = options.level();
        if (options.ua() != null) {
            requireTagged(doc, options.ua());
        }
        pageLimit(doc.getNumberOfPages(), options);
        Report report = new Report();
        if (doc.isEncrypted() || doc.getDocument().getEncryptionDictionary() != null) {
            doc.setAllSecurityToBeRemoved(true);
            report.warn("Removed the encryption and any password or permission restrictions, which PDF/A does not allow");
        }
        doc.getDocument().setEncryptionDictionary(null);
        if (PdfFiles.repairPageTree(doc) || PdfFiles.repairs(doc).pageTree()) {
            report.warn("Rebuilt a page tree that was not well formed");
        }
        int pages = doc.getNumberOfPages();
        pageLimit(pages, options);
        FontProgramBounds.run(doc);
        ContentFixer.salvage(ContentGraph.of(doc), report);
        if (level.tagged()) {
            try {
                Tagging.run(doc, level, report);
            } catch (LevelANotMet e) {
                level = reduced(level, options, report, e);
            }
        }
        Census census = Census.of(doc);
        var attachments = EmbeddedFiles.run(doc, level, report);
        Signatures.run(doc, census, report);
        Interactive.run(doc, level, report);
        ObjectMetadata.run(doc, census, level, report);
        if (level.part() == 4) {
            ActualTexts.run(doc, report);
        }
        if (level.part() == 1) {
            OptionalContentRemoval.run(doc, report);
        } else {
            OptionalContent.configure(doc, level);
        }
        PdfFiles.stopIfInterrupted();
        PageSize.run(doc, level, report);
        Limits.names(doc, level, report);
        ContentGraph graph = ContentGraph.of(doc);
        FontUsage usage = new FontUsage();
        DeviceColours colours = new DeviceColours();
        DeviceNReduction.run(doc, census, graph, level, report);
        SpotColours.run(doc, census, level, report);
        FontFixer.repairSubtypes(graph, report);
        FontFixer.dropUnreadable(graph, report);
        ContentFixer.run(graph, level, report, usage, colours);
        FontFixer.run(doc, usage, level, options::fontLibrary, report);
        doc.setResourceCache(new DefaultResourceCache());
        SilentGlyphs.run(graph, usage.silent(), level);
        TransferBaking.run(doc, graph, report, colours);
        PdfFiles.stopIfInterrupted();
        FontCompaction compaction = new FontCompaction(doc, usage, level);
        CosWalk.Visitor jpx = JpxImages.visitor(doc, level, report);
        StreamFixer.run(doc, level, report, attachments, b -> {
            compaction.collect(b);
            jpx.visit(b);
        });
        compaction.run();
        if (level.part() == 1) {
            Transparency.run(doc, options.flattenDpi(), report);
        }
        if (level.tagged()) {
            try {
                StructureCheck.run(doc, level, report);
            } catch (LevelANotMet e) {
                level = reduced(level, options, report, e);
            }
        }
        graph = ContentGraph.of(doc);
        BigDictionaries.run(doc, census, graph, level, report);
        WideStructure.run(doc, level, report);
        ColourFixer.run(doc, graph, level, report, colours, Limits.prepare(doc, level, report));
        if (level.part() == 4) {
            BlendingProfiles.run(doc, graph, report);
        }
        StructureSlimming.run(doc);
        Metadata.run(doc, level, options.ua());
        if (options.ua() != null) {
            report.unverified("Stamped the " + options.ua().label() + " identification (pdfuaid:part="
                    + options.ua().part() + ", rev=" + options.ua().rev()
                    + ") as requested; the other PDF/UA rules (namespaces, structure destinations, annotations,"
                    + " lists, notes) are not checked, so validate the file as " + options.ua().label()
                    + " before relying on the claim");
        }
        PdfFiles.stopIfInterrupted();
        save(doc, out, level);
        return new PdfToPdfA.Result(options.level(), pages, report.warnings(), report.flattenedPages(),
                report.substitutedFonts(), level, report.unverified(), options.ua());
    }

    private static PdfALevel reduced(PdfALevel level, PdfToPdfA.Options options, Report report, LevelANotMet e)
            throws LevelANotMet {
        if (!options.levelFallback()) {
            throw e;
        }
        PdfALevel to = level.untagged();
        String reason = e.getMessage().replaceFirst("; use level b or u$", "");
        report.warn("Converted to " + to.label() + " instead of the requested " + level.label() + ": " + reason);
        return to;
    }

    /** A PDF/UA claim is stamped only on a tagged PDF: a structure tree that refers to marked content (or to an
     * annotation object). This is a presence check, not a PDF/UA validation; the tree may still break the
     * PDF/UA rules the converter does not check. */
    private static void requireTagged(PDDocument doc, PdfUALevel ua) throws IOException {
        COSDictionary root = ContentGraph.dict(doc.getDocumentCatalog().getCOSObject()
                .getDictionaryObject(COSName.STRUCT_TREE_ROOT));
        if (root == null) {
            throw new IOException("A " + ua.label() + " claim needs a tagged PDF, and this PDF has no structure"
                    + " tree, so no pdfuaid was stamped; tag the PDF first, or convert with --pdfa 4 without --ua");
        }
        StructTree tree = StructTree.read(root);
        if (tree.mcrs.isEmpty() && tree.objrs.isEmpty()) {
            throw new IOException("A " + ua.label() + " claim needs a tagged PDF, and this PDF's structure tree"
                    + " refers to no marked content, so no pdfuaid was stamped; tag the PDF first, or convert"
                    + " with --pdfa 4 without --ua");
        }
    }

    private static void pageLimit(int pages, PdfToPdfA.Options options) throws IOException {
        if (pages == 0) {
            throw new IOException("The PDF has no pages");
        }
        if (options.maxPages() > 0 && pages > options.maxPages()) {
            throw new IOException("The PDF has " + pages + " pages, more than the limit of " + options.maxPages());
        }
    }

    private static void save(PDDocument doc, OutputStream out, PdfALevel level) throws IOException {
        doc.setVersion(level.pdfVersion());
        doc.getDocumentCatalog().getCOSObject().removeItem(COSName.VERSION);
        COSArray id = doc.getDocument().getDocumentID();
        if (id == null || id.size() != 2 || !(id.getObject(0) instanceof COSString)
                || !(id.getObject(1) instanceof COSString)) {
            byte[] h = digest(doc);
            COSArray a = new COSArray();
            a.add(new COSString(h));
            a.add(new COSString(h));
            doc.getDocument().setDocumentID(a);
        }
        PdfWriter.write(doc, out, level);
    }

    private static byte[] digest(PDDocument doc) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            md.update(String.valueOf(doc.getNumberOfPages()).getBytes(StandardCharsets.US_ASCII));
            md.update(String.valueOf(System.nanoTime()).getBytes(StandardCharsets.US_ASCII));
            return md.digest();
        } catch (NoSuchAlgorithmException e) {
            return new byte[16];
        }
    }
}
