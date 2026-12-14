package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;

import stirling.software.officeconvert.model.EmbeddedFile;

/** Embedded files (EF streams) of a document, in name-tree, then catalog {@code /AF}, then per-page order.
 * Name and stream prefer the Unicode form ({@code /UF}) over {@code /F}; the byte count is the decoded stream's
 * real length, the declared {@code /Params} size is never trusted. Page sources cover only the converted range;
 * catalog sources always travel. A filespec reached twice (name tree and {@code /AF}) is listed once.
 * <p>Carrying the payload bytes into the output is opt-in ({@code carry}): every file is always listed, but
 * without it the bytes stay behind. Even opted in, a file over {@link EmbeddedFile#MAX_BYTES} per file, or one
 * that would take the carried total past {@link EmbeddedFile#MAX_TOTAL_BYTES} (64 MB), is listed only. */
public final class EmbeddedFiles {

    private static final Log LOG = LogFactory.getLog(EmbeddedFiles.class);

    private EmbeddedFiles() {}

    public static List<EmbeddedFile> of(PDDocument doc, int firstPage, int lastPage) {
        return of(doc, firstPage, lastPage, false);
    }

    public static List<EmbeddedFile> of(PDDocument doc, int firstPage, int lastPage, boolean carry) {
        List<EmbeddedFile> out = new ArrayList<>();
        long[] carriedTotal = {0};
        try {
            COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
            Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            Set<String> seenStreams = new HashSet<>();
            COSDictionary names = dict(catalog, COSName.NAMES);
            if (names != null) {
                nameTree(dict(names, COSName.EMBEDDED_FILES), 0, (spec, key) ->
                        add(out, seen, seenStreams, spec, key, carry, carriedTotal));
            }
            associated(catalog, spec -> add(out, seen, seenStreams, spec, null, carry, carriedTotal));
            for (int i = firstPage; i <= lastPage; i++) {
                PDPage page = doc.getPage(i);
                COSDictionary pageDict = page.getCOSObject();
                associated(pageDict, spec -> add(out, seen, seenStreams, spec, null, carry, carriedTotal));
                COSArray annots = array(pageDict, COSName.ANNOTS);
                if (annots != null) {
                    for (int j = 0; j < annots.size(); j++) {
                        if (annots.getObject(j) instanceof COSDictionary annot) {
                            associated(annot, spec -> add(out, seen, seenStreams, spec, null, carry, carriedTotal));
                            COSName subtype = annot.getCOSName(COSName.SUBTYPE);
                            if (subtype != null && "FileAttachment".equals(subtype.getName())) {
                                COSDictionary fs = dict(annot, COSName.FS);
                                if (fs != null) {
                                    add(out, seen, seenStreams, fs, null, carry, carriedTotal);
                                }
                            }
                        }
                    }
                }
            }
        } catch (RuntimeException e) {
            Warnings.note(LOG, "Embedded files could not be read", e);
        }
        return out;
    }

    private interface Spec {
        void take(COSDictionary spec, String nameTreeKey);
    }

    private interface SpecOnly {
        void take(COSDictionary spec);
    }

    private static COSDictionary dict(COSDictionary owner, COSName key) {
        return owner.getDictionaryObject(key) instanceof COSDictionary d ? d : null;
    }

    private static COSArray array(COSDictionary owner, COSName key) {
        return owner.getDictionaryObject(key) instanceof COSArray a ? a : null;
    }

    private static void nameTree(COSDictionary node, int depth, Spec sink) {
        if (node == null || depth > 32) {
            return;
        }
        COSArray names = array(node, COSName.NAMES);
        if (names != null) {
            for (int i = 0; i + 1 < names.size(); i += 2) {
                COSBase key = names.getObject(i);
                if (names.getObject(i + 1) instanceof COSDictionary d) {
                    sink.take(d, key instanceof COSString s ? s.getString() : null);
                }
            }
        }
        COSArray kids = array(node, COSName.KIDS);
        if (kids != null) {
            for (int i = 0; i < kids.size(); i++) {
                if (kids.getObject(i) instanceof COSDictionary d) {
                    nameTree(d, depth + 1, sink);
                }
            }
        }
    }

    private static void associated(COSDictionary owner, SpecOnly sink) {
        COSArray af = array(owner, COSName.AF);
        if (af != null) {
            for (int i = 0; i < af.size(); i++) {
                if (af.getObject(i) instanceof COSDictionary d) {
                    sink.take(d);
                }
            }
        }
    }

    private static void add(List<EmbeddedFile> out, Set<COSDictionary> seen, Set<String> seenStreams,
            COSDictionary spec, String nameTreeKey, boolean carry, long[] carriedTotal) {
        if (!seen.add(spec)) {
            return;
        }
        COSDictionary ef = dict(spec, COSName.EF);
        COSBase stream = streamOf(ef);
        String name = fileName(spec, stream, nameTreeKey, out.size() + 1);
        if (stream != null && !seenStreams.add(name + "@" + System.identityHashCode(stream))) {
            return;
        }
        byte[] data = null;
        byte[] sniff = null;
        boolean tooLarge = false;
        boolean withheld = false;
        long size = -1;
        if (stream instanceof COSStream cs) {
            try (InputStream in = cs.createInputStream()) {
                byte[] read = in.readNBytes(EmbeddedFile.MAX_BYTES + 1);
                sniff = read;
                if (read.length > EmbeddedFile.MAX_BYTES) {
                    tooLarge = true;
                    Warnings.leftOut(LOG, "Embedded file " + name + " is over 32 MB and was left out of the output");
                } else {
                    size = read.length;
                    if (!carry) {
                        withheld = true;
                    } else if (carriedTotal[0] + read.length > EmbeddedFile.MAX_TOTAL_BYTES) {
                        withheld = true;
                        Warnings.leftOut(LOG, "Embedded file " + name + " was left out of the output: carrying "
                                + "it would pass the 64 MB total for embedded files");
                    } else {
                        data = read;
                        carriedTotal[0] += read.length;
                    }
                }
            } catch (IOException | RuntimeException e) {
                Warnings.leftOut(LOG, "Embedded file " + name + " could not be read and was left out", e);
            }
        } else {
            Warnings.leftOut(LOG, "Embedded file " + name + " has no embedded stream and was left out");
        }
        out.add(new EmbeddedFile(name, mime(name, sniff), spec.getNameAsString(COSName.AF_RELATIONSHIP), data,
                tooLarge, size, withheld));
    }

    private static COSBase streamOf(COSDictionary ef) {
        if (ef == null) {
            return null;
        }
        COSBase unicode = ef.getDictionaryObject(COSName.UF);
        if (unicode instanceof COSStream) {
            return unicode;
        }
        COSBase plain = ef.getDictionaryObject(COSName.F);
        return plain instanceof COSStream ? plain : unicode;
    }

    private static String fileName(COSDictionary spec, COSBase stream, String nameTreeKey, int fallback) {
        String name = stripped(spec.getString(COSName.UF));
        if (name == null) {
            name = stripped(spec.getString(COSName.F));
        }
        if (name == null && stream instanceof COSStream cs) {
            COSDictionary params = dict(cs, COSName.PARAMS);
            name = params == null ? null : stripped(params.getString(COSName.NAME));
        }
        if (name == null) {
            name = stripped(nameTreeKey);
        }
        return name == null ? "attachment" + fallback : name;
    }

    private static String stripped(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.strip();
        int cut = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
        if (cut >= 0) {
            s = s.substring(cut + 1).strip();
        }
        StringBuilder keep = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            keep.append(c < 0x20 || c == 0x7F ? '_' : c);
        }
        s = keep.toString().strip();
        return s.isEmpty() || s.equals(".") || s.equals("..") ? null : s;
    }

    /** Known extension first; a generic or missing one falls back to the payload's magic bytes, else octet-stream. */
    private static String mime(String name, byte[] data) {
        int dot = name.lastIndexOf('.');
        String ext = dot > 0 && dot < name.length() - 1 ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
        String known = switch (ext) {
            case "pdf" -> "application/pdf";
            case "txt", "log" -> "text/plain";
            case "csv" -> "text/csv";
            case "json" -> "application/json";
            case "xml" -> "application/xml";
            case "html", "htm" -> "text/html";
            case "md" -> "text/markdown";
            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "gif" -> "image/gif";
            case "tif", "tiff" -> "image/tiff";
            case "svg" -> "image/svg+xml";
            case "zip" -> "application/zip";
            case "gz", "gzip" -> "application/gzip";
            case "mp3" -> "audio/mpeg";
            case "wav" -> "audio/wav";
            case "mp4" -> "video/mp4";
            case "avi" -> "video/x-msvideo";
            case "mov" -> "video/quicktime";
            case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation";
            case "odt" -> "application/vnd.oasis.opendocument.text";
            case "ods" -> "application/vnd.oasis.opendocument.spreadsheet";
            case "odp" -> "application/vnd.oasis.opendocument.presentation";
            case "rtf" -> "application/rtf";
            case "doc" -> "application/msword";
            case "xls" -> "application/vnd.ms-excel";
            case "ppt" -> "application/vnd.ms-powerpoint";
            case "eml" -> "message/rfc822";
            case "ics" -> "text/calendar";
            default -> null;
        };
        if (known != null) {
            return known;
        }
        if (data != null) {
            if (starts(data, "%PDF-")) {
                return "application/pdf";
            }
            if (data.length >= 4 && (data[0] & 0xFF) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G') {
                return "image/png";
            }
            if (data.length >= 3 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF) {
                return "image/jpeg";
            }
            if (starts(data, "GIF8")) {
                return "image/gif";
            }
            if (data.length >= 4 && data[0] == 'P' && data[1] == 'K' && data[2] == 3 && data[3] == 4) {
                return "application/zip";
            }
            if (data.length >= 2 && (data[0] & 0xFF) == 0x1F && (data[1] & 0xFF) == 0x8B) {
                return "application/gzip";
            }
        }
        return "application/octet-stream";
    }

    private static boolean starts(byte[] data, String magic) {
        if (data.length < magic.length()) {
            return false;
        }
        for (int i = 0; i < magic.length(); i++) {
            if (data[i] != (byte) magic.charAt(i)) {
                return false;
            }
        }
        return true;
    }
}
