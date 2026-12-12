package stirling.software.officeconvert.topdf.odf;

import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;

import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

import stirling.software.officeconvert.UnsupportedFormatException;
import stirling.software.officeconvert.topdf.crypt.Passwords;
import stirling.software.officeconvert.topdf.io.BoundedZip;
import stirling.software.officeconvert.topdf.io.Dom;
import stirling.software.officeconvert.topdf.io.OfficeZip;
import stirling.software.officeconvert.topdf.io.ScratchFile;
import stirling.software.officeconvert.topdf.io.SecureXml;
import stirling.software.officeconvert.topdf.io.SourceFile;
import stirling.software.officeconvert.topdf.io.XmlElements;
import stirling.software.officeconvert.topdf.io.XmlSalvage;

public final class OdfDocument implements Closeable {

    public enum Kind {
        TEXT,
        SPREADSHEET,
        PRESENTATION
    }

    static final int MAX_ENTRIES = 10_000;

    static final long MAX_XML_BYTES = 256L << 20;

    static final long MAX_FLAT_BYTES = 256L << 20;

    static final int MAX_PICTURE_BYTES = 64 << 20;

    static final long MAX_TOTAL_BYTES = 1L << 30;

    private final Kind kind;

    private final BoundedZip zip;

    private final Map<String, ZipEntry> entries = new HashMap<>();

    private final Element content;

    private final Element styles;

    private final Element settings;

    final WorkBudget work;

    private long budget = MAX_TOTAL_BYTES;

    private long dense = OfficeZip.Limits.DEFAULT.maxDenseBytes();

    private boolean damaged;

    private boolean truncated;

    private Element meta;

    private boolean metaRead;

    private OdfEncryption crypt;

    Path scratch;

    private OdfDocument(Kind kind, BoundedZip zip, Element content, Element styles, Element settings,
            long sourceBytes) {
        this.kind = kind;
        this.work = new WorkBudget(sourceBytes);
        this.zip = zip;
        this.content = content;
        this.styles = styles;
        this.settings = settings;
    }

    public Kind kind() {
        return kind;
    }

    Element content() {
        return content;
    }

    Element styles() {
        return styles;
    }

    Element settings() {
        return settings;
    }

    Element meta() {
        if (!metaRead) {
            metaRead = true;
            try {
                Element root = zip == null ? content : xml("meta.xml", false);
                meta = Dom.kid(root, Ns.OFFICE, "meta");
            } catch (IOException | RuntimeException e) {
                meta = null;
            }
        }
        return meta;
    }

    boolean damaged() {
        return damaged;
    }

    void truncated() {
        truncated = true;
    }

    boolean lost() {
        return damaged || truncated || work.spent();
    }

    boolean flat() {
        return zip == null;
    }

    boolean hasMacros() {
        if (zip == null) {
            return Dom.kid(content, Ns.OFFICE, "scripts") != null
                    && !Dom.kids(Dom.kid(content, Ns.OFFICE, "scripts")).isEmpty();
        }
        for (String name : entries.keySet()) {
            String n = name.toLowerCase(Locale.ROOT);
            if (n.startsWith("basic/") || n.startsWith("scripts/")) {
                return true;
            }
        }
        Element scripts = Dom.kid(content, Ns.OFFICE, "scripts");
        return scripts != null && !Dom.kids(scripts).isEmpty();
    }

    public static long estimate(Path file) {
        try {
            long size = SourceFile.size(file);
            if (size > 0 && isZip(file)) {
                long xml = BoundedZip.inflatedSize(file, List.of("content.xml", "styles.xml"), MAX_XML_BYTES);
                OdfEncryption.Cost sealed = sealedCost(file);
                xml = Math.max(xml, Math.min(MAX_XML_BYTES * 2, sealed.plainBytes()));
                return (64L << 20) + Math.min(MAX_XML_BYTES * 2, xml) * 10 + size * 2 + WorkBudget.heap(xml)
                        + sealed.argon2Bytes();
            }
            return (64L << 20) + size * 12 + WorkBudget.heap(size);
        } catch (IOException | RuntimeException e) {
            return 256L << 20;
        }
    }

    public static Kind sniff(Path file) {
        try {
            if (isZip(file)) {
                try (BoundedZip z = BoundedZip.open(file)) {
                    return kindOf(z);
                }
            }
            return flatKind(file);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    static OdfDocument open(Path file) throws IOException {
        return open(file, null);
    }

    static OdfDocument open(Path file, String password) throws IOException {
        if (isZip(file)) {
            return openZip(file, password, false);
        }
        if (SourceFile.size(file) > MAX_FLAT_BYTES) {
            throw new OfficeZip.Oversized("The document is too large: a flat OpenDocument file over "
                    + (MAX_FLAT_BYTES >> 20) + " MB");
        }
        Kind kind = flatKind(file);
        if (kind == null) {
            throw new UnsupportedFormatException("The file is not an OpenDocument text, spreadsheet or presentation");
        }
        byte[] data = SourceFile.read(file, MAX_FLAT_BYTES);
        Document doc;
        boolean damaged = false;
        try {
            doc = SecureXml.parse(new ByteArrayInputStream(data), file.getFileName().toString(),
                    XmlElements.documentElements());
        } catch (IOException e) {
            if (spent(e)) {
                throw e;
            }
            byte[] declared = withPrefixes(data, e);
            Document fixed = declared == data ? null : parseOrNull(declared, file.getFileName().toString());
            if (fixed != null) {
                doc = fixed;
            } else {
                byte[] salvaged = SecureXml.refusedDoctype(e) ? null : XmlSalvage.salvage(declared);
                if (salvaged == null || salvaged == declared) {
                    throw e;
                }
                doc = SecureXml.parse(new ByteArrayInputStream(salvaged), file.getFileName().toString(),
                        XmlElements.documentElements());
                damaged = true;
            }
        }
        Element root = doc.getDocumentElement();
        OdfDocument d = new OdfDocument(kind, null, root, root, Dom.kid(root, Ns.OFFICE, "settings"), data.length);
        d.damaged = damaged;
        return d;
    }

    private static OdfDocument openZip(Path file, String password, boolean unwrapped) throws IOException {
        BoundedZip z = BoundedZip.open(file);
        try {
            if (z.size() > MAX_ENTRIES) {
                throw new OfficeZip.Oversized("The document is too large: it has more than " + MAX_ENTRIES + " parts");
            }
            Kind kind = kindOf(z);
            if (kind == null) {
                throw new UnsupportedFormatException("The file is not an OpenDocument text, spreadsheet or presentation");
            }
            Map<String, ZipEntry> map = new HashMap<>();
            for (ZipEntry e : z.entries()) {
                if (!e.isDirectory()) {
                    map.putIfAbsent(BoundedZip.normalised(e.getName()), e);
                }
            }
            checkInflation(map.values());
            OdfDocument probe = new OdfDocument(kind, z, null, null, null, 0);
            probe.entries.putAll(map);
            probe.crypt = OdfEncryption.read(probe.bytes("META-INF/manifest.xml", 16L << 20), password);
            if (probe.crypt != null && unwrapped) {
                throw new IOException("The document is encrypted more than once, which no office suite does");
            }
            if (probe.crypt != null && probe.crypt.wholePackage()) {
                return adopt(unwrap(probe, map.get(OdfEncryption.WHOLE_PACKAGE), password), z);
            }
            Element content = probe.xml("content.xml", true);
            Element styles = probe.xml("styles.xml", false);
            Element settings = probe.xml("settings.xml", false);
            if (styles == null) {
                styles = content;
            }
            OdfDocument doc = new OdfDocument(kind, z, content, styles, settings, MAX_TOTAL_BYTES - probe.budget);
            doc.entries.putAll(map);
            doc.crypt = probe.crypt;
            doc.budget = probe.budget;
            doc.dense = probe.dense;
            doc.damaged = probe.damaged;
            return doc;
        } catch (IOException | RuntimeException e) {
            z.close();
            throw e;
        }
    }

    static void checkInflation(Iterable<ZipEntry> entries) throws OfficeZip.Oversized {
        OfficeZip.Limits limits = OfficeZip.Limits.DEFAULT;
        long total = 0;
        long compressed = 0;
        for (ZipEntry e : entries) {
            long size = Math.max(0, e.getSize());
            long csize = Math.max(0, e.getCompressedSize());
            if (size > limits.graceBytes() && csize == 0) {
                throw new OfficeZip.Oversized("The document looks like a zip bomb: the part /" + e.getName()
                        + " inflates without limit");
            }
            total += size;
            compressed += csize;
        }
        if (total > Math.max(limits.graceBytes(), limits.maxDenseBytes())
                && (double) compressed / total < limits.minInflateRatio()) {
            throw new OfficeZip.Oversized("The document looks like a zip bomb: it inflates "
                    + (compressed == 0 ? "without limit" : (total / compressed) + " times"));
        }
    }

    static OdfDocument adopt(OdfDocument inner, Closeable outer) throws IOException {
        try {
            outer.close();
        } catch (IOException | RuntimeException e) {
            try {
                inner.close();
            } catch (IOException | RuntimeException suppressed) {
                e.addSuppressed(suppressed);
            }
            throw e;
        }
        return inner;
    }

    private static OdfDocument unwrap(OdfDocument outer, ZipEntry sealed, String password) throws IOException {
        if (sealed == null) {
            throw new IOException("The document is damaged: it has no " + OdfEncryption.WHOLE_PACKAGE);
        }
        byte[] encrypted;
        try (InputStream in = outer.zip.open(sealed, sealedCap(MAX_TOTAL_BYTES))) {
            encrypted = in.readAllBytes();
        }
        Path inner = ScratchFile.write(".odf", out -> outer.crypt.unwrap(encrypted, out, MAX_TOTAL_BYTES));
        try {
            OdfDocument doc = openZip(inner, password, true);
            doc.scratch = inner;
            return doc;
        } catch (IOException | RuntimeException e) {
            ScratchFile.delete(inner);
            throw e;
        }
    }

    private static OdfEncryption.Cost sealedCost(Path file) throws IOException {
        try (BoundedZip z = BoundedZip.open(file)) {
            ZipEntry m = z.entry("META-INF/manifest.xml");
            if (m == null || m.getSize() > (4L << 20)) {
                return new OdfEncryption.Cost(0, 0);
            }
            byte[] manifest;
            try (InputStream in = z.open(m, 4L << 20)) {
                manifest = in.readNBytes(4 << 20);
            }
            return OdfEncryption.declared(manifest, List.of("content.xml", "styles.xml", OdfEncryption.WHOLE_PACKAGE));
        }
    }

    private static long sealedCap(long max) {
        return max + (max >> 8) + 4096;
    }

    private Element xml(String name, boolean required) throws IOException {
        byte[] data;
        try {
            data = bytes(name, MAX_XML_BYTES);
        } catch (OfficeZip.Oversized | Passwords.Refused e) {
            throw e;
        } catch (IOException e) {
            if (required) {
                throw e;
            }
            return null;
        }
        if (data == null) {
            if (required) {
                throw new IOException("The document is damaged: it has no " + name);
            }
            return null;
        }
        try {
            return SecureXml.parse(new ByteArrayInputStream(data), "/" + name, XmlElements.documentElements())
                    .getDocumentElement();
        } catch (IOException e) {
            if (spent(e)) {
                throw e;
            }
            byte[] declared = withPrefixes(data, e);
            Document fixed = declared == data ? null : parseOrNull(declared, "/" + name);
            if (fixed != null) {
                return fixed.getDocumentElement();
            }
            data = declared;
            byte[] salvaged = SecureXml.refusedDoctype(e) ? null : XmlSalvage.salvage(data);
            if (salvaged != null && salvaged != data) {
                damaged = true;
                return SecureXml.parse(new ByteArrayInputStream(salvaged), "/" + name, XmlElements.documentElements())
                        .getDocumentElement();
            }
            if (required || SecureXml.refusedDoctype(e)) {
                throw new IOException("The document is damaged: " + name + " is not well-formed XML", e);
            }
            return null;
        }
    }

    private static byte[] withPrefixes(byte[] data, IOException e) {
        byte[] declared = OdfPrefixes.unbound(e) ? OdfPrefixes.declare(data) : null;
        return declared == null ? data : declared;
    }

    private static Document parseOrNull(byte[] data, String part) throws IOException {
        try {
            return SecureXml.parse(new ByteArrayInputStream(data), part, XmlElements.documentElements());
        } catch (IOException e) {
            if (spent(e)) {
                throw e;
            }
            return null;
        }
    }

    // Past the element budget or stopped: salvaging and parsing again would spend as much a second time
    private static boolean spent(IOException e) {
        int depth = 0;
        for (Throwable t = e; t != null && depth++ < 16; t = t.getCause()) {
            if (t instanceof OfficeZip.Oversized || t instanceof InterruptedIOException) {
                return true;
            }
        }
        return false;
    }

    private byte[] bytes(String name, long max) throws IOException {
        ZipEntry e = entries.get(name);
        if (e == null) {
            return null;
        }
        boolean sealed = crypt != null && crypt.sealed(name);
        if ((sealed ? crypt.size(name) : e.getSize()) > max) {
            throw new OfficeZip.Oversized("The document is too large: the part /" + name + " is over "
                    + (max >> 20) + " MB");
        }
        try (InputStream in = sealed ? decrypted(name, e, max) : new Inflation(zip.open(e, max), e)) {
            byte[] data = in.readNBytes((int) Math.min(Integer.MAX_VALUE - 16, Math.min(max, budget) + 1));
            if (data.length > max) {
                throw new OfficeZip.Oversized("The document is too large: the part /" + name + " is over "
                        + (max >> 20) + " MB");
            }
            if (data.length > budget) {
                throw new OfficeZip.Oversized("The document is too large: over " + (MAX_TOTAL_BYTES >> 20)
                        + " MB uncompressed");
            }
            budget -= data.length;
            return data;
        }
    }

    // OfficeZip's rule: past the grace size a part may not inflate over 100 times, bar dense parts up to 48 MB in all
    private final class Inflation extends FilterInputStream {

        private final ZipEntry entry;

        private long count;

        private boolean over;

        Inflation(InputStream in, ZipEntry entry) {
            super(in);
            this.entry = entry;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) {
                count += n;
                OfficeZip.Limits limits = OfficeZip.Limits.DEFAULT;
                if (!over && count > limits.graceBytes()
                        && Math.max(0, entry.getCompressedSize()) < count * limits.minInflateRatio()) {
                    over = true;
                    dense -= count - n;
                }
                if (over && (dense -= n) < 0) {
                    throw new OfficeZip.Oversized("The document looks like a zip bomb: the part /" + entry.getName()
                            + " inflates more than " + Math.round(1 / limits.minInflateRatio()) + " times");
                }
            }
            return n;
        }
    }

    private InputStream decrypted(String name, ZipEntry e, long max) throws IOException {
        byte[] encrypted;
        try (InputStream raw = zip.open(e, sealedCap(max))) {
            encrypted = raw.readAllBytes();
        }
        return crypt.open(name, encrypted);
    }

    byte[] picture(String href) {
        String name = internal(href);
        if (name == null || zip == null) {
            return null;
        }
        try {
            return bytes(name, MAX_PICTURE_BYTES);
        } catch (IOException e) {
            return null;
        }
    }

    String chart(Element object) throws IOException {
        if (work.spent()) {
            return null;
        }
        Element[] parts = objectParts(object);
        return parts == null ? null : OdfChart.part(parts[0], parts[1], work);
    }

    String math(Element object) {
        Element[] parts = objectParts(object);
        if (parts == null) {
            return null;
        }
        Element root = parts[0];
        Element math = MathOmml.root(root);
        if (math == null) {
            Element body = Dom.kid(root, Ns.OFFICE, "body");
            math = MathOmml.root(Dom.kid(body, Ns.OFFICE, "formula"));
        }
        try {
            return MathOmml.omml(math);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private Element[] objectParts(Element object) {
        Element inline = Dom.kid(object, Ns.OFFICE, "document");
        if (inline != null) {
            return new Element[] {inline, inline};
        }
        Element math = MathOmml.root(object);
        if (math != null) {
            return new Element[] {math, null};
        }
        String dir = internal(Dom.attr(object, Ns.XLINK, "href"));
        if (dir == null || zip == null) {
            return null;
        }
        while (dir.endsWith("/")) {
            dir = dir.substring(0, dir.length() - 1);
        }
        try {
            byte[] content = bytes(dir + "/content.xml", MAX_PICTURE_BYTES);
            if (content == null) {
                return null;
            }
            byte[] styles = bytes(dir + "/styles.xml", MAX_PICTURE_BYTES);
            Element c = SecureXml.parse(new ByteArrayInputStream(content)).getDocumentElement();
            Element st = styles == null ? null : SecureXml.parse(new ByteArrayInputStream(styles)).getDocumentElement();
            return new Element[] {c, st};
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    boolean exists(String href) {
        String name = internal(href);
        return name != null && zip != null && entries.containsKey(name);
    }

    static byte[] binaryData(Element image) {
        Element bin = Dom.kid(image, Ns.OFFICE, "binary-data");
        if (bin == null) {
            return null;
        }
        String b64 = bin.getTextContent();
        if (b64 == null || b64.length() > MAX_PICTURE_BYTES * 4L / 3 + 4096) {
            return null;
        }
        try {
            return Base64.getMimeDecoder().decode(b64);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static boolean external(String href) {
        return href != null && !href.isBlank() && internal(href) == null;
    }

    static String internal(String href) {
        if (href == null) {
            return null;
        }
        String h = href.trim();
        while (h.startsWith("./")) {
            h = h.substring(2);
        }
        if (h.isEmpty() || h.startsWith("/") || h.startsWith("\\") || h.startsWith("#")
                || h.matches("^[A-Za-z][A-Za-z0-9+.\\-]*:.*")) {
            return null;
        }
        for (String seg : h.replace('\\', '/').split("/")) {
            if (seg.equals("..")) {
                return null;
            }
        }
        return h.replace('\\', '/');
    }

    private static boolean isZip(Path file) throws IOException {
        try (InputStream in = SourceFile.open(file)) {
            byte[] head = in.readNBytes(4);
            return head.length == 4 && head[0] == 'P' && head[1] == 'K' && head[2] == 3 && head[3] == 4;
        }
    }

    private static Kind kindOf(BoundedZip z) throws IOException {
        Kind kind = kindOf(mimetype(z));
        return kind != null ? kind : kindOf(contentMimetype(z));
    }

    private static String contentMimetype(BoundedZip z) {
        ZipEntry e = z.entry("content.xml");
        if (e == null) {
            return null;
        }
        long cap = Math.min(Math.max(1, e.getSize()), 1L << 20);
        try (InputStream in = z.open(e, cap)) {
            XMLStreamReader r = SecureXml.reader(in);
            try {
                while (r.hasNext()) {
                    if (r.next() == XMLStreamConstants.START_ELEMENT) {
                        if (Ns.OFFICE.equals(r.getNamespaceURI()) && "document-content".equals(r.getLocalName())) {
                            return r.getAttributeValue(Ns.OFFICE, "mimetype");
                        }
                        return null;
                    }
                }
                return null;
            } finally {
                r.close();
            }
        } catch (IOException | RuntimeException | javax.xml.stream.XMLStreamException ignored) {
            return null;
        }
    }

    private static String mimetype(BoundedZip z) throws IOException {
        ZipEntry e = z.entry("mimetype");
        String declared = null;
        if (e != null && e.getSize() <= 512) {
            try (InputStream in = z.open(e, 512)) {
                declared = new String(in.readNBytes(512), StandardCharsets.US_ASCII).trim();
            }
        }
        if (kindOf(declared) != null) {
            return declared;
        }
        ZipEntry m = z.entry("META-INF/manifest.xml");
        if (m == null || m.getSize() > (4L << 20)) {
            return null;
        }
        Document doc;
        try (InputStream in = z.open(m, 4L << 20)) {
            doc = SecureXml.parse(new ByteArrayInputStream(in.readNBytes(4 << 20)));
        }
        for (Element f : Dom.kids(doc.getDocumentElement(), Ns.MANIFEST, "file-entry")) {
            if ("/".equals(Dom.attr(f, Ns.MANIFEST, "full-path"))) {
                return Dom.attr(f, Ns.MANIFEST, "media-type");
            }
        }
        return null;
    }

    static Kind kindOf(String mimetype) {
        if (mimetype == null) {
            return null;
        }
        return switch (mimetype.trim().toLowerCase(Locale.ROOT)) {
            case "application/vnd.oasis.opendocument.text", "application/vnd.oasis.opendocument.text-template",
                    "application/vnd.oasis.opendocument.text-master",
                    "application/vnd.oasis.opendocument.text-master-template" -> Kind.TEXT;
            case "application/vnd.oasis.opendocument.spreadsheet",
                    "application/vnd.oasis.opendocument.spreadsheet-template" -> Kind.SPREADSHEET;
            case "application/vnd.oasis.opendocument.presentation",
                    "application/vnd.oasis.opendocument.presentation-template",
                    "application/vnd.oasis.opendocument.graphics",
                    "application/vnd.oasis.opendocument.graphics-template" -> Kind.PRESENTATION;
            default -> null;
        };
    }

    private static Kind flatKind(Path file) {
        try (InputStream in = SourceFile.open(file)) {
            byte[] head = in.readNBytes(1024);
            String h = new String(head, StandardCharsets.UTF_8).replace("﻿", "").stripLeading();
            if (!h.startsWith("<")) {
                return null;
            }
        } catch (IOException e) {
            return null;
        }
        try (InputStream in = SourceFile.open(file)) {
            XMLStreamReader r = SecureXml.reader(in);
            try {
                while (r.hasNext()) {
                    if (r.next() == XMLStreamConstants.START_ELEMENT) {
                        if (!Ns.OFFICE.equals(r.getNamespaceURI()) || !"document".equals(r.getLocalName())) {
                            return null;
                        }
                        return kindOf(r.getAttributeValue(Ns.OFFICE, "mimetype"));
                    }
                }
                return null;
            } finally {
                r.close();
            }
        } catch (IOException | XMLStreamException | RuntimeException e) {
            return null;
        }
    }

    @Override
    public void close() throws IOException {
        try {
            if (zip != null) {
                zip.close();
            }
        } finally {
            if (scratch != null) {
                ScratchFile.delete(scratch);
            }
        }
    }
}
