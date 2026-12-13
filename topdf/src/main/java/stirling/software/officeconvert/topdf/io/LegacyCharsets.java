package stirling.software.officeconvert.topdf.io;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Sniffs legacy CJK encodings (GB2312/GBK, Big5, EUC-JP, Shift_JIS, ISO-2022-JP/KR and EUC-KR),
 * whose decoders are in the JDK but which byte order marks and declared charsets often do not
 * identify. Detection is structural first (ISO-2022 escape sequences are unambiguous), then a
 * strict decode of a sample under each candidate, scored by the script the decoded text falls
 * in. Short or script-poor snippets (pure kanji/hanja, for example) stay ambiguous between the
 * CJK languages; the score only picks the most plausible reading.
 */
public final class LegacyCharsets {

    private static final Charset GB2312 = Charset.forName("GB2312");

    private static final Charset GBK = Charset.forName("GBK");

    private static final Charset BIG5 = Charset.forName("Big5");

    private static final Charset BIG5_HKSCS = Charset.forName("Big5-HKSCS");

    private static final Charset EUC_JP = Charset.forName("EUC-JP");

    private static final Charset SHIFT_JIS = Charset.forName("Shift_JIS");

    private static final Charset WINDOWS_31J = Charset.forName("windows-31j");

    private static final Charset ISO_2022_JP = Charset.forName("ISO-2022-JP");

    private static final Charset ISO_2022_KR = Charset.forName("ISO-2022-KR");

    private static final Charset EUC_KR = Charset.forName("EUC-KR");

    private static final Charset WINDOWS_949 = Charset.forName("windows-949");

    private static final Charset WINDOWS_1252 = Charset.forName("windows-1252");

    private static final int SAMPLE = 16384;

    private static final int MIN_CJK = 8;

    private enum Family {
        JP,
        KR,
        ZH_CN,
        ZH_TW
    }

    private record Candidate(Charset charset, Family family, boolean superset) {}

    private static final List<Candidate> CANDIDATES = List.of(
            new Candidate(EUC_JP, Family.JP, false),
            new Candidate(SHIFT_JIS, Family.JP, false),
            new Candidate(WINDOWS_31J, Family.JP, true),
            new Candidate(EUC_KR, Family.KR, false),
            new Candidate(WINDOWS_949, Family.KR, true),
            new Candidate(GB2312, Family.ZH_CN, false),
            new Candidate(GBK, Family.ZH_CN, true),
            new Candidate(BIG5, Family.ZH_TW, false));

    private static final Set<Integer> SIMPLIFIED = codePoints(
            "\u6c49\u8bed\u6d4b\u673a\u5b66\u73b0\u53d8\u56fd\u65f6\u8fd9\u4eec\u4e2a\u4e3a\u6765\u5bf9\u5f00\u5173\u4e8e\u95e8\u95ee\u4e66\u89c1"
                    + "\u5934\u540e\u70b9\u4e48\u6e7e\u4f53\u9a8c\u8bc1\u8bd5\u8bfb\u5199\u542c\u8bf4\u8bdd\u8fd8\u8fdb\u8fdc\u8fd0\u52a8\u8fb9\u6837\u5e94\u5c06\u4f1a"
                    + "\u4f1a\u5b9e\u9645\u5e7f\u573a\u5458\u5267\u521b\u4e1a\u4e1a\u53d1\u4e50\u4e1c\u8f66\u957f\u98ce\u9f99\u6761\u7ebf\u7ecf\u7edf\u7ed9\u7ed3");

    private static final Set<Integer> TRADITIONAL = codePoints(
            "\u6f22\u8a9e\u6e2c\u6a5f\u5b78\u73fe\u8b8a\u570b\u6642\u9019\u5011\u500b\u70ba\u4f86\u5c0d\u958b\u95dc\u65bc\u9580\u554f\u66f8\u898b"
                    + "\u982d\u5f8c\u9ede\u9ebc\u7063\u9ad4\u9a57\u8b49\u8a66\u8b80\u5beb\u807d\u8aaa\u8a71\u9084\u9032\u9060\u904b\u52d5\u908a\u6a23\u61c9\u5c07\u6703"
                    + "\u5be6\u969b\u5ee3\u5834\u54e1\u5287\u5275\u696d\u696d\u767c\u9aee\u6a02\u6771\u8eca\u9577\u98a8\u9f8d\u689d\u7dda\u7d93\u7d71\u7d66\u7d50");

    private LegacyCharsets() {}

    private static Set<Integer> codePoints(String s) {
        Set<Integer> out = new HashSet<>();
        s.codePoints().forEach(out::add);
        return out;
    }

    public static boolean hasBom(byte[] data) {
        int n = data.length;
        return n >= 3 && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF
                || n >= 2 && (data[0] & 0xFF) == 0xFE && (data[1] & 0xFF) == 0xFF
                || n >= 2 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xFE
                || n >= 4 && data[0] == 0 && data[1] == 0 && (data[2] & 0xFF) == 0xFE && (data[3] & 0xFF) == 0xFF
                || n >= 4 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xFE && data[2] == 0 && data[3] == 0;
    }


    /** Maps a declared charset label to a JDK charset, widening CJK labels to the superset decoders browsers use. */
    public static Charset resolveDeclared(String name) {
        if (name == null) {
            return null;
        }
        String n = name.trim().toLowerCase(Locale.ROOT);
        return switch (n) {
            case "gb2312", "gb_2312-80", "gb2312-80", "gb_2312", "euccn", "euc-cn", "chinese",
                    "csiso58gb231280", "iso-ir-58", "x-gbk", "gbk", "windows-936", "cp936" -> GBK;
            case "big5", "csbig5", "x-ms950", "cp950" -> BIG5;
            case "big5-hkscs" -> BIG5_HKSCS;
            case "shift_jis", "shift-jis", "sjis", "x-sjis", "ms932", "windows-31j", "cp932",
                    "csshiftjis", "ms_kanji" -> WINDOWS_31J;
            case "iso-2022-jp", "iso2022jp", "csiso2022jp", "jis" -> ISO_2022_JP;
            case "iso-2022-kr", "iso2022kr" -> ISO_2022_KR;
            case "euc-kr", "euckr", "euc_kr", "ksc5601", "ks_c_5601-1987", "5601", "windows-949",
                    "ms949", "uhc", "cp949" -> WINDOWS_949;
            case "utf-8", "utf8" -> StandardCharsets.UTF_8;
            case "utf-16", "utf-16le", "utf-16be" -> null;
            default -> {
                try {
                    yield Charset.forName(name.trim());
                } catch (IllegalArgumentException e) {
                    yield null;
                }
            }
        };
    }

    public static Optional<Charset> iso2022(byte[] data) {
        return iso2022(data, Math.min(data.length, SAMPLE));
    }

    private static Optional<Charset> iso2022(byte[] data, int length) {
        boolean jp = false;
        boolean kr = false;
        for (int i = 0; i + 2 < length; i++) {
            if (data[i] != 0x1B || data[i + 1] != '$') {
                continue;
            }
            if (i + 3 < length && data[i + 2] == ')' && data[i + 3] == 'C') {
                kr = true;
            } else if (data[i + 2] == 'B' || data[i + 2] == '@') {
                jp = true;
            } else if (data[i + 2] == '(' && i + 3 < length && (data[i + 3] == 'D' || data[i + 3] == 'B')) {
                jp = true;
            }
        }
        Charset[] ordered = kr && !jp
                ? new Charset[] {ISO_2022_KR}
                : jp && !kr ? new Charset[] {ISO_2022_JP} : new Charset[] {ISO_2022_JP, ISO_2022_KR};
        Charset best = null;
        int bestCjk = 3;
        for (Charset charset : ordered) {
            String decoded = strictDecode(charset, data, length);
            if (decoded == null) {
                continue;
            }
            int cjk = counts(decoded).totalCjk();
            if (cjk > bestCjk) {
                bestCjk = cjk;
                best = charset;
            }
        }
        return Optional.ofNullable(best);
    }

    public static Optional<Charset> sniff(byte[] data) {
        return sniff(data, data.length);
    }

    public static Optional<Charset> sniff(byte[] data, int length) {
        int n = Math.min(Math.min(length, data.length), SAMPLE);
        Optional<Charset> iso = iso2022(data, n);
        if (iso.isPresent()) {
            return iso;
        }
        if (strictDecode(StandardCharsets.UTF_8, data, n) != null) {
            return Optional.empty();
        }
        List<Scored> scored = new ArrayList<>();
        for (Candidate candidate : CANDIDATES) {
            String decoded = strictDecode(candidate.charset(), data, n);
            if (decoded == null) {
                continue;
            }
            Counts counts = counts(decoded);
            if (counts.totalCjk() >= MIN_CJK && counts.totalCjk() * 2 >= counts.nonAscii()) {
                scored.add(new Scored(candidate, counts, score(candidate, counts)));
            }
        }
        if (scored.isEmpty()) {
            return Optional.empty();
        }
        boolean cleanSingleByte = cleanSingleByte(data, n);
        Scored jp = best(scored, Family.JP);
        if (jp != null && jp.counts().kana() >= 4
                && jp.counts().kanaPlusHalf() * 5 >= jp.counts().totalCjk()
                && beats(jp, scored, Family.JP)) {
            return Optional.of(jp.candidate().charset());
        }
        Scored kr = best(scored, Family.KR);
        if (kr != null && kr.counts().hangul() >= 4 && koreanEnough(kr)
                && beats(kr, scored, Family.KR)) {
            return Optional.of(kr.candidate().charset());
        }
        Scored zh = bestZh(scored);
        if (zh != null) {
            // A clean single-byte reading beats random han ideographs with no common characters in them.
            double hits = zh.counts().han() == 0 ? 0d : (double) zh.counts().commonHits() / zh.counts().han();
            return cleanSingleByte && hits < 0.10 ? Optional.empty() : Optional.of(zh.candidate().charset());
        }
        // Script-poor readings (halfwidth katakana alone, kanji alone) lose to a clean single-byte reading:
        // KOI8-R, Arabic and Thai bytes all strict-decode as Shift_JIS halfwidth katakana with no fullwidth kana.
        return cleanSingleByte ? Optional.empty() : Optional.of(best(scored).candidate().charset());
    }

    private static boolean koreanEnough(Scored kr) {
        int hangul = kr.counts().hangul();
        int denom = hangul + kr.counts().han() + kr.counts().kana() + kr.counts().halfKana();
        if (kr.candidate().superset()) {
            return hangul * 4 >= denom * 3;
        }
        return hangul * 2 >= denom;
    }

    private static boolean beats(Scored mine, List<Scored> all, Family family) {
        for (Scored other : all) {
            if (other.candidate().family() != family && other.score() >= mine.score()) {
                return false;
            }
        }
        return true;
    }

    private record SingleByte(Charset charset, java.util.function.IntPredicate letters) {}

    private static final List<SingleByte> SINGLE_BYTE = List.of(
            new SingleByte(Charset.forName("windows-1251"), c -> c >= 0x0400 && c <= 0x04FF),
            new SingleByte(Charset.forName("KOI8-R"), c -> c >= 0x0400 && c <= 0x04FF),
            new SingleByte(WINDOWS_1252, c -> c >= 0x00C0 && c <= 0x024F && c != 0x00D7 && c != 0x00F7),
            new SingleByte(Charset.forName("windows-1253"),
                    c -> c >= 0x0370 && c <= 0x03FF || c >= 0x1F00 && c <= 0x1FFF),
            new SingleByte(Charset.forName("windows-1255"), c -> c >= 0x0590 && c <= 0x05FF),
            new SingleByte(Charset.forName("windows-1256"), c -> c >= 0x0600 && c <= 0x06FF),
            new SingleByte(Charset.forName("windows-874"), c -> c >= 0x0E00 && c <= 0x0E7F));

    private static boolean cleanSingleByte(byte[] data, int length) {
        for (SingleByte single : SINGLE_BYTE) {
            String decoded = new String(data, 0, length, single.charset());
            int nonAscii = 0;
            int letters = 0;
            for (int i = 0; i < decoded.length(); i++) {
                int c = decoded.charAt(i);
                if (c > 127) {
                    nonAscii++;
                    if (single.letters().test(c)) {
                        letters++;
                    }
                }
            }
            if (nonAscii >= 16 && letters * 20 >= nonAscii * 19) {
                return true;
            }
        }
        return false;
    }

    private record Scored(Candidate candidate, Counts counts, int score) {}

    private record Counts(int kana, int halfKana, int hangul, int jamo, int han, int punct, int pua, int ctrl,
            int other, int simpHits, int tradHits) {

        int totalCjk() {
            return kana + halfKana + hangul + han;
        }

        int kanaPlusHalf() {
            return kana + halfKana;
        }

        int nonAscii() {
            return totalCjk() + jamo + punct + pua + other;
        }

        int commonHits() {
            return Math.max(simpHits, tradHits);
        }
    }

    private static Scored best(List<Scored> scored, Family family) {
        Scored best = null;
        for (Scored s : scored) {
            if (s.candidate().family() == family && (best == null || s.score() > best.score())) {
                best = s;
            }
        }
        return best;
    }

    private static Scored best(List<Scored> scored) {
        Scored best = null;
        for (Scored s : scored) {
            if (best == null || s.score() > best.score()) {
                best = s;
            }
        }
        return best;
    }

    private static Scored bestZh(List<Scored> scored) {
        Scored best = null;
        for (Scored s : scored) {
            Family f = s.candidate().family();
            if ((f == Family.ZH_CN || f == Family.ZH_TW) && s.counts().han() >= MIN_CJK
                    && (best == null || s.score() > best.score())) {
                best = s;
            }
        }
        return best;
    }

    private static int score(Candidate candidate, Counts c) {
        int puaCtrl = (c.pua() + c.ctrl()) * 6;
        int base = switch (candidate.family()) {
            case JP -> c.kana() * 4 + c.halfKana() * 4 + c.han() - c.hangul() * 4;
            case KR -> c.hangul() * 4 + c.han() - c.kana() * 4 - c.halfKana() * 4;
            case ZH_CN -> c.han() * 2 + c.simpHits() * 3 - (c.kana() + c.halfKana() + c.hangul()) * 3;
            case ZH_TW -> c.han() * 2 + c.tradHits() * 3 - (c.kana() + c.halfKana() + c.hangul()) * 3;
        };
        return base - puaCtrl - c.other() * 2 - (candidate.superset() ? 2 : 0);
    }

    private static Counts counts(String s) {
        int kana = 0;
        int half = 0;
        int hangul = 0;
        int jamo = 0;
        int han = 0;
        int punct = 0;
        int pua = 0;
        int ctrl = 0;
        int other = 0;
        int simp = 0;
        int trad = 0;
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            i += Character.charCount(c);
            if (c < 0x80) {
                if ((c < 0x20 && c != '\t' && c != '\r' && c != '\n') || c == 0x7F) {
                    ctrl++;
                }
            } else if (c >= 0x3040 && c <= 0x30FF || c >= 0x31F0 && c <= 0x31FF) {
                kana++;
            } else if (c >= 0xFF61 && c <= 0xFF9F) {
                half++;
            } else if (c >= 0xAC00 && c <= 0xD7A3) {
                hangul++;
            } else if (c >= 0x1100 && c <= 0x11FF || c >= 0x3130 && c <= 0x318F) {
                jamo++;
            } else if (c >= 0x4E00 && c <= 0x9FFF || c >= 0x3400 && c <= 0x4DBF || c >= 0xF900 && c <= 0xFAFF) {
                han++;
                if (SIMPLIFIED.contains(c)) {
                    simp++;
                }
                if (TRADITIONAL.contains(c)) {
                    trad++;
                }
            } else if (c >= 0x3000 && c <= 0x303F || c >= 0xFE30 && c <= 0xFE6F || c >= 0xFF00 && c <= 0xFF60) {
                punct++;
            } else if (c >= 0xE000 && c <= 0xF8FF) {
                pua++;
            } else if (c >= 0x80 && c <= 0x9F) {
                ctrl++;
            } else {
                other++;
            }
        }
        Counts out = new Counts(kana, half, hangul, jamo, han, punct, pua, ctrl, other, simp, trad);
        return out;
    }

    private static String strictDecode(Charset charset, byte[] data, int length) {
        CharsetDecoder decoder = charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        for (int trim = 0; trim <= 3 && trim <= length; trim++) {
            try {
                return decoder.reset().decode(ByteBuffer.wrap(data, 0, length - trim)).toString();
            } catch (CharacterCodingException e) {
                continue;
            }
        }
        return null;
    }
}
