package stirling.software.officeconvert.topdf.text;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import stirling.software.officeconvert.topdf.io.SourceFile;

public record TextEncoding(Charset charset, int bom) {

    static final Charset WINDOWS_1252 = Charset.forName("windows-1252");

    static final Charset WINDOWS_1251 = Charset.forName("windows-1251");

    static final Charset KOI8_R = Charset.forName("KOI8-R");

    static final Charset EUC_JP = Charset.forName("EUC-JP");

    // EUC-KR (KS X 1001) pairs decode identically under windows-949, which also accepts the
    // CP949 extensions found in Korean Windows text; MailCharsets maps euc-kr here as well.
    static final Charset WINDOWS_949 = Charset.forName("x-windows-949");

    // Most frequent kana are scored by range; these are frequent kanji and hangul syllables,
    // used only to weigh the two strict EUC decodings against each other and a single-byte one.
    private static final String COMMON_JP = "日本語東京大学校先生山川田天気雨春夏秋冬時間分秒年月日時週間前後左右上下中内外大小多少高低新古明暗強弱早速近遠広狭重軽厚薄太細長短暑寒暖涼熱冷忙楽苦易難正反真赤青白黒色音声言文字写真絵読書見聞話考行来帰食飲買売作会合開閉始終勉強仕事学生学校会社社会国世界名前数量円万千百十個人今年来過去未来今日明日昨日朝昼夜午前後部屋電車天気雨雪家庭家族父母兄弟姉妹友達子供大人男女力気心体頭顔目耳口手足歩走止立座寝起覚出入着脱物荷持運送貸借教習練習問題答試験合格便利不便元気病気病院薬医者看護師電話番号住所郵便切手荷物無料安全危険静有名首都価格合計税金銀行口座振込請求領収書契約内容条件方法理由結果関係必要不要可能不可能重要簡単普通特別大変確実自由平等正義真実嘘本当事実意見質問回答説明紹介案内準備確認連絡報告相談依頼希望願望予定計画実行成功失敗経験記憶忘思考知分感聞見読書話言歌泳走歩立座寝起働休遊食飲買売作会開閉始終教習練問答試勉強図書館駅飛行場空港港船車自転車道路橋建物部屋階入口出口窓門鍵椅子机棚電電話時計写真絵手紙荷物財布鞄傘服靴帽子眼鏡鍵一二三四五六七八九十百千万億兆町村市都道府県区山川田海空島森林花草木犬猫鳥魚馬牛豚鶏蛍蝶蜂";

    private static final String COMMON_KR = "이다의가은는을를에한하고도으로로와과에서까지부터안녕하세요감사합니다한국서울대한민국이름수량가격개수번호전화주소우편날씨오늘내일어제아침점심저녁시간요일년월일분초사람친구가족부모형제자매아이성인남자여자학교대학회사사회세계일본중국미국정부국민경제정치문화역사음식밥국고기생선야채과일물차커피빵집방문열쇠책상자컴퓨터자동차기차비행기배버스택시길거리도시시골바다산강하늘구름태양달꽃나무동물개고양이새물고기소돼지닭말양사랑행복기쁨슬픔분노두려움놀람좋다나쁘다많다적다크다작다높다낮다새로오래빠르느리쉽어렵맛재미바쁘한가조용시끄럽깊얕멀다깝무겁가벼밝어둡덥춥따뜻시원행복슬프화나두렵놀랍많이아주정말너무매우조금빨리천천히함께다시자주때때로항상전혀입니다합니다됩니다있습니다없습니다같습니다많습니다적습니다큽니다작습니다높습니다낮습니다좋습니다나쁩니다쉽습니다어렵습니다맛있습니다재미있습니다바쁩니다한가합니다조용합니다시끄럽습니다깊습니다얕습니다가깝습니다무겁습니다가볍습니다밝습니다어둡습니다덥습니다춥습니다따뜻합니다시원합니다행복합니다슬픕니다화납니다두렵습니다놀랍습니다";

    private static final Charset UTF_32BE = Charset.forName("UTF-32BE");

    private static final Charset UTF_32LE = Charset.forName("UTF-32LE");

    private static final int SAMPLE = 4096;

    static TextEncoding detect(Path file) throws IOException {
        byte[] head;
        try (InputStream in = SourceFile.open(file)) {
            head = in.readNBytes(SAMPLE);
        }
        TextEncoding marked = fromBom(head);
        if (marked != null) {
            return marked;
        }
        Charset wide = utf16(head);
        if (wide != null) {
            return new TextEncoding(wide, 0);
        }
        try (InputStream in = new BufferedInputStream(SourceFile.open(file), 1 << 16)) {
            if (strictUtf8(in)) {
                return new TextEncoding(StandardCharsets.UTF_8, 0);
            }
        }
        Charset euc = euc(head);
        return new TextEncoding(euc != null ? euc : singleByte(head), 0);
    }

    /**
     * EUC-JP (JIS X 0208 pairs, SS2 halfwidth katakana, SS3 JIS X 0212 triples) or EUC-KR when the
     * sample strictly decodes as EUC and the decoded text is far more plausible as Japanese or
     * Korean than as the other EUC encoding or the single-byte fallback. Returns null when the
     * evidence is absent, ambiguous, or tied, so western and Cyrillic text keep their old path:
     * EUC-JP and EUC-KR byte pairs overlap (both use A1-FE), so strict decodability alone is not
     * enough to tell them apart, and either can strictly decode short Cyrillic words.
     */
    public static Charset euc(byte[] sample) {
        if (sample == null || sample.length < 6) {
            return null;
        }
        String jp = strict(EUC_JP, sample);
        String kr = strict(WINDOWS_949, sample);
        if (jp == null && kr == null) {
            return null;
        }
        int[] jpScore = jp == null ? null : score(jp, true);
        int[] krScore = kr == null ? null : score(kr, false);
        boolean japanese;
        int[] best;
        int other;
        if (jpScore == null) {
            japanese = false;
            best = krScore;
            other = Integer.MIN_VALUE / 2;
        } else if (krScore == null || jpScore[0] > krScore[0]) {
            japanese = true;
            best = jpScore;
            other = krScore == null ? Integer.MIN_VALUE / 2 : krScore[0];
        } else if (krScore[0] > jpScore[0]) {
            japanese = false;
            best = krScore;
            other = jpScore[0];
        } else {
            return null;
        }
        if (best[1] < 3 || best[0] < 2 * best[1] || best[0] <= other + 2) {
            return null;
        }
        if (best[0] <= singleScore(new String(sample, singleByte(sample))) + 2) {
            return null;
        }
        return japanese ? EUC_JP : WINDOWS_949;
    }

    private static String strict(Charset charset, byte[] sample) {
        for (int trim = 0; trim <= 2; trim++) {
            int len = sample.length - trim;
            if (len <= 0) {
                return null;
            }
            try {
                return charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(sample, 0, len)).toString();
            } catch (CharacterCodingException e) {
                // A malformed byte before the trimmed tail fails every pass; a character split
                // by the end of the sample succeeds once its partial bytes are dropped.
            }
        }
        return null;
    }

    private static int[] score(String text, boolean japanese) {
        int total = 0;
        int units = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            int o = c;
            if (o < 0x20 && c != '\t' && c != '\r' && c != '\n' && c != '\f' || o == 0x7F) {
                total -= 5;
                continue;
            }
            boolean kana = o >= 0x3040 && o <= 0x30FF || o >= 0x31F0 && o <= 0x31FF
                    || o >= 0xFF66 && o <= 0xFF9D;
            boolean hangul = o >= 0xAC00 && o <= 0xD7A3;
            boolean jamo = o >= 0x1100 && o <= 0x11FF || o >= 0x3130 && o <= 0x318F
                    || o >= 0xA960 && o <= 0xA97F || o >= 0xD7B0 && o <= 0xD7FB;
            boolean cjk = o >= 0x3400 && o <= 0x9FFF || o >= 0xF900 && o <= 0xFAFF;
            boolean symbol = o >= 0x2000 && o <= 0x24FF || o >= 0x3000 && o <= 0x303F
                    || o >= 0xFF00 && o <= 0xFF60;
            if (japanese) {
                if (kana) {
                    total += 4;
                    units++;
                } else if (COMMON_JP.indexOf(c) >= 0) {
                    total += 3;
                    units++;
                } else if (cjk || symbol) {
                    total += 1;
                    units++;
                } else if (hangul || jamo) {
                    total -= 3;
                    units++;
                }
            } else {
                if (COMMON_KR.indexOf(c) >= 0) {
                    total += 4;
                    units++;
                } else if (hangul) {
                    total += 2;
                    units++;
                } else if (kana) {
                    total -= 3;
                    units++;
                } else if (jamo) {
                    total -= 2;
                    units++;
                } else if (cjk) {
                    total += COMMON_JP.indexOf(c) >= 0 ? 2 : 1;
                    units++;
                } else if (symbol) {
                    total += 1;
                    units++;
                }
            }
        }
        return new int[] { total, units };
    }

    private static int singleScore(String text) {
        int total = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\uFFFD') {
                total -= 3;
            } else if (c < 0x20 && c != '\t' && c != '\r' && c != '\n' && c != '\f' || c == 0x7F) {
                total -= 5;
            } else if (Character.isLetter(c)) {
                total += 1;
            } else if (c >= 0xE000 && c <= 0xF8FF) {
                total -= 2;
            }
        }
        return total;
    }

    static Charset singleByte(byte[] h) {
        int high = 0;
        int inRuns = 0;
        int upperHalf = 0;
        int lowerHalf = 0;
        int run = 0;
        for (int i = 0; i <= h.length; i++) {
            int b = i < h.length ? h[i] & 0xFF : 0;
            if (b >= 0xC0) {
                run++;
                high++;
                if (b >= 0xE0) {
                    upperHalf++;
                } else {
                    lowerHalf++;
                }
            } else {
                if (run >= 3) {
                    inRuns += run;
                }
                run = 0;
            }
        }
        if (high < 8 || inRuns * 2 < high) {
            return WINDOWS_1252;
        }
        return upperHalf >= lowerHalf ? WINDOWS_1251 : KOI8_R;
    }

    static Charset utf16(byte[] h) {
        int pairs = h.length / 2;
        if (pairs < 2) {
            return null;
        }
        int evenNul = 0;
        int oddNul = 0;
        for (int i = 0; i + 1 < h.length; i += 2) {
            evenNul += h[i] == 0 ? 1 : 0;
            oddNul += h[i + 1] == 0 ? 1 : 0;
        }
        if (oddNul * 10 >= pairs * 3 && evenNul * 20 < pairs) {
            return StandardCharsets.UTF_16LE;
        }
        if (evenNul * 10 >= pairs * 3 && oddNul * 20 < pairs) {
            return StandardCharsets.UTF_16BE;
        }
        return null;
    }

    static TextEncoding fromBom(byte[] h) {
        int n = h.length;
        if (n >= 4 && h[0] == 0 && h[1] == 0 && (h[2] & 0xFF) == 0xFE && (h[3] & 0xFF) == 0xFF) {
            return new TextEncoding(UTF_32BE, 4);
        }
        if (n >= 4 && (h[0] & 0xFF) == 0xFF && (h[1] & 0xFF) == 0xFE && h[2] == 0 && h[3] == 0) {
            return new TextEncoding(UTF_32LE, 4);
        }
        if (n >= 3 && (h[0] & 0xFF) == 0xEF && (h[1] & 0xFF) == 0xBB && (h[2] & 0xFF) == 0xBF) {
            return new TextEncoding(StandardCharsets.UTF_8, 3);
        }
        if (n >= 2 && (h[0] & 0xFF) == 0xFE && (h[1] & 0xFF) == 0xFF) {
            return new TextEncoding(StandardCharsets.UTF_16BE, 2);
        }
        if (n >= 2 && (h[0] & 0xFF) == 0xFF && (h[1] & 0xFF) == 0xFE) {
            return new TextEncoding(StandardCharsets.UTF_16LE, 2);
        }
        return null;
    }

    static boolean strictUtf8(InputStream in) throws IOException {
        CharsetDecoder d = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        ByteBuffer bytes = ByteBuffer.allocate(1 << 16);
        CharBuffer chars = CharBuffer.allocate(1 << 16);
        boolean end = false;
        while (true) {
            int r = end ? -1 : in.read(bytes.array(), bytes.position(), bytes.remaining());
            if (r < 0) {
                end = true;
            } else {
                bytes.position(bytes.position() + r);
            }
            bytes.flip();
            CoderResult result = d.decode(bytes, chars, end);
            if (result.isError()) {
                return false;
            }
            chars.clear();
            bytes.compact();
            if (end) {
                return !d.flush(chars).isError() && bytes.position() == 0;
            }
        }
    }

    Reader open(Path file) throws IOException {
        InputStream in = new BufferedInputStream(SourceFile.open(file), 1 << 16);
        try {
            in.skipNBytes(bom);
        } catch (IOException e) {
            in.close();
            throw e;
        }
        CharsetDecoder d = charset.newDecoder().onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE);
        return new InputStreamReader(in, d);
    }
}
