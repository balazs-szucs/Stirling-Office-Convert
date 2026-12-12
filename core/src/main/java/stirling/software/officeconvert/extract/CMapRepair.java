package stirling.software.officeconvert.extract;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;

final class CMapRepair {

    private static final int SNIFF = 1024;

    private static final int MAX_CMAP = 4 << 20;

    private static final Map<String, String> KEYWORDS = Map.of(
            "beginbfcha", "beginbfchar",
            "endbfcha", "endbfchar",
            "beginbfrang", "beginbfrange",
            "endbfrang", "endbfrange",
            "begincodespacerang", "begincodespacerange",
            "endcodespacerang", "endcodespacerange");

    private static final Pattern KEYWORD_TYPO = Pattern.compile(
            "\\b(beginbfcha|endbfcha|beginbfrang|endbfrang|begincodespacerang|endcodespacerang)\\w");

    private static final Pattern BEGIN = Pattern.compile(
            "^(\\s*)(?:(\\d+)\\s+)?(beginbfchar|beginbfrange|begincodespacerange)\\s*$");

    private static final Pattern PAIR_ENTRY = Pattern.compile("<[0-9A-Fa-f]+>\\s+<[0-9A-Fa-f]+>");

    private static final Pattern RANGE_ENTRY = Pattern.compile(
            "<[0-9A-Fa-f]+>\\s+<[0-9A-Fa-f]+>\\s+(?:<[0-9A-Fa-f]+>|\\[[^\\]]*\\])");

    private CMapRepair() {}

    static boolean repair(COSStream stream) throws IOException {
        COSName type = stream.getCOSName(COSName.TYPE);
        if (COSName.XREF.equals(type) || COSName.OBJ_STM.equals(type)) {
            return false;
        }
        byte[] sniff;
        try (InputStream in = stream.createInputStream()) {
            sniff = in.readNBytes(SNIFF);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            return false;
        }
        String head = new String(sniff, StandardCharsets.ISO_8859_1);
        if (!head.contains("begincmap") && !head.contains("CIDInit")
                && !head.contains("beginbfcha") && !head.contains("beginbfrang")) {
            return false;
        }
        byte[] decoded;
        try (InputStream in = stream.createInputStream()) {
            decoded = in.readNBytes(MAX_CMAP + 1);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            return false;
        }
        if (decoded.length > MAX_CMAP) {
            return false;
        }
        String text = new String(decoded, StandardCharsets.ISO_8859_1);
        String normalized = normalize(text);
        if (normalized.equals(text)) {
            return false;
        }
        byte[] plain = normalized.getBytes(StandardCharsets.ISO_8859_1);
        ByteArrayOutputStream flate = new ByteArrayOutputStream();
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        try (OutputStream z = new DeflaterOutputStream(flate, deflater, 1 << 16)) {
            z.write(plain);
        } finally {
            deflater.end();
        }
        try (OutputStream out = stream.createRawOutputStream()) {
            flate.writeTo(out);
        }
        stream.setItem(COSName.FILTER, COSName.FLATE_DECODE);
        stream.removeItem(COSName.DP);
        stream.removeItem(COSName.DECODE_PARMS);
        stream.removeItem(COSName.LENGTH);
        return true;
    }

    static String normalize(String text) {
        Matcher typo = KEYWORD_TYPO.matcher(text);
        StringBuffer canonical = new StringBuffer();
        while (typo.find()) {
            typo.appendReplacement(canonical,
                    Matcher.quoteReplacement(KEYWORDS.get(typo.group(1))));
        }
        typo.appendTail(canonical);
        List<String> lines = Arrays.asList(canonical.toString().split("\r\n|\r|\n", -1));
        List<String> out = new ArrayList<>(lines.size() + 4);
        boolean sawEndCmap = false;
        int i = 0;
        while (i < lines.size()) {
            String line = lines.get(i);
            Matcher begin = BEGIN.matcher(line);
            if (!begin.matches()) {
                out.add(line);
                if (line.trim().equals("endcmap")) {
                    sawEndCmap = true;
                }
                i++;
                continue;
            }
            String lead = begin.group(1);
            String kind = begin.group(3);
            String endKind = "end" + kind.substring(5);
            List<String> section = new ArrayList<>();
            boolean foundEnd = false;
            int j = i + 1;
            while (j < lines.size()) {
                String trimmed = lines.get(j).trim();
                if (trimmed.equals(endKind)) {
                    foundEnd = true;
                    break;
                }
                if (trimmed.equals("endcmap") || BEGIN.matcher(lines.get(j)).matches()) {
                    break;
                }
                section.add(lines.get(j));
                j++;
            }
            appendSection(out, lead, kind, line, section);
            if (foundEnd) {
                out.add(lines.get(j));
                i = j + 1;
            } else {
                out.add(endKind);
                i = j;
            }
        }
        if (!sawEndCmap) {
            out.add("endcmap");
        }
        return String.join("\n", out) + "\n";
    }

    private static void appendSection(List<String> out, String lead, String kind, String beginLine,
            List<String> section) {
        Pattern entry = kind.equals("beginbfrange") ? RANGE_ENTRY : PAIR_ENTRY;
        int entries = 0;
        int lastEntry = -1;
        for (int s = 0; s < section.size(); s++) {
            if (entry.matcher(section.get(s).trim()).matches()) {
                entries++;
                lastEntry = s;
            }
        }
        boolean weirdMiddle = false;
        for (int s = 0; s < lastEntry; s++) {
            String trimmed = section.get(s).trim();
            if (!trimmed.isEmpty() && !trimmed.startsWith("%")
                    && !entry.matcher(trimmed).matches()) {
                weirdMiddle = true;
                break;
            }
        }
        if (weirdMiddle) {
            out.add(beginLine);
            out.addAll(section);
            return;
        }
        out.add(lead + entries + " " + kind);
        for (int s = 0; s < section.size(); s++) {
            String trimmed = section.get(s).trim();
            if (s > lastEntry && trimmed.startsWith("<")) {
                continue;
            }
            out.add(section.get(s));
        }
    }
}
