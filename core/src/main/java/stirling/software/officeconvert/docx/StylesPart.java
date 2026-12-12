package stirling.software.officeconvert.docx;

import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Scripts;
import stirling.software.officeconvert.model.StyleSheet;

final class StylesPart {

    private StylesPart() {}

    static String xml(StyleSheet sheet) {
        return xml(sheet, false);
    }

    static String xml(StyleSheet sheet, boolean exactSizes) {
        RunStyle normal = sheet.normal;
        StringBuilder sb = new StringBuilder(4096);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
                .append("<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">")
                .append("<w:docDefaults><w:rPrDefault><w:rPr>");
        Scripts.Fonts slots = Scripts.defaults(normal.font(), sheet.scripts);
        String latin = Xml.esc(normal.font());
        sb.append("<w:rFonts w:ascii=\"").append(latin).append("\" w:hAnsi=\"").append(latin).append("\" w:eastAsia=\"")
                .append(Xml.esc(slots.eastAsian())).append("\" w:cs=\"").append(Xml.esc(slots.complex())).append("\"/>");
        String hp = Xml.size(normal.size(), exactSizes);
        sb.append(sheet.kerning ? "<w:kern w:val=\"1\"/>" : "");
        sb.append("<w:sz w:val=\"").append(hp).append("\"/><w:szCs w:val=\"").append(hp).append("\"/>")
                .append("<w:lang w:val=\"").append(Xml.esc(latinLanguage(sheet))).append("\" w:eastAsia=\"")
                .append(eastAsianLanguage(sheet.scripts))
                .append("\" w:bidi=\"").append(complexLanguage(sheet.scripts)).append("\"/>")
                .append("</w:rPr></w:rPrDefault><w:pPrDefault><w:pPr>")
                .append(sheet.widowControl ? "<w:widowControl/>" : "<w:widowControl w:val=\"0\"/>")
                .append(sheet.autoSpace ? "" : "<w:autoSpaceDE w:val=\"0\"/><w:autoSpaceDN w:val=\"0\"/>")
                .append("<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault>")
                .append("</w:docDefaults>");
        sb.append("<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/><w:qFormat/>");
        if (normal.bold() || normal.italic() || normal.rgb() != 0) {
            sb.append("<w:rPr>");
            if (normal.bold()) {
                sb.append("<w:b/><w:bCs/>");
            }
            if (normal.italic()) {
                sb.append("<w:i/><w:iCs/>");
            }
            if (normal.rgb() != 0) {
                sb.append("<w:color w:val=\"").append(Xml.hex(normal.rgb())).append("\"/>");
            }
            sb.append("</w:rPr>");
        }
        sb.append("</w:style>");
        sb.append("<w:style w:type=\"character\" w:default=\"1\" w:styleId=\"DefaultParagraphFont\">")
                .append("<w:name w:val=\"Default Paragraph Font\"/><w:uiPriority w:val=\"1\"/><w:semiHidden/><w:unhideWhenUsed/></w:style>");
        sb.append("<w:style w:type=\"table\" w:default=\"1\" w:styleId=\"TableNormal\"><w:name w:val=\"Normal Table\"/>")
                .append("<w:uiPriority w:val=\"99\"/><w:semiHidden/><w:unhideWhenUsed/><w:tblPr><w:tblInd w:w=\"0\" w:type=\"dxa\"/>")
                .append("<w:tblCellMar><w:top w:w=\"0\" w:type=\"dxa\"/><w:left w:w=\"108\" w:type=\"dxa\"/>")
                .append("<w:bottom w:w=\"0\" w:type=\"dxa\"/><w:right w:w=\"108\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr></w:style>");
        sb.append("<w:style w:type=\"numbering\" w:default=\"1\" w:styleId=\"NoList\"><w:name w:val=\"No List\"/>")
                .append("<w:uiPriority w:val=\"99\"/><w:semiHidden/><w:unhideWhenUsed/></w:style>");
        for (StyleSheet.Style s : sheet.all()) {
            if (s.id().equals("Normal")) {
                continue;
            }
            sb.append("<w:style w:type=\"paragraph\" w:styleId=\"").append(s.id()).append("\"><w:name w:val=\"")
                    .append(Xml.esc(s.name())).append("\"/><w:basedOn w:val=\"Normal\"/>");
            if (s.outlineLevel() >= 0 || s.id().equals("Title")) {
                sb.append("<w:next w:val=\"Normal\"/>");
            }
            if (s.outlineLevel() >= 0) {
                sb.append("<w:uiPriority w:val=\"9\"/>");
            }
            sb.append("<w:qFormat/><w:pPr>");
            if (s.keepNext()) {
                sb.append("<w:keepNext/><w:keepLines/>");
            }
            if (s.id().equals("ListParagraph")) {
                sb.append("<w:ind w:left=\"720\"/>");
            }
            if (s.outlineLevel() >= 0) {
                sb.append("<w:outlineLvl w:val=\"").append(s.outlineLevel()).append("\"/>");
            }
            sb.append("</w:pPr>");
            RunStyle r = s.run();
            if (r != null && r != normal) {
                sb.append("<w:rPr>");
                if (!r.font().equals(normal.font())) {
                    fonts(sb, r.font());
                }
                if (r.bold()) {
                    sb.append("<w:b/><w:bCs/>");
                }
                if (r.italic()) {
                    sb.append("<w:i/><w:iCs/>");
                }
                if (r.smallCaps()) {
                    sb.append("<w:smallCaps/>");
                }
                if (r.rgb() != 0) {
                    sb.append("<w:color w:val=\"").append(Xml.hex(r.rgb())).append("\"/>");
                }
                String size = Xml.size(r.size(), exactSizes);
                sb.append("<w:sz w:val=\"").append(size).append("\"/><w:szCs w:val=\"").append(size).append("\"/>");
                sb.append("</w:rPr>");
            }
            sb.append("</w:style>");
        }
        sb.append("</w:styles>");
        return sb.toString();
    }

    /** The document default language: the normal style's own lang when the source named
     * one (an HTML document's {@code lang} reaches it through the body look), else the
     * script profile's. Runs without their own lang inherit this in the drawer. */
    static String latinLanguage(StyleSheet sheet) {
        String own = langTag(sheet.normal.lang());
        return own != null ? own : latinLanguage(sheet.scripts);
    }

    /** A language tag in canonical case ({@code en-GB}, {@code fr}), or null when blank
     * or not a plain alphanumeric-and-hyphen tag of at most 35 characters. */
    static String langTag(String tag) {
        if (tag == null) {
            return null;
        }
        String t = tag.strip().replace('_', '-');
        if (t.isEmpty() || t.length() > 35) {
            return null;
        }
        String[] parts = t.split("-", -1);
        StringBuilder out = new StringBuilder(t.length());
        for (int part = 0; part < parts.length; part++) {
            String sub = parts[part];
            if (sub.isEmpty() || !sub.chars().allMatch(Character::isLetterOrDigit)) {
                return null;
            }
            if (part > 0) {
                out.append('-');
            }
            if (part == 0) {
                out.append(sub.toLowerCase(java.util.Locale.ROOT));
            } else if (sub.length() == 2 && sub.chars().allMatch(Character::isLetter)) {
                out.append(sub.toUpperCase(java.util.Locale.ROOT));
            } else if (sub.length() == 4 && sub.chars().allMatch(Character::isLetter)) {
                out.append(sub.substring(0, 1).toUpperCase(java.util.Locale.ROOT))
                        .append(sub.substring(1).toLowerCase(java.util.Locale.ROOT));
            } else {
                out.append(sub.toLowerCase(java.util.Locale.ROOT));
            }
        }
        return out.toString();
    }

    static String latinLanguage(Scripts.Profile profile) {
        String lang = profile == null ? null : profile.latin();
        return lang != null ? lang : "en-US";
    }

    static String eastAsianLanguage(Scripts.Profile profile) {
        String lang = profile == null ? null : profile.eastAsian();
        return lang != null ? lang : "en-US";
    }

    static String complexLanguage(Scripts.Profile profile) {
        String lang = profile == null ? null : profile.complex();
        return lang != null ? lang : "ar-SA";
    }

    private static void fonts(StringBuilder sb, String font) {
        String f = Xml.esc(font);
        sb.append("<w:rFonts w:ascii=\"").append(f).append("\" w:hAnsi=\"").append(f).append("\" w:eastAsia=\"")
                .append(f).append("\" w:cs=\"").append(f).append("\"/>");
    }
}
