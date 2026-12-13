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
            case "pdf" -> "PDF documents are not Office documents; convert the PDF to .docx, .odt, .rtf or .html first";
            case "azw4" -> "AZW4 books (a PDF inside a MOBI container) are not supported; convert the book to .epub"
                    + " or .pdf with Calibre first";
            case "chm" -> "CHM help files (.chm) are not supported; convert the help file to .epub or .html first";
            case "cbz", "cbr", "cb7", "cbc" -> "Comic book archives (.cbz, .cbr, .cb7, .cbc) are not supported;"
                    + " convert the comic to .epub or .pdf first";
            case "djvu", "djv" -> "DjVu scanned documents (.djvu, .djv) are not supported; convert it to .pdf first";
            case "lit" -> "Microsoft Reader LIT books (.lit) are not supported; convert the book to .epub first";
            case "lrf" -> "Sony LRF books (.lrf) are not supported; convert the book to .epub first";
            case "pml", "pmlz" -> "Palm Markup Language books (.pml, .pmlz) are not supported; convert the book to"
                    + " .epub or .txt first";
            case "rb" -> "RocketBook files (.rb) are not supported; convert the book to .epub first";
            case "snb" -> "Sony SNB books (.snb) are not supported; convert the book to .epub first";
            case "tcr" -> "TCR-compressed text books (.tcr) are not supported; decompress it to .txt first";
            case "txtz" -> "TXTZ archives (.txtz) are not supported; unzip it first and convert the .txt file";
            case "md", "markdown" -> "Markdown files (.md, .markdown) are not supported as formatted documents;"
                    + " render them to .html or .docx first";
            case "textile" -> "Textile files (.textile) are not supported as formatted documents; render them to"
                    + " .html or .docx first";
            case "recipe", "downloaded_recipe" -> "Calibre recipes are not documents and cannot be converted;"
                    + " fetch the publication to .epub or .html first";
            case "xps" -> "XPS documents (.xps) are not supported; save or convert the document to .pdf first";
            case "opf" -> "OPF package files (.opf) on their own are not supported; convert the publication to"
                    + " .epub first";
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
        // E-book and document kinds the converter does not read, recognised from their magic bytes so that a
        // misnamed file is named for what it is. Each magic is the one its reader checks for (Calibre's readers).
        if (startsWith(head, "%PDF")) {
            return byExtension("pdf");
        }
        if (startsWith(head, "ITSF")) {
            return byExtension("chm");
        }
        if (startsWith(head, "AT&TFORM") && head.length >= 16
                && (startsWith(head, 12, "DJVU") || startsWith(head, 12, "DJVM"))) {
            return byExtension("djvu");
        }
        if (startsWith(head, "ITOLITLS")) {
            return byExtension("lit");
        }
        if (startsWith(head, "!!8-Bit!!")) {
            return byExtension("tcr");
        }
        if (startsWith(head, "SNBP000B")) {
            return byExtension("snb");
        }
        if (head.length >= 14 && (head[0] & 0xFF) == 0xB0 && head[1] == 0x0C && head[2] == (byte) 0xB0
                && head[3] == 0x0C && head[6] == 'N' && head[7] == 'U' && head[8] == 'V' && head[9] == 'O') {
            return byExtension("rb");
        }
        if (head.length >= 6 && head[0] == 'L' && head[1] == 0 && head[2] == 'R' && head[3] == 0 && head[4] == 'F'
                && head[5] == 0) {
            return byExtension("lrf");
        }
        if (head.length >= 6 && head[0] == 'R' && head[1] == 'a' && head[2] == 'r' && head[3] == '!'
                && (head[4] & 0xFF) == 0x1A && head[5] == 0x07) {
            return byExtension("cbr");
        }
        if (head.length >= 6 && head[0] == '7' && head[1] == 'z' && (head[2] & 0xFF) == 0xBC
                && (head[3] & 0xFF) == 0xAF && head[4] == 0x27 && head[5] == 0x1C) {
            return byExtension("cb7");
        }
        String zipKind = zipKind(file, head);
        if (zipKind != null) {
            return zipKind;
        }
        if (head.length >= 68 && !startsWith(head, "PK")) {
            // PalmDB identity at offset 60; the identities SOC reads (BOOKMOBI, TEXtREAd, zTXTGPlm) are its own.
            String identity = new String(head, 60, 8, StandardCharsets.ISO_8859_1);
            String palm = switch (identity) {
                case "PNRdPPrs", "PNPdPPrs" -> MobiBook.unsupported(head);
                case "DataPlkr" -> "Plucker (DataPlkr) Palm books are not supported; convert the book to .epub first";
                case "BOOKMTIT", "BOOKMTIU" ->
                    "Haodoo books are not supported; convert the book to .epub first";
                case ".pdfADBE" -> "Palm PDF books are not supported; convert the book to .epub or .pdf first";
                default -> null;
            };
            if (palm != null) {
                return palm;
            }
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

    private static boolean startsWith(byte[] head, String magic) {
        return startsWith(head, 0, magic);
    }

    private static boolean startsWith(byte[] head, int offset, String magic) {
        if (head.length - offset < magic.length()) {
            return false;
        }
        for (int i = 0; i < magic.length(); i++) {
            if (head[offset + i] != (byte) magic.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    // A ZIP-based kind the converter does not read, from the entry that announces it; bounded like other ZIP scans
    private static String zipKind(Path file, byte[] head) {
        if (head.length < 4 || head[0] != 'P' || head[1] != 'K' || head[2] != 3 || head[3] != 4) {
            return null;
        }
        boolean comic = false;
        boolean collection = false;
        boolean palmMarkup = false;
        try (ZipFile zip = new ZipFile(file.toFile())) {
            var entries = zip.entries();
            for (int scanned = 0; scanned < 1024 && entries.hasMoreElements(); scanned++) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                String lower = name.toLowerCase(Locale.ROOT);
                String base = lower.substring(lower.lastIndexOf('/') + 1);
                if (base.equals("fixeddocumentsequence.fdseq")) {
                    String xps = byExtension("xps");
                    if (xps != null) {
                        return xps;
                    }
                }
                if (lower.equals("comics.txt")) {
                    collection = true;
                } else if (base.equals("comicinfo.xml")) {
                    comic = true;
                } else if (base.endsWith(".pml")) {
                    palmMarkup = true;
                }
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
        if (collection) {
            return byExtension("cbc");
        }
        if (comic) {
            return byExtension("cbz");
        }
        return palmMarkup ? byExtension("pml") : null;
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
