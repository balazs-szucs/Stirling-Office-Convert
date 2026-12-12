package stirling.software.officeconvert.pdfa;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import org.apache.pdfbox.cos.COSArray;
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
        Metadata.run(doc, level);
        PdfFiles.stopIfInterrupted();
        save(doc, out, level);
        return new PdfToPdfA.Result(options.level(), pages, report.warnings(), report.flattenedPages(),
                report.substitutedFonts(), level, report.unverified());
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
        doc.getDocument().setDocumentID(documentId(doc));
        PdfWriter.write(doc, out, level);
    }

    /**
     * Trailer {@code /ID} for the rewrite, element by element: element 0 is the permanent
     * identifier and element 1 the revision identifier. A usable element (a non-empty byte
     * string, of any length) is kept byte-for-byte, so a document keeps its permanent identity
     * and short or long identifiers are never padded or truncated to 16 bytes, that length
     * applies only to identifiers minted here. A broken element 1 alone is minted afresh
     * without touching a usable element 0. When element 0 is unusable the document has no
     * permanent identifier to keep, so both elements are minted equal, as at creation.
     * Encryption has already been stripped by the time this runs, so minting cannot
     * invalidate a key: for R &le; 4 the key derivation consumes element 0, which is exactly
     * why a usable element 0 must never be rewritten on a path that keeps encryption.
     */
    private static COSArray documentId(PDDocument doc) {
        COSArray id = doc.getDocument().getDocumentID();
        COSString first = usable(id, 0);
        COSArray pair = new COSArray();
        if (first == null) {
            byte[] h = digest(doc);
            pair.add(new COSString(h));
            pair.add(new COSString(h));
            return pair;
        }
        pair.add(first);
        COSString second = usable(id, 1);
        pair.add(second != null ? second : new COSString(digest(doc)));
        return pair;
    }

    private static COSString usable(COSArray id, int index) {
        if (id == null || id.size() <= index || !(id.getObject(index) instanceof COSString s)
                || s.getBytes().length == 0) {
            return null;
        }
        return s;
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
