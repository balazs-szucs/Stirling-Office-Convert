package stirling.software.officeconvert.topdf.text;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.io.LegacyCharsets;

class TextEncodingTest {

    @TempDir
    Path dir;

    @Test
    void utf16WithoutAByteOrderMarkIsFoundByItsNuls() throws IOException {
        String text = "name,price\r\ncafé,3.50\r\n日本,12\r\n";
        Path le = Files.write(dir.resolve("le.csv"), text.getBytes(StandardCharsets.UTF_16LE));
        Path be = Files.write(dir.resolve("be.csv"), text.getBytes(StandardCharsets.UTF_16BE));
        Path utf8 = Files.write(dir.resolve("u8.csv"), text.getBytes(StandardCharsets.UTF_8));
        assertEquals(StandardCharsets.UTF_16LE, TextEncoding.detect(le).charset());
        assertEquals(StandardCharsets.UTF_16BE, TextEncoding.detect(be).charset());
        assertEquals(StandardCharsets.UTF_8, TextEncoding.detect(utf8).charset());
    }

    private static final String SIMPLIFIED = "\u4e2d\u6587\u6d4b\u8bd5\u6587\u672c\u3002\u673a\u5668\u5b66\u4e60\u6b63\u5728\u6539\u53d8\u4e16\u754c\uff0c"
            + "\u81ea\u7136\u8bed\u8a00\u5904\u7406\u9700\u8981\u5927\u91cf\u6570\u636e\u3002\u5468\u65e5\u4e0a\u5348\u6211\u4eec\u4e00\u8d77\u53bb\u516c\u56ed\u6563\u6b65\uff0c"
            + "\u5e76\u5728\u6e56\u8fb9\u5582\u9e21\u3002\n";

    private static final String GBK_ONLY = "\u8fd9\u4e2a\u5546\u54c1\u7684\u4ef7\u683c\u662f\u20ac100\uff0c\u6b22\u8fce\u987e\u5ba2\u524d\u6765\u8d2d\u4e70\u3002"
            + "\u4e2d\u6587\u6d4b\u8bd5\u6587\u672c\uff0c\u673a\u5668\u5b66\u4e60\u9700\u8981\u5927\u91cf\u6570\u636e\u3002\n";

    private static final String TRADITIONAL = "\u7e41\u9ad4\u4e2d\u6587\u6e2c\u8a66\u6587\u672c\u3002\u6a5f\u5668\u5b78\u7fd2\u6b63\u5728\u6539\u8b8a\u4e16\u754c\uff0c"
            + "\u81ea\u7136\u8a9e\u8a00\u8655\u7406\u9700\u8981\u5927\u91cf\u8cc7\u6599\u3002\u5468\u65e5\u4e0a\u5348\u6211\u5011\u4e00\u8d77\u53bb\u516c\u5712\u6563\u6b65\uff0c"
            + "\u4e26\u5728\u6e56\u908a\u98fe\u9d05\u3002\n";

    private static final String JAPANESE = "\u3053\u308c\u306f\u65e5\u672c\u8a9e\u306e\u30c6\u30b9\u30c8\u30c6\u30ad\u30b9\u30c8\u3067\u3059\u3002"
            + "\u6a5f\u68b0\u5b66\u7fd2\u306f\u4e16\u754c\u3092\u5909\u3048\u3066\u3044\u307e\u3059\u3002\u30b3\u30f3\u30d4\u30e5\u30fc\u30bf\u304c\u6587\u7ae0\u3092\u51e6\u7406\u3057\u307e\u3059\u3002"
            + "\u4eca\u65e5\u306f\u826f\u3044\u5929\u6c17\u3067\u3059\u3002\n";

    private static final String KOREAN = "\uc774\uac83\uc740 \ud55c\uad6d\uc5b4 \ud14c\uc2a4\ud2b8 \ud14d\uc2a4\ud2b8\uc785\ub2c8\ub2e4. "
            + "\uae30\uacc4 \ud559\uc2b5\uc774 \uc138\uacc4\ub97c \ubc14\uafb8\uace0 \uc788\uc2b5\ub2c8\ub2e4. "
            + "\ucef4\ud4e8\ud130\uac00 \ubb38\uc7a5\uc744 \ucc98\ub9ac\ud569\ub2c8\ub2e4. \uc624\ub298\uc740 \ub0a0\uc528\uac00 \uc88b\uc2b5\ub2c8\ub2e4.\n";

    @Test
    void legacyCjkEncodingsAreDetectedAndDecoded() throws IOException {
        Object[][] cases = {
            {"GB2312", SIMPLIFIED, "GB2312"},
            {"GBK", GBK_ONLY, "GBK"},
            {"Big5", TRADITIONAL, "Big5"},
            {"EUC-JP", JAPANESE, "EUC-JP"},
            {"Shift_JIS", JAPANESE, "Shift_JIS"},
            {"ISO-2022-JP", JAPANESE, "ISO-2022-JP"},
            {"EUC-KR", KOREAN, "EUC-KR"},
            {"ISO-2022-KR", KOREAN, "ISO-2022-KR"},
            {"windows-949", "\uac02 " + KOREAN, "windows-949"},
        };
        for (Object[] c : cases) {
            String name = "cjk-" + c[2] + ".txt";
            String text = (String) c[1];
            Path file = Files.write(dir.resolve(name), text.repeat(20).getBytes(Charset.forName((String) c[0])));
            TextEncoding encoding = TextEncoding.detect(file);
            assertEquals(Charset.forName((String) c[2]), encoding.charset(), () -> (String) c[2]);
            StringBuilder back = new StringBuilder();
            try (Reader in = encoding.open(file)) {
                char[] buf = new char[8192];
                for (int r = in.read(buf); r >= 0; r = in.read(buf)) {
                    back.append(buf, 0, r);
                }
            }
            assertEquals(text.repeat(20), back.toString(), () -> (String) c[2]);
        }
    }

    @Test
    void singleByteScriptsAreNotSniffedAsCjk() throws IOException {
        String russian = "  \n\u043f\u0440\u0438\u0432\u0435\u0442 \u0435\u0449\u0451 \u044d\u0442\u0438\u0445 \u043c\u044f\u0433\u043a\u0438\u0445 "
                + "\u0444\u0440\u0430\u043d\u0446\u0443\u0437\u0441\u043a\u0438\u0445 \u0431\u0443\u043b\u043e\u043a, \u0434\u0430 \u0432\u044b\u043f\u0435\u0439 \u0447\u0430\u044e. "
                + "\u041c\u043e\u0441\u043a\u0432\u0430 \u0421\u0430\u043d\u043a\u0442-\u041f\u0435\u0442\u0435\u0440\u0431\u0443\u0440\u0433.\n";
        for (String source : new String[] {"windows-1251", "KOI8-R"}) {
            Charset charset = Charset.forName(source);
            Path file = Files.write(dir.resolve("ru-" + source + ".txt"), russian.repeat(10).getBytes(charset));
            assertEquals(charset, TextEncoding.detect(file).charset(), source);
        }
        String arabic = "\u0645\u0631\u062d\u0628\u0627 \u0628\u0627\u0644\u0639\u0627\u0644\u0645. "
                + "\u0627\u0644\u062a\u0639\u0644\u0645 \u0627\u0644\u0622\u0644\u064a \u064a\u063a\u064a\u0631 \u0627\u0644\u0639\u0627\u0644\u0645.\n";
        assertTrue(LegacyCharsets.sniff(arabic.repeat(10).getBytes(Charset.forName("windows-1256"))).isEmpty());
        String thai = "\u0e2a\u0e27\u0e31\u0e2a\u0e14\u0e35\u0e0a\u0e32\u0e27\u0e42\u0e25\u0e01. "
                + "\u0e01\u0e32\u0e23\u0e40\u0e23\u0e35\u0e22\u0e19\u0e23\u0e39\u0e49\u0e40\u0e1b\u0e25\u0e35\u0e48\u0e22\u0e19\u0e40\u0e25\u0e01.\n";
        assertTrue(LegacyCharsets.sniff(thai.repeat(10).getBytes(Charset.forName("windows-874"))).isEmpty());
    }

    @Test
    void utf8CjkStaysUtf8() throws IOException {
        Path file = Files.write(dir.resolve("cjk-utf8.txt"), JAPANESE.repeat(20).getBytes(StandardCharsets.UTF_8));
        assertEquals(StandardCharsets.UTF_8, TextEncoding.detect(file).charset());
    }

    @Test
    void singleByteCyrillicIsToldFromWesternText() throws IOException {
        String russian = "\u041f\u0440\u0438\u0432\u0435\u0442, \u043c\u0438\u0440! \u042d\u0442\u043e \u043f\u0440\u043e\u0441\u0442\u043e\u0439 \u0442\u0435\u043a\u0441\u0442.\n";
        String french = "Le caf\u00e9 est d\u00e9j\u00e0 pr\u00eat, \u00e0 bient\u00f4t \u00e9t\u00e9 na\u00efve.\n";
        Path cp1251 = Files.write(dir.resolve("ru1251.txt"), russian.repeat(10).getBytes(TextEncoding.WINDOWS_1251));
        Path koi8 = Files.write(dir.resolve("ru-koi8.txt"), russian.repeat(10).getBytes(TextEncoding.KOI8_R));
        Path western = Files.write(dir.resolve("fr.txt"), french.repeat(10).getBytes(TextEncoding.WINDOWS_1252));
        assertEquals(TextEncoding.WINDOWS_1251, TextEncoding.detect(cp1251).charset());
        assertEquals(TextEncoding.KOI8_R, TextEncoding.detect(koi8).charset());
        assertEquals(TextEncoding.WINDOWS_1252, TextEncoding.detect(western).charset());
    }
}
