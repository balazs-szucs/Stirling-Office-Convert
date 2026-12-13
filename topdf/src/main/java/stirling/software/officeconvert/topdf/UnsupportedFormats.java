package stirling.software.officeconvert.topdf;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.apache.poi.poifs.filesystem.DirectoryNode;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;

import stirling.software.officeconvert.topdf.io.BoundedZip;
import stirling.software.officeconvert.topdf.io.LegacyOffice;

/** The plain reason for each kind of file the converter does not read, by its extension or, when the name gives
 * nothing away, by its content. */
public final class UnsupportedFormats {

    private UnsupportedFormats() {}

    /** The reason a file with this extension is not converted, or null when it is not a known kind. */
    public static String byExtension(String extension) {
        return switch (extension.toLowerCase(Locale.ROOT)) {
            case "wpd", "wp", "wp5", "wp6", "wp7", "wpt" -> wordPerfect();
            case "pub" -> "The file is not a Microsoft Publisher publication that can be read; save the publication as PDF"
                    + " from Publisher";
            case "vsd", "vss", "vst", "vsw" -> "The file is not a Visio 2003-2010 drawing that can be read; save the"
                    + " drawing as .vsdx or as PDF from Visio";
            case "vdx", "vsx", "vtx" -> "Visio XML drawings (.vdx, .vsx, .vtx) are not supported; save the drawing as"
                    + " .vsdx or as PDF from Visio";
            case "wk!", "wg1", "wg2" -> lotus();
            case "wb1", "wb2", "wb3", "qpw", "wq1", "wq2" -> "Quattro Pro spreadsheets are not supported; save the file"
                    + " as .xlsx";
            case "lwp" -> "Lotus Word Pro documents (.lwp) are not supported; save the file as .docx";
            case "sdw", "sdc", "sdd", "sda", "sds", "sgl", "smf", "sdp" -> starOffice();
            case "cwk", "cws" -> "AppleWorks and ClarisWorks documents are not supported; save the file as .docx or"
                    + " .xlsx";
            case "wri" -> "Windows Write documents (.wri) are not supported; save the file as .docx";
            case "hwp", "hwpx" -> "Hangul word processor documents are not supported; save the file as .docx";
            case "ceb", "xeb", "cebx" -> "Founder Apabi documents (.ceb, .cebx, .xeb) are not supported: the format is"
                    + " proprietary and has no published specification; save the document as PDF or OFD from Apabi Reader";
            case "sep", "s2", "s72", "s92", "gw" -> "Sursen (Shusheng) documents are not supported: the format is"
                    + " proprietary and has no published specification; save the document as PDF or OFD from the Sursen"
                    + " reader";
            case "caj", "kdh", "nh", "teb" -> "CNKI documents (.caj, .kdh, .nh, .teb) are not supported: the format is"
                    + " proprietary and has no published specification; download the PDF edition from CNKI instead";
            case "pdg" -> "SuperStar (Chaoxing) PDG pages are not supported: the format is proprietary and has no"
                    + " published specification; save the book as PDF from the SuperStar reader";
            case "eio" -> "Yozo Office documents (.eio) are not supported; save the document as .docx, .xlsx or .pptx"
                    + " from Yozo Office";
            case "xlw" -> "Excel 4.0 workbooks (.xlw) are not supported; save the file as .xlsx";
            case "xlr" -> "Microsoft Works spreadsheets (.xlr) are not supported; save the file as .xlsx";
            case "mpp", "mpt" -> "Microsoft Project files are not supported; save the plan as PDF from Project";
            case "one", "onepkg" -> "OneNote notebooks are not supported; export the pages as PDF from OneNote";
            case "odf", "mml" -> "OpenDocument formulas on their own are not supported; place the formula in a"
                    + " document";
            case "odb" -> "OpenDocument databases are not supported";
            case "odc", "odi", "otc", "oti" -> "OpenDocument charts and images on their own are not supported";
            default -> null;
        };
    }

    /** The reason a file is not converted, read from its first bytes and, for an OLE2 file, its streams; null when
     * the content is not a known kind. */
    public static String byContent(Path file) {
        byte[] head;
        try (InputStream in = Files.newInputStream(file)) {
            head = in.readNBytes(512);
        } catch (IOException e) {
            return null;
        }
        if (head.length >= 4 && (head[0] & 0xFF) == 0xFF && head[1] == 'W' && head[2] == 'P' && head[3] == 'C') {
            return wordPerfect();
        }
        if (head.length >= 4 && (head[0] == 0 || (head[0] & 0xFF) == 0xFF) && head[1] == 0
                && (head[2] == 2 || head[2] == 0x1A) && head[3] == 0) {
            return lotus();
        }
        if (head.length >= 2 && (head[0] & 0xFF) == 0x31 && (head[1] & 0xFF) == 0xBE
                || head.length >= 2 && (head[0] & 0xFF) == 0x32 && (head[1] & 0xFF) == 0xBE) {
            return "The file is a Windows Write document, which is not supported; save it as .docx";
        }
        String wps = kingsoft(file, head);
        if (wps != null) {
            return wps;
        }
        if (head.length >= 2 && head[0] == 'P' && head[1] == 'K' && uof2(file)) {
            return "The file is a UOF 2.0 package, which is not supported yet; save it as UOF 1.0 (.uot, .uos or .uop)"
                    + " or as .docx, .xlsx or .pptx";
        }
        if (head.length >= 17 && new String(head, 0, 17, StandardCharsets.ISO_8859_1).equalsIgnoreCase("hwp document file")) {
            return byExtension("hwp");
        }
        if (head.length >= 4 && head[0] == 'P' && head[1] == 'K' && head[2] == 3 && head[3] == 4 && hwpx(file)) {
            return byExtension("hwpx");
        }
        try {
            if (!LegacyOffice.ole2(file)) {
                return null;
            }
        } catch (IOException e) {
            return null;
        }
        try (POIFSFileSystem fs = new POIFSFileSystem(file.toFile(), true)) {
            DirectoryNode root = fs.getRoot();
            if (root.hasEntryCaseInsensitive("MatOST") || root.hasEntryCaseInsensitive("CONTENTS")
                    && root.hasEntryCaseInsensitive("SPELLING")) {
                return works();
            }
            if (root.hasEntryCaseInsensitive("StarWriterDocument") || root.hasEntryCaseInsensitive("StarCalcDocument")
                    || root.hasEntryCaseInsensitive("StarDrawDocument3")
                    || root.hasEntryCaseInsensitive("StarImpressDocument")) {
                return starOffice();
            }
            if (root.hasEntryCaseInsensitive("FileHeader") && root.hasEntryCaseInsensitive("DocInfo")) {
                return byExtension("hwp");
            }
            return null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static boolean uof2(Path file) {
        try (BoundedZip z = BoundedZip.open(file)) {
            ZipEntry e = z.entry("uof.xml");
            if (e == null || e.isDirectory()) {
                return false;
            }
            try (InputStream in = z.open(e, 1 << 20)) {
                String head = new String(in.readNBytes(8192), StandardCharsets.UTF_8);
                return head.contains("schemas.uof.org/cn/2009/uof");
            }
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static String kingsoft(Path file, byte[] head) {
        Path name = file.getFileName();
        String n = name == null ? "" : name.toString().toLowerCase(Locale.ROOT);
        int dot = n.lastIndexOf('.');
        String ext = dot < 0 ? "" : n.substring(dot + 1);
        boolean family = switch (ext) {
            case "wps", "wpt", "et", "ett", "dps", "dpt" -> true;
            default -> false;
        };
        boolean zip = head.length >= 2 && head[0] == 'P' && head[1] == 'K';
        boolean ole2 = head.length >= 4 && (head[0] & 0xFF) == 0xD0 && (head[1] & 0xFF) == 0xCF && head[2] == 0x11
                && (head[3] & 0xFF) == 0xE0;
        if (!family || zip || ole2) {
            return null;
        }
        return "The file is in an older WPS Office or Microsoft Works format that is not supported; WPS Office files"
                + " saved in the Word, Excel or PowerPoint formats convert, so save it as .docx, .xlsx or .pptx";
    }

    // An HWPX package announces itself with its package part, whatever name the file carries
    private static boolean hwpx(Path file) {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            if (zip.getEntry("Contents/content.hpf") != null) {
                return true;
            }
            var entries = zip.entries();
            for (int scanned = 0; scanned < 1024 && entries.hasMoreElements(); scanned++) {
                if ("Contents/content.hpf".equalsIgnoreCase(entries.nextElement().getName())) {
                    return true;
                }
            }
            return false;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static String works() {
        return "Microsoft Works documents and spreadsheets are not supported; save the file as .docx or .xlsx from"
                + " Works";
    }

    private static String wordPerfect() {
        return "WordPerfect documents are not supported; save the file as .docx";
    }


    private static String lotus() {
        return "This Lotus 1-2-3 or Microsoft Works spreadsheet is in a form that is not supported; save the file as"
                + " .xlsx";
    }

    private static String starOffice() {
        return "StarOffice 5 and older documents are not supported; save the file in an OpenDocument or Office format";
    }
}
