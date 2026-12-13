package stirling.software.officeconvert.topdf.io;

import java.io.FilterReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.Reader;
import java.util.concurrent.ArrayBlockingQueue;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import javax.xml.stream.util.StreamReaderDelegate;

import org.apache.xmlbeans.XmlException;
import org.w3c.dom.Document;
import org.xml.sax.EntityResolver;
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

import stirling.software.officeconvert.memory.Admission;

public final class SecureXml {

    public static final int MAX_ELEMENT_DEPTH = 1000;

    private static final String ORACLE = "http://www.oracle.com/xml/jaxp/properties/";

    private static final String[][] LIMITS = {
        {ORACLE + "entityExpansionLimit", "64"},
        // DOCTYPE is refused, so these two only count built-in references such as &amp; in the part; 0 = no limit
        {ORACLE + "maxGeneralEntitySizeLimit", "0"},
        {ORACLE + "totalEntitySizeLimit", "0"},
        {ORACLE + "maxParameterEntitySizeLimit", "4096"},
        {ORACLE + "maxElementDepth", Integer.toString(MAX_ELEMENT_DEPTH)},
        {ORACLE + "elementAttributeLimit", "10000"},
    };

    private static final DocumentBuilderFactory DOM = domFactory(true);

    // The second pair allows a bare DOCTYPE (no internal subset) for formats whose files carry one, such as
    // FictionBook's SYSTEM identifier; the external DTD is still never read and entities stay refused
    private static final DocumentBuilderFactory DOM_DOCTYPE = domFactory(false);

    private static final XMLInputFactory STAX = staxFactory(false);

    private static final XMLInputFactory STAX_DOCTYPE = staxFactory(true);

    // Conversions use fresh threads; an exclusive, bounded pool avoids rebuilding parsers for each request.
    private static final ArrayBlockingQueue<DocumentBuilder> REUSED = new ArrayBlockingQueue<>(8);

    private static final ArrayBlockingQueue<DocumentBuilder> REUSED_DOCTYPE = new ArrayBlockingQueue<>(8);

    private static final EntityResolver NO_ENTITIES = (publicId, systemId) -> {
        throw new SAXException("External entities are not allowed: " + systemId);
    };

    private static final ErrorHandler STRICT = new ErrorHandler() {
        @Override
        public void warning(SAXParseException e) {}

        @Override
        public void error(SAXParseException e) throws SAXException {
            throw e;
        }

        @Override
        public void fatalError(SAXParseException e) throws SAXException {
            throw e;
        }
    };

    private static final String DISALLOW_DOCTYPE = "http://apache.org/xml/features/disallow-doctype-decl";

    private SecureXml() {}

    // Our StAX readers refuse a DOCTYPE with this type; parsers built on the JDK's feature name the feature instead
    static final class DoctypeRefused extends XMLStreamException {
        private static final long serialVersionUID = 1L;

        DoctypeRefused() {
            super("DOCTYPE and entities are not allowed in Office XML");
        }
    }

    // A refused DOCTYPE anywhere in the causes, told by the parser's own exception, never by what a message says
    public static boolean refusedDoctype(Throwable e) {
        int depth = 0;
        for (Throwable t = e; t != null && depth++ < 16; t = t.getCause()) {
            if (t instanceof DoctypeRefused) {
                return true;
            }
            boolean parser = t instanceof SAXException || t instanceof XMLStreamException || t instanceof XmlException;
            if (parser && t.getMessage() != null && t.getMessage().contains(DISALLOW_DOCTYPE)) {
                return true;
            }
        }
        return false;
    }

    static String[][] limits() {
        String[][] copy = new String[LIMITS.length][];
        for (int i = 0; i < LIMITS.length; i++) {
            copy[i] = LIMITS[i].clone();
        }
        return copy;
    }

    public static DocumentBuilder documentBuilder() {
        return documentBuilder(DOM);
    }

    private static DocumentBuilder documentBuilder(DocumentBuilderFactory factory) {
        DocumentBuilder builder;
        try {
            synchronized (factory) {
                builder = factory.newDocumentBuilder();
            }
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException("The XML parser cannot be made safe", e);
        }
        builder.setEntityResolver(NO_ENTITIES);
        builder.setErrorHandler(STRICT);
        return builder;
    }

    // A DOM costs hundreds of bytes per element, so every whole parse counts them against the memory budget
    public static Document parse(InputStream in) throws IOException {
        if (in instanceof XmlElements) {
            return parse(new InputSource(in));
        }
        String part = OfficeZip.partName(in);
        return parse(in, part == null ? "XML" : part);
    }

    /** A DOM of {@code in}, failing with {@link OfficeZip.DamagedPart} naming {@code part} past the element budget. */
    public static Document parse(InputStream in, String part) throws IOException {
        return parse(new InputSource(XmlElements.dom(in, part)));
    }

    public static Document parse(InputStream in, String part, long maxElements) throws IOException {
        return parse(new InputSource(XmlElements.dom(in, part, maxElements)));
    }

    public static Document parse(Reader in) throws IOException {
        return parse(new InputSource(new CountedReader(in, XmlElements.domElements())));
    }

    // As {@link #parse(InputStream)} but a DOCTYPE without an internal subset is allowed (the external DTD is never
    // read); deciding whether any subset present is acceptable is the caller's, after the parse
    public static Document parseAllowingDoctype(InputStream in) throws IOException {
        String part = in instanceof XmlElements ? null : OfficeZip.partName(in);
        InputStream counted = in instanceof XmlElements ? in : XmlElements.dom(in, part == null ? "XML" : part);
        return parse(new InputSource(counted), REUSED_DOCTYPE, DOM_DOCTYPE);
    }

    public static Document parseAllowingDoctype(Reader in) throws IOException {
        return parse(new InputSource(new CountedReader(in, XmlElements.domElements())), REUSED_DOCTYPE, DOM_DOCTYPE);
    }

    // The character twin of XmlElements for text already decoded: '<' not followed by '/', '?' or '!' opens one
    private static final class CountedReader extends FilterReader {

        private final long max;

        private long count;

        private boolean open;

        CountedReader(Reader in, long max) {
            super(in);
            this.max = max;
        }

        @Override
        public int read() throws IOException {
            int c = super.read();
            if (c >= 0) {
                see((char) c);
            }
            return c;
        }

        @Override
        public int read(char[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            for (int i = off; i < off + n; i++) {
                see(b[i]);
            }
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            long skipped = 0;
            while (skipped < n && read() >= 0) {
                skipped++;
            }
            return skipped;
        }

        private void see(char c) throws IOException {
            if (open) {
                open = false;
                if (c != '/' && c != '?' && c != '!') {
                    if (++count > max) {
                        String m = XmlElements.tooMany("XML", max);
                        throw new OfficeZip.DamagedPart("XML", m, new OfficeZip.Oversized(m));
                    }
                    if ((count & 0xFFF) == 0) {
                        Admission.checkpoint();
                    }
                }
            }
            open = c == '<';
        }
    }

    private static Document parse(InputSource source) throws IOException {
        return parse(source, REUSED, DOM);
    }

    private static Document parse(InputSource source, ArrayBlockingQueue<DocumentBuilder> pool,
            DocumentBuilderFactory factory) throws IOException {
        DocumentBuilder builder = pool.poll();
        if (builder == null) {
            builder = documentBuilder(factory);
        }
        boolean clean = false;
        try {
            Document doc = builder.parse(source);
            clean = true;
            return doc;
        } catch (SAXException e) {
            throw new IOException("Malformed XML: " + e.getMessage(), e);
        } catch (IllegalArgumentException e) {
            throw new IOException("Malformed XML", e);
        } finally {
            if (clean) {
                builder.reset();
                builder.setEntityResolver(NO_ENTITIES);
                builder.setErrorHandler(STRICT);
                pool.offer(builder);
            }
        }
    }

    public static XMLStreamReader reader(InputStream in) throws IOException {
        String part = OfficeZip.partName(in);
        XMLStreamReader raw;
        try {
            synchronized (STAX) {
                raw = STAX.createXMLStreamReader(in);
            }
        } catch (XMLStreamException e) {
            throw new IOException("Malformed XML: " + e.getMessage(), damaged(part, e));
        }
        return checked(raw, part);
    }

    public static XMLStreamReader reader(Reader in) throws IOException {
        XMLStreamReader raw;
        try {
            synchronized (STAX) {
                raw = STAX.createXMLStreamReader(in);
            }
        } catch (XMLStreamException e) {
            throw new IOException("Malformed XML: " + e.getMessage(), e);
        }
        return checked(raw, null);
    }

    // As {@link #reader(InputStream)} but a DTD event whose declaration holds no internal subset is passed over;
    // any entity declaration or reference is still refused
    public static XMLStreamReader readerAllowingDoctype(InputStream in) throws IOException {
        String part = OfficeZip.partName(in);
        XMLStreamReader raw;
        try {
            synchronized (STAX_DOCTYPE) {
                raw = STAX_DOCTYPE.createXMLStreamReader(in);
            }
        } catch (XMLStreamException e) {
            throw new IOException("Malformed XML: " + e.getMessage(), damaged(part, e));
        }
        return checked(raw, part, true);
    }

    public static XMLStreamReader readerAllowingDoctype(Reader in) throws IOException {
        XMLStreamReader raw;
        try {
            synchronized (STAX_DOCTYPE) {
                raw = STAX_DOCTYPE.createXMLStreamReader(in);
            }
        } catch (XMLStreamException e) {
            throw new IOException("Malformed XML: " + e.getMessage(), e);
        }
        return checked(raw, null, true);
    }

    private static XMLStreamReader checked(XMLStreamReader raw, String part) throws IOException {
        return checked(raw, part, false);
    }

    private static XMLStreamReader checked(XMLStreamReader raw, String part, boolean tolerateDoctype)
            throws IOException {
        NoDoctype reader = new NoDoctype(raw, part, tolerateDoctype);
        try {
            reader.refuse(raw.getEventType());
        } catch (XMLStreamException e) {
            throw new IOException("Malformed XML: " + e.getMessage(), e);
        }
        return reader;
    }

    // A part of the package that is not well-formed says which part it is, so the conversion can go on without it
    private static XMLStreamException damaged(String part, XMLStreamException e) {
        if (part == null) {
            return e;
        }
        int depth = 0;
        for (Throwable t = e.getCause(); t != null && depth++ < 16; t = t.getCause()) {
            if (t instanceof InterruptedIOException || t instanceof OfficeZip.DamagedPart) {
                return e;
            }
        }
        String m = e.getMessage() == null ? "" : e.getMessage();
        if (refusedDoctype(e)) {
            return e;
        }
        String why = m.replaceFirst("^ParseError at \\[row,col\\]:\\[\\d+,\\d+\\]\\s*Message: ", "");
        return new XMLStreamException(m, new OfficeZip.DamagedPart(part, "The document is damaged: " + part
                + " is not well-formed XML (" + why + ")", e));
    }

    private static final class NoDoctype extends StreamReaderDelegate {

        private final String part;

        private final boolean tolerateDoctype;

        NoDoctype(XMLStreamReader reader, String part) {
            this(reader, part, false);
        }

        NoDoctype(XMLStreamReader reader, String part, boolean tolerateDoctype) {
            super(reader);
            this.part = part;
            this.tolerateDoctype = tolerateDoctype;
        }

        void refuse(int event) throws XMLStreamException {
            if (event == XMLStreamConstants.DTD) {
                // a '[' can only open the internal subset here (a quoted literal holding one merely refuses too)
                if (!tolerateDoctype || getText().contains("[")) {
                    throw new DoctypeRefused();
                }
                return;
            }
            if (event == XMLStreamConstants.ENTITY_REFERENCE
                    || event == XMLStreamConstants.ENTITY_DECLARATION) {
                throw new DoctypeRefused();
            }
        }

        @Override
        public int next() throws XMLStreamException {
            int event;
            try {
                event = super.next();
            } catch (XMLStreamException e) {
                throw damaged(part, e);
            }
            refuse(event);
            return event;
        }

        @Override
        public int nextTag() throws XMLStreamException {
            int event;
            do {
                event = next();
            } while (event == XMLStreamConstants.SPACE || event == XMLStreamConstants.COMMENT
                    || event == XMLStreamConstants.PROCESSING_INSTRUCTION
                    || (event == XMLStreamConstants.CHARACTERS && isWhiteSpace()));
            if (event != XMLStreamConstants.START_ELEMENT && event != XMLStreamConstants.END_ELEMENT) {
                throw new XMLStreamException("Expected a start or end tag", getLocation());
            }
            return event;
        }

        @Override
        public String getElementText() throws XMLStreamException {
            if (getEventType() != XMLStreamConstants.START_ELEMENT) {
                throw new XMLStreamException("Not at a start tag", getLocation());
            }
            StringBuilder text = new StringBuilder();
            int event = next();
            while (event != XMLStreamConstants.END_ELEMENT) {
                if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA
                        || event == XMLStreamConstants.SPACE) {
                    text.append(getText());
                } else if (event == XMLStreamConstants.START_ELEMENT) {
                    throw new XMLStreamException("Element text holds a child element", getLocation());
                } else if (event == XMLStreamConstants.END_DOCUMENT) {
                    throw new XMLStreamException("Unexpected end of the document", getLocation());
                }
                event = next();
            }
            return text.toString();
        }
    }

    private static DocumentBuilderFactory domFactory(boolean disallowDoctype) {
        DocumentBuilderFactory f = DocumentBuilderFactory.newDefaultInstance();
        f.setNamespaceAware(true);
        f.setValidating(false);
        f.setXIncludeAware(false);
        f.setExpandEntityReferences(false);
        f.setCoalescing(false);
        try {
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature(DISALLOW_DOCTYPE, disallowDoctype);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException("The XML parser cannot be made safe", e);
        }
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        for (String[] limit : LIMITS) {
            f.setAttribute(limit[0], limit[1]);
        }
        return f;
    }

    private static XMLInputFactory staxFactory(boolean supportDoctype) {
        XMLInputFactory f = XMLInputFactory.newDefaultFactory();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, supportDoctype);
        f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        f.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        f.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
        f.setProperty(XMLInputFactory.IS_COALESCING, true);
        f.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        f.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        f.setXMLResolver((publicId, systemId, base, namespace) -> {
            throw new XMLStreamException("External entities are not allowed: " + systemId);
        });
        for (String[] limit : LIMITS) {
            f.setProperty(limit[0], limit[1]);
        }
        return f;
    }
}
