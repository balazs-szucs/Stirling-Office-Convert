package stirling.software.officeconvert.pdfa;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.Normalizer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.filter.FilterFactory;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDFontFactory;
import org.apache.pdfbox.pdmodel.font.PDSimpleFont;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import stirling.software.officeconvert.extract.PdfFiles;
import stirling.software.officeconvert.extract.StrictFilters;
import stirling.software.officeconvert.fonts.CodeReader;

/**
 * G1 honest-claim self-audit (SPEC-PHASE1 §6.1 rule 1): a structural pass over a finished PDF/A candidate covering
 * the defect classes that produced silent-invalid claims, fonts embedded for every font used at a show operator
 * (including Tf-selected fonts whose show operand the usage scan cannot read, the G5 class), glyph widths agreeing
 * with the embedded font program (the G2 class, veraPDF tolerance 1), colour
 * spaces resolvable (alternates and tint functions present, device-independent or ICC profiles valid), an output
 * intent, XMP {@code pdfaid} identification matching the claimed level, and stream filters decodable. Divergent
 * {@code /All}/{@code /None} Separation definitions are unified upstream in the converter (G3); here they only need
 * a resolvable alternate space. This is deliberately not a second veraPDF: it checks the listed structural classes
 * only, and {@link PdfToPdfA#check} exposes the same pass without writing anything.
 */
final class HonestClaim {

    private static final int MAX_FINDINGS = 25;

    private static final long MAX_DECODED_STREAM = 256L << 20;

    private static final Set<String> IMAGE_FILTERS = Set.of("DCTDecode", "DCT", "JPXDecode", "JBIG2Decode",
            "CCITTFaxDecode", "CCF");

    private static final Set<COSName> DEVICE_SPACES = Set.of(COSName.DEVICEGRAY, COSName.DEVICERGB,
            COSName.DEVICECMYK, COSName.PATTERN);

    private static final Set<COSName> FAMILY_NAMES = Set.of(COSName.LAB, COSName.CALGRAY, COSName.CALRGB,
            COSName.ICCBASED, COSName.INDEXED, COSName.SEPARATION, COSName.DEVICEN);

    private static final COSName DEST_OUTPUT_PROFILE = COSName.getPDFName("DestOutputProfile");

    private HonestClaim() {}

    /** Findings that stop a conformance claim for {@code level}; empty means the structural audit passes. */
    static List<String> audit(PDDocument doc, PdfALevel level) throws IOException {
        Findings findings = new Findings();
        if (Math.abs(doc.getVersion() - level.pdfVersion()) > 0.001) {
            findings.add("The PDF version " + doc.getVersion() + " is not the " + level.pdfVersion()
                    + " that " + level.label() + " needs");
        }
        if (doc.isEncrypted()) {
            findings.add("The file is still encrypted, which " + level.label() + " does not allow");
        }
        ContentGraph graph = ContentGraph.of(doc);
        FontUsage usage = scan(graph, findings);
        Set<COSDictionary> unembedded = fontsEmbedded(graph, level, usage, findings);
        widths(usage, unembedded, findings);
        colourSpaces(doc, graph, level, findings);
        outputIntent(doc, findings);
        xmp(doc, level, findings);
        streams(doc, findings);
        return findings.list();
    }

    /** Recall tokens: letter or digit runs after NFKC normalization. */
    static Set<String> tokens(String text) {
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
        Set<String> out = new LinkedHashSet<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < normalized.length();) {
            int cp = normalized.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isLetterOrDigit(cp)) {
                cur.appendCodePoint(cp);
            } else if (cur.length() > 0) {
                out.add(cur.toString());
                cur.setLength(0);
            }
        }
        if (cur.length() > 0) {
            out.add(cur.toString());
        }
        return out;
    }

    /** Gated tokens of one document, extracted with the gatedText scan. */
    static Set<String> gatedTokens(PDDocument doc) throws IOException {
        return tokens(gatedText(doc));
    }

    /** Gated text of one document; the recall gate uses this extractor on both sides. */
    static String gatedText(PDDocument doc) throws IOException {
        ContentGraph graph = ContentGraph.of(doc);
        Set<COSDictionary> off = offOcgs(doc);
        Set<COSStream> appearances = appearanceStreams(graph);
        Map<COSDictionary, PDFont> fonts = new IdentityHashMap<>();
        Map<COSDictionary, CodeReader> readers = new IdentityHashMap<>();
        StringBuilder buf = new StringBuilder();
        for (ContentGraph.Node node : graph.nodes()) {
            // Annotation appearances (and forms only reachable from them) and Type3 glyph procedures are not
            // page text: the converter may regenerate a field appearance or drop an annotation outright
            // (always with a warning), and glyph procedures draw shapes rather than text.
            if (node.kind() == ContentGraph.Kind.APPEARANCE || node.kind() == ContentGraph.Kind.GLYPH
                    || node.streams().stream().anyMatch(appearances::contains)) {
                continue;
            }
            PdfFiles.stopIfInterrupted();
            List<Object> tokens;
            try {
                tokens = ContentTokens.parse(node.streams());
            } catch (IOException | RuntimeException e) {
                continue;
            }
            gatedNode(tokens, node.resources(), off, fonts, readers, buf);
            buf.append(' ');
        }
        return buf.toString();
    }

    // Every stream reachable from an annotation appearance, following form XObject invocations.
    private static Set<COSStream> appearanceStreams(ContentGraph graph) throws IOException {
        Set<COSStream> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<ContentGraph.Node> todo = new ArrayDeque<>();
        for (ContentGraph.Node node : graph.nodes()) {
            if (node.kind() == ContentGraph.Kind.APPEARANCE) {
                todo.push(node);
            }
        }
        while (!todo.isEmpty()) {
            ContentGraph.Node node = todo.pop();
            for (COSStream s : node.streams()) {
                if (!seen.add(s)) {
                    continue;
                }
            }
            List<Object> tokens;
            try {
                tokens = ContentTokens.parse(node.streams());
            } catch (IOException | RuntimeException e) {
                continue;
            }
            int start = 0;
            for (int i = 0; i < tokens.size(); i++) {
                if (tokens.get(i) instanceof Operator op && "Do".equals(op.getName()) && i - start >= 1
                        && tokens.get(i - 1) instanceof COSName xn && node.resources() != null) {
                    COSDictionary xobjects = ContentGraph.dict(node.resources().getDictionaryObject(
                            COSName.XOBJECT));
                    COSBase target = xobjects == null ? null : deref(xobjects.getDictionaryObject(xn));
                    if (target instanceof COSStream form
                            && COSName.FORM.equals(form.getCOSName(COSName.SUBTYPE)) && !seen.contains(form)) {
                        COSDictionary res = ContentGraph.dict(form.getDictionaryObject(COSName.RESOURCES));
                        todo.push(new ContentGraph.Node(ContentGraph.Kind.FORM, node.page(), form, List.of(form),
                                res == null ? node.resources() : res));
                    }
                }
                if (tokens.get(i) instanceof Operator) {
                    start = i + 1;
                }
            }
        }
        return seen;
    }

    private static void gatedNode(List<Object> tokens, COSDictionary resources, Set<COSDictionary> off,
            Map<COSDictionary, PDFont> fonts, Map<COSDictionary, CodeReader> readers, StringBuilder buf)
            throws IOException {
        Deque<COSDictionary> fontStack = new ArrayDeque<>();
        Deque<Boolean> ocStack = new ArrayDeque<>();
        int ocOff = 0;
        COSDictionary font = null;
        int start = 0;
        for (int i = 0; i < tokens.size(); i++) {
            if (!(tokens.get(i) instanceof Operator op)) {
                continue;
            }
            switch (op.getName()) {
                case "q" -> {
                    if (fontStack.size() < 1024) {
                        fontStack.push(font == null ? NO_FONT : font);
                    }
                }
                case "Q" -> {
                    if (!fontStack.isEmpty()) {
                        COSDictionary f = fontStack.pop();
                        font = f == NO_FONT ? null : f;
                    }
                }
                case "Tf" -> {
                    // A malformed Tf (no size, or a name that resolves nowhere) leaves no font current:
                    // shows after it gate nothing, matching the converter dropping those operators.
                    if (i - start >= 2 && tokens.get(i - 2) instanceof COSName fn
                            && tokens.get(i - 1) instanceof COSNumber) {
                        font = FontUsage.font(resources, fn);
                    } else if (i - start >= 1 && tokens.get(i - 1) instanceof COSName fn) {
                        font = FontUsage.font(resources, fn);
                    } else if (i > start) {
                        font = null;
                    }
                }
                case "gs" -> {
                    if (i - start >= 1 && tokens.get(i - 1) instanceof COSName gn) {
                        COSDictionary f = FontUsage.gsFont(resources, gn);
                        if (f != null) {
                            font = f;
                        }
                    }
                }
                case "BDC" -> {
                    buf.append(' ');
                    boolean hidden = ocOffNow(tokens, i, start, resources, off);
                    ocStack.push(hidden);
                    if (hidden) {
                        ocOff++;
                    }
                }
                case "BMC" -> {
                    buf.append(' ');
                    ocStack.push(Boolean.FALSE);
                }
                case "EMC" -> {
                    buf.append(' ');
                    if (!ocStack.isEmpty() && ocStack.pop()) {
                        ocOff--;
                    }
                }
                case "BT", "ET", "Td", "TD", "Tm", "T*" -> buf.append(' ');
                case "Tj", "'", "\"" -> {
                    if (font != null && ocOff == 0 && i - start >= 1
                            && tokens.get(i - 1) instanceof COSString s) {
                        gatedShow(font, s.getBytes(), fonts, readers, buf);
                    }
                }
                case "TJ" -> {
                    if (font != null && ocOff == 0 && i - start >= 1
                            && tokens.get(i - 1) instanceof COSArray a) {
                        for (int k = 0; k < a.size(); k++) {
                            if (a.getObject(k) instanceof COSString s) {
                                gatedShow(font, s.getBytes(), fonts, readers, buf);
                            }
                        }
                    }
                }
                default -> {
                }
            }
            start = i + 1;
        }
    }

    private static boolean ocOffNow(List<Object> tokens, int i, int start, COSDictionary resources,
            Set<COSDictionary> off) {
        if (i - start < 2 || !(tokens.get(i - 2) instanceof COSName tag) || !COSName.OC.equals(tag)) {
            return false;
        }
        COSBase props = tokens.get(i - 1) instanceof COSBase b ? deref(b) : null;
        COSDictionary dict = null;
        if (props instanceof COSName pn && resources != null) {
            COSDictionary all = ContentGraph.dict(resources.getDictionaryObject(COSName.PROPERTIES));
            dict = all == null ? null : ContentGraph.dict(all.getDictionaryObject(pn));
        } else if (props instanceof COSDictionary pd) {
            dict = pd;
        }
        return dict != null && ocHidden(dict, off);
    }

    // The property value is normally a dict holding the OCG under /OC; lenient files point straight at the
    // OCG or the OCMD. Visibility then follows the converter's own optional-content rules (VE expressions and
    // membership policies over the Off set), so gated text matches what conversion keeps.
    private static boolean ocHidden(COSDictionary dict, Set<COSDictionary> off) {
        COSDictionary ocg = ContentGraph.dict(dict.getDictionaryObject(COSName.OC));
        if (ocg != null) {
            dict = ocg;
        }
        if (!COSName.getPDFName("OCMD").equals(dict.getCOSName(COSName.TYPE))) {
            return off.contains(dict);
        }
        COSBase expression = dict.getDictionaryObject(COSName.getPDFName("VE"));
        if (expression != null) {
            try {
                return !VisibilityExpression.visible(expression,
                        group -> !off.contains(ContentGraph.dict(group)));
            } catch (IOException | RuntimeException e) {
                return false;
            }
        }
        List<COSDictionary> groups = new ArrayList<>();
        COSBase ocgs = dict.getDictionaryObject(COSName.OCGS);
        if (ocgs instanceof COSArray a) {
            for (int i = 0; i < a.size(); i++) {
                COSDictionary g = ContentGraph.dict(a.getObject(i));
                if (g != null) {
                    groups.add(g);
                }
            }
        } else {
            COSDictionary g = ContentGraph.dict(ocgs);
            if (g != null) {
                groups.add(g);
            }
        }
        if (groups.isEmpty()) {
            return false;
        }
        long hidden = groups.stream().filter(off::contains).count();
        COSName p = dict.getCOSName(COSName.P);
        String policy = p == null ? "AnyOn" : p.getName();
        return switch (policy) {
            case "AllOn" -> hidden > 0;
            case "AnyOff" -> hidden == 0;
            case "AllOff" -> hidden < groups.size();
            default -> hidden == groups.size();
        };
    }

    private static Set<COSDictionary> offOcgs(PDDocument doc) {
        Set<COSDictionary> off = Collections.newSetFromMap(new IdentityHashMap<>());
        COSDictionary ocp = ContentGraph.dict(doc.getDocumentCatalog().getCOSObject().getDictionaryObject(
                COSName.OCPROPERTIES));
        COSDictionary d = ocp == null ? null : ContentGraph.dict(ocp.getDictionaryObject(COSName.D));
        if (d == null) {
            return off;
        }
        collect(d.getDictionaryObject(COSName.OFF), off);
        if (COSName.OFF.equals(d.getCOSName(COSName.BASE_STATE)) && ocp != null) {
            Set<COSDictionary> on = Collections.newSetFromMap(new IdentityHashMap<>());
            collect(d.getDictionaryObject(COSName.ON), on);
            COSArray all = ContentGraph.array(ocp.getDictionaryObject(COSName.OCGS));
            if (all != null) {
                for (int i = 0; i < all.size(); i++) {
                    COSDictionary ocg = ContentGraph.dict(all.getObject(i));
                    if (ocg != null && !on.contains(ocg)) {
                        off.add(ocg);
                    }
                }
            }
        }
        return off;
    }

    private static void collect(COSBase array, Set<COSDictionary> into) {
        if (ContentGraph.array(array) instanceof COSArray a) {
            for (int i = 0; i < a.size(); i++) {
                COSDictionary d = ContentGraph.dict(a.getObject(i));
                if (d != null) {
                    into.add(d);
                }
            }
        }
    }

    private static void gatedShow(COSDictionary dict, byte[] bytes, Map<COSDictionary, PDFont> fonts,
            Map<COSDictionary, CodeReader> readers, StringBuilder buf) throws IOException {
        PDFont font = fonts.get(dict);
        if (font == null && !fonts.containsKey(dict)) {
            try {
                font = PDFontFactory.createFont(dict);
            } catch (IOException | RuntimeException e) {
                fonts.put(dict, null);
                return;
            }
            fonts.put(dict, font);
        }
        if (font == null || !healthy(dict, font)) {
            return;
        }
        CodeReader reader = readers.computeIfAbsent(dict, CodeReader::of);
        if (!reader.multiByte()) {
            for (byte b : bytes) {
                appendCode(font, b & 0xFF, buf);
            }
            return;
        }
        ByteArrayInputStream in = new ByteArrayInputStream(bytes);
        while (in.available() > 0) {
            int code;
            try {
                code = reader.read(in);
            } catch (IOException e) {
                return;
            }
            appendCode(font, code, buf);
        }
    }

    private static boolean healthy(COSDictionary dict, PDFont font) {
        if (COSName.TYPE3.equals(dict.getCOSName(COSName.SUBTYPE))) {
            return false;
        }
        if (COSName.TYPE0.equals(dict.getCOSName(COSName.SUBTYPE))) {
            return type0Embedded(dict);
        }
        return embedded(dict) || font instanceof PDSimpleFont s && s.isStandard14();
    }

    private static void appendCode(PDFont font, int code, StringBuilder buf) throws IOException {
        String unicode;
        try {
            unicode = font.toUnicode(code);
        } catch (RuntimeException e) {
            unicode = null;
        }
        if (unicode == null || unicode.isEmpty()) {
            buf.append(' ');
        } else {
            buf.append(unicode);
        }
    }

    /** Recall gate: every input token must still extract from the output text. */
    static List<String> recallFindings(String before, String after) {
        List<String> out = new ArrayList<>();
        if (before == null) {
            return out;
        }
        Set<String> beforeTokens = tokens(before);
        if (beforeTokens.isEmpty()) {
            return out;
        }
        if (after == null) {
            out.add("The output text cannot be extracted, so text loss cannot be ruled out");
            return out;
        }
        Set<String> afterTokens = tokens(after);
        Set<Integer> afterChars = new LinkedHashSet<>();
        Normalizer.normalize(after, Normalizer.Form.NFKC).codePoints().filter(Character::isLetterOrDigit)
                .forEach(afterChars::add);
        List<String> lost = new ArrayList<>();
        for (String t : beforeTokens) {
            if (!afterTokens.contains(t)
                    && t.codePoints().anyMatch(cp -> !afterChars.contains(cp))) {
                lost.add(t);
            }
        }
        if (!lost.isEmpty()) {
            Collections.sort(lost);
            StringBuilder shown = new StringBuilder();
            for (int i = 0; i < Math.min(lost.size(), 5); i++) {
                if (!shown.isEmpty()) {
                    shown.append(", ");
                }
                shown.append(Report.clip(lost.get(i), 40));
            }
            out.add("Extracted text was lost converting: " + lost.size() + " of " + beforeTokens.size()
                    + " input token(s) no longer extract (" + shown
                    + (lost.size() > 5 ? ", ..." : "") + "); refusing to claim a level for damaged text");
        }
        return out;
    }

    // One content pass feeding both font checks: FontUsage collects the character codes actually shown, and
    // usedFonts collects every font that was current at a show operator. The second set matters for the G5
    // defect class (kurah2h 050): a Tf-selected font whose show operand is malformed (e.g. an array given to Tj)
    // records no codes, yet veraPDF still counts the font as used and requires its program embedded. A font
    // merely present in resources, selected but never shown with, is not required to be embedded.
    private static FontUsage scan(ContentGraph graph, Findings findings) throws IOException {
        FontUsage usage = new FontUsage();
        for (ContentGraph.Node node : graph.nodes()) {
            PdfFiles.stopIfInterrupted();
            List<Object> tokens;
            try {
                tokens = ContentTokens.parse(node.streams());
            } catch (IOException | RuntimeException e) {
                findings.add("A content stream of the output cannot be parsed");
                continue;
            }
            usage.scan(tokens, node.resources(), node.owner());
            usedFonts(tokens, node.resources(), usage);
        }
        usage.resolve();
        return usage;
    }

    private static final COSDictionary NO_FONT = new COSDictionary();

    private static void usedFonts(List<Object> tokens, COSDictionary resources, FontUsage usage) {
        Deque<COSDictionary> stack = new ArrayDeque<>();
        COSDictionary font = null;
        int start = 0;
        for (int i = 0; i < tokens.size(); i++) {
            if (!(tokens.get(i) instanceof Operator op)) {
                continue;
            }
            switch (op.getName()) {
                case "q" -> {
                    if (stack.size() < 1024) {
                        stack.push(font == null ? NO_FONT : font);
                    }
                }
                case "Q" -> {
                    if (!stack.isEmpty()) {
                        COSDictionary f = stack.pop();
                        font = f == NO_FONT ? null : f;
                    }
                }
                case "Tf" -> {
                    if (i - start >= 2 && tokens.get(i - 2) instanceof COSName fn) {
                        font = resourceFont(resources, fn);
                    }
                }
                case "Tj", "TJ", "'", "\"" -> {
                    if (font != null) {
                        usage.markUsed(font);
                    }
                }
                default -> {
                }
            }
            start = i + 1;
        }
    }

    private static COSDictionary resourceFont(COSDictionary resources, COSName name) {
        if (resources == null) {
            return null;
        }
        COSDictionary fonts = ContentGraph.dict(resources.getDictionaryObject(COSName.FONT));
        return fonts == null ? null : ContentGraph.dict(fonts.getDictionaryObject(name));
    }

    // Fonts: every font used to show glyphs must have its program embedded, Type3 excepted because its glyphs
    // live in CharProcs. Fonts merely sitting in a resource dictionary embed nothing and break nothing.
    private static Set<COSDictionary> fontsEmbedded(ContentGraph graph, PdfALevel level, FontUsage usage,
            Findings findings) {
        Set<COSDictionary> bad = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<COSDictionary> fonts = Collections.newSetFromMap(new IdentityHashMap<>());
        for (COSDictionary res : graph.resources()) {
            COSDictionary dict = ContentGraph.dict(res.getDictionaryObject(COSName.FONT));
            if (dict == null) {
                continue;
            }
            for (COSName name : dict.keySet()) {
                COSDictionary f = ContentGraph.dict(dict.getDictionaryObject(name));
                if (f == null) {
                    findings.add("The font resource /" + Report.clip(name.getName(), 40) + " does not resolve");
                } else {
                    fonts.add(f);
                }
            }
        }
        for (COSDictionary f : fonts) {
            if (!usage.shownFonts().contains(f) && usage.codes(f).isEmpty()) {
                continue;
            }
            COSName subtype = f.getCOSName(COSName.SUBTYPE);
            String name = fontName(f);
            if (COSName.TYPE3.equals(subtype)) {
                continue;
            }
            if (COSName.TYPE0.equals(subtype)) {
                if (!type0Embedded(f)) {
                    bad.add(f);
                    findings.add("The composite font " + name + " has no embedded font program");
                }
            } else if (subtype == null || !(COSName.TYPE1.equals(subtype) || COSName.MM_TYPE1.equals(subtype)
                    || COSName.TRUE_TYPE.equals(subtype) || COSName.getPDFName("Type1C").equals(subtype))) {
                bad.add(f);
                findings.add("The font " + name + " has an unknown or missing subtype and cannot be embedded");
            } else if (!embedded(f)) {
                bad.add(f);
                findings.add("The font " + name + " is not embedded");
            }
        }
        return bad;
    }

    private static boolean embedded(COSDictionary font) {
        COSDictionary fd = ContentGraph.dict(font.getDictionaryObject(COSName.FONT_DESC));
        return fd != null && fontFile(fd) != null;
    }

    private static boolean type0Embedded(COSDictionary font) {
        COSArray descendants = ContentGraph.array(font.getDictionaryObject(COSName.DESCENDANT_FONTS));
        if (descendants == null || descendants.size() == 0) {
            return false;
        }
        COSDictionary cid = ContentGraph.dict(descendants.getObject(0));
        if (cid == null) {
            return false;
        }
        COSDictionary fd = ContentGraph.dict(cid.getDictionaryObject(COSName.FONT_DESC));
        return fd != null && fontFile(fd) != null;
    }

    private static COSStream fontFile(COSDictionary fd) {
        for (COSName k : new COSName[] {COSName.FONT_FILE, COSName.FONT_FILE2, COSName.FONT_FILE3}) {
            if (fd.getDictionaryObject(k) instanceof COSStream s) {
                return s;
            }
        }
        return null;
    }

    private static String fontName(COSDictionary font) {
        String base = font.getNameAsString(COSName.BASE_FONT);
        if (base != null && !base.isEmpty()) {
            return Report.clip("/" + base, 42);
        }
        COSName subtype = font.getCOSName(COSName.SUBTYPE);
        return subtype == null ? "with no name" : "of subtype /" + subtype.getName();
    }

    // Glyph widths (G2 class): for glyphs actually shown, the dictionary width must match the embedded program
    // within veraPDF's tolerance of 1, and the glyph must exist in the program at all.
    private static void widths(FontUsage usage, Set<COSDictionary> unembedded, Findings findings)
            throws IOException {
        for (COSDictionary dict : usage.codes().keySet()) {
            Set<Integer> codes = usage.codes(dict);
            if (codes.isEmpty() || unembedded.contains(dict)) {
                continue;
            }
            PDFont font;
            try {
                font = PDFontFactory.createFont(dict);
            } catch (IOException | RuntimeException e) {
                findings.add("The font " + fontName(dict) + " cannot be read from the output");
                continue;
            }
            if (font instanceof PDType3Font) {
                continue;
            }
            String name = fontName(dict);
            boolean reported = false;
            for (int code : codes) {
                PdfFiles.stopIfInterrupted();
                boolean present;
                double dictWidth;
                double program;
                try {
                    present = FontCheck.present(font, code);
                    dictWidth = font.getWidth(code);
                    program = FontCheck.programWidth(font, code);
                } catch (IOException | RuntimeException e) {
                    if (!reported) {
                        findings.add("The widths of the font " + name + " cannot be checked against its program");
                        reported = true;
                    }
                    continue;
                }
                if (!present) {
                    if (!reported) {
                        findings.add("A glyph shown with the font " + name
                                + " is missing from its embedded font program (a .notdef would be drawn)");
                        reported = true;
                    }
                } else if (!(Math.abs(dictWidth - program) <= 1)) {
                    if (!reported) {
                        findings.add("The glyph widths of the font " + name
                                + " disagree with its embedded font program (dictionary " + trim(dictWidth)
                                + ", program " + trim(program) + " for character code " + code
                                + "); text would be spaced or clipped as the program does not intend");
                        reported = true;
                    }
                } else if (dictWidth < 0 || program < 0) {
                    if (!reported) {
                        findings.add("The font " + name + " has a negative glyph width");
                        reported = true;
                    }
                }
            }
        }
    }

    private static String trim(double v) {
        if (Double.isNaN(v)) {
            return "unknown";
        }
        String s = String.format(Locale.ROOT, "%.1f", v);
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }

    // Colour spaces: array forms anywhere in the file (resources, images, shadings, patterns) and bare names in
    // resource ColorSpace dictionaries must resolve, with alternates and tint functions present.
    private static void colourSpaces(PDDocument doc, ContentGraph graph, PdfALevel level, Findings findings)
            throws IOException {
        for (COSDictionary res : graph.resources()) {
            COSDictionary spaces = ContentGraph.dict(res.getDictionaryObject(COSName.COLORSPACE));
            if (spaces == null) {
                continue;
            }
            for (COSName name : spaces.keySet()) {
                if (spaces.getDictionaryObject(name) instanceof COSName n && !DEVICE_SPACES.contains(n)) {
                    findings.add("The colour space resource /" + Report.clip(name.getName(), 40)
                            + " names the unknown colour space /" + Report.clip(n.getName(), 40));
                }
            }
        }
        CosWalk.walk(doc, b -> {
            if (b instanceof COSArray a && a.size() > 0 && a.getObject(0) instanceof COSName head
                    && isColourSpaceHead(head)) {
                colourSpace(a, level, Collections.newSetFromMap(new IdentityHashMap<>()), findings);
            }
        });
    }

    private static boolean isColourSpaceHead(COSName head) {
        return COSName.ICCBASED.equals(head) || COSName.CALGRAY.equals(head) || COSName.CALRGB.equals(head)
                || COSName.LAB.equals(head) || COSName.SEPARATION.equals(head) || COSName.DEVICEN.equals(head)
                || COSName.INDEXED.equals(head) || COSName.I.equals(head) || COSName.PATTERN.equals(head)
                || DEVICE_SPACES.contains(head);
    }

    private static void colourSpace(COSBase base, PdfALevel level, Set<COSBase> seen, Findings findings) {
        base = deref(base);
        if (base instanceof COSName n) {
            // Device and Pattern names stand alone; the calibrated/ICC family names also resolve as bare
            // alternates (veraPDF accepts e.g. a Separation alternate of /Lab with no parameter dictionary).
            if (!DEVICE_SPACES.contains(n) && !FAMILY_NAMES.contains(n)) {
                findings.add("An unknown colour space /" + Report.clip(n.getName(), 40) + " is used");
            }
            return;
        }
        if (!(base instanceof COSArray a) || a.size() == 0 || !(a.getObject(0) instanceof COSName head)) {
            findings.add("A colour space cannot be resolved");
            return;
        }
        if (!seen.add(a)) {
            findings.add("A colour space alternate forms a cycle and cannot be resolved");
            return;
        }
        String h = head.getName();
        switch (h) {
            case "ICCBased" -> iccBased(a, findings);
            case "CalGray", "CalRGB", "Lab" -> {
                if (a.size() < 2 || ContentGraph.dict(a.getObject(1)) == null) {
                    findings.add("The " + h + " colour space has no readable parameters");
                }
            }
            case "Separation" -> {
                if (a.size() < 4) {
                    findings.add("A Separation colour space is incomplete");
                } else {
                    colourSpace(a.getObject(2), level, seen, findings);
                    tintFunction(a.getObject(3), findings);
                }
            }
            case "DeviceN" -> {
                if (a.size() < 4) {
                    findings.add("A DeviceN colour space is incomplete");
                } else {
                    if (ContentGraph.array(a.getObject(1)) instanceof COSArray names
                            && names.size() > DeviceNReduction.maxColourants(level)) {
                        findings.add("A DeviceN colour space has " + names.size() + " colourants, more than "
                                + level.label() + " allows (" + DeviceNReduction.maxColourants(level) + ")");
                    }
                    colourSpace(a.getObject(2), level, seen, findings);
                    tintFunction(a.getObject(3), findings);
                }
            }
            case "Indexed", "I" -> {
                if (a.size() < 4) {
                    findings.add("An Indexed colour space is incomplete");
                } else {
                    colourSpace(a.getObject(1), level, seen, findings);
                    COSBase lookup = deref(a.getObject(3));
                    if (!(lookup instanceof COSStream)
                            && !(deref(a.getObject(3)) instanceof COSString)) {
                        findings.add("An Indexed colour space has no colour lookup table");
                    }
                }
            }
            case "Pattern" -> {
                if (a.size() >= 2) {
                    colourSpace(a.getObject(1), level, seen, findings);
                }
            }
            case "DeviceGray", "DeviceRGB", "DeviceCMYK" -> {
                // A one-element array naming a device space is complete.
            }
            default -> findings.add("The colour space /" + Report.clip(h, 40) + " cannot be resolved");
        }
    }

    private static void iccBased(COSArray a, Findings findings) {
        if (a.size() < 2 || !(deref(a.getObject(1)) instanceof COSStream s)) {
            findings.add("An ICCBased colour space has no profile stream");
            return;
        }
        byte[] data;
        try {
            data = Decoded.bytes(s, 16L << 20, "An ICC profile");
        } catch (IOException | RuntimeException e) {
            findings.add("An ICC colour profile cannot be decoded");
            return;
        }
        IccProfiles.Header header = IccProfiles.header(data);
        int n = s.getInt(COSName.N, -1);
        if (header == null) {
            findings.add("An ICC colour profile is not a readable ICC profile");
            return;
        }
        if (n >= 0 && IccProfiles.components(header.colourSpace()) != n) {
            findings.add("An ICC colour profile declares " + IccProfiles.components(header.colourSpace())
                    + " components but its colour space says " + n);
        }
        if ("Lab ".equals(header.colourSpace()) || "XYZ ".equals(header.colourSpace())) {
            findings.add("An ICC colour profile with the " + header.colourSpace().strip()
                    + " colour space is not allowed in PDF/A");
        }
        if (!StrictFilters.decodable(s)) {
            findings.add("An ICC colour profile filter chain cannot be decoded");
        }
    }

    private static void tintFunction(COSBase b, Findings findings) {
        b = deref(b);
        if (b instanceof COSArray a) {
            for (int i = 0; i < a.size(); i++) {
                tintFunction(a.getObject(i), findings);
            }
            return;
        }
        // Any dictionary here is treated as the (possibly malformed) tint function veraPDF tolerates; only a
        // missing or non-function slot is unresolvable.
        if (!(b instanceof COSDictionary)) {
            findings.add("A Separation or DeviceN tint function is missing");
        }
    }

    private static COSBase deref(COSBase b) {
        while (b instanceof COSObject o) {
            b = o.getObject();
        }
        return b;
    }

    private static void outputIntent(PDDocument doc, Findings findings) {
        COSArray intents = ContentGraph.array(doc.getDocumentCatalog().getCOSObject().getDictionaryObject(
                COSName.OUTPUT_INTENTS));
        if (intents == null || intents.size() == 0) {
            findings.add("The output has no output intent to anchor its colours");
            return;
        }
        COSDictionary intent = ContentGraph.dict(intents.getObject(0));
        if (intent == null || !(deref(intent.getDictionaryObject(DEST_OUTPUT_PROFILE)) instanceof COSStream p)) {
            findings.add("The output intent has no destination profile");
            return;
        }
        if (!COSName.getPDFName("GTS_PDFA1").equals(intent.getCOSName(COSName.S))) {
            findings.add("The output intent is not identified as a PDF/A output intent");
        }
        try {
            byte[] data = Decoded.bytes(p, 16L << 20, "The output intent profile");
            if (IccProfiles.header(data) == null) {
                findings.add("The output intent profile is not a readable ICC profile");
            }
        } catch (IOException | RuntimeException e) {
            findings.add("The output intent profile cannot be decoded");
        }
    }

    private static void xmp(PDDocument doc, PdfALevel level, Findings findings) {
        COSBase meta = deref(doc.getDocumentCatalog().getCOSObject().getDictionaryObject(COSName.METADATA));
        if (!(meta instanceof COSStream s)) {
            findings.add("The output has no XMP metadata packet declaring its PDF/A level");
            return;
        }
        byte[] data;
        try {
            data = Decoded.bytes(s, StreamFixer.MAX_METADATA_BYTES, "The XMP metadata");
        } catch (IOException | RuntimeException e) {
            findings.add("The XMP metadata stream cannot be decoded");
            return;
        }
        Document parsed;
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            try {
                f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
                f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            } catch (IllegalArgumentException ignored) {
                // Attribute unsupported by this parser; the features above already forbid external access.
            }
            parsed = f.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(data));
        } catch (Exception e) {
            findings.add("The XMP metadata is not parseable XML");
            return;
        }
        String ns = "http://www.aiim.org/pdfa/ns/id/";
        String part = text(parsed, ns, "part");
        if (!String.valueOf(level.part()).equals(part)) {
            findings.add("The XMP declares pdfaid:part " + (part == null ? "(missing)" : part)
                    + ", not the " + level.part() + " of the claimed " + level.label());
        }
        if (!level.conformance().isEmpty()) {
            String conformance = text(parsed, ns, "conformance");
            if (!level.conformance().equals(conformance)) {
                findings.add("The XMP declares pdfaid:conformance "
                        + (conformance == null ? "(missing)" : conformance) + ", not the "
                        + level.conformance() + " of the claimed " + level.label());
            }
        }
        if (level.part() == 4 && !"2020".equals(text(parsed, ns, "rev"))) {
            findings.add("The XMP does not declare pdfaid:rev 2020 for PDF/A-4");
        }
        String format = text(parsed, "http://purl.org/dc/elements/1.1/", "format");
        if (format != null && !"application/pdf".equals(format.strip())) {
            findings.add("The XMP dc:format is not application/pdf");
        }
    }

    private static String text(Document doc, String ns, String local) {
        NodeList nodes = doc.getElementsByTagNameNS(ns, local);
        if (nodes.getLength() == 0) {
            return null;
        }
        if (nodes.item(0) instanceof Element e) {
            String t = e.getTextContent();
            return t == null ? null : t.strip();
        }
        return null;
    }

    // Stream filters: every stream's filters must be known and decode; image filters are checked for a decodable
    // filter chain only, because their coders (JPX/JBIG2) are not run by a plain decode here.
    private static void streams(PDDocument doc, Findings findings) throws IOException {
        List<COSStream> streams = new ArrayList<>();
        CosWalk.walk(doc, b -> {
            if (b instanceof COSStream s) {
                streams.add(s);
            }
        });
        byte[] buffer = new byte[1 << 16];
        for (COSStream s : streams) {
            PdfFiles.stopIfInterrupted();
            List<COSName> filters = filters(s);
            boolean image = false;
            for (COSName filter : filters) {
                if (COSName.CRYPT.equals(filter)) {
                    findings.add("A stream still uses the Crypt filter, which PDF/A does not allow");
                } else if (IMAGE_FILTERS.contains(filter.getName())) {
                    image = true;
                }
                try {
                    FilterFactory.INSTANCE.getFilter(filter);
                } catch (IOException | RuntimeException e) {
                    findings.add("A stream uses the unknown filter /" + Report.clip(filter.getName(), 40));
                }
            }
            if (image) {
                if (!StrictFilters.decodable(s)) {
                    findings.add("An image stream filter chain cannot be decoded");
                }
                continue;
            }
            try (InputStream in = s.createInputStream()) {
                long total = 0;
                while (total <= MAX_DECODED_STREAM && in.read(buffer) >= 0) {
                    total += buffer.length;
                }
            } catch (IOException | RuntimeException e) {
                findings.add("A stream cannot be decoded" + (filters.isEmpty() ? ""
                        : " (filter " + String.join(", ", filters.stream().map(f -> "/" + f.getName()).toList()) + ")"));
            }
        }
    }

    private static List<COSName> filters(COSStream s) {
        COSBase f = deref(s.getDictionaryObject(COSName.FILTER));
        List<COSName> out = new ArrayList<>();
        if (f instanceof COSName n) {
            out.add(n);
        } else if (f instanceof COSArray a) {
            for (int i = 0; i < a.size(); i++) {
                if (deref(a.getObject(i)) instanceof COSName n) {
                    out.add(n);
                }
            }
        }
        return out;
    }

    private static final class Findings {

        private final Set<String> set = new LinkedHashSet<>();

        private int omitted;

        void add(String message) {
            String m = Report.clip(message, 300);
            if (!set.contains(m)) {
                if (set.size() < MAX_FINDINGS) {
                    set.add(m);
                } else {
                    omitted++;
                }
            }
        }

        List<String> list() {
            List<String> out = new ArrayList<>(set);
            if (omitted > 0) {
                out.add("and " + omitted + " more audit findings");
            }
            return out;
        }
    }
}
