package stirling.software.officeconvert.topdf.pdf;

import java.io.IOException;
import java.io.InterruptedIOException;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import stirling.software.officeconvert.topdf.io.OfficeZip;
import stirling.software.officeconvert.topdf.io.Relationship;

public record DocumentInfo(String title, String author, String subject, String keywords, String language,
        String identifier) {

    public DocumentInfo(String title, String author, String subject, String keywords, String language) {
        this(title, author, subject, keywords, language, null);
    }

    public static final DocumentInfo EMPTY = new DocumentInfo(null, null, null, null, null, null);

    public static final int MAX_LENGTH = 2000;

    public DocumentInfo {
        title = clean(title);
        author = clean(author);
        subject = clean(subject);
        keywords = clean(keywords);
        language = clean(language);
        identifier = clean(identifier);
    }

    public DocumentInfo title(String value) {
        return new DocumentInfo(value, author, subject, keywords, language, identifier);
    }

    public DocumentInfo author(String value) {
        return new DocumentInfo(title, value, subject, keywords, language, identifier);
    }

    public DocumentInfo subject(String value) {
        return new DocumentInfo(title, author, value, keywords, language, identifier);
    }

    public DocumentInfo keywords(String value) {
        return new DocumentInfo(title, author, subject, value, language, identifier);
    }

    public DocumentInfo language(String value) {
        return new DocumentInfo(title, author, subject, keywords, value, identifier);
    }

    public DocumentInfo identifier(String value) {
        return new DocumentInfo(title, author, subject, keywords, language, value);
    }

    public static DocumentInfo read(OfficeZip zip) throws IOException {
        DocumentInfo info = EMPTY;
        Relationship core = zip.packageRelationships().first("core-properties");
        if (core != null && core.part() != null && zip.exists(core.part())) {
            Element root;
            try {
                root = zip.xml(core.part()).getDocumentElement();
            } catch (InterruptedIOException e) {
                throw e;
            } catch (IOException e) {
                root = null;
            }
            for (Node n = root == null ? null : root.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (!(n instanceof Element el) || el.getLocalName() == null) {
                    continue;
                }
                String text = el.getTextContent();
                info = switch (el.getLocalName()) {
                    case "title" -> info.title(text);
                    case "creator" -> info.author(text);
                    case "subject" -> info.subject(text);
                    case "keywords" -> info.keywords(text);
                    case "language" -> info.language(text);
                    case "identifier" -> info.identifier(text);
                    default -> info;
                };
            }
        }
        if (info.language() == null) {
            String lang = defaultLanguage(zip);
            if (lang != null) {
                info = info.language(lang);
            }
        }
        return info;
    }

    // A Word package's document-default language (styles docDefaults w:lang), for packages whose
    // core properties carry no dc:language; absent everywhere else, so other formats are untouched
    private static String defaultLanguage(OfficeZip zip) throws IOException {
        try {
            if (!zip.exists("word/styles.xml")) {
                return null;
            }
            Element styles = zip.xml("word/styles.xml").getDocumentElement();
            for (Node n = styles == null ? null : styles.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n instanceof Element defaults && "docDefaults".equals(defaults.getLocalName())) {
                    String lang = langOf(defaults);
                    if (lang != null) {
                        return lang;
                    }
                }
            }
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            return null;
        }
        return null;
    }

    private static String langOf(Element defaults) {
        for (Node n = defaults.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element rPrDefault && "rPrDefault".equals(rPrDefault.getLocalName())) {
                for (Node m = rPrDefault.getFirstChild(); m != null; m = m.getNextSibling()) {
                    if (m instanceof Element rPr && "rPr".equals(rPr.getLocalName())) {
                        for (Node k = rPr.getFirstChild(); k != null; k = k.getNextSibling()) {
                            if (k instanceof Element el && "lang".equals(el.getLocalName())) {
                                String v = el.getAttribute("w:val");
                                if (v.isEmpty()) {
                                    v = el.getAttribute("val");
                                }
                                return v.isBlank() ? null : v.strip();
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    public static String clean(String value) {
        if (value == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder(Math.min(value.length(), MAX_LENGTH));
        for (int i = 0; i < value.length() && sb.length() < MAX_LENGTH; ) {
            int cp = value.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isISOControl(cp)) {
                if (sb.length() > 0 && sb.charAt(sb.length() - 1) != ' ') {
                    sb.append(' ');
                }
            } else if (!(cp >= 0x202A && cp <= 0x202E || cp >= 0x2066 && cp <= 0x2069 || cp == 0x200E || cp == 0x200F
                    || cp == 0x061C || cp == 0xFEFF)) {
                sb.appendCodePoint(cp);
            }
        }
        String s = sb.toString().strip();
        return s.isEmpty() ? null : s;
    }
}
