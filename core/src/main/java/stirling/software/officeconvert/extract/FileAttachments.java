package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;

/** Page {@code FileAttachment} annotations and the files they carry, distinct from the catalog's embedded-files name tree. */
public final class FileAttachments {

    private static final Log LOG = LogFactory.getLog(FileAttachments.class);

    /** One attachment's decoded payload. */
    public record Attachment(String fileName, String mediaType, byte[] bytes) {}

    static final long MAX_ATTACHMENT_BYTES = 64L << 20;

    private static final COSName FILE_ATTACHMENT = COSName.getPDFName("FileAttachment");

    private static final List<COSName> NAME_KEYS = List.of(COSName.UF, COSName.F, COSName.UNIX, COSName.DOS, COSName.MAC);

    private static final List<COSName> EF_KEYS = List.of(COSName.UF, COSName.F, COSName.UNIX, COSName.DOS, COSName.MAC);

    private static final Map<String, String> MIME = Map.ofEntries(
            Map.entry("pdf", "application/pdf"), Map.entry("xml", "application/xml"),
            Map.entry("txt", "text/plain"), Map.entry("csv", "text/csv"),
            Map.entry("json", "application/json"), Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"), Map.entry("jpeg", "image/jpeg"),
            Map.entry("gif", "image/gif"), Map.entry("htm", "text/html"),
            Map.entry("html", "text/html"), Map.entry("md", "text/markdown"),
            Map.entry("zip", "application/zip"),
            Map.entry("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"));

    private FileAttachments() {}

    /** Attachments on pages {@code first}..{@code last} (0-based, inclusive); unreadable or oversized ones are named as left out. */
    public static List<Attachment> onPages(PDDocument doc, int first, int last) throws IOException {
        List<Attachment> out = new ArrayList<>();
        List<PDPage> pages = new ArrayList<>();
        try {
            doc.getPages().forEach(pages::add);
        } catch (RuntimeException e) {
            return out;
        }
        for (int i = first; i <= last && i < pages.size(); i++) {
            if (i < 0) {
                continue;
            }
            PdfFiles.stopIfInterrupted();
            COSDictionary page;
            try {
                page = pages.get(i).getCOSObject();
            } catch (RuntimeException e) {
                continue;
            }
            COSArray annots = dictObject(page, COSName.ANNOTS) instanceof COSArray a ? a : null;
            if (annots == null) {
                continue;
            }
            for (int k = 0; k < annots.size(); k++) {
                COSBase raw = dictObject(annots, k);
                COSDictionary annot = raw instanceof COSDictionary d ? d : null;
                if (annot == null || !FILE_ATTACHMENT.equals(annot.getCOSName(COSName.SUBTYPE))) {
                    continue;
                }
                COSBase specRaw = dictObject(annot, COSName.FS);
                COSDictionary spec = specRaw instanceof COSDictionary d ? d : null;
                if (spec == null) {
                    Warnings.leftOut(LOG, "File attachment 'attachment' on page " + (i + 1)
                            + " was left out: it names no file");
                    continue;
                }
                picked(spec, i, out);
            }
        }
        return out;
    }

    private static void picked(COSDictionary spec, int pageIndex, List<Attachment> out) {
        String name = fileName(spec);
        String label = "File attachment '" + name + "' on page " + (pageIndex + 1);
        COSBase efRaw = dictObject(spec, COSName.EF);
        COSDictionary ef = efRaw instanceof COSDictionary d ? d : null;
        COSStream stream = null;
        if (ef != null) {
            for (COSName key : EF_KEYS) {
                if (dictObject(ef, key) instanceof COSStream s) {
                    stream = s;
                    break;
                }
            }
            if (stream == null) {
                for (COSBase v : ef.getValues()) {
                    COSBase actual = v instanceof COSObject o ? o.getObject() : v;
                    if (actual instanceof COSStream s) {
                        stream = s;
                        break;
                    }
                }
            }
        }
        if (stream == null) {
            Warnings.leftOut(LOG, label + " was left out: it carries no embedded file");
            return;
        }
        byte[] bytes;
        try {
            bytes = readBounded(stream);
        } catch (InterruptedIOException | InterruptedException e) {
            Thread.currentThread().interrupt();
            Warnings.leftOut(LOG, label + " was left out: it could not be read", e);
            return;
        } catch (IOException | RuntimeException e) {
            Warnings.leftOut(LOG, label + " was left out: it could not be read", e);
            return;
        }
        if (bytes == null) {
            Warnings.leftOut(LOG, label + " was left out: it is larger than " + (MAX_ATTACHMENT_BYTES >> 20) + " MB");
            return;
        }
        out.add(new Attachment(name, mediaType(stream, name), bytes));
    }

    private static byte[] readBounded(COSStream stream) throws IOException, InterruptedException {
        try (InputStream in = stream.createInputStream()) {
            if (in == null) {
                return null;
            }
            byte[] chunk = new byte[8192];
            java.io.ByteArrayOutputStream held = new java.io.ByteArrayOutputStream();
            long total = 0;
            for (int n; (n = in.read(chunk)) >= 0; ) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedIOException("Conversion interrupted");
                }
                total += n;
                if (total > MAX_ATTACHMENT_BYTES) {
                    return null;
                }
                held.write(chunk, 0, n);
            }
            return held.toByteArray();
        }
    }

    private static String fileName(COSDictionary spec) {
        for (COSName key : NAME_KEYS) {
            COSBase v = spec.getDictionaryObject(key);
            if (v instanceof COSString s && !s.getString().isBlank()) {
                return s.getString();
            }
        }
        return "attachment";
    }

    private static String mediaType(COSStream stream, String name) {
        COSBase sub = stream.getDictionaryObject(COSName.SUBTYPE);
        if (sub instanceof COSName n && n.getName().matches("[-\\w+.]+/[-\\w+.]+")) {
            return n.getName();
        }
        int dot = name.lastIndexOf('.');
        String ext = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        return MIME.getOrDefault(ext, "application/octet-stream");
    }

    private static COSBase dictObject(COSDictionary d, COSName key) {
        if (d == null) {
            return null;
        }
        COSBase v;
        try {
            v = d.getDictionaryObject(key);
        } catch (RuntimeException e) {
            return null;
        }
        return v instanceof COSObject o ? o.getObject() : v;
    }

    private static COSBase dictObject(COSArray array, int index) {
        if (array == null || index < 0 || index >= array.size()) {
            return null;
        }
        COSBase v;
        try {
            v = array.getObject(index);
        } catch (RuntimeException e) {
            return null;
        }
        return v;
    }

    /** A package-safe file name: no directories, controls or characters a ZIP entry or manifest href cannot carry. */
    public static String packageName(String fileName) {
        String name = fileName == null ? "" : fileName.strip();
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1).strip();
        }
        StringBuilder sb = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            sb.append(c >= 0x20 && c < 0x7f && c != '"' && c != '<' && c != '>' && c != ':' && c != '?'
                    && c != '*' && c != '|' && c != '#'? c : '_');
        }
        String cleaned = sb.toString().replaceAll("^\\.+", "").replaceAll("\\.+$", "");
        if (cleaned.isBlank() || cleaned.equals(".") || cleaned.equals("..")) {
            return "attachment";
        }
        return cleaned.length() > 120 ? cleaned.substring(0, 120) : cleaned;
    }
}
