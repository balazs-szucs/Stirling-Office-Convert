package stirling.software.officeconvert.signatures;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.apache.pdfbox.pdmodel.interactive.form.PDSignatureField;

import stirling.software.officeconvert.extract.PdfFiles;

/**
 * Reports how far a PDF's digital signatures can be checked from the file
 * bytes alone. SOC's converters only ever needed to know that a document is
 * signed, so that it is left unchanged; this class is the validity surface
 * that was missing: for every signature dictionary it reports whether the
 * declared {@code /ByteRange} is well formed and covers exactly the
 * {@code /Contents} string, whether the digest computed over the byte-range
 * segments matches the digest inside the CMS {@code SignedData} blob,
 * whether the CMS signature verifies with the public key of the embedded
 * signer certificate, and that certificate's subject.
 *
 * <p>Passing {@link Signature#checksPass()} means only that internal
 * consistency holds. It is <b>not</b> a trust verdict: no certificate chain
 * is built, no revocation source (CRL or OCSP, including anything in the
 * CMS unsigned attributes) is consulted, the signer certificate's validity
 * period is not evaluated, and {@code /DocMDP} permission transforms are not
 * interpreted. The {@code /Name} and {@code /M} entries of a signature
 * dictionary are claims made by whoever produced the file and are reported
 * verbatim, labelled as such by their field names.
 *
 * <p>Limits, all reported in {@link Signature#notes()} rather than hidden:
 *
 * <ul>
 *   <li>Only the first SignerInfo of a CMS blob is checked.
 *   <li>The digest comparison covers {@code /adbe.pkcs7.detached},
 *       {@code /adbe.pkcs7.sha1} (whose encapsulated content is the digest
 *       of the byte-range bytes) and {@code /ETSI.CAdES.detached}; a
 *       document timestamp token ({@code /ETSI.RFC3161}) is reported
 *       structurally only, because its digest rules differ.
 *   <li>The cryptographic check covers the common RSA, ECDSA, DSA and
 *       EdDSA signature algorithms through the JDK; RSASSA-PSS and unknown
 *       algorithms are reported as {@link SignatureStatus#UNKNOWN}.
 *   <li>Bytes after the last byte-range segment are not covered by that
 *       signature. That covers later incremental updates (including a
 *       second signature) as well as appended content, and is reported as
 *       {@link Signature#trailingUncoveredBytes()}, not silently passed.
 *   <li>The file is checked exactly as stored. A document that only opens
 *       after repair cannot be checked this way, because repair rewrites
 *       the bytes the signature covers. Password-protected documents are
 *       not accepted; there is no password overload.
 *   <li>No BouncyCastle dependency is needed: the CMS walk is a small
 *       bounded DER reader in this package and certificates are parsed by
 *       the JDK's {@code CertificateFactory}.
 * </ul>
 */
public final class PdfSignatureCheck {

    /** Whether the digest over the byte-range bytes matches the CMS digest. */
    public enum DigestStatus {
        MATCH,
        MISMATCH,
        UNKNOWN
    }

    /** Whether the CMS signature verifies with the embedded signer key. */
    public enum SignatureStatus {
        VALID,
        INVALID,
        UNKNOWN
    }

    /**
     * One signature dictionary. {@code signerName} (the Sig dictionary
     * {@code /Name}) and {@code signatureDate} (its {@code /M}) are claims
     * from the file; {@code signerSubject} is the subject of the certificate
     * embedded in the CMS blob and matched to the SignerInfo, and
     * {@code cmsSigningTime} is the authenticated signing-time attribute
     * when the CMS carries one.
     */
    public record Signature(
            String fieldName,
            String filter,
            String subFilter,
            String signerName,
            String signatureDate,
            boolean byteRangeWellFormed,
            long trailingUncoveredBytes,
            String digestAlgorithm,
            DigestStatus digestStatus,
            SignatureStatus signatureStatus,
            String signerSubject,
            Instant cmsSigningTime,
            List<String> notes) {

        public Signature {
            notes = List.copyOf(notes);
        }

        /**
         * True only when the byte range is well formed, its digest matches
         * the CMS digest and the CMS signature verifies with the embedded
         * signer certificate's key. This is internal consistency only; see
         * the class documentation for what it does not establish.
         */
        public boolean checksPass() {
            return byteRangeWellFormed && digestStatus == DigestStatus.MATCH
                    && signatureStatus == SignatureStatus.VALID;
        }
    }

    /** Every signature dictionary found, in field order, Perms-only ones last. */
    public record Report(List<Signature> signatures) {

        public Report {
            signatures = List.copyOf(signatures);
        }

        public boolean signed() {
            return !signatures.isEmpty();
        }

        /** True when signed and every reported signature passes {@link Signature#checksPass()}. */
        public boolean allChecksPass() {
            return signed()
                    && signatures.stream().allMatch(Signature::checksPass);
        }
    }

    private PdfSignatureCheck() {}

    public static Report check(Path pdf) throws IOException {
        Objects.requireNonNull(pdf, "pdf");
        PdfFiles.checkSize(pdf);
        return check(Files.readAllBytes(pdf));
    }

    public static Report check(byte[] source) throws IOException {
        Objects.requireNonNull(source, "source");
        if (source.length == 0) {
            throw new IOException("The PDF could not be opened: the file is empty");
        }
        if (source.length > PdfFiles.MAX_INPUT_BYTES) {
            throw new IOException("The PDF is larger than " + (PdfFiles.MAX_INPUT_BYTES >> 20) + " MB");
        }
        List<Found> found;
        try (PDDocument document = Loader.loadPDF(source)) {
            PdfFiles.stopIfInterrupted();
            found = discover(document);
        } catch (IOException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IOException("The PDF could not be opened as stored: " + e.getMessage(), e);
        }
        List<Signature> signatures = new ArrayList<>();
        for (Found one : found) {
            PdfFiles.stopIfInterrupted();
            signatures.add(evaluate(source, one));
        }
        return new Report(signatures);
    }

    private record Found(String fieldName, COSDictionary dictionary) {}

    private static List<Found> discover(PDDocument document) throws IOException {
        Map<COSDictionary, Found> byIdentity = new LinkedHashMap<>();
        Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        PDAcroForm form = document.getDocumentCatalog().getAcroForm(null);
        if (form != null) {
            for (PDField field : form.getFieldTree()) {
                PdfFiles.stopIfInterrupted();
                if (field instanceof PDSignatureField
                        && field.getCOSObject().getDictionaryObject(COSName.V) instanceof COSDictionary sig
                        && seen.add(sig)) {
                    byIdentity.put(sig, new Found(field.getFullyQualifiedName(), sig));
                }
            }
        }
        COSDictionary catalog = document.getDocumentCatalog().getCOSObject();
        if (catalog.getDictionaryObject(COSName.PERMS) instanceof COSDictionary perms) {
            for (COSBase value : perms.getValues()) {
                COSDictionary sig = dictionary(value);
                if (sig != null && looksLikeSignature(sig) && seen.add(sig)) {
                    byIdentity.put(sig, new Found(null, sig));
                }
            }
        }
        return List.copyOf(byIdentity.values());
    }

    private static boolean looksLikeSignature(COSDictionary dict) {
        return COSName.SIG.equals(dict.getCOSName(COSName.TYPE))
                || COSName.DOC_TIME_STAMP.equals(dict.getCOSName(COSName.TYPE))
                || dict.containsKey(COSName.BYTERANGE);
    }

    private static String name(COSDictionary dict, COSName key) {
        COSName value = dict.getCOSName(key);
        return value == null ? null : value.getName();
    }

    private static COSDictionary dictionary(COSBase value) {
        COSBase direct = value instanceof COSObject reference ? reference.getObject() : value;
        return direct instanceof COSDictionary dict ? dict : null;
    }

    private static Signature evaluate(byte[] source, Found found) {
        COSDictionary dict = found.dictionary();
        List<String> notes = new ArrayList<>();
        String filter = name(dict, COSName.FILTER);
        String subFilter = name(dict, COSName.SUB_FILTER);
        if (filter != null && !"Adobe.PPKLite".equals(filter)) {
            notes.add("The signature Filter is /" + filter
                    + ", not /Adobe.PPKLite; the CMS checks below assume a PKCS#7-style handler");
        }
        if (subFilter == null) {
            notes.add("The signature dictionary has no /SubFilter");
        }
        boolean timestamp = COSName.DOC_TIME_STAMP.equals(dict.getCOSName(COSName.TYPE))
                || "ETSI.RFC3161".equals(subFilter);

        long[] ranges = byteRange(dict, notes);
        boolean hashable = ranges != null && inBounds(source, ranges, notes);
        boolean wellFormed = hashable && checkGaps(source, dict, ranges, notes);
        long trailing = hashable ? source.length - lastEnd(ranges) : -1;
        if (trailing > 0) {
            notes.add(trailing + " bytes after the last ByteRange segment are not covered by this "
                    + "signature (a later incremental update, or appended content)");
        }

        byte[] contents = contents(dict, notes);
        CmsInfo cms = null;
        if (contents != null && !allZero(contents)) {
            try {
                cms = CmsInfo.parse(contents);
            } catch (IOException | RuntimeException e) {
                notes.add("The /Contents value is not a parseable CMS SignedData (" + e.getMessage()
                        + "); digest and signature checks are unavailable");
            }
        } else if (contents != null) {
            notes.add("The /Contents value is an empty or zero placeholder");
        }
        if (cms != null && cms.signerCount > 1) {
            notes.add(cms.signerCount + " SignerInfo values are present; only the first is checked");
        }
        if (timestamp) {
            notes.add("This is a document timestamp token, not a signer signature; "
                    + "only its byte range is reported");
        }

        String jcaDigest = cms == null ? null : jcaDigest(cms.digestOid);
        String digestName = jcaDigest != null ? jcaDigest : cms == null ? null : cms.digestOid;
        if (cms != null && jcaDigest == null) {
            notes.add("The CMS digest algorithm OID " + cms.digestOid + " is not recognised");
        }
        if ("MD5".equals(jcaDigest) || "SHA-1".equals(jcaDigest)) {
            notes.add(jcaDigest + " is a weak digest; a match is correspondingly weak evidence");
        }

        byte[] rangeHash = null;
        if (hashable && jcaDigest != null) {
            try {
                rangeHash = digest(source, ranges, jcaDigest);
            } catch (NoSuchAlgorithmException e) {
                notes.add("The JDK has no " + jcaDigest + " message digest");
            }
        }
        DigestStatus digestVerdict = digestStatus(subFilter, timestamp, cms, rangeHash, jcaDigest, notes);

        X509Certificate signerCert = signerCertificate(cms, notes);
        String subject = signerCert == null ? null : signerCert.getSubjectX500Principal().getName();
        SignatureStatus signatureVerdict = signatureStatus(
                source, ranges, hashable, subFilter, timestamp, cms, signerCert, jcaDigest, notes);

        return new Signature(
                found.fieldName(),
                filter,
                subFilter,
                dict.getString(COSName.NAME),
                dict.getString(COSName.M),
                wellFormed,
                trailing,
                digestName,
                digestVerdict,
                signatureVerdict,
                subject,
                cms == null ? null : cms.signingTime,
                notes);
    }

    private static long[] byteRange(COSDictionary dict, List<String> notes) {
        COSBase value = dict.getDictionaryObject(COSName.BYTERANGE);
        if (!(value instanceof COSArray array)) {
            notes.add("The signature dictionary has no usable /ByteRange array");
            return null;
        }
        long[] ranges = new long[array.size()];
        for (int i = 0; i < array.size(); i++) {
            if (!(array.getObject(i) instanceof COSNumber number)) {
                notes.add("The /ByteRange entry " + i + " is not a number");
                return null;
            }
            ranges[i] = number.longValue();
        }
        if (ranges.length < 4 || ranges.length % 2 != 0) {
            notes.add("The /ByteRange must hold an even number of offsets and lengths, at least four");
            return null;
        }
        boolean ok = true;
        for (int i = 0; i < ranges.length; i += 2) {
            if (ranges[i] < 0 || ranges[i + 1] < 0) {
                notes.add("The /ByteRange segment starting at " + ranges[i] + " is negative");
                ok = false;
            }
        }
        return ok ? ranges : null;
    }

    private static boolean inBounds(byte[] source, long[] ranges, List<String> notes) {
        boolean ok = true;
        long previousEnd = 0;
        for (int i = 0; i < ranges.length; i += 2) {
            long start = ranges[i];
            long length = ranges[i + 1];
            if (start > source.length || length > source.length - start) {
                notes.add("The /ByteRange segment at " + start + " with length " + length
                        + " runs past the end of the file (" + source.length + " bytes)");
                ok = false;
                continue;
            }
            if (i > 0 && start < previousEnd) {
                notes.add("The /ByteRange segments overlap or are out of order at offset " + start);
                ok = false;
            }
            previousEnd = start + length;
        }
        if (ranges.length > 0 && ranges[0] != 0) {
            notes.add("The first /ByteRange segment starts at " + ranges[0] + ", not at the start of the file");
            ok = false;
        }
        return ok;
    }

    private static long lastEnd(long[] ranges) {
        return ranges[ranges.length - 2] + ranges[ranges.length - 1];
    }

    /** The gap between the first two segments must be exactly the /Contents hex string. */
    private static boolean checkGaps(byte[] source, COSDictionary dict, long[] ranges, List<String> notes) {
        if (ranges == null) {
            return false;
        }
        if (ranges.length > 4) {
            notes.add("The /ByteRange has more than two segments; only the first gap is checked "
                    + "against /Contents");
        }
        long gapStart = ranges[0] + ranges[1];
        long gapEnd = ranges[2];
        if (gapEnd < gapStart || gapStart > source.length || gapEnd > source.length) {
            notes.add("The /ByteRange segments overlap around the /Contents string");
            return false;
        }
        byte[] contents;
        try {
            contents = contents(dict, new ArrayList<>());
        } catch (RuntimeException e) {
            contents = null;
        }
        if (contents == null) {
            notes.add("The signature dictionary has no readable /Contents string to compare with the gap");
            return false;
        }
        int start = (int) gapStart;
        int end = (int) gapEnd;
        if (start >= end || source[start] != '<' || source[end - 1] != '>') {
            notes.add("The gap between the first two /ByteRange segments is not the /Contents hex string");
            return false;
        }
        byte[] decoded = hexDecode(source, start + 1, end - 1);
        if (decoded == null || !Arrays.equals(decoded, contents)) {
            notes.add("The /Contents string in the gap does not match the dictionary /Contents value");
            return false;
        }
        return true;
    }

    private static byte[] hexDecode(byte[] source, int from, int to) {
        StringBuilder hex = new StringBuilder(to - from);
        for (int i = from; i < to; i++) {
            byte b = source[i];
            if (!Character.isWhitespace((char) b)) {
                hex.append((char) b);
            }
        }
        if (hex.length() % 2 != 0) {
            hex.append('0');
        }
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(hex.charAt(i * 2), 16);
            int lo = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                return null;
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    private static byte[] contents(COSDictionary dict, List<String> notes) {
        COSBase value = dict.getDictionaryObject(COSName.CONTENTS);
        if (value instanceof COSString string) {
            return string.getBytes();
        }
        if (value != null) {
            notes.add("The /Contents value is not a string");
        }
        return null;
    }

    private static boolean allZero(byte[] bytes) {
        for (byte b : bytes) {
            if (b != 0) {
                return false;
            }
        }
        return bytes.length > 0;
    }

    private static DigestStatus digestStatus(
            String subFilter,
            boolean timestamp,
            CmsInfo cms,
            byte[] rangeHash,
            String jcaDigest,
            List<String> notes) {
        if (timestamp || cms == null || rangeHash == null) {
            return DigestStatus.UNKNOWN;
        }
        if ("adbe.pkcs7.sha1".equals(subFilter)) {
            if (cms.encapsulatedContent == null) {
                notes.add("An adbe.pkcs7.sha1 signature carries the byte-range digest as encapsulated "
                        + "content, but this CMS blob has none");
                return DigestStatus.UNKNOWN;
            }
            boolean ok = MessageDigest.isEqual(rangeHash, cms.encapsulatedContent);
            if (cms.messageDigest != null && jcaDigest != null) {
                try {
                    byte[] encapHash = MessageDigest.getInstance(jcaDigest)
                            .digest(cms.encapsulatedContent);
                    if (!MessageDigest.isEqual(encapHash, cms.messageDigest)) {
                        notes.add("The CMS messageDigest attribute does not match the encapsulated content");
                        ok = false;
                    }
                } catch (NoSuchAlgorithmException ignored) {
                    ok = false;
                }
            }
            return ok ? DigestStatus.MATCH : DigestStatus.MISMATCH;
        }
        if (cms.messageDigest != null) {
            if (MessageDigest.isEqual(rangeHash, cms.messageDigest)) {
                return DigestStatus.MATCH;
            }
            if (cms.encapsulatedContent != null
                    && MessageDigest.isEqual(rangeHash, cms.encapsulatedContent)) {
                notes.add("The CMS messageDigest does not cover the byte ranges, but the "
                        + "encapsulated content is their digest");
                return DigestStatus.MATCH;
            }
            return DigestStatus.MISMATCH;
        }
        if (cms.encapsulatedContent != null) {
            return MessageDigest.isEqual(rangeHash, cms.encapsulatedContent)
                    ? DigestStatus.MATCH : DigestStatus.MISMATCH;
        }
        notes.add("The CMS blob has neither a messageDigest signed attribute nor encapsulated content");
        return DigestStatus.UNKNOWN;
    }

    private static byte[] digest(byte[] source, long[] ranges, String jcaDigest)
            throws NoSuchAlgorithmException {
        MessageDigest digest = MessageDigest.getInstance(jcaDigest);
        for (int i = 0; i < ranges.length; i += 2) {
            digest.update(source, (int) ranges[i], (int) ranges[i + 1]);
        }
        return digest.digest();
    }

    private static byte[] covered(byte[] source, long[] ranges) {
        long total = 0;
        for (int i = 1; i < ranges.length; i += 2) {
            total += ranges[i];
        }
        byte[] out = new byte[(int) total];
        int at = 0;
        for (int i = 0; i < ranges.length; i += 2) {
            System.arraycopy(source, (int) ranges[i], out, at, (int) ranges[i + 1]);
            at += (int) ranges[i + 1];
        }
        return out;
    }

    private static X509Certificate signerCertificate(CmsInfo cms, List<String> notes) {
        if (cms == null) {
            return null;
        }
        if (cms.certificates.isEmpty()) {
            notes.add("The CMS blob embeds no certificate, so no signer subject can be reported");
            return null;
        }
        List<X509Certificate> parsed = new ArrayList<>();
        CertificateFactory factory;
        try {
            factory = CertificateFactory.getInstance("X.509");
        } catch (Exception e) {
            notes.add("The JDK cannot parse X.509 certificates here (" + e.getMessage() + ")");
            return null;
        }
        for (byte[] der : cms.certificates) {
            try (InputStream in = new ByteArrayInputStream(der)) {
                if (factory.generateCertificate(in) instanceof X509Certificate cert) {
                    parsed.add(cert);
                }
            } catch (Exception ignored) {
                notes.add("An embedded certificate could not be parsed and was skipped");
            }
        }
        if (cms.signerIssuer != null && cms.signerSerial != null) {
            for (X509Certificate cert : parsed) {
                if (Arrays.equals(cert.getIssuerX500Principal().getEncoded(), cms.signerIssuer)
                        && cert.getSerialNumber().equals(cms.signerSerial)) {
                    return cert;
                }
            }
            notes.add("No embedded certificate matches the SignerInfo issuer and serial number");
            return null;
        }
        if (parsed.size() == 1) {
            notes.add("The SignerInfo does not name its signer by issuer and serial number; "
                    + "the sole embedded certificate is reported");
            return parsed.get(0);
        }
        notes.add("The SignerInfo does not name its signer by issuer and serial number and "
                + parsed.size() + " certificates are embedded, so none is selected");
        return null;
    }

    private static SignatureStatus signatureStatus(
            byte[] source,
            long[] ranges,
            boolean hashable,
            String subFilter,
            boolean timestamp,
            CmsInfo cms,
            X509Certificate signerCert,
            String jcaDigest,
            List<String> notes) {
        if (timestamp || cms == null || signerCert == null) {
            return SignatureStatus.UNKNOWN;
        }
        String jca = jcaSignature(cms.signatureOid, jcaDigest, notes);
        if (jca == null) {
            return SignatureStatus.UNKNOWN;
        }
        byte[] data;
        if (cms.signedAttributesSet != null) {
            data = cms.signedAttributesSet;
        } else if (cms.encapsulatedContent != null
                && ("adbe.pkcs7.sha1".equals(subFilter) || cms.messageDigest == null)) {
            data = cms.encapsulatedContent;
        } else if (hashable) {
            data = covered(source, ranges);
        } else {
            notes.add("The signature cannot be checked because its signed content is unavailable");
            return SignatureStatus.UNKNOWN;
        }
        try {
            PublicKey key = signerCert.getPublicKey();
            java.security.Signature verify = java.security.Signature.getInstance(jca);
            verify.initVerify(key);
            verify.update(data);
            return verify.verify(cms.signature) ? SignatureStatus.VALID : SignatureStatus.INVALID;
        } catch (Exception e) {
            notes.add("The CMS signature could not be verified with the JDK (" + e.getMessage() + ")");
            return SignatureStatus.UNKNOWN;
        }
    }

    private static String jcaSignature(String oid, String jcaDigest, List<String> notes) {
        String found = switch (oid) {
            case "1.2.840.113549.1.1.4" -> "MD5withRSA";
            case "1.2.840.113549.1.1.5" -> "SHA1withRSA";
            case "1.2.840.113549.1.1.14" -> "SHA224withRSA";
            case "1.2.840.113549.1.1.11" -> "SHA256withRSA";
            case "1.2.840.113549.1.1.12" -> "SHA384withRSA";
            case "1.2.840.113549.1.1.13" -> "SHA512withRSA";
            case "1.2.840.10045.4.1" -> "SHA1withECDSA";
            case "1.2.840.10045.4.3.1" -> "SHA224withECDSA";
            case "1.2.840.10045.4.3.2" -> "SHA256withECDSA";
            case "1.2.840.10045.4.3.3" -> "SHA384withECDSA";
            case "1.2.840.10045.4.3.4" -> "SHA512withECDSA";
            case "1.2.840.10040.4.3" -> "SHA1withDSA";
            case "2.16.840.1.101.3.4.3.2" -> "SHA256withDSA";
            case "1.3.101.112" -> "Ed25519";
            case "1.3.101.113" -> "Ed448";
            case "1.2.840.113549.1.1.1" -> withFamily(jcaDigest, "withRSA");
            case "1.2.840.10045.2.1" -> withFamily(jcaDigest, "withECDSA");
            case "1.2.840.113549.1.1.10" -> {
                notes.add("The CMS uses RSASSA-PSS, which is not verified here");
                yield null;
            }
            default -> null;
        };
        if (found == null && !"1.2.840.113549.1.1.10".equals(oid)) {
            notes.add("The CMS signature algorithm OID " + oid + " is not verified here");
        }
        return found;
    }

    private static String jcaDigest(String oid) {
        return switch (oid) {
            case "1.3.14.3.2.26" -> "SHA-1";
            case "1.2.840.113549.2.5" -> "MD5";
            case "2.16.840.1.101.3.4.2.4" -> "SHA-224";
            case "2.16.840.1.101.3.4.2.1" -> "SHA-256";
            case "2.16.840.1.101.3.4.2.2" -> "SHA-384";
            case "2.16.840.1.101.3.4.2.3" -> "SHA-512";
            case "2.16.840.1.101.3.4.2.8" -> "SHA3-256";
            case "2.16.840.1.101.3.4.2.9" -> "SHA3-384";
            case "2.16.840.1.101.3.4.2.10" -> "SHA3-512";
            default -> null;
        };
    }

    /** "SHA-256" + "withRSA" is "SHA256withRSA" to the JDK; "SHA3-256" keeps its hyphen. */
    private static String withFamily(String jcaDigest, String family) {
        if (jcaDigest == null) {
            return null;
        }
        return jcaDigest.replace("SHA-", "SHA") + family;
    }
}
