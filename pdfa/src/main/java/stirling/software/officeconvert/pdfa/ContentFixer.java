package stirling.software.officeconvert.pdfa;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.HashMap;
import java.util.Map;

import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;

import stirling.software.officeconvert.extract.PdfFiles;

final class ContentFixer {

    private static final Set<String> OPERATORS = Set.of("b", "B", "b*", "B*", "BDC", "BI", "BMC", "BT", "BX", "c",
            "cm", "CS", "cs", "d", "d0", "d1", "Do", "DP", "EMC", "ET", "EX", "f", "F", "f*", "G", "g", "gs", "h",
            "i", "j", "J", "K", "k", "l", "m", "M", "MP", "n", "q", "Q", "re", "RG", "rg", "ri", "s", "S", "SC",
            "sc", "SCN", "scn", "sh", "T*", "Tc", "Td", "TD", "Tf", "Tj", "TJ", "TL", "Tm", "Tr", "Ts", "Tw", "Tz", "v",
            "w", "W", "W*", "y", "'", "\"");

    private static final Set<String> INTENTS = Set.of("RelativeColorimetric", "AbsoluteColorimetric", "Perceptual",
            "Saturation");

    private static final COSDictionary NO_FONT = new COSDictionary();

    private ContentFixer() {}

    private record Shared(List<COSStream> streams, COSDictionary resources) {}

    static void run(ContentGraph graph, PdfALevel level, Report report, FontUsage usage, DeviceColours colours)
            throws IOException {
        ExplicitResources.run(graph);
        Map<Shared, COSBase> pages = new HashMap<>();
        Map<COSStream, COSDictionary> glyphResources = UndefinedResources.glyphResources(graph);
        for (ContentGraph.Node n : graph.nodes()) {
            PdfFiles.stopIfInterrupted();
            Shared shared = new Shared(n.streams(), n.resources());
            COSBase known = n.kind() == ContentGraph.Kind.PAGE ? pages.get(shared) : null;
            if (known != null) {
                n.owner().setItem(COSName.CONTENTS, known);
                continue;
            }
            ContentTokens.Salvaged parsed = ContentTokens.salvage(n.streams());
            List<Object> tokens = parsed.tokens();
            List<Object> out = new ArrayList<>(tokens.size());
            boolean changed = salvaged(parsed, report);
            if (changed) {
                colours.unknown();
            }
            UndefinedResources undefined = UndefinedResources.in(n, glyphResources);
            COSDictionary font = null;
            Deque<COSDictionary> fontStack = new ArrayDeque<>();
            int start = 0;
            for (int i = 0; i < tokens.size(); i++) {
                if (!(tokens.get(i) instanceof Operator op)) {
                    continue;
                }
                List<Object> operation = tokens.subList(start, i + 1);
                start = i + 1;
                boolean copied = false;
                boolean limits = false;
                for (int k = 0; k < operation.size() - 1; k++) {
                    colours.operand(operation.get(k));
                    limits |= ContentLimits.candidate(operation.get(k), level);
                    if (operation.get(k) instanceof COSArray || operation.get(k) instanceof COSDictionary) {
                        changed |= Limits.numbersWithin((COSBase) operation.get(k), level, 0);
                    } else if (operation.get(k) instanceof COSBase b) {
                        COSBase f = Limits.number(b, level);
                        if (f != b) {
                            if (!copied) {
                                operation = new ArrayList<>(operation);
                                copied = true;
                            }
                            operation.set(k, f);
                            changed = true;
                        }
                    }
                }
                String name = op.getName();
                if (level.tagged() && ("BDC".equals(name) || "DP".equals(name))) {
                    for (Object operand : operation) {
                        if (operand instanceof COSDictionary properties) {
                            Tagging.language(properties, report);
                        }
                    }
                }
                if (level.part() == 4 && ("BDC".equals(name) || "DP".equals(name))) {
                    for (Object operand : operation) {
                        if (operand instanceof COSDictionary properties && ActualTexts.stripPrivateUse(properties)) {
                            changed = true;
                        }
                    }
                }
                colours.operator(name);
                if ("q".equals(name)) {
                    if (fontStack.size() < 1024) {
                        fontStack.push(font == null ? NO_FONT : font);
                    }
                } else if ("Q".equals(name)) {
                    if (!fontStack.isEmpty()) {
                        COSDictionary saved = fontStack.pop();
                        font = saved == NO_FONT ? null : saved;
                    }
                } else if ("Tf".equals(name) && operation.size() >= 2
                        && operation.get(0) instanceof COSName fontName) {
                    font = FontUsage.font(n.resources(), fontName);
                } else if ("gs".equals(name) && operation.size() >= 2
                        && operation.get(0) instanceof COSName stateName) {
                    COSDictionary gsFont = FontUsage.gsFont(n.resources(), stateName);
                    if (gsFont != null) {
                        font = gsFont;
                    }
                }
                if (font != null && ("Tj".equals(name) || "'".equals(name) || "\"".equals(name))) {
                    int at = operation.size() - 2;
                    if (at >= 0 && operation.get(at) instanceof COSString shown) {
                        byte[] clean = usage.completeText(font, shown.getBytes());
                        if (clean.length != shown.getBytes().length) {
                            if (!copied) {
                                operation = new ArrayList<>(operation);
                                copied = true;
                            }
                            operation.set(at, new COSString(clean));
                            changed = true;
                            report.warn("Removed incomplete character codes at the end of text strings, which "
                                    + "PDF/A reads as the .notdef glyph");
                        }
                    }
                }
                if (font != null && "TJ".equals(name) && operation.size() >= 2
                        && operation.get(0) instanceof COSArray shown) {
                    COSArray cleaned = null;
                    for (int k = 0; k < shown.size(); k++) {
                        if (shown.getObject(k) instanceof COSString s) {
                            byte[] clean = usage.completeText(font, s.getBytes());
                            if (clean.length != s.getBytes().length) {
                                if (cleaned == null) {
                                    cleaned = new COSArray();
                                    cleaned.addAll(shown);
                                }
                                cleaned.set(k, new COSString(clean));
                                changed = true;
                            }
                        }
                    }
                    if (cleaned != null) {
                        if (!copied) {
                            operation = new ArrayList<>(operation);
                            copied = true;
                        }
                        operation.set(0, cleaned);
                        report.warn("Removed incomplete character codes at the end of text strings, which "
                                + "PDF/A reads as the .notdef glyph");
                    }
                }
                if (!OPERATORS.contains(name)) {
                    changed = true;
                    report.warn("Removed content operators that PDF/A does not allow (%s)", clip(name));
                    continue;
                }
                if ("ri".equals(name) && operation.size() == 2
                        && !(operation.get(0) instanceof COSName intent && INTENTS.contains(intent.getName()))) {
                    operation = new ArrayList<>(operation);
                    operation.set(0, COSName.getPDFName("RelativeColorimetric"));
                    changed = true;
                }
                if ("BI".equals(name)) {
                    colours.inlineImage(op.getImageParameters());
                    InlineImages.Outcome o = InlineImages.fix(op);
                    if (o == InlineImages.Outcome.UNREADABLE) {
                        changed = true;
                        report.warn("Removed inline images without data, or whose filter PDF/A does not allow and "
                                + "that could not be decoded");
                        continue;
                    }
                    if (o == InlineImages.Outcome.REENCODED) {
                        changed = true;
                        report.warn("Decoded inline images whose filter PDF/A does not allow");
                    }
                }
                if ("BI".equals(name) && inlineImage(op.getImageParameters())) {
                    changed = true;
                }
                List<Object> limited = limits || "BI".equals(name) ? ContentLimits.fix(operation, level) : null;
                if (limited != null) {
                    operation = limited;
                    changed = true;
                }
                List<Object> defined = operation.isEmpty() ? operation : undefined.fix(operation);
                if (defined != operation) {
                    operation = defined;
                    changed = true;
                }
                out.addAll(operation);
            }
            if (undefined.removed() > 0) {
                report.warn("Removed content operators that use a resource the content does not define");
            }
            List<Object> result = changed ? out : tokens;
            usage.scan(result, n.resources(), n.owner());
            if (level.part() < 4 && Nesting.depth(result) > Nesting.MAX_DEPTH) {
                COSDictionary res = resources(n);
                if (res != null) {
                    result = Nesting.flatten(result, res, level, report);
                    changed = true;
                }
            }
            ContentTokens.replace(n, result);
            if (n.kind() == ContentGraph.Kind.PAGE) {
                pages.put(shared, n.owner().getItem(COSName.CONTENTS));
            }
        }
        usage.resolve();
    }

    /** Rewrites every content stream PDFBox cannot read to the end, so no later pass sees less than was kept. */
    static void salvage(ContentGraph graph, Report report) throws IOException {
        Map<List<COSStream>, COSBase> pages = new HashMap<>();
        for (ContentGraph.Node n : graph.nodes()) {
            PdfFiles.stopIfInterrupted();
            List<COSStream> streams = n.streams();
            COSBase known = n.kind() == ContentGraph.Kind.PAGE ? pages.get(streams) : null;
            if (known != null) {
                n.owner().setItem(COSName.CONTENTS, known);
                continue;
            }
            ContentTokens.Salvaged parsed = ContentTokens.salvage(streams);
            if (salvaged(parsed, report)) {
                ContentTokens.replace(n, parsed.tokens());
                if (n.kind() == ContentGraph.Kind.PAGE) {
                    pages.put(streams, n.owner().getItem(COSName.CONTENTS));
                }
            }
        }
    }

    private static boolean salvaged(ContentTokens.Salvaged parsed, Report report) {
        if (parsed.unreadable() > 0) {
            report.warn("Emptied content streams that could not be decoded, so what they drew is lost");
        }
        if (parsed.midStream()) {
            report.warn("Cut content streams short at a token that could not be read, so what followed it is lost");
        } else if (!parsed.complete()) {
            report.warn("Removed a broken token at the end of a content stream");
        }
        return !parsed.complete() || parsed.unreadable() > 0;
    }

    private static COSDictionary resources(ContentGraph.Node n) {
        if (n.resources() != null) {
            n.resources().setDirect(false);
            return n.resources();
        }
        if (n.kind() != ContentGraph.Kind.PAGE) {
            return null;
        }
        COSDictionary res = new COSDictionary();
        n.owner().setItem(COSName.RESOURCES, res);
        return res;
    }

    private static boolean inlineImage(COSDictionary params) {
        if (params == null) {
            return false;
        }
        boolean changed = false;
        for (COSName k : List.of(COSName.I, COSName.INTERPOLATE)) {
            if (params.getDictionaryObject(k) == COSBoolean.TRUE) {
                params.setItem(k, COSBoolean.FALSE);
                changed = true;
            }
        }
        if (params.getDictionaryObject(COSName.INTENT) instanceof COSName n && !INTENTS.contains(n.getName())) {
            params.removeItem(COSName.INTENT);
            changed = true;
        }
        return changed;
    }

    private static String clip(String s) {
        String c = s.replaceAll("[^!-~]", "?");
        return c.length() > 12 ? c.substring(0, 12) : c;
    }
}
