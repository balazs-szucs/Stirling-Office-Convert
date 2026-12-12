package stirling.software.officeconvert.pdfa;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.Set;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;

import stirling.software.officeconvert.extract.CcittParms;

final class StreamFixer {

    private static final Set<String> INTENTS = Set.of("RelativeColorimetric", "AbsoluteColorimetric", "Perceptual",
            "Saturation");

    private static final Set<String> BLEND_MODES = Set.of("Normal", "Compatible", "Multiply", "Screen", "Overlay",
            "Darken", "Lighten", "ColorDodge", "ColorBurn", "HardLight", "SoftLight", "Difference", "Exclusion", "Hue",
            "Saturation", "Color", "Luminosity");

    private static final Set<String> FILTERS = Set.of("ASCIIHexDecode", "ASCII85Decode", "FlateDecode",
            "RunLengthDecode", "CCITTFaxDecode", "JBIG2Decode", "DCTDecode", "JPXDecode");

    private static final COSName TR2 = COSName.getPDFName("TR2");

    private static final COSName HT = COSName.getPDFName("HT");

    private static final COSName OPM = COSName.getPDFName("OPM");

    private static final COSName HTP = COSName.getPDFName("HTP");

    private static final COSName HTO = COSName.getPDFName("HTO");

    private static final COSName HALFTONE_TYPE = COSName.getPDFName("HalftoneType");

    private static final COSName HALFTONE_NAME = COSName.getPDFName("HalftoneName");

    private static final COSName TRANSFER_FUNCTION = COSName.getPDFName("TransferFunction");

    private static final Set<String> PROCESS_COLOURANTS = Set.of("Cyan", "Magenta", "Yellow", "Black");

    private static final COSName OPI = COSName.getPDFName("OPI");

    private static final COSName ALTERNATES = COSName.getPDFName("Alternates");

    private static final COSName SUBTYPE2 = COSName.getPDFName("Subtype2");

    private static final COSName REF = COSName.getPDFName("Ref");

    private static final COSName FFILTER = COSName.getPDFName("FFilter");

    private static final COSName FDECODE_PARMS = COSName.getPDFName("FDecodeParms");

    static final long MAX_METADATA_BYTES = 16L << 20;

    private static final long MAX_REENCODED_BYTES = 1L << 30;

    private static final byte[] EMPTY_XMP = ("<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>"
            + "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"/><?xpacket end=\"w\"?>").getBytes(java.nio.charset.StandardCharsets.UTF_8);

    private final PDDocument doc;

    private final PdfALevel level;

    private final Report report;

    private final Set<COSStream> attachments;

    private StreamFixer(PDDocument doc, PdfALevel level, Report report, Set<COSStream> attachments) {
        this.doc = doc;
        this.level = level;
        this.report = report;
        this.attachments = attachments;
    }

    static void run(PDDocument doc, PdfALevel level, Report report, Set<COSStream> attachments,
            CosWalk.Visitor first) throws IOException {
        StreamFixer f = new StreamFixer(doc, level, report, attachments);
        CosWalk.walk(doc, b -> {
            first.visit(b);
            f.visit(b);
        });
    }

    private void visit(COSBase b) throws IOException {
        if (!(b instanceof COSDictionary d)) {
            return;
        }
        if (b instanceof COSStream s) {
            stream(s);
        }
        COSDictionary states = ContentGraph.dict(d.getDictionaryObject(COSName.EXT_G_STATE));
        if (states != null) {
            for (COSName name : states.keySet()) {
                COSDictionary state = ContentGraph.dict(states.getDictionaryObject(name));
                if (state != null) {
                    extGState(state);
                }
            }
        }
        if (COSName.EXT_G_STATE.equals(d.getCOSName(COSName.TYPE)) || !softMask(d) && (d.containsKey(COSName.TR)
                || d.containsKey(TR2) || d.containsKey(HT) || d.containsKey(HTP) || d.containsKey(HTO) || d.containsKey(OPM))) {
            extGState(d);
        }
    }

    private static boolean softMask(COSDictionary d) {
        return COSName.MASK.equals(d.getCOSName(COSName.TYPE))
                || d.getDictionaryObject(COSName.G) instanceof COSStream && d.getCOSName(COSName.S) != null;
    }

    private void stream(COSStream s) throws IOException {
        s.removeItem(COSName.F);
        s.removeItem(FFILTER);
        s.removeItem(FDECODE_PARMS);
        if (needsReencode(s)) {
            reencode(s);
        }
        COSName sub = s.getCOSName(COSName.SUBTYPE);
        if (COSName.IMAGE.equals(sub)) {
            image(s);
        } else if (COSName.FORM.equals(sub)) {
            s.removeItem(OPI);
            s.removeItem(REF);
            s.removeItem(SUBTYPE2);
            s.removeItem(COSName.getPDFName("PS"));
        } else if (COSName.PS.equals(sub)) {
            empty(s);
            report.warn("Replaced a PostScript XObject, which PDF/A does not allow, with nothing");
        }
        if (COSName.METADATA.equals(s.getCOSName(COSName.TYPE)) && level.part() == 1 && s.getFilters() != null) {
            byte[] data = read(s, MAX_METADATA_BYTES);
            s.removeItem(COSName.FILTER);
            s.removeItem(COSName.DECODE_PARMS);
            try (OutputStream out = s.createOutputStream()) {
                out.write(data != null ? data : EMPTY_XMP);
            }
            if (data == null) {
                report.warn("Emptied XMP metadata that could not be decoded or was larger than "
                        + (MAX_METADATA_BYTES >> 20) + " MB");
            }
        }
    }

    private boolean needsReencode(COSStream s) {
        COSBase f = s.getDictionaryObject(COSName.FILTER);
        List<COSName> names = new java.util.ArrayList<>();
        if (f instanceof COSName n) {
            names.add(n);
        } else if (f instanceof COSArray a) {
            for (int i = 0; i < a.size(); i++) {
                if (a.getObject(i) instanceof COSName n) {
                    names.add(n);
                }
            }
        }
        if (f != null && !(f instanceof COSName) && !(f instanceof COSArray a && a.size() == names.size())) {
            return true;
        }
        for (COSName n : names) {
            if (!FILTERS.contains(n.getName())) {
                return true;
            }
        }
        return false;
    }

    private void reencode(COSStream s) throws IOException {
        COSStream flate = new COSStream();
        boolean decoded;
        try (OutputStream out = flate.createOutputStream(COSName.FLATE_DECODE)) {
            Decoded.copy(s, out, MAX_REENCODED_BYTES, "A stream");
            decoded = true;
        } catch (IOException e) {
            if (e instanceof java.io.InterruptedIOException) {
                throw e;
            }
            if (attachments.contains(s)) {
                throw new IOException("An embedded file could not be decoded without losing its data", e);
            }
            decoded = false;
        }
        s.removeItem(COSName.FILTER);
        s.removeItem(COSName.DECODE_PARMS);
        if (decoded) {
            try (InputStream in = flate.createRawInputStream(); OutputStream out = s.createRawOutputStream()) {
                in.transferTo(out);
            }
            s.setItem(COSName.FILTER, COSName.FLATE_DECODE);
        } else {
            try (OutputStream out = s.createOutputStream()) {
                out.write(new byte[0]);
            }
        }
        report.warn(!decoded ? "Emptied streams whose filter PDF/A does not allow and that could not be decoded"
                : "Recompressed streams whose filter PDF/A does not allow, such as LZW, with Flate");
    }

    // A bilevel fax image whose declared DecodeParms do not prove clean against its own
    // dimensions gets the parameters its data actually decodes with (see CcittParms);
    // the compressed bytes are kept as they are.
    private void faxParms(COSStream s) throws IOException {
        if (!(s.getDictionaryObject(COSName.FILTER) instanceof COSName filter) || !CcittParms.isFax(filter)) {
            return;
        }
        int w = s.getInt(COSName.WIDTH, COSName.W, 0);
        int h = s.getInt(COSName.HEIGHT, COSName.H, 0);
        if (w < 1 || h < 1 || s.getInt(COSName.BITS_PER_COMPONENT, COSName.BPC, 1) != 1) {
            return;
        }
        long expect = ((long) w + 7) / 8 * h;
        if (expect < 1 || expect > Decoded.MAX_STREAM_BYTES) {
            return;
        }
        long cap = Math.min(Decoded.MAX_STREAM_BYTES, 2 * expect + (64 << 10));
        byte[] data;
        try (InputStream in = s.createRawInputStream()) {
            data = in.readNBytes((int) Math.min(cap + 1, Integer.MAX_VALUE - 8));
        }
        if (data.length > cap) {
            return;
        }
        COSBase p = s.getDictionaryObject(COSName.DECODE_PARMS, COSName.DP);
        CcittParms.Trial trial = CcittParms.repair(data, p instanceof COSDictionary d ? d : null, filter, w, h,
                expect);
        if (trial != null && trial.repaired()) {
            s.setItem(COSName.DECODE_PARMS, trial.parms());
            s.removeItem(COSName.DP);
            report.warn("Corrected the CCITTFaxDecode parameters of an image whose declared parameters "
                    + "did not match its data");
        }
    }

    private void image(COSStream s) throws IOException {
        faxParms(s);
        String depth = ImageDepth.fix(s, level);
        if (depth != null) {
            report.warn(depth);
        }
        if (s.getBoolean(COSName.INTERPOLATE, false)) {
            s.setBoolean(COSName.INTERPOLATE, false);
        }
        s.removeItem(OPI);
        if (s.containsKey(ALTERNATES)) {
            s.removeItem(ALTERNATES);
        }
        COSBase intent = s.getDictionaryObject(COSName.INTENT);
        if (intent != null && !(intent instanceof COSName n && INTENTS.contains(n.getName()))) {
            s.removeItem(COSName.INTENT);
        }
        if ((level.part() == 2 || level.part() == 3) && COSName.JPX_DECODE.equals(s.getDictionaryObject(COSName.FILTER))) {
            s.removeItem(COSName.getPDFName("SMaskInData"));
        }
    }

    private void extGState(COSDictionary gs) {
        gs.removeItem(COSName.TR);
        COSBase tr2 = gs.getDictionaryObject(TR2);
        if (tr2 != null && !COSName.DEFAULT.equals(tr2)) {
            gs.removeItem(TR2);
        }
        if (level.part() < 4 || !halftoneAllowed(gs.getDictionaryObject(HT), 0)) {
            gs.removeItem(HT);
        }
        gs.removeItem(HTP);
        gs.removeItem(HTO);
        if (gs.getInt(OPM, 0) == 1) {
            gs.setInt(OPM, 0);
        }
        COSBase ri = gs.getDictionaryObject(COSName.RI);
        if (ri != null && !(ri instanceof COSName n && INTENTS.contains(n.getName()))) {
            gs.setItem(COSName.RI, COSName.getPDFName("RelativeColorimetric"));
        }
        blendMode(gs);
    }

    private static boolean halftoneAllowed(COSBase ht, int depth) {
        return halftoneAllowed(ht, depth, null);
    }

    private static boolean halftoneAllowed(COSBase ht, int depth, COSName colourant) {
        if (ht == null || ht instanceof COSName) {
            return true;
        }
        if (!(ht instanceof COSDictionary d) || depth > 8) {
            return false;
        }
        String name = colourant == null ? null : colourant.getName();
        if (!"Default".equals(name)
                && d.containsKey(TRANSFER_FUNCTION) == (name == null || PROCESS_COLOURANTS.contains(name))) {
            return false;
        }
        d.removeItem(HALFTONE_NAME);
        int type = d.getInt(HALFTONE_TYPE, -1);
        if (depth > 0 && type != 1 || depth == 0 && type != 1 && type != 5) {
            return false;
        }
        if (type == 5) {
            for (COSName k : d.keySet()) {
                if (!COSName.TYPE.equals(k) && !HALFTONE_TYPE.equals(k)
                        && !halftoneAllowed(d.getDictionaryObject(k), depth + 1, k)) {
                    return false;
                }
            }
        }
        return true;
    }

    static void blendMode(COSDictionary d) {
        COSBase bm = d.getDictionaryObject(COSName.BM);
        if (bm instanceof COSArray a) {
            COSName first = null;
            for (int i = 0; i < a.size() && first == null; i++) {
                if (a.getObject(i) instanceof COSName n && BLEND_MODES.contains(n.getName())) {
                    first = n;
                }
            }
            d.setItem(COSName.BM, first == null ? COSName.getPDFName("Normal") : first);
        } else if (bm != null && !(bm instanceof COSName n && BLEND_MODES.contains(n.getName()))) {
            d.setItem(COSName.BM, COSName.getPDFName("Normal"));
        }
    }

    private void empty(COSStream s) throws IOException {
        s.clear();
        s.setItem(COSName.TYPE, COSName.XOBJECT);
        s.setItem(COSName.SUBTYPE, COSName.FORM);
        s.setItem(COSName.BBOX, new PDRectangle(0, 0, 0, 0).getCOSArray());
        try (OutputStream out = s.createOutputStream()) {
            out.write(new byte[0]);
        }
    }

    static byte[] read(COSStream s) {
        return read(s, Decoded.MAX_STREAM_BYTES);
    }

    static byte[] read(COSStream s, long limit) {
        try {
            return Decoded.anyBytes(s, limit, "A stream");
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
