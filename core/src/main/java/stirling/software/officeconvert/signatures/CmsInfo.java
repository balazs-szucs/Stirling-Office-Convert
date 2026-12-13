package stirling.software.officeconvert.signatures;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import stirling.software.officeconvert.signatures.Der.Node;

/**
 * The fields of the first SignerInfo of a CMS SignedData blob that this
 * package needs: digest and signature algorithm identifiers, the
 * messageDigest signed attribute, the encapsulated content (when present),
 * the encoded signed attributes, the signature value, the embedded
 * certificates and the signer identifier. Anything else in the blob is
 * walked over, not interpreted.
 */
final class CmsInfo {

    private static final String OID_SIGNED_DATA = "1.2.840.113549.1.7.2";
    private static final String OID_MESSAGE_DIGEST = "1.2.840.113549.1.9.4";
    private static final String OID_SIGNING_TIME = "1.2.840.113549.1.9.5";

    private static final int UNIVERSAL = 0;
    private static final int CONTEXT = 2;

    final String digestOid;
    final String signatureOid;
    final byte[] messageDigest;
    final byte[] encapsulatedContent;
    final byte[] signedAttributesSet;
    final byte[] signature;
    final List<byte[]> certificates;
    final byte[] signerIssuer;
    final BigInteger signerSerial;
    final Instant signingTime;
    final int signerCount;

    private CmsInfo(
            String digestOid,
            String signatureOid,
            byte[] messageDigest,
            byte[] encapsulatedContent,
            byte[] signedAttributesSet,
            byte[] signature,
            List<byte[]> certificates,
            byte[] signerIssuer,
            BigInteger signerSerial,
            Instant signingTime,
            int signerCount) {
        this.digestOid = digestOid;
        this.signatureOid = signatureOid;
        this.messageDigest = messageDigest;
        this.encapsulatedContent = encapsulatedContent;
        this.signedAttributesSet = signedAttributesSet;
        this.signature = signature;
        this.certificates = List.copyOf(certificates);
        this.signerIssuer = signerIssuer;
        this.signerSerial = signerSerial;
        this.signingTime = signingTime;
        this.signerCount = signerCount;
    }

    static CmsInfo parse(byte[] contents) throws IOException {
        Der.Node top = Der.read(contents, 0, contents.length);
        if (!top.is(UNIVERSAL, true, 16)) {
            throw new IOException("the contents is not a DER SEQUENCE");
        }
        byte[] der = Der.raw(contents, top);
        List<Node> contentInfo = Der.children(der, top);
        if (contentInfo.size() != 2 || !OID_SIGNED_DATA.equals(Der.oid(der, contentInfo.get(0)))) {
            throw new IOException("the contents is not a CMS SignedData");
        }
        List<Node> wrapped = Der.children(der, contentInfo.get(1));
        if (wrapped.size() != 1 || !wrapped.get(0).is(UNIVERSAL, true, 16)) {
            throw new IOException("the SignedData value is missing");
        }
        List<Node> signedData = Der.children(der, wrapped.get(0));
        if (signedData.size() < 4) {
            throw new IOException("the SignedData value is truncated");
        }
        byte[] encapsulated = encapsulatedContent(der, signedData.get(2));
        List<byte[]> certificates = new ArrayList<>();
        Node signerInfos = null;
        for (int i = 3; i < signedData.size(); i++) {
            Node part = signedData.get(i);
            if (part.is(CONTEXT, true, 0)) {
                for (Node cert : Der.children(der, part)) {
                    if (cert.is(UNIVERSAL, true, 16)) {
                        certificates.add(Der.raw(der, cert));
                    }
                }
            } else if (part.is(UNIVERSAL, true, 17)) {
                signerInfos = part;
            }
        }
        if (signerInfos == null) {
            throw new IOException("the SignedData has no SignerInfo values");
        }
        List<Node> signers = Der.children(der, signerInfos);
        if (signers.isEmpty()) {
            throw new IOException("the SignedData has no SignerInfo values");
        }
        return signer(der, signers.get(0), encapsulated, certificates, signers.size());
    }

    private static CmsInfo signer(
            byte[] der, Node info, byte[] encapsulated, List<byte[]> certificates, int signerCount)
            throws IOException {
        List<Node> fields = Der.children(der, info);
        if (fields.size() < 5) {
            throw new IOException("the SignerInfo value is truncated");
        }
        byte[] issuer = null;
        BigInteger serial = null;
        Node sid = fields.get(1);
        if (sid.is(UNIVERSAL, true, 16)) {
            List<Node> named = Der.children(der, sid);
            if (named.size() == 2) {
                issuer = Der.raw(der, named.get(0));
                byte[] number = Der.content(der, named.get(1));
                serial = number.length == 0 ? null : new BigInteger(number);
            }
        }
        String digestOid = algorithmOid(der, fields.get(2));
        int at = 3;
        byte[] messageDigest = null;
        byte[] signedAttributes = null;
        Instant signingTime = null;
        if (at < fields.size() && fields.get(at).is(CONTEXT, true, 0)) {
            Node attrs = fields.get(at++);
            signedAttributes = Der.raw(der, attrs);
            signedAttributes[0] = 0x31;
            for (Node attribute : Der.children(der, attrs)) {
                List<Node> parts = Der.children(der, attribute);
                if (parts.size() != 2) {
                    continue;
                }
                String oid = Der.oid(der, parts.get(0));
                List<Node> values = Der.children(der, parts.get(1));
                if (values.isEmpty()) {
                    continue;
                }
                if (OID_MESSAGE_DIGEST.equals(oid)) {
                    messageDigest = Der.content(der, values.get(0));
                } else if (OID_SIGNING_TIME.equals(oid)) {
                    signingTime = time(der, values.get(0));
                }
            }
        }
        if (at + 1 >= fields.size()) {
            throw new IOException("the SignerInfo signature is missing");
        }
        String signatureOid = algorithmOid(der, fields.get(at));
        byte[] signature = Der.content(der, fields.get(at + 1));
        return new CmsInfo(
                digestOid,
                signatureOid,
                messageDigest,
                encapsulated,
                signedAttributes,
                signature,
                certificates,
                issuer,
                serial,
                signingTime,
                signerCount);
    }

    private static byte[] encapsulatedContent(byte[] der, Node encap) throws IOException {
        List<Node> parts = Der.children(der, encap);
        if (parts.size() < 2 || !parts.get(1).is(CONTEXT, true, 0)) {
            return null;
        }
        List<Node> carried = Der.children(der, parts.get(1));
        if (carried.isEmpty()) {
            return null;
        }
        Node content = carried.get(0);
        if (!content.constructed) {
            return Der.content(der, content);
        }
        byte[] joined = new byte[0];
        for (Node chunk : Der.children(der, content)) {
            byte[] more = Der.content(der, chunk);
            joined = Arrays.copyOf(joined, joined.length + more.length);
            System.arraycopy(more, 0, joined, joined.length - more.length, more.length);
        }
        return joined;
    }

    private static String algorithmOid(byte[] der, Node sequence) throws IOException {
        List<Node> parts = Der.children(der, sequence);
        if (parts.isEmpty()) {
            throw new IOException("an algorithm identifier is empty");
        }
        return Der.oid(der, parts.get(0));
    }

    private static Instant time(byte[] der, Node node) {
        try {
            String text = new String(Der.content(der, node), StandardCharsets.US_ASCII).strip();
            boolean utcTime = node.is(UNIVERSAL, false, 23);
            if (!utcTime && !node.is(UNIVERSAL, false, 24)) {
                return null;
            }
            String body;
            String tail;
            if (text.endsWith("Z")) {
                body = text.substring(0, text.length() - 1);
                tail = "+00:00";
            } else {
                body = text.substring(0, text.length() - 5);
                String zone = text.substring(text.length() - 5);
                tail = zone.substring(0, 3) + ":" + zone.substring(3);
            }
            String year;
            String rest;
            if (utcTime) {
                int yy = Integer.parseInt(body.substring(0, 2));
                year = (yy < 50 ? "20" : "19") + body.substring(0, 2);
                rest = body.substring(2);
            } else {
                year = body.substring(0, 4);
                rest = body.substring(4);
            }
            String iso = year + "-" + rest.substring(0, 2) + "-" + rest.substring(2, 4)
                    + "T" + rest.substring(4, 6) + ":" + rest.substring(6, 8) + ":" + rest.substring(8, 10)
                    + tail;
            return OffsetDateTime.parse(iso, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant();
        } catch (RuntimeException ignored) {
            return null;
        }
    }
}
