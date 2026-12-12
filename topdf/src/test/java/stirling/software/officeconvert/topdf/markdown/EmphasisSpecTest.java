package stirling.software.officeconvert.topdf.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * CommonMark 0.31.2 spec.txt, "Emphasis and strong emphasis" examples 350-481.
 *
 * <p>The delimiter-run algorithm (left/right flanking, can-open/can-close for
 * {@code *} and {@code _}, rule of three, intraword-underscore restrictions, and
 * em-outside-strong nesting for {@code ***}/{@code ___}) is implemented by
 * commonmark-java ({@code EmphasisDelimiterProcessor.process} plus the flanking
 * calculation in {@code InlineParserImpl}); SOC adds no inline emphasis handling
 * of its own, so these examples pin that behaviour against regressions from the
 * SOC post-processors (Flatten, MathParsers, Autolinks, GitHubBlocks).
 *
 * <p>Documented residuals: examples 404, 419, 422, 433, 473, 474, 480 and 481
 * contain generated links. SOC renders those through {@code SafeUrls} (only
 * http/https/mailto/# destinations survive, so a relative {@code /url} becomes
 * {@code href=""}) and commonmark-java adds {@code rel="nofollow"} whenever URL
 * sanitizing is on. The emphasis structure around those links is asserted exactly
 * (link opening tags normalized); link-destination policy belongs to
 * {@code SafeUrls} and is not changed here.
 */
class EmphasisSpecTest {

    private static final Set<Integer> LINK_ATTRIBUTE_RESIDUALS =
            Set.of(404, 419, 422, 433, 473, 474, 480, 481);

    private record Case(int number, String markdown, String html) {}

    private static final List<Case> CASES = List.of(
            new Case(350, "*foo bar*", "<p><em>foo bar</em></p>"),
            new Case(351, "a * foo bar*", "<p>a * foo bar*</p>"),
            new Case(352, "a*\"foo\"*", "<p>a*&quot;foo&quot;*</p>"),
            new Case(353, "*\u00a0a\u00a0*", "<p>*\u00a0a\u00a0*</p>"),
            new Case(354, "*$*alpha.\n\n*\u00a3*bravo.\n\n*\u20ac*charlie.", "<p>*$*alpha.</p>\n<p>*\u00a3*bravo.</p>\n<p>*\u20ac*charlie.</p>"),
            new Case(355, "foo*bar*", "<p>foo<em>bar</em></p>"),
            new Case(356, "5*6*78", "<p>5<em>6</em>78</p>"),
            new Case(357, "_foo bar_", "<p><em>foo bar</em></p>"),
            new Case(358, "_ foo bar_", "<p>_ foo bar_</p>"),
            new Case(359, "a_\"foo\"_", "<p>a_&quot;foo&quot;_</p>"),
            new Case(360, "foo_bar_", "<p>foo_bar_</p>"),
            new Case(361, "5_6_78", "<p>5_6_78</p>"),
            new Case(362, "\u043f\u0440\u0438\u0441\u0442\u0430\u043d\u044f\u043c_\u0441\u0442\u0440\u0435\u043c\u044f\u0442\u0441\u044f_", "<p>\u043f\u0440\u0438\u0441\u0442\u0430\u043d\u044f\u043c_\u0441\u0442\u0440\u0435\u043c\u044f\u0442\u0441\u044f_</p>"),
            new Case(363, "aa_\"bb\"_cc", "<p>aa_&quot;bb&quot;_cc</p>"),
            new Case(364, "foo-_(bar)_", "<p>foo-<em>(bar)</em></p>"),
            new Case(365, "_foo*", "<p>_foo*</p>"),
            new Case(366, "*foo bar *", "<p>*foo bar *</p>"),
            new Case(367, "*foo bar\n*", "<p>*foo bar\n*</p>"),
            new Case(368, "*(*foo)", "<p>*(*foo)</p>"),
            new Case(369, "*(*foo*)*", "<p><em>(<em>foo</em>)</em></p>"),
            new Case(370, "*foo*bar", "<p><em>foo</em>bar</p>"),
            new Case(371, "_foo bar _", "<p>_foo bar _</p>"),
            new Case(372, "_(_foo)", "<p>_(_foo)</p>"),
            new Case(373, "_(_foo_)_", "<p><em>(<em>foo</em>)</em></p>"),
            new Case(374, "_foo_bar", "<p>_foo_bar</p>"),
            new Case(375, "_\u043f\u0440\u0438\u0441\u0442\u0430\u043d\u044f\u043c_\u0441\u0442\u0440\u0435\u043c\u044f\u0442\u0441\u044f", "<p>_\u043f\u0440\u0438\u0441\u0442\u0430\u043d\u044f\u043c_\u0441\u0442\u0440\u0435\u043c\u044f\u0442\u0441\u044f</p>"),
            new Case(376, "_foo_bar_baz_", "<p><em>foo_bar_baz</em></p>"),
            new Case(377, "_(bar)_.", "<p><em>(bar)</em>.</p>"),
            new Case(378, "**foo bar**", "<p><strong>foo bar</strong></p>"),
            new Case(379, "** foo bar**", "<p>** foo bar**</p>"),
            new Case(380, "a**\"foo\"**", "<p>a**&quot;foo&quot;**</p>"),
            new Case(381, "foo**bar**", "<p>foo<strong>bar</strong></p>"),
            new Case(382, "__foo bar__", "<p><strong>foo bar</strong></p>"),
            new Case(383, "__ foo bar__", "<p>__ foo bar__</p>"),
            new Case(384, "__\nfoo bar__", "<p>__\nfoo bar__</p>"),
            new Case(385, "a__\"foo\"__", "<p>a__&quot;foo&quot;__</p>"),
            new Case(386, "foo__bar__", "<p>foo__bar__</p>"),
            new Case(387, "5__6__78", "<p>5__6__78</p>"),
            new Case(388, "\u043f\u0440\u0438\u0441\u0442\u0430\u043d\u044f\u043c__\u0441\u0442\u0440\u0435\u043c\u044f\u0442\u0441\u044f__", "<p>\u043f\u0440\u0438\u0441\u0442\u0430\u043d\u044f\u043c__\u0441\u0442\u0440\u0435\u043c\u044f\u0442\u0441\u044f__</p>"),
            new Case(389, "__foo, __bar__, baz__", "<p><strong>foo, <strong>bar</strong>, baz</strong></p>"),
            new Case(390, "foo-__(bar)__", "<p>foo-<strong>(bar)</strong></p>"),
            new Case(391, "**foo bar **", "<p>**foo bar **</p>"),
            new Case(392, "**(**foo)", "<p>**(**foo)</p>"),
            new Case(393, "*(**foo**)*", "<p><em>(<strong>foo</strong>)</em></p>"),
            new Case(394, "**Gomphocarpus (*Gomphocarpus physocarpus*, syn.\n*Asclepias physocarpa*)**", "<p><strong>Gomphocarpus (<em>Gomphocarpus physocarpus</em>, syn.\n<em>Asclepias physocarpa</em>)</strong></p>"),
            new Case(395, "**foo \"*bar*\" foo**", "<p><strong>foo &quot;<em>bar</em>&quot; foo</strong></p>"),
            new Case(396, "**foo**bar", "<p><strong>foo</strong>bar</p>"),
            new Case(397, "__foo bar __", "<p>__foo bar __</p>"),
            new Case(398, "__(__foo)", "<p>__(__foo)</p>"),
            new Case(399, "_(__foo__)_", "<p><em>(<strong>foo</strong>)</em></p>"),
            new Case(400, "__foo__bar", "<p>__foo__bar</p>"),
            new Case(401, "__\u043f\u0440\u0438\u0441\u0442\u0430\u043d\u044f\u043c__\u0441\u0442\u0440\u0435\u043c\u044f\u0442\u0441\u044f", "<p>__\u043f\u0440\u0438\u0441\u0442\u0430\u043d\u044f\u043c__\u0441\u0442\u0440\u0435\u043c\u044f\u0442\u0441\u044f</p>"),
            new Case(402, "__foo__bar__baz__", "<p><strong>foo__bar__baz</strong></p>"),
            new Case(403, "__(bar)__.", "<p><strong>(bar)</strong>.</p>"),
            new Case(404, "*foo [bar](/url)*", "<p><em>foo <a href=\"/url\">bar</a></em></p>"),
            new Case(405, "*foo\nbar*", "<p><em>foo\nbar</em></p>"),
            new Case(406, "_foo __bar__ baz_", "<p><em>foo <strong>bar</strong> baz</em></p>"),
            new Case(407, "_foo _bar_ baz_", "<p><em>foo <em>bar</em> baz</em></p>"),
            new Case(408, "__foo_ bar_", "<p><em><em>foo</em> bar</em></p>"),
            new Case(409, "*foo *bar**", "<p><em>foo <em>bar</em></em></p>"),
            new Case(410, "*foo **bar** baz*", "<p><em>foo <strong>bar</strong> baz</em></p>"),
            new Case(411, "*foo**bar**baz*", "<p><em>foo<strong>bar</strong>baz</em></p>"),
            new Case(412, "*foo**bar*", "<p><em>foo**bar</em></p>"),
            new Case(413, "***foo** bar*", "<p><em><strong>foo</strong> bar</em></p>"),
            new Case(414, "*foo **bar***", "<p><em>foo <strong>bar</strong></em></p>"),
            new Case(415, "*foo**bar***", "<p><em>foo<strong>bar</strong></em></p>"),
            new Case(416, "foo***bar***baz", "<p>foo<em><strong>bar</strong></em>baz</p>"),
            new Case(417, "foo******bar*********baz", "<p>foo<strong><strong><strong>bar</strong></strong></strong>***baz</p>"),
            new Case(418, "*foo **bar *baz* bim** bop*", "<p><em>foo <strong>bar <em>baz</em> bim</strong> bop</em></p>"),
            new Case(419, "*foo [*bar*](/url)*", "<p><em>foo <a href=\"/url\"><em>bar</em></a></em></p>"),
            new Case(420, "** is not an empty emphasis", "<p>** is not an empty emphasis</p>"),
            new Case(421, "**** is not an empty strong emphasis", "<p>**** is not an empty strong emphasis</p>"),
            new Case(422, "**foo [bar](/url)**", "<p><strong>foo <a href=\"/url\">bar</a></strong></p>"),
            new Case(423, "**foo\nbar**", "<p><strong>foo\nbar</strong></p>"),
            new Case(424, "__foo _bar_ baz__", "<p><strong>foo <em>bar</em> baz</strong></p>"),
            new Case(425, "__foo __bar__ baz__", "<p><strong>foo <strong>bar</strong> baz</strong></p>"),
            new Case(426, "____foo__ bar__", "<p><strong><strong>foo</strong> bar</strong></p>"),
            new Case(427, "**foo **bar****", "<p><strong>foo <strong>bar</strong></strong></p>"),
            new Case(428, "**foo *bar* baz**", "<p><strong>foo <em>bar</em> baz</strong></p>"),
            new Case(429, "**foo*bar*baz**", "<p><strong>foo<em>bar</em>baz</strong></p>"),
            new Case(430, "***foo* bar**", "<p><strong><em>foo</em> bar</strong></p>"),
            new Case(431, "**foo *bar***", "<p><strong>foo <em>bar</em></strong></p>"),
            new Case(432, "**foo *bar **baz**\nbim* bop**", "<p><strong>foo <em>bar <strong>baz</strong>\nbim</em> bop</strong></p>"),
            new Case(433, "**foo [*bar*](/url)**", "<p><strong>foo <a href=\"/url\"><em>bar</em></a></strong></p>"),
            new Case(434, "__ is not an empty emphasis", "<p>__ is not an empty emphasis</p>"),
            new Case(435, "____ is not an empty strong emphasis", "<p>____ is not an empty strong emphasis</p>"),
            new Case(436, "foo ***", "<p>foo ***</p>"),
            new Case(437, "foo *\\**", "<p>foo <em>*</em></p>"),
            new Case(438, "foo *_*", "<p>foo <em>_</em></p>"),
            new Case(439, "foo *****", "<p>foo *****</p>"),
            new Case(440, "foo **\\***", "<p>foo <strong>*</strong></p>"),
            new Case(441, "foo **_**", "<p>foo <strong>_</strong></p>"),
            new Case(442, "**foo*", "<p>*<em>foo</em></p>"),
            new Case(443, "*foo**", "<p><em>foo</em>*</p>"),
            new Case(444, "***foo**", "<p>*<strong>foo</strong></p>"),
            new Case(445, "****foo*", "<p>***<em>foo</em></p>"),
            new Case(446, "**foo***", "<p><strong>foo</strong>*</p>"),
            new Case(447, "*foo****", "<p><em>foo</em>***</p>"),
            new Case(448, "foo ___", "<p>foo ___</p>"),
            new Case(449, "foo _\\__", "<p>foo <em>_</em></p>"),
            new Case(450, "foo _*_", "<p>foo <em>*</em></p>"),
            new Case(451, "foo _____", "<p>foo _____</p>"),
            new Case(452, "foo __\\___", "<p>foo <strong>_</strong></p>"),
            new Case(453, "foo __*__", "<p>foo <strong>*</strong></p>"),
            new Case(454, "__foo_", "<p>_<em>foo</em></p>"),
            new Case(455, "_foo__", "<p><em>foo</em>_</p>"),
            new Case(456, "___foo__", "<p>_<strong>foo</strong></p>"),
            new Case(457, "____foo_", "<p>___<em>foo</em></p>"),
            new Case(458, "__foo___", "<p><strong>foo</strong>_</p>"),
            new Case(459, "_foo____", "<p><em>foo</em>___</p>"),
            new Case(460, "**foo**", "<p><strong>foo</strong></p>"),
            new Case(461, "*_foo_*", "<p><em><em>foo</em></em></p>"),
            new Case(462, "__foo__", "<p><strong>foo</strong></p>"),
            new Case(463, "_*foo*_", "<p><em><em>foo</em></em></p>"),
            new Case(464, "****foo****", "<p><strong><strong>foo</strong></strong></p>"),
            new Case(465, "____foo____", "<p><strong><strong>foo</strong></strong></p>"),
            new Case(466, "******foo******", "<p><strong><strong><strong>foo</strong></strong></strong></p>"),
            new Case(467, "***foo***", "<p><em><strong>foo</strong></em></p>"),
            new Case(468, "_____foo_____", "<p><em><strong><strong>foo</strong></strong></em></p>"),
            new Case(469, "*foo _bar* baz_", "<p><em>foo _bar</em> baz_</p>"),
            new Case(470, "*foo __bar *baz bim__ bam*", "<p><em>foo <strong>bar *baz bim</strong> bam</em></p>"),
            new Case(471, "**foo **bar baz**", "<p>**foo <strong>bar baz</strong></p>"),
            new Case(472, "*foo *bar baz*", "<p>*foo <em>bar baz</em></p>"),
            new Case(473, "*[bar*](/url)", "<p>*<a href=\"/url\">bar*</a></p>"),
            new Case(474, "_foo [bar_](/url)", "<p>_foo <a href=\"/url\">bar_</a></p>"),
            new Case(475, "*<img src=\"foo\" title=\"*\"/>", "<p>*<img src=\"foo\" title=\"*\"/></p>"),
            new Case(476, "**<a href=\"**\">", "<p>**<a href=\"**\"></p>"),
            new Case(477, "__<a href=\"__\">", "<p>__<a href=\"__\"></p>"),
            new Case(478, "*a `*`*", "<p><em>a <code>*</code></em></p>"),
            new Case(479, "_a `_`_", "<p><em>a <code>_</code></em></p>"),
            new Case(480, "**a<https://foo.bar/?q=**>", "<p>**a<a href=\"https://foo.bar/?q=**\">https://foo.bar/?q=**</a></p>"),
            new Case(481, "__a<https://foo.bar/?q=__>", "<p>__a<a href=\"https://foo.bar/?q=__\">https://foo.bar/?q=__</a></p>"));

    private static String body(String markdown) {
        String html = MarkdownPage.html(markdown);
        int start = html.indexOf("\n", html.indexOf("<body"));
        int end = html.indexOf("</body>");
        return html.substring(start + 1, end).stripTrailing().replace(" />", "/>");
    }

    private static String withoutLinkAttributes(String html) {
        return html.replaceAll("<a rel=\"nofollow\" href=\"[^\"]*\">", "<a>")
                .replaceAll("<a href=\"[^\"]*\">", "<a>");
    }

    @Test
    void specEmphasisExamplesMatch() {
        assertEquals(132, CASES.size());
        List<String> failures = new ArrayList<>();
        int exact = 0;
        int residual = 0;
        for (Case c : CASES) {
            String got = body(c.markdown());
            String expected = c.html().replace(" />", "/>");
            if (got.equals(expected)) {
                exact++;
            } else if (LINK_ATTRIBUTE_RESIDUALS.contains(c.number())
                    && withoutLinkAttributes(got).equals(withoutLinkAttributes(expected))) {
                residual++;
            } else {
                failures.add("example " + c.number() + ": " + c.markdown().replace("\n", "\\n")
                        + " expected=" + expected.replace("\n", "\\n")
                        + " got=" + got.replace("\n", "\\n"));
            }
        }
        assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
        assertEquals(132, exact + residual);
    }

    @Test
    void tripleDelimitersNestStrongInsideEmphasis() {
        assertTrue(body("***foo***").contains("<em><strong>foo</strong></em>"), body("***foo***"));
        assertTrue(body("___foo___").contains("<em><strong>foo</strong></em>"), body("___foo___"));
        assertTrue(body("***foo** bar*").contains("<em><strong>foo</strong> bar</em>"), body("***foo** bar*"));
        assertTrue(body("***foo* bar**").contains("<strong><em>foo</em> bar</strong>"), body("***foo* bar**"));
    }

    @Test
    void ruleOfThreeBlocksOtherwiseMatchingRuns() {
        assertTrue(body("*foo**bar*").contains("<em>foo**bar</em>"), body("*foo**bar*"));
        assertTrue(body("*foo **bar***").contains("<em>foo <strong>bar</strong></em>"), body("*foo **bar***"));
    }

    @Test
    void underscoresDoNotEmphasiseIntraword() {
        assertTrue(body("foo_bar_").contains("foo_bar_"), body("foo_bar_"));
        assertTrue(body("5_6_78").contains("5_6_78"), body("5_6_78"));
        assertTrue(body("_foo_bar_baz_").contains("<em>foo_bar_baz</em>"), body("_foo_bar_baz_"));
        assertTrue(body("foo-_(bar)_").contains("foo-<em>(bar)</em>"), body("foo-_(bar)_"));
    }

    @Test
    void flankingRulesUseNeighbouringCharacters() {
        assertTrue(body("a*\"foo\"*").contains("a*&quot;foo&quot;*"), body("a*\"foo\"*"));
        assertTrue(body("*\u00a0a\u00a0*").contains("*\u00a0a\u00a0*"), body("*\u00a0a\u00a0*"));
        assertEquals("<p>foo<em>bar</em></p>", body("foo*bar*"));
    }
}
