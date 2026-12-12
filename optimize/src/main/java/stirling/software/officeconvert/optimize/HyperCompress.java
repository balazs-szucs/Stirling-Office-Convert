package stirling.software.officeconvert.optimize;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.text.PDFTextStripper;

import stirling.software.officeconvert.extract.BrotliBudget;
import stirling.software.officeconvert.extract.PdfFiles;

/** Hyper Compress-compatible engine (clean-room SPEC): the gating state machine (unlock, signed, PDF/A), per-preset */
public final class HyperCompress {

    public enum ErrorCode {
        DECRYPT_FAILED, ENGINE_ERROR, TIMEOUT, CANCELLED
    }

    public static final class HyperException extends IOException {
        private final ErrorCode code;

        public HyperException(ErrorCode code, String message) {
            super(message);
            this.code = code;
        }

        public HyperException(ErrorCode code, String message, Throwable cause) {
            super(message, cause);
            this.code = code;
        }

        public ErrorCode code() {
            return code;
        }
    }

    public record PdfaLevel(int part, String conformance) {}

    public record Result(long originalSize, long compressedSize, boolean signed, boolean signaturesRemoved,
            PdfaLevel pdfa, boolean pdfaPreserved, Boolean metTarget, List<String> warnings,
            boolean encryptionRemoved, boolean encryptionPreserved, boolean originalKept, Long targetSizeBytes,
            int engineRuns) {

        public Result {
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }
    }

    // Verbatim warning strings (SPEC §11.2).
    static final String W_RASTERIZE_TEXT = "rasterize skipped: document has a text layer";
    static final String W_SIGNATURES_REMOVED = "digital signatures removed so the document could be compressed";
    static final String W_REPORT = "report unavailable: the PDF structure could not be read";
    static final String W_VAL = "output validation failed: the original was kept";
    static final String W_ENC = "encryption removed: the file had only an owner password and could not be"
            + " re-encrypted, so the output is not encrypted";

    private static final Pattern PDFA_PART =
            Pattern.compile("pdfaid:part(?:\\s*=\\s*[\"']\\s*|\\s*>\\s*)(\\d)");
    private static final Pattern PDFA_CONF =
            Pattern.compile("pdfaid:conformance(?:\\s*=\\s*[\"']\\s*|\\s*>\\s*)([A-Za-z0-9])");
    // Element form carrying attributes, e.g. <pdfaid:part rdf:datatype="...">2</pdfaid:part>.
    private static final Pattern PDFA_PART_ELEM =
            Pattern.compile("pdfaid:part(?:\\s[^>]*)?>\\s*(\\d)");
    private static final Pattern PDFA_CONF_ELEM =
            Pattern.compile("pdfaid:conformance(?:\\s[^>]*)?>\\s*([A-Za-z0-9])");
    private static final Pattern PDFA_PART_PROP =
            Pattern.compile("(?s)(<pdfaid:part[\\s>]|<rdf:Description[^>]*pdfaid:part\\s*=)[^<]*?(/?>|</rdf:Description>)");
    private static final COSName EMBEDDED_FILES = COSName.getPDFName("EmbeddedFiles");
    private static final COSName STRUCT_TREE_ROOT = COSName.getPDFName("StructTreeRoot");
    private static final COSName PERMS = COSName.getPDFName("Perms");
    private static final COSName DOC_MDP = COSName.getPDFName("DocMDP");
    private static final COSName BYTE_RANGE = COSName.getPDFName("ByteRange");

    private HyperCompress() {}

    /** Normalises a supplied password per SPEC §4.1: text before first line break; empty = none. */
    static String normalisePassword(String password) {
        if (password == null) {
            return null;
        }
        int cut = password.length();
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            if (c == '\n' || c == '\r') {
                cut = i;
                break;
            }
        }
        String v = password.substring(0, cut);
        return v.isEmpty() ? null : v;
    }

    /** @return true for an unencrypted file or a correct password, false for a wrong password or a non-PDF file; throws only */
    public static boolean verifyPassword(Path pdf, String password) throws IOException {
        Objects.requireNonNull(pdf, "pdf");
        if (!Files.exists(pdf)) {
            throw new HyperException(ErrorCode.ENGINE_ERROR, "cannot read " + pdf + ": No such file or directory");
        }
        String pw = normalisePassword(password);
        try (PDDocument opened = PdfFiles.openUnrepaired(pdf, pw == null ? "" : pw)) {
            opened.getNumberOfPages();
            return true;
        } catch (InvalidPasswordException e) {
            return false;
        } catch (IOException | RuntimeException e) {
            PdfFiles.stopIfInterrupted();
            return false;
        }
    }

    public static Result compress(Path in, Path out, HyperOptions options, String password, Long targetBytes)
            throws IOException {
        return compress(in, out, options, password, targetBytes, null);
    }

    public static Result compress(Path in, Path out, HyperOptions options, String password, Long targetBytes,
            Path reportPath) throws IOException {
        Objects.requireNonNull(in, "in");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(options, "options");
        PdfFiles.stopIfInterrupted();
        String supplied = normalisePassword(password);
        checkHeader(in);
        long originalSize = Files.size(in);
        Path folder = PdfFiles.outputFolder(out);
        List<Path> temps = new ArrayList<>();
        try {
            return run(in, out, folder, temps, options, supplied, targetBytes, reportPath, originalSize);
        } catch (HyperException e) {
            throw e;
        } catch (InvalidPasswordException e) {
            throw new HyperException(ErrorCode.DECRYPT_FAILED, "decrypt_failed", e);
        } catch (IOException e) {
            PdfFiles.stopIfInterrupted();
            throw new HyperException(ErrorCode.ENGINE_ERROR, e.getMessage(), e);
        } finally {
            for (Path t : temps) {
                Files.deleteIfExists(t);
            }
        }
    }

    record Facts(PdfaLevel pdfa, boolean signed, int pages, List<String> pageBoxes,
            Map<Integer, List<String>> pageTokens, int imageCount, boolean hasText, boolean hasThumbnails,
            boolean hasOutlines, boolean hasAttachments, boolean hasStructTree, boolean hasMetadata,
            boolean hasEmbeddedFonts) {}

    private enum EncClass {
        NONE, OWNER_ONLY, USER
    }

    private static Result run(Path in, Path out, Path folder, List<Path> temps, HyperOptions options, String supplied,
            Long targetBytes, Path reportPath, long originalSize) throws IOException {
        // --- encryption classification (§4.1-4.2) ---
        EncClass enc;
        boolean plaintextOutput;
        boolean encryptionRemoved = false;
        PDDocument probeEmpty = tryOpen(in, "");
        if (probeEmpty != null) {
            boolean encrypted = probeEmpty.isEncrypted();
            probeEmpty.close();
            enc = encrypted ? EncClass.OWNER_ONLY : EncClass.NONE;
        } else {
            enc = EncClass.USER;
        }
        if (enc == EncClass.USER) {
            if (supplied == null) {
                throw new HyperException(ErrorCode.DECRYPT_FAILED,
                        "the PDF is encrypted and needs a password");
            }
            try (PDDocument opened = PdfFiles.openUnrepaired(in, supplied)) {
                opened.getNumberOfPages();
                // correct password: falls through to the plaintext path
            } catch (InvalidPasswordException e) {
                throw new HyperException(ErrorCode.DECRYPT_FAILED, "decrypt_failed", e);
            }
            plaintextOutput = true;
            encryptionRemoved = true;
        } else if (enc == EncClass.OWNER_ONLY && supplied != null) {
            // An explicit password on an owner-only file: the owner password (plaintext out) or decrypt_failed.
            try (PDDocument opened = PdfFiles.openUnrepaired(in, supplied)) {
                opened.getNumberOfPages();
                // correct (owner) password
            } catch (InvalidPasswordException e) {
                throw new HyperException(ErrorCode.DECRYPT_FAILED, "decrypt_failed", e);
            }
            plaintextOutput = true;
            encryptionRemoved = true;
        } else {
            plaintextOutput = enc == EncClass.NONE;
        }
        boolean ownerPreserved = enc == EncClass.OWNER_ONLY && !plaintextOutput;

        // --- facts from the decrypted view ---
        String openPassword = plaintextOutput ? (supplied == null ? "" : supplied) : "";
        Facts facts;
        try (PDDocument doc = PdfFiles.openUnrepaired(in, openPassword)) {
            facts = facts(doc);
        }

        List<String> warnings = new ArrayList<>();

        // --- signed gate (§4.5), before PDF/A and before any rewrite ---
        if (facts.signed() && !options.removeSignatures()) {
            copyOriginal(in, out, folder, temps);
            warnings.add("signed document returned untouched: compression would invalidate the digital"
                    + " signatures; set removeSignatures to compress it");
            Boolean met = targetBytes == null ? null : originalSize <= targetBytes;
            if (met != null && !met) {
                warnings.add("target of " + targetBytes + " bytes not reached: signed documents are returned"
                        + " untouched; set removeSignatures to compress them");
            }
            Result result = new Result(originalSize, originalSize, true, false, facts.pdfa(), facts.pdfa() != null,
                    met, warnings, false, false, true, targetBytes, 0);
            writeReport(reportPath, in, out, result, openPassword, plaintextOutput ? null : "", warnings);
            return result;
        }

        // --- PDF/A preserve disables (§8.2) ---
        boolean preserve = options.preserveConformance() && facts.pdfa() != null;
        if (preserve) {
            if (options.rasterizePages()) {
                warnings.add("rasterizePages disabled to preserve PDF/A conformance");
            }
            if (options.brotli()) {
                warnings.add("brotli disabled to preserve PDF/A conformance");
            }
            if (options.removeMetadata()) {
                warnings.add("removeMetadata refused: PDF/A requires the XMP metadata packet");
            }
            if (options.colorTarget() != HyperOptions.ColorTarget.ORIGINAL) {
                warnings.add("colorTarget ignored to preserve PDF/A conformance");
            }
            if (options.linearize()) {
                warnings.add("linearize skipped to preserve PDF/A conformance");
            }
            if (options.minVersion() == HyperOptions.MinVersion.V20 && facts.pdfa().part() < 4) {
                warnings.add("minVersion 2.0 refused: this PDF/A level requires a 1.x header");
            }
        }

        // --- rasterize guard (§3.7): never destroys a text layer ---
        boolean rasterize = false;
        if (options.rasterizePages() && !preserve) {
            if (facts.hasText() && !options.rasterizeText()) {
                warnings.add(W_RASTERIZE_TEXT);
            } else {
                rasterize = true;
            }
        }

        // --- working copy (decrypted plaintext where required, edits applied) ---
        boolean claimRemovalFailed = false;
        boolean needsEdits = rasterize || facts.signed() && options.removeSignatures()
                || facts.pdfa() != null && !preserve
                || options.removeMetadata() && !preserve && facts.hasMetadata()
                || options.removeThumbnails() && facts.hasThumbnails()
                || options.removeBookmarks() && facts.hasOutlines()
                || options.removeAttachments() && facts.hasAttachments()
                || options.removeStructTree() && facts.hasStructTree()
                || (options.removeStandardFonts() || options.unembedAliasedFonts()) && facts.hasEmbeddedFonts()
                || plaintextOutput && enc != EncClass.NONE;
        Path working = in;
        boolean workingEncryptedNative = ownerPreserved && !needsEdits;
        int permBits = 0;
        int keyLength = 128;
        if (enc == EncClass.OWNER_ONLY) {
            try (PDDocument doc = PdfFiles.openUnrepaired(in, "")) {
                COSBase encryptBase = resolve(doc.getDocument().getTrailer().getItem(COSName.ENCRYPT));
                COSDictionary encrypt = encryptBase instanceof COSDictionary d ? d : null;
                if (encrypt != null) {
                    permBits = encrypt.getInt("P", 0);
                    keyLength = encrypt.getInt("Length", 128);
                }
            } catch (IOException | RuntimeException ignored) {
                // Re-encryption falls back to plaintext + W-ENC below.
            }
        }
        if (needsEdits) {
            Path edited = temp(folder, temps, ".hyper-work-", ".pdf");
            try (PDDocument doc = PdfFiles.openUnrepaired(in, openPassword)) {
                if (facts.signed() && options.removeSignatures()) {
                    stripSignatures(doc);
                }
                if (facts.pdfa() != null && !preserve && !withdrawClaim(doc)) {
                    claimRemovalFailed = true;
                }
                if (options.removeMetadata() && !preserve) {
                    doc.getDocumentCatalog().getCOSObject().removeItem(COSName.METADATA);
                    doc.getDocument().getTrailer().removeItem(COSName.INFO);
                }
                if (options.removeThumbnails()) {
                    for (PDPage page : doc.getPages()) {
                        page.getCOSObject().removeItem(COSName.THUMB);
                    }
                }
                if (options.removeBookmarks()) {
                    doc.getDocumentCatalog().getCOSObject().removeItem(COSName.OUTLINES);
                }
                if (options.removeAttachments()) {
                    COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
                    catalog.removeItem(COSName.AF);
                    if (catalog.getDictionaryObject(COSName.NAMES) instanceof COSDictionary names) {
                        names.removeItem(EMBEDDED_FILES);
                    }
                }
                if (options.removeStructTree()) {
                    doc.getDocumentCatalog().getCOSObject().removeItem(STRUCT_TREE_ROOT);
                }
                if (!preserve && options.removeStandardFonts()) {
                    unembedStandard(doc, false);
                }
                if (!preserve && options.unembedAliasedFonts()) {
                    unembedStandard(doc, true);
                }
                if (rasterize) {
                    rasterizeInto(doc, edited, Math.max(36, options.rasterizeDpi()));
                } else if (enc != EncClass.NONE || doc.isEncrypted()) {
                    savePlaintext(doc, edited);
                } else {
                    doc.save(edited.toFile());
                }
            }
            working = edited;
        }

        if (claimRemovalFailed) {
            copyOriginal(in, out, folder, temps);
            warnings.add("the PDF/A-" + pdfaLevelName(facts.pdfa())
                    + " claim could not be removed from the compressed file, so the original was kept;"
                    + " set preserveConformance to compress it as PDF/A");
            Result result = new Result(originalSize, originalSize, facts.signed(), false, facts.pdfa(), true,
                    targetBytes == null ? null : originalSize <= targetBytes, warnings, false, false, true,
                    targetBytes, 0);
            writeReport(reportPath, in, out, result, openPassword, plaintextOutput ? null : "", warnings);
            return result;
        }

        String workingPassword = workingEncryptedNative ? null : null;
        Candidate best = null;
        int runs = 0;
        boolean gateFailed = false;

        // First pass: the preset as resolved (PDF/A-preserve disables applied).
        Attempt first = runOnce(in, working, folder, temps, options, preserve, workingPassword, facts,
                workingEncryptedNative, plaintextOutput);
        runs++;
        if (first.valid()) {
            best = new Candidate(first.file(), first.size());
        } else {
            gateFailed = true;
        }

        Boolean metTarget = null;
        if (targetBytes != null) {
            if (preserve) {
                long finalSize = best == null ? originalSize : Math.min(best.size(), originalSize);
                boolean keptSmaller = best != null && best.size() < originalSize;
                long shown = keptSmaller ? best.size() : originalSize;
                metTarget = shown <= targetBytes;
                if (!metTarget) {
                    warnings.add("target of " + targetBytes + " bytes not reached: " + shown
                            + " bytes; no size search runs while preserving PDF/A, so turn off"
                            + " preserveConformance to let Hyper go further");
                }
                finalSize = shown;
            } else if (best != null && best.size() <= targetBytes) {
                metTarget = true;
            } else if (facts.imageCount() == 0) {
                // Zero re-encodable images: search runs would be byte-identical reruns; the warning/metTarget outcome is identical (SPEC
                long shown = best == null ? originalSize : Math.min(best.size(), originalSize);
                metTarget = shown <= targetBytes;
                if (!metTarget) {
                    warnings.add(targetMiss(targetBytes, shown));
                }
            } else {
                // Binary quality search, then the dpi ladder (SPEC §6).
                int startQ = options.lossless() ? 94
                        : options.imageQuality() == 5 ? 80 : Math.min(options.imageQuality(), 95);
                int lo = 5;
                int hi = startQ - 1;
                Candidate smallest = best;
                Candidate bestFit = null;
                while (lo <= hi && runs < 8) {
                    int mid = (lo + hi) / 2;
                    HyperOptions search = options.withImageQuality(mid).withLossless(false);
                    Attempt a = runOnce(in, working, folder, temps, search, false, workingPassword, facts,
                            workingEncryptedNative, plaintextOutput);
                    runs++;
                    if (a.valid()) {
                        if (smallest == null || a.size() < smallest.size()) {
                            smallest = new Candidate(a.file(), a.size());
                        }
                        if (a.size() <= targetBytes) {
                            bestFit = new Candidate(a.file(), a.size());
                            hi = mid - 1;
                        } else {
                            lo = mid + 1;
                        }
                    } else {
                        gateFailed = true;
                        lo = mid + 1;
                    }
                }
                if (bestFit != null) {
                    best = bestFit;
                    metTarget = true;
                } else {
                    for (int dpi : new int[] {72, 50, 36}) {
                        if (runs >= 11) {
                            break;
                        }
                        HyperOptions ladder = options.withImageQuality(5).withLossless(false)
                                .withMaxDpi(dpi).withMaxDpiColor(dpi).withMaxDpiGray(dpi).withForceDownsample(true);
                        Attempt a = runOnce(in, working, folder, temps, ladder, false, workingPassword, facts,
                                workingEncryptedNative, plaintextOutput);
                        runs++;
                        if (a.valid()) {
                            if (smallest == null || a.size() < smallest.size()) {
                                smallest = new Candidate(a.file(), a.size());
                            }
                            if (a.size() <= targetBytes) {
                                best = new Candidate(a.file(), a.size());
                                metTarget = true;
                                break;
                            }
                        } else {
                            gateFailed = true;
                        }
                    }
                    if (metTarget == null) {
                        best = smallest;
                        long shown = best == null ? originalSize : Math.min(best.size(), originalSize);
                        metTarget = shown <= targetBytes;
                        if (!metTarget) {
                            warnings.add(targetMiss(targetBytes, shown));
                        }
                    }
                }
            }
        }

        // Repack-only fallback when every candidate failed the gate (§7).
        if (best == null) {
            HyperOptions repack = options.withLossless(true).withImageQuality(100);
            Attempt a = runOnce(in, working, folder, temps, repack, preserve, workingPassword, facts,
                    workingEncryptedNative, plaintextOutput);
            runs++;
            if (a.valid()) {
                best = new Candidate(a.file(), a.size());
                gateFailed = false;
                if (targetBytes != null && metTarget == null) {
                    metTarget = best.size() <= targetBytes;
                }
            }
        }

        // --- finish: never-bigger, re-encryption, warnings, atomic write ---
        boolean useCandidate = best != null && best.size() < originalSize;
        boolean originalKept = !useCandidate;
        boolean encryptionPreserved = false;
        if (useCandidate && ownerPreserved && !workingEncryptedNative) {
            // Edits forced a plaintext working copy: re-encrypt equivalently.
            Path reencrypted = temp(folder, temps, ".hyper-enc-", ".pdf");
            if (reencrypt(best.file(), reencrypted, permBits, keyLength)
                    && validate(in, reencrypted, "", facts)) {
                long size = Files.size(reencrypted);
                if (size < originalSize) {
                    best = new Candidate(reencrypted, size);
                    encryptionPreserved = true;
                } else {
                    warnings.add(W_ENC);
                    encryptionRemoved = true;
                }
            } else {
                warnings.add(W_ENC);
                encryptionRemoved = true;
            }
        } else if (useCandidate && ownerPreserved) {
            encryptionPreserved = true;
        }
        if (useCandidate && enc == EncClass.OWNER_ONLY && !ownerPreserved) {
            encryptionRemoved = true;
        }
        boolean signaturesRemoved = false;
        if (facts.signed() && options.removeSignatures() && useCandidate) {
            signaturesRemoved = true;
            warnings.add(W_SIGNATURES_REMOVED);
        }
        if (facts.pdfa() != null && !preserve && useCandidate) {
            warnings.add("PDF/A-" + pdfaLevelName(facts.pdfa())
                    + " conformance claim withdrawn so the document could be compressed;"
                    + " set preserveConformance to keep the claim");
        }
        if (originalKept && gateFailed && best == null) {
            warnings.add(W_VAL);
        }
        if (originalKept && options.colorTarget() != HyperOptions.ColorTarget.ORIGINAL && !options.lossless()
                && !preserve) {
            warnings.add("colorTarget " + options.colorTarget().name().toLowerCase(Locale.ROOT)
                    + " not applied: the converted file was not smaller than the original,"
                    + " so the original was kept");
        }
        if (metTarget == null && targetBytes != null) {
            metTarget = (useCandidate ? best.size() : originalSize) <= targetBytes;
        }
        boolean pdfaPreserved = facts.pdfa() == null ? false
                : preserve || originalKept;
        long finalSize;
        if (useCandidate) {
            Path part = temp(folder, temps, ".hyper-out-", ".part");
            Files.copy(best.file(), part, StandardCopyOption.REPLACE_EXISTING);
            PdfFiles.moveIntoPlace(part, out);
            finalSize = best.size();
        } else {
            copyOriginal(in, out, folder, temps);
            finalSize = originalSize;
        }
        Result result = new Result(originalSize, finalSize, facts.signed() && !signaturesRemoved, signaturesRemoved,
                facts.pdfa(), pdfaPreserved, metTarget, warnings, encryptionRemoved, encryptionPreserved,
                originalKept, targetBytes, runs);
        writeReport(reportPath, in, out, result, openPassword, plaintextOutput ? null : "", warnings);
        return result;
    }

    private record Candidate(Path file, long size) {}

    private record Attempt(Path file, long size, boolean valid) {}

    private static String targetMiss(long target, long smallest) {
        return "target of " + target + " bytes not reached: " + smallest
                + " bytes is the smallest this document compresses to at quality 5 and 36 dpi."
                + " For image-only documents, rasterizePages can go further.";
    }

    private static String pdfaLevelName(PdfaLevel level) {
        if (level == null) {
            return "";
        }
        return level.part() + (level.conformance() == null || level.conformance().isEmpty()
                ? "" : level.conformance());
    }

    private static void checkHeader(Path in) throws IOException {
        byte[] head;
        try (InputStream stream = Files.newInputStream(in)) {
            head = stream.readNBytes(1024);
        } catch (IOException e) {
            throw new HyperException(ErrorCode.ENGINE_ERROR, "cannot read " + in + ": " + e.getMessage(), e);
        }
        String text = new String(head, StandardCharsets.ISO_8859_1);
        if (!text.contains("%PDF-")) {
            throw new HyperException(ErrorCode.ENGINE_ERROR,
                    "the input is not a PDF: no %PDF- header in its first 1024 bytes");
        }
    }

    private static PDDocument tryOpen(Path in, String password) throws IOException {
        try {
            return PdfFiles.openUnrepaired(in, password);
        } catch (InvalidPasswordException e) {
            return null;
        }
    }

    private static Path temp(Path folder, List<Path> temps, String prefix, String suffix) throws IOException {
        Path p = Files.createTempFile(folder, prefix, suffix);
        temps.add(p);
        return p;
    }

    private static void copyOriginal(Path in, Path out, Path folder, List<Path> temps) throws IOException {
        if (in.toAbsolutePath().normalize().equals(out.toAbsolutePath().normalize())) {
            return;
        }
        Path part = temp(folder, temps, ".hyper-orig-", ".part");
        Files.copy(in, part, StandardCopyOption.REPLACE_EXISTING);
        PdfFiles.moveIntoPlace(part, out);
    }

    // --- facts ---

    static Facts factsForTest(PDDocument doc) throws IOException {
        return facts(doc);
    }

    private static Facts facts(PDDocument doc) throws IOException {
        PdfaLevel pdfa = pdfaClaim(doc);
        boolean signed = isSigned(doc);
        int pages = doc.getNumberOfPages();
        List<String> boxes = new ArrayList<>();
        Map<Integer, List<String>> tokens = new LinkedHashMap<>();
        Set<Integer> sampled = sampledPages(pages);
        int images = 0;
        boolean hasText = false;
        boolean hasThumbnails = false;
        boolean hasEmbeddedFonts = false;
        PDFTextStripper stripper = new PDFTextStripper();
        for (int i = 0; i < pages; i++) {
            PDPage page = doc.getPage(i);
            boxes.add(boxOf(page));
            PDResources resources = page.getResources();
            if (resources != null) {
                for (COSName name : resources.getXObjectNames()) {
                    PDXObject xobject = resources.getXObject(name);
                    if (xobject instanceof PDImageXObject) {
                        images++;
                    }
                }
            }
            if (page.getCOSObject().containsKey(COSName.THUMB)) {
                hasThumbnails = true;
            }
            if (resources != null) {
                for (COSName fontName : resources.getFontNames()) {
                    try {
                        PDFont font = resources.getFont(fontName);
                        COSDictionary fd = font.getCOSObject()
                                .getDictionaryObject(COSName.FONT_DESC) instanceof COSDictionary d ? d : null;
                        if (fd != null && (fd.containsKey(COSName.FONT_FILE)
                                || fd.containsKey(COSName.FONT_FILE2) || fd.containsKey(COSName.FONT_FILE3))) {
                            hasEmbeddedFonts = true;
                        }
                    } catch (IOException | RuntimeException ignored) {
                        // presence checks are best-effort
                    }
                }
            }
            if (sampled.contains(i)) {
                stripper.setStartPage(i + 1);
                stripper.setEndPage(i + 1);
                tokens.put(i, tokenise(stripper.getText(doc)));
            }
            if (!hasText) {
                // Cheap whole-document probe, capped by the stripper's own walk.
                stripper.setStartPage(1);
                stripper.setEndPage(pages);
                hasText = !stripper.getText(doc).isBlank();
            }
        }
        COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
        boolean hasMetadata = catalog.getDictionaryObject(COSName.METADATA) != null;
        boolean hasOutlines = catalog.containsKey(COSName.OUTLINES);
        boolean hasStructTree = catalog.containsKey(STRUCT_TREE_ROOT);
        boolean hasAttachments = catalog.getDictionaryObject(COSName.NAMES) instanceof COSDictionary names
                && names.getDictionaryObject(EMBEDDED_FILES) != null
                || catalog.containsKey(COSName.AF);
        return new Facts(pdfa, signed, pages, boxes, tokens, images, hasText, hasThumbnails, hasOutlines,
                hasAttachments, hasStructTree, hasMetadata, hasEmbeddedFonts);
    }

    private static Set<Integer> sampledPages(int pages) {
        if (pages <= 0) {
            return Set.of();
        }
        Set<Integer> sampled = new HashSet<>(List.of(0, (pages - 1) / 2, pages - 1));
        return sampled;
    }

    private static String boxOf(PDPage page) {
        var media = page.getMediaBox();
        var crop = page.getCropBox();
        return media.getLowerLeftX() + "," + media.getLowerLeftY() + "," + media.getUpperRightX() + ","
                + media.getUpperRightY() + ";" + crop.getLowerLeftX() + "," + crop.getLowerLeftY() + ","
                + crop.getUpperRightX() + "," + crop.getUpperRightY();
    }

    private static List<String> tokenise(String text) {
        List<String> tokens = new ArrayList<>();
        if (text != null) {
            for (String t : text.split("\\s+")) {
                if (!t.isEmpty()) {
                    tokens.add(t);
                }
            }
        }
        Collections.sort(tokens);
        return tokens;
    }

    static PdfaLevel pdfaClaim(PDDocument doc) {
        COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
        if (!(catalog.getDictionaryObject(COSName.METADATA) instanceof COSStream metadata)) {
            return null;
        }
        String xmp;
        try (InputStream stream = metadata.createInputStream()) {
            xmp = new String(stream.readNBytes(4 << 20), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            return null;
        }
        Matcher part = PDFA_PART.matcher(xmp);
        if (!part.find()) {
            part = PDFA_PART_ELEM.matcher(xmp);
            if (!part.find()) {
                return null;
            }
        }
        Matcher conf = PDFA_CONF.matcher(xmp);
        String conformance = conf.find() ? conf.group(1).toLowerCase(Locale.ROOT) : "";
        if (conformance.isEmpty()) {
            Matcher confElem = PDFA_CONF_ELEM.matcher(xmp);
            conformance = confElem.find() ? confElem.group(1).toLowerCase(Locale.ROOT) : "";
        }
        return new PdfaLevel(part.group(1).charAt(0) - '0', conformance);
    }

    static boolean isSigned(PDDocument doc) {
        COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
        if (catalog.containsKey(PERMS)) {
            return true;
        }
        if (catalog.getDictionaryObject(COSName.ACRO_FORM) instanceof COSDictionary form) {
            if (resolve(form.getItem(DOC_MDP)) != null) {
                return true;
            }
            if (fieldsSigned(form.getDictionaryObject(COSName.FIELDS), null, 0)) {
                return true;
            }
        }
        return scanForSignatureDict(doc);
    }

    /** Mirrors the optimizer's signed test (Roles): any /Type /Sig or /ByteRange+/Contents dictionary. */
    private static boolean scanForSignatureDict(PDDocument doc) {
        try {
            Set<COSBase> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            var cos = doc.getDocument();
            for (var key : new ArrayList<>(cos.getXrefTable().keySet())) {
                if (containsSignatureDict(cos.getObjectFromPool(key), seen, 0)) {
                    return true;
                }
            }
            return containsSignatureDict(doc.getDocumentCatalog().getCOSObject(), seen, 0);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean containsSignatureDict(COSBase base, Set<COSBase> seen, int depth) {
        if (depth > 24) {
            return false;
        }
        COSBase resolved = resolve(base);
        if (resolved instanceof COSDictionary dict) {
            if (!seen.add(dict)) {
                return false;
            }
            if (COSName.SIG.equals(dict.getCOSName(COSName.TYPE))
                    || dict.containsKey(BYTE_RANGE) && dict.containsKey(COSName.CONTENTS)) {
                return true;
            }
            for (COSBase value : dict.getValues()) {
                if (containsSignatureDict(value, seen, depth + 1)) {
                    return true;
                }
            }
        } else if (resolved instanceof COSArray array) {
            if (!seen.add(array)) {
                return false;
            }
            for (COSBase item : array) {
                if (containsSignatureDict(item, seen, depth + 1)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean fieldsSigned(COSBase fields, COSName inheritedFt, int depth) {
        if (depth > 32 || resolve(fields) == null) {
            return false;
        }
        if (resolve(fields) instanceof COSDictionary field) {
            COSName ft = field.getCOSName(COSName.FT);
            if (ft == null) {
                ft = inheritedFt;
            }
            if (COSName.SIG.equals(ft)) {
                COSBase value = resolve(field.getItem(COSName.V));
                if (value instanceof COSDictionary dict && dict.size() > 0) {
                    return true;
                }
            }
            return fieldsSigned(field.getItem(COSName.KIDS), ft, depth + 1);
        }
        if (resolve(fields) instanceof COSArray array) {
            for (COSBase item : array) {
                if (fieldsSigned(item, inheritedFt, depth + 1)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static COSBase resolve(COSBase base) {
        return base instanceof COSObject object ? object.getObject() : base;
    }

    private static void stripSignatures(PDDocument doc) throws IOException {
        COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
        catalog.removeItem(PERMS);
        if (catalog.getDictionaryObject(COSName.ACRO_FORM) instanceof COSDictionary form) {
            form.removeItem(DOC_MDP);
            stripFieldSignatures(form.getDictionaryObject(COSName.FIELDS), null, 0);
        }
    }

    private static void stripFieldSignatures(COSBase fields, COSName inheritedFt, int depth) {
        if (depth > 32) {
            return;
        }
        if (resolve(fields) instanceof COSDictionary field) {
            COSName ft = field.getCOSName(COSName.FT);
            if (ft == null) {
                ft = inheritedFt;
            }
            if (COSName.SIG.equals(ft)) {
                if (resolve(field.getItem(COSName.V)) instanceof COSDictionary sig) {
                    sig.removeItem(BYTE_RANGE);
                    sig.removeItem(COSName.CONTENTS);
                    sig.removeItem(COSName.FILTER);
                    sig.removeItem(COSName.SUB_FILTER);
                    sig.removeItem(COSName.REFERENCE);
                }
                field.removeItem(COSName.V);
            }
            stripFieldSignatures(field.getItem(COSName.KIDS), ft, depth + 1);
        } else if (resolve(fields) instanceof COSArray array) {
            for (COSBase item : array) {
                stripFieldSignatures(item, inheritedFt, depth + 1);
            }
        }
    }

    /** Removes {@code pdfaid:*} properties from the XMP packet; false when the packet cannot be edited. */
    static boolean withdrawClaim(PDDocument doc) throws IOException {
        COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
        if (!(catalog.getDictionaryObject(COSName.METADATA) instanceof COSStream metadata)) {
            return false;
        }
        byte[] xmpBytes;
        try (InputStream stream = metadata.createInputStream()) {
            xmpBytes = stream.readAllBytes();
        }
        String xmp = new String(xmpBytes, StandardCharsets.UTF_8);
        String edited = xmp.replaceAll("(?s)\\s*<pdfaid:part>\\s*\\d+\\s*</pdfaid:part>", "")
                .replaceAll("(?s)\\s*<pdfaid:conformance>\\s*[A-Za-z0-9]+\\s*</pdfaid:conformance>", "")
                .replaceAll("(?s)\\s*<pdfaid:amd>\\s*[^<]*</pdfaid:amd>", "")
                .replaceAll("\\s+pdfaid:part\\s*=\\s*(?:\"[^\"]*\"|'[^']*')", "")
                .replaceAll("\\s+pdfaid:conformance\\s*=\\s*(?:\"[^\"]*\"|'[^']*')", "")
                .replaceAll("\\s+pdfaid:amd\\s*=\\s*(?:\"[^\"]*\"|'[^']*')", "")
                .replaceAll("\\s+xmlns:pdfaid\\s*=\\s*(?:\"[^\"]*\"|'[^']*')", "");
        if (PDFA_PART.matcher(edited).find() || PDFA_PART_ELEM.matcher(edited).find()
                || edited.contains("pdfaid:part")) {
            return false;
        }
        metadata.clear();
        try (OutputStream out = metadata.createOutputStream(COSName.FLATE_DECODE)) {
            out.write(edited.getBytes(StandardCharsets.UTF_8));
        }
        return true;
    }

    private static final Set<String> BASE14 = Set.of("Times-Roman", "Times-Bold", "Times-Italic",
            "Times-BoldItalic", "Helvetica", "Helvetica-Bold", "Helvetica-Oblique", "Helvetica-BoldOblique",
            "Courier", "Courier-Bold", "Courier-Oblique", "Courier-BoldOblique", "Symbol", "ZapfDingbats");

    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("Arial", "Helvetica"), Map.entry("ArialMT", "Helvetica"),
            Map.entry("Arial-Bold", "Helvetica-Bold"), Map.entry("Arial-BoldMT", "Helvetica-Bold"),
            Map.entry("Arial-Italic", "Helvetica-Oblique"), Map.entry("Arial-BoldItalic", "Helvetica-BoldOblique"),
            Map.entry("TimesNewRoman", "Times-Roman"), Map.entry("TimesNewRomanPSMT", "Times-Roman"),
            Map.entry("TimesNewRoman-Bold", "Times-Bold"), Map.entry("TimesNewRoman-Italic", "Times-Italic"),
            Map.entry("TimesNewRoman-BoldItalic", "Times-BoldItalic"),
            Map.entry("CourierNew", "Courier"), Map.entry("CourierNew-Bold", "Courier-Bold"),
            Map.entry("CourierNew-Italic", "Courier-Oblique"),
            Map.entry("CourierNew-BoldItalic", "Courier-BoldOblique"));

    /** Unembeds standard-14 fonts (or aliased clones when {@code aliases}) under the safety conditions of SPEC §5.3: standard */
    private static void unembedStandard(PDDocument doc, boolean aliases) {
        for (PDPage page : doc.getPages()) {
            PDResources resources = page.getResources();
            if (resources == null) {
                continue;
            }
            for (COSName name : resources.getFontNames()) {
                PDFont font;
                try {
                    font = resources.getFont(name);
                } catch (IOException e) {
                    continue;
                }
                COSDictionary dict = font.getCOSObject();
                if (dict.containsKey(COSName.DESCENDANT_FONTS)) {
                    continue;
                }
                String base = stripSubsetTag(font.getName());
                if (base == null) {
                    continue;
                }
                COSDictionary descriptor = resolve(dict.getItem(COSName.FONT_DESC)) instanceof COSDictionary d ? d : null;
                if (descriptor == null) {
                    continue;
                }
                boolean hasProgram = descriptor.containsKey(COSName.FONT_FILE)
                        || descriptor.containsKey(COSName.FONT_FILE2)
                        || descriptor.containsKey(COSName.FONT_FILE3);
                if (!hasProgram) {
                    continue;
                }
                if (!aliases) {
                    if (!BASE14.contains(base) || !standardEncoding(dict, base) || !widthsMatch(font, base)) {
                        continue;
                    }
                    dict.removeItem(COSName.FONT_DESC);
                } else {
                    String target = ALIASES.get(base);
                    if (target == null || !standardEncoding(dict, target) || !widthsMatch(font, target)) {
                        continue;
                    }
                    dict.removeItem(COSName.FONT_DESC);
                    dict.setItem(COSName.BASE_FONT, COSName.getPDFName(target));
                }
            }
        }
    }

    private static String stripSubsetTag(String name) {
        if (name == null) {
            return null;
        }
        if (name.length() > 7 && name.charAt(6) == '+') {
            boolean upper = true;
            for (int i = 0; i < 6; i++) {
                upper &= name.charAt(i) >= 'A' && name.charAt(i) <= 'Z';
            }
            if (upper) {
                return name.substring(7);
            }
        }
        return name;
    }

    private static boolean standardEncoding(COSDictionary font, String base) {
        COSBase encoding = resolve(font.getItem(COSName.ENCODING));
        if (encoding == null) {
            return true;
        }
        if (encoding instanceof COSName name) {
            return name.equals(COSName.WIN_ANSI_ENCODING) || name.equals(COSName.MAC_ROMAN_ENCODING)
                    || name.equals(COSName.STANDARD_ENCODING)
                    || base.equals("Symbol") && name.equals(COSName.getPDFName("SymbolEncoding"))
                    || base.equals("ZapfDingbats") && name.equals(COSName.getPDFName("ZapfDingbatsEncoding"));
        }
        if (encoding instanceof COSDictionary dict) {
            return !dict.containsKey(COSName.DIFFERENCES);
        }
        return false;
    }

    private static boolean widthsMatch(PDFont font, String target) {
        var fontName = standardFontName(target);
        if (fontName == null) {
            return false;
        }
        try {
            org.apache.pdfbox.pdmodel.font.PDType1Font builtIn =
                    new org.apache.pdfbox.pdmodel.font.PDType1Font(fontName);
            COSDictionary dict = font.getCOSObject();
            if (!(resolve(dict.getItem(COSName.WIDTHS)) instanceof COSArray widths)) {
                return false;
            }
            int first = dict.getInt(COSName.FIRST_CHAR, 0);
            for (int i = 0; i < widths.size(); i++) {
                COSBase w = resolve(widths.get(i));
                int code = first + i;
                int actual = w instanceof org.apache.pdfbox.cos.COSNumber number ? number.intValue() : -1;
                if (actual != Math.round(builtIn.getWidthFromFont(code) * 1000f / 1000f * 1000f) / 1000
                        && actual != Math.round(builtIn.getWidthFromFont(code))) {
                    // getWidthFromFont returns glyph-space units (1000/em already for standard fonts)
                    if (actual != Math.round(builtIn.getWidthFromFont(code))) {
                        return false;
                    }
                }
            }
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName standardFontName(String target) {
        return switch (target) {
            case "Helvetica" -> org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA;
            case "Helvetica-Bold" -> org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA_BOLD;
            case "Helvetica-Oblique" -> org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA_OBLIQUE;
            case "Helvetica-BoldOblique" ->
                org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA_BOLD_OBLIQUE;
            case "Times-Roman" -> org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.TIMES_ROMAN;
            case "Times-Bold" -> org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.TIMES_BOLD;
            case "Times-Italic" -> org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.TIMES_ITALIC;
            case "Times-BoldItalic" -> org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.TIMES_BOLD_ITALIC;
            case "Courier" -> org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.COURIER;
            case "Courier-Bold" -> org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.COURIER_BOLD;
            case "Courier-Oblique" -> org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.COURIER_OBLIQUE;
            case "Courier-BoldOblique" ->
                org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.COURIER_BOLD_OBLIQUE;
            default -> null;
        };
    }

    /** Saves an opened (decrypted) document as plaintext: streams decoded, encryption dropped. */
    static void savePlaintext(PDDocument doc, Path out) throws IOException {
        rewriteStreamsPlaintext(doc);
        doc.getDocument().getTrailer().removeItem(COSName.ENCRYPT);
        doc.getDocument().setEncryptionDictionary(null);
        doc.setEncryptionDictionary(null);
        doc.save(out.toFile());
    }

    private static void rewriteStreamsPlaintext(PDDocument doc) throws IOException {
        var cos = doc.getDocument();
        for (var key : new ArrayList<>(cos.getXrefTable().keySet())) {
            COSBase object = cos.getObjectFromPool(key);
            if (!(object instanceof COSStream stream)) {
                continue;
            }
            String type = stream.getNameAsString(COSName.TYPE, "");
            if (type.equals("ObjStm") || type.equals("XRef")) {
                continue;
            }
            byte[] decoded;
            try (InputStream in = stream.createInputStream()) {
                decoded = in.readAllBytes();
            }
            stream.clear();
            try (OutputStream out = stream.createOutputStream(COSName.FLATE_DECODE)) {
                out.write(decoded);
            }
        }
    }

    private static void rasterizeInto(PDDocument doc, Path out, int dpi) throws IOException {
        org.apache.pdfbox.rendering.PDFRenderer renderer = new org.apache.pdfbox.rendering.PDFRenderer(doc);
        try (PDDocument raster = new PDDocument()) {
            for (int i = 0; i < doc.getNumberOfPages(); i++) {
                java.awt.image.BufferedImage image = renderer.renderImageWithDPI(i, dpi);
                PDPage page = new PDPage(doc.getPage(i).getMediaBox());
                java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                javax.imageio.ImageIO.write(image, "png", bytes);
                PDImageXObject imageXObject = PDImageXObject.createFromByteArray(raster,
                        bytes.toByteArray(), "page");
                page.getResources().put(COSName.getPDFName("Im0"), imageXObject);
                COSStream contents = new COSStream();
                page.getCOSObject().setItem(COSName.CONTENTS, contents);
                try (java.io.OutputStream content = contents.createOutputStream(COSName.FLATE_DECODE)) {
                    float w = page.getMediaBox().getWidth();
                    float h = page.getMediaBox().getHeight();
                    content.write(("q " + w + " 0 0 " + h + " 0 0 cm /Im0 Do Q\n")
                            .getBytes(StandardCharsets.ISO_8859_1));
                }
                raster.addPage(page);
            }
            raster.save(out.toFile());
        }
    }

    // --- engine runs ---

    private static Attempt runOnce(Path original, Path working, Path folder, List<Path> temps, HyperOptions options,
            boolean preserve, String workingPassword, Facts facts, boolean expectEncrypted,
            boolean expectPlaintext) throws IOException {
        Path candidate = temp(folder, temps, ".hyper-cand-", ".pdf");
        PdfOptimizer.Options optimizer = toOptimizerOptions(options, preserve, workingPassword);
        PdfOptimizer.optimize(working, candidate, optimizer);
        applyMinVersion(candidate, options, preserve, facts);
        long size = Files.size(candidate);
        boolean valid = validate(original, candidate, expectEncrypted ? "" : null, facts);
        return new Attempt(candidate, size, valid);
    }

    private static PdfOptimizer.Options toOptimizerOptions(HyperOptions options, boolean preserve,
            String workingPassword) {
        PdfOptimizer.Options optimizer = PdfOptimizer.Options.defaults()
                .password(workingPassword)
                .effort(switch (options.speed()) {
                    case FAST -> PdfOptimizer.Effort.FAST;
                    case BALANCED -> PdfOptimizer.Effort.DEFAULT;
                    case QUALITY -> PdfOptimizer.Effort.MAX;
                })
                .keepPrivateData(!options.removeAppData())
                .subsetFonts(options.subsetFonts() && !preserve)
                .objectStreams(!preserve)
                .preferJpx(options.preferJpx() && !preserve && !options.lossless())
                .jpegRecompress(!options.lossless())
                .contentPrecision(options.lossless() ? 0 : options.contentPrecision());
        if (options.lossless()) {
            return optimizer.images(null).grayscale(false);
        }
        int dpi = options.effectiveMaxDpiColor();
        boolean grayscale = options.grayscale()
                || options.colorTarget() == HyperOptions.ColorTarget.GRAY;
        if (dpi > 0) {
            optimizer = optimizer.images(new PdfOptimizer.Images(dpi, options.imageQualityFloat()));
        } else {
            optimizer = optimizer.images(new PdfOptimizer.Images(2400, options.imageQualityFloat()));
        }
        return optimizer.grayscale(grayscale);
    }

    private static void applyMinVersion(Path candidate, HyperOptions options, boolean preserve, Facts facts)
            throws IOException {
        if (preserve || options.lossless() && options.minVersion() == HyperOptions.MinVersion.NONE) {
            return;
        }
        float wanted = switch (options.minVersion()) {
            case NONE -> 0f;
            case V14 -> 1.4f;
            case V15 -> 1.5f;
            case V16 -> 1.6f;
            case V17 -> 1.7f;
            case V20 -> 2.0f;
        };
        if (wanted == 0f) {
            return;
        }
        byte[] bytes = Files.readAllBytes(candidate);
        String head = new String(bytes, 0, Math.min(bytes.length, 16), StandardCharsets.ISO_8859_1);
        Matcher m = Pattern.compile("%PDF-(\\d)\\.(\\d)").matcher(head);
        if (!m.find()) {
            return;
        }
        float current = Float.parseFloat(m.group(1) + "." + m.group(2));
        if (wanted <= current) {
            return;
        }
        String label = options.minVersion().label;
        byte[] replacement = ("%PDF-" + label).getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(replacement, 0, bytes, m.start(), replacement.length);
        Files.write(candidate, bytes);
    }

    // --- validity gate (§4.4) ---

    private static boolean validate(Path input, Path candidate, String candidatePassword, Facts facts) {
        try {
            return validateOrThrow(input, candidate, candidatePassword, facts);
        } catch (InterruptedIOException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    static boolean validateOrThrow(Path input, Path candidate, String candidatePassword, Facts facts)
            throws IOException {
        boolean expectEncrypted = candidatePassword != null;
        try (PDDocument doc = PdfFiles.openUnrepaired(candidate, candidatePassword)) {
            if (doc.isEncrypted() != expectEncrypted) {
                throw new IOException("encryption state mismatch");
            }
            if (doc.getNumberOfPages() != facts.pages()) {
                throw new IOException("page count changed");
            }
            for (int i = 0; i < facts.pages(); i++) {
                if (!boxOf(doc.getPage(i)).equals(facts.pageBoxes().get(i))) {
                    throw new IOException("page box changed on page " + (i + 1));
                }
            }
            decodeEveryStream(doc);
            PDFTextStripper stripper = new PDFTextStripper();
            for (Map.Entry<Integer, List<String>> e : facts.pageTokens().entrySet()) {
                stripper.setStartPage(e.getKey() + 1);
                stripper.setEndPage(e.getKey() + 1);
                if (!tokenise(stripper.getText(doc)).equals(e.getValue())) {
                    throw new IOException("text changed on page " + (e.getKey() + 1));
                }
            }
            return true;
        }
    }

    private static void decodeEveryStream(PDDocument doc) throws IOException {
        var cos = doc.getDocument();
        BrotliBudget budget = BrotliBudget.of(doc);
        for (var key : cos.getXrefTable().keySet()) {
            COSBase object = cos.getObjectFromPool(key);
            if (!(object instanceof COSStream stream)) {
                continue;
            }
            List<COSName> filters = filterNames(stream);
            try (InputStream in = stream.createInputStream()) {
                long read = 0;
                byte[] buffer = new byte[1 << 16];
                int n;
                while ((n = in.read(buffer)) >= 0) {
                    read += n;
                    if (read > (1L << 31)) {
                        throw new IOException("stream decodes past limits");
                    }
                }
            } catch (IOException | RuntimeException e) {
                // DCT/JPX/JBIG2/CCITT payloads are checked structurally (non-empty), Brotli via the SOC filter chain; everything else
                if (!structuralOnly(filters)) {
                    if (filters.contains(Filters.BROTLI_DECODE)) {
                        decodeBrotliChain(stream, budget);
                    } else if (decodeViaFilters(stream, budget)) {
                        continue;
                    }
                    throw e;
                }
                if (stream.getLength() <= 0) {
                    throw new IOException("empty encoded image stream");
                }
            }
        }
    }

    private static boolean structuralOnly(List<COSName> filters) {
        if (filters.isEmpty()) {
            return false;
        }
        for (COSName f : filters) {
            String n = f.getName();
            if (!n.equals("DCTDecode") && !n.equals("JPXDecode") && !n.equals("JBIG2Decode")
                    && !n.equals("CCITTFaxDecode") && !n.equals("DCT") && !n.equals("CCF")) {
                return false;
            }
        }
        return true;
    }

    private static List<COSName> filterNames(COSStream stream) {
        List<COSName> names = new ArrayList<>();
        COSBase filters = resolve(stream.getItem(COSName.FILTER));
        if (filters instanceof COSName name) {
            names.add(name);
        } else if (filters instanceof COSArray array) {
            for (COSBase item : array) {
                if (resolve(item) instanceof COSName name) {
                    names.add(name);
                }
            }
        }
        return names;
    }

    private static boolean decodeViaFilters(COSStream stream, BrotliBudget budget) {
        try {
            byte[] raw;
            try (InputStream in = stream.createRawInputStream()) {
                raw = in.readAllBytes();
            }
            byte[] data = raw;
            for (COSName filter : filterNames(stream)) {
                data = Filters.decode(filter, null, data, Recoder.MAX_DECODED_BYTES, budget);
            }
            return data != null;
        } catch (Exception e) {
            return false;
        }
    }

    private static void decodeBrotliChain(COSStream stream, BrotliBudget budget) throws IOException {
        if (!decodeViaFilters(stream, budget)) {
            throw new IOException("Brotli stream does not decode");
        }
    }

    private static boolean reencrypt(Path plain, Path out, int permBits, int keyLength) {
        try (PDDocument doc = PdfFiles.openUnrepaired(plain, "")) {
            StandardProtectionPolicy policy = new StandardProtectionPolicy("", "", permissions(permBits));
            policy.setEncryptionKeyLength(keyLength == 256 ? 256
                    : Math.max(40, Math.min(128, keyLength)));
            doc.protect(policy);
            doc.save(out.toFile());
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static AccessPermission permissions(int permBits) {
        AccessPermission permission = new AccessPermission();
        int bits = permBits == 0 ? 0xFFFFFFFC : permBits;
        permission.setCanPrint(bits < 0 || (bits & 0x4) != 0);
        permission.setCanModify(bits < 0 || (bits & 0x8) != 0);
        permission.setCanExtractContent(bits < 0 || (bits & 0x10) != 0);
        permission.setCanModifyAnnotations(bits < 0 || (bits & 0x20) != 0);
        permission.setCanFillInForm(bits < 0 || (bits & 0x100) != 0);
        permission.setCanExtractContent(bits < 0 || (bits & 0x200) != 0);
        permission.setCanAssembleDocument(bits < 0 || (bits & 0x400) != 0);
        permission.setCanPrintFaithful(bits < 0 || (bits & 0x800) != 0);
        return permission;
    }

    // --- report (§10.4) ---

    private static void writeReport(Path reportPath, Path in, Path out, Result result, String inputPassword,
            String outputPassword, List<String> warnings) {
        if (reportPath == null) {
            return;
        }
        try {
            String json = buildReport(in, out, result, inputPassword, outputPassword);
            Files.writeString(reportPath, json);
        } catch (IOException | RuntimeException e) {
            warnings.add(W_REPORT);
        }
    }

    private static String buildReport(Path in, Path out, Result result, String inputPassword,
            String outputPassword) throws IOException {
        StringBuilder b = new StringBuilder(4096);
        b.append('{');
        field(b, "originalSize", result.originalSize());
        field(b, "compressedSize", result.compressedSize());
        List<FontInfo> beforeFonts;
        List<FontInfo> afterFonts;
        List<ImageInfo> beforeImages;
        List<ImageInfo> afterImages;
        long[] beforeCleanup;
        long[] afterCleanup;
        try (PDDocument doc = PdfFiles.openUnrepaired(in, inputPassword)) {
            beforeFonts = fontInfos(doc);
            beforeImages = imageInfos(doc);
            beforeCleanup = cleanupCounts(doc);
        }
        try (PDDocument doc = PdfFiles.openUnrepaired(out, outputPassword)) {
            afterFonts = fontInfos(doc);
            afterImages = imageInfos(doc);
            afterCleanup = cleanupCounts(doc);
        }
        fontsJson(b, beforeFonts, afterFonts, result.originalKept());
        imagesJson(b, beforeImages, afterImages, result.originalKept());
        cleanupJson(b, beforeCleanup, afterCleanup);
        b.append('}');
        return b.toString();
    }

    private record FontInfo(String name, String type, boolean embedded, boolean subset, int glyphs,
            long bytes) {}

    private record ImageInfo(int page, String name, int width, int height, String colorSpace, String codec,
            long bytes) {}

    private static List<FontInfo> fontInfos(PDDocument doc) throws IOException {
        Map<String, FontInfo> byName = new LinkedHashMap<>();
        for (PDPage page : doc.getPages()) {
            PDResources resources = page.getResources();
            if (resources == null) {
                continue;
            }
            for (COSName name : resources.getFontNames()) {
                PDFont font = resources.getFont(name);
                String raw = font.getName() == null ? "(unnamed)" : font.getName();
                String plain = stripSubsetTag(raw);
                if (plain == null) {
                    plain = raw;
                }
                boolean subset = !plain.equals(raw);
                COSDictionary dict = font.getCOSObject();
                COSDictionary descriptor = resolve(dict.getItem(COSName.FONT_DESC)) instanceof COSDictionary d ? d : null;
                long bytes = 0;
                boolean embedded = false;
                if (descriptor != null) {
                    for (COSName key : List.of(COSName.FONT_FILE, COSName.FONT_FILE2, COSName.FONT_FILE3)) {
                        if (descriptor.getItem(key) instanceof COSObject program
                                && resolve(program.getObject()) instanceof COSStream stream) {
                            embedded = true;
                            bytes = stream.getLength();
                        }
                    }
                }
                int glyphs = -1;
                if (font instanceof org.apache.pdfbox.pdmodel.font.PDTrueTypeFont trueType) {
                    try {
                        glyphs = trueType.getTrueTypeFont().getNumberOfGlyphs();
                    } catch (RuntimeException ignored) {
                        glyphs = -1;
                    }
                }
                byName.putIfAbsent(plain, new FontInfo(plain, fontSubtype(dict), embedded, subset, glyphs, bytes));
            }
        }
        return new ArrayList<>(byName.values());
    }

    private static String fontSubtype(COSDictionary dict) {
        String subtype = dict.getNameAsString(COSName.SUBTYPE, "");
        if (dict.containsKey(COSName.DESCENDANT_FONTS)) {
            return subtype.isEmpty() ? "Type0" : subtype;
        }
        return subtype.isEmpty() ? "unknown" : subtype;
    }

    private static List<ImageInfo> imageInfos(PDDocument doc) throws IOException {
        List<ImageInfo> images = new ArrayList<>();
        for (int p = 0; p < doc.getNumberOfPages(); p++) {
            PDResources resources = doc.getPage(p).getResources();
            if (resources == null) {
                continue;
            }
            for (COSName name : resources.getXObjectNames()) {
                PDXObject xobject = resources.getXObject(name);
                if (!(xobject instanceof PDImageXObject image)) {
                    continue;
                }
                COSStream stream = image.getCOSObject();
                String colorSpace = wrap(image.getColorSpace() == null ? null
                        : image.getColorSpace().getName());
                List<String> filters = new ArrayList<>();
                for (COSName f : filterNames(stream)) {
                    filters.add(f.getName());
                }
                images.add(new ImageInfo(p + 1, name.getName(), image.getWidth(), image.getHeight(),
                        colorSpace == null ? "none" : colorSpace,
                        filters.isEmpty() ? "none" : String.join("+", filters), stream.getLength()));
            }
        }
        return images;
    }

    private static String wrap(String s) {
        return s;
    }

    /** The 15 documented cleanup items, as counts (bytes for XMP). */
    private static long[] cleanupCounts(PDDocument doc) {
        COSDictionary trailer = doc.getDocument().getTrailer();
        COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
        long documentInfo = trailer.containsKey(COSName.INFO) ? 1 : 0;
        long xmp = 0;
        if (catalog.getDictionaryObject(COSName.METADATA) instanceof COSStream metadata) {
            xmp = metadata.getLength();
        }
        long bookmarks = 0;
        try {
            bookmarks = countCosOutline(catalog);
        } catch (RuntimeException ignored) {
            bookmarks = 0;
        }
        long attachments = 0;
        if (catalog.getDictionaryObject(COSName.NAMES) instanceof COSDictionary names
                && names.getDictionaryObject(EMBEDDED_FILES) != null) {
            attachments = 1;
        }
        long actions = catalog.containsKey(COSName.OPEN_ACTION) ? 1 : 0;
        long namedDests = 0;
        if (catalog.getDictionaryObject(COSName.NAMES) instanceof COSDictionary names
                && names.getDictionaryObject(COSName.DESTS) != null) {
            namedDests = 1;
        }
        long printSettings = catalog.containsKey(COSName.getPDFName("ViewerPreferences")) ? 1 : 0;
        long annotations = 0;
        long links = 0;
        long thumbnails = 0;
        for (PDPage page : doc.getPages()) {
            List<PDAnnotation> pageAnnotations;
            try {
                pageAnnotations = page.getAnnotations();
            } catch (IOException e) {
                pageAnnotations = List.of();
            }
            annotations += pageAnnotations.size();
            for (PDAnnotation annotation : pageAnnotations) {
                if ("Link".equals(annotation.getSubtype())) {
                    links++;
                }
            }
            if (page.getCOSObject().containsKey(COSName.THUMB)) {
                thumbnails++;
            }
        }
        long formFields = 0;
        try {
            if (doc.getDocumentCatalog().getAcroForm() != null) {
                formFields = doc.getDocumentCatalog().getAcroForm().getFields().size();
            }
        } catch (RuntimeException ignored) {
            formFields = 0;
        }
        long structureTree = catalog.containsKey(STRUCT_TREE_ROOT) ? 1 : 0;
        long articleThreads = catalog.containsKey(COSName.THREADS) ? 1 : 0;
        long outputIntents = 0;
        if (resolve(catalog.getItem(COSName.OUTPUT_INTENTS)) instanceof COSArray intents) {
            outputIntents = intents.size();
        }
        long searchIndex = catalog.containsKey(COSName.getPDFName("SearchIndex")) ? 1 : 0;
        return new long[] {documentInfo, xmp, bookmarks, attachments, actions, namedDests, printSettings,
                annotations, formFields, links, thumbnails, structureTree, articleThreads, outputIntents,
                searchIndex};
    }

    private static long countOutlineItems(org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline outline) {
        return 0;
    }

    private static long countCosOutline(COSDictionary catalog) {
        long count = 0;
        ArrayDeque<COSBase> stack = new ArrayDeque<>();
        COSBase outlines = resolve(catalog.getItem(COSName.OUTLINES));
        if (outlines instanceof COSDictionary od) {
            stack.push(od.getItem(COSName.FIRST));
        }
        while (!stack.isEmpty()) {
            COSBase item = resolve(stack.pop());
            if (!(item instanceof COSDictionary dict)) {
                continue;
            }
            count++;
            if (dict.getItem(COSName.NEXT) != null) {
                stack.push(dict.getItem(COSName.NEXT));
            }
            if (dict.getItem(COSName.FIRST) != null) {
                stack.push(dict.getItem(COSName.FIRST));
            }
        }
        return count;
    }

    private static final String[] CLEANUP_ITEMS = {"documentInfo", "xmpMetadata", "bookmarks", "attachments",
            "actions", "namedDestinations", "printSettings", "annotations", "formFields", "links",
            "thumbnails", "structureTree", "articleThreads", "outputIntents", "searchIndex"};

    private static void fontsJson(StringBuilder b, List<FontInfo> before, List<FontInfo> after, boolean kept) {
        b.append(",\"fonts\":[");
        Map<String, FontInfo> afterByName = new LinkedHashMap<>();
        for (FontInfo f : after) {
            afterByName.put(f.name(), f);
        }
        boolean firstItem = true;
        for (FontInfo f : before) {
            FontInfo a = afterByName.get(f.name());
            String action;
            if (a == null) {
                action = "removed";
            } else if (f.embedded() && !a.embedded()) {
                action = "unembedded";
            } else if (a.bytes() < f.bytes() && (a.subset() || f.embedded())) {
                action = "subset";
            } else if (kept) {
                action = "kept";
            } else {
                action = "kept";
            }
            if (!firstItem) {
                b.append(',');
            }
            firstItem = false;
            b.append('{');
            textField(b, "name", f.name(), true);
            textField(b, "type", f.type(), false);
            textField(b, "action", action, false);
            fontSide(b, "before", f, false);
            if (a == null) {
                b.append(",\"after\":null");
            } else {
                fontSide(b, "after", a, false);
            }
            b.append('}');
        }
        b.append(']');
    }

    private static void fontSide(StringBuilder b, String key, FontInfo f, boolean firstField) {
        b.append(",\"").append(key).append("\":{");
        field(b, "count", f.glyphs());
        b.append(",\"embedded\":").append(f.embedded());
        b.append(",\"subset\":").append(f.subset());
        field(b, "bytes", f.bytes());
        b.append('}');
    }

    private static void imagesJson(StringBuilder b, List<ImageInfo> before, List<ImageInfo> after, boolean kept) {
        b.append(",\"images\":[");
        Map<String, ImageInfo> afterByKey = new LinkedHashMap<>();
        for (ImageInfo im : after) {
            afterByKey.put(im.page() + ":" + im.name(), im);
        }
        boolean firstItem = true;
        for (ImageInfo im : before) {
            ImageInfo a = afterByKey.get(im.page() + ":" + im.name());
            if (!firstItem) {
                b.append(',');
            }
            firstItem = false;
            b.append('{');
            field(b, "page", im.page());
            textField(b, "name", im.name(), false);
            b.append(",\"dpi\":null");
            imageSide(b, "before", im);
            if (a == null) {
                b.append(",\"after\":null");
            } else {
                imageSide(b, "after", a);
            }
            b.append('}');
        }
        b.append(']');
    }

    private static void imageSide(StringBuilder b, String key, ImageInfo im) {
        b.append(",\"").append(key).append("\":{");
        field(b, "width", im.width());
        field(b, "height", im.height());
        textField(b, "colorSpace", im.colorSpace(), false);
        textField(b, "codec", im.codec(), false);
        field(b, "bytes", im.bytes());
        b.append('}');
    }

    private static void cleanupJson(StringBuilder b, long[] before, long[] after) {
        b.append(",\"cleanup\":[");
        for (int i = 0; i < CLEANUP_ITEMS.length; i++) {
            if (i > 0) {
                b.append(',');
            }
            b.append('{');
            textField(b, "item", CLEANUP_ITEMS[i], true);
            field(b, "before", before[i]);
            field(b, "after", after[i]);
            b.append('}');
        }
        b.append("]");
    }

    private static void field(StringBuilder b, String name, long value) {
        comma(b);
        b.append('"').append(name).append('"').append(':').append(value);
    }

    private static void comma(StringBuilder b) {
        char last = b.charAt(b.length() - 1);
        if (last != '{' && last != '[' && last != ',' && last != ':') {
            b.append(',');
        }
    }

    private static void textField(StringBuilder b, String name, String value, boolean firstField) {
        comma(b);
        b.append('"').append(name).append('"').append(":\"").append(escapeJson(value)).append('"');
    }

    private static String escapeJson(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
