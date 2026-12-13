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

    @Test
    void eucFixturesAreDetectedAndDecoded() throws IOException {
        String[] expected = new String(fixture("expected.txt"), StandardCharsets.UTF_8).split("\n");
        Path jp = Files.write(dir.resolve("in-jp.txt"), fixture("input-jp.txt"));
        Path kr = Files.write(dir.resolve("in-kr.txt"), fixture("input-kr.txt"));
        assertEquals(TextEncoding.EUC_JP, TextEncoding.detect(jp).charset());
        assertEquals(TextEncoding.WINDOWS_949, TextEncoding.detect(kr).charset());
        try (Reader in = TextEncoding.detect(jp).open(jp)) {
            String decoded = in.readAllAsString();
            assertTrue(decoded.contains(expected[0]), decoded);
            assertTrue(decoded.contains(expected[1]), decoded);
        }
        try (Reader in = TextEncoding.detect(kr).open(kr)) {
            String decoded = in.readAllAsString();
            assertTrue(decoded.contains(expected[2]), decoded);
            assertTrue(decoded.contains(expected[3]), decoded);
        }
    }

    @Test
    void shiftFormsAloneStillReadAsJapanese() throws IOException {
        // SS2 halfwidth katakana (8E B1-B5) and SS3 JIS X 0212 triples (8F A2 F1, 8F A2 EF, 8F B0 A1).
        String text = "ｱｲｳｴｵ № ™ 丂 ｱｲｳｴｵ № ™ 丂\n";
        Path f = Files.write(dir.resolve("ss.txt"), text.getBytes(TextEncoding.EUC_JP));
        assertEquals(TextEncoding.EUC_JP, TextEncoding.detect(f).charset());
        try (Reader in = TextEncoding.detect(f).open(f)) {
            assertEquals(text, in.readAllAsString());
        }
    }

    @Test
    void kanjiOnlyJapaneseAndHangulCsvAreToldApart() throws IOException {
        // Both byte strings also decode strictly under the other EUC encoding, so only the
        // decoded text (common kanji versus common hangul) can separate them.
        Path jp = Files.write(dir.resolve("jp.csv"),
                "名前,数量\n日本,12\n東京,3\n".getBytes(TextEncoding.EUC_JP));
        Path kr = Files.write(dir.resolve("kr.csv"),
                "이름,수량\n한국,12\n서울,3\n".getBytes(Charset.forName("EUC-KR")));
        assertEquals(TextEncoding.EUC_JP, TextEncoding.detect(jp).charset());
        assertEquals(TextEncoding.WINDOWS_949, TextEncoding.detect(kr).charset());
    }

    private static byte[] fixture(String name) throws IOException {
        try (var in = TextEncodingTest.class.getResourceAsStream("/synth/euc/" + name)) {
            return in.readAllBytes();
        }
    }
}
