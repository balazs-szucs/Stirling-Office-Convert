package stirling.software.officeconvert.optimize;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNull;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;

final class Syntax {

    interface References {
        void reference(COSObject ref, Syntax syntax) throws IOException;
    }

    interface Strings {
        void string(byte[] raw, Syntax syntax);
    }

    private static final Map<COSName, byte[]> NAMES = new java.util.concurrent.ConcurrentHashMap<>();

    // Names are document-controlled; caching only short ones bounds the cache at a few MB.
    static final int MAX_CACHED_NAME_BYTES = 64;

    static final int MAX_CACHED_NAMES = 65_536;

    private final References references;

    private Strings strings;

    private Bytes out;

    private boolean regularEnd;

    private final java.util.Set<COSName> skip;

    Syntax(References references) {
        this(references, java.util.Set.of());
    }

    Syntax(References references, java.util.Set<COSName> skipAtTop) {
        this.references = references;
        this.skip = skipAtTop;
    }

    Syntax into(Bytes target) {
        out = target;
        regularEnd = target.size() > 0 && Lexical.regular(target.at(target.size() - 1) & 0xFF);
        return this;
    }

    Bytes out() {
        return out;
    }

    Syntax strings(Strings hook) {
        strings = hook;
        return this;
    }

    void hole() {
        regularEnd = false;
    }

    // Dictionary entries are written in key order, and the abbreviated names used in image
    // dictionaries (and their Flate/LZW decode parameters) in their long forms. Two dictionaries
    // that differ only in entry order or in those abbreviations therefore record identically,
    // which is what lets duplicate image XObjects share one stored object. /F, /L and /DL are
    // deliberately not mapped: they are inline-image abbreviations, not synonyms for Filter,
    // Length or DecodeLength in an image XObject dictionary, so mapping them would merge
    // dictionaries whose entries do not mean the same thing.
    private enum Mode {
        PLAIN, IMAGE, PARMS
    }

    private record Item(COSName key, COSBase value) {}

    private static final COSName DEVICE_GRAY = COSName.getPDFName("DeviceGray");

    private static final COSName DEVICE_RGB = COSName.getPDFName("DeviceRGB");

    private static final COSName DEVICE_CMYK = COSName.getPDFName("DeviceCMYK");

    private static final COSName INDEXED = COSName.getPDFName("Indexed");

    void top(COSBase b, Map<COSName, COSBase> replace) throws IOException {
        if (b instanceof COSDictionary d) {
            boolean image = b instanceof COSStream
                    && COSName.IMAGE.equals(d.getCOSName(COSName.SUBTYPE));
            dictionary(d, replace, skip, image ? Mode.IMAGE : Mode.PLAIN);
        } else {
            value(b);
        }
    }

    void value(COSBase v) throws IOException {
        if (v instanceof COSObject o) {
            if (o.getKey() != null) {
                references.reference(o, this);
            } else {
                value(o.getObject());
            }
        } else if (v instanceof COSDictionary d) {
            dictionary(d, null);
        } else if (v instanceof COSArray a) {
            array(a);
        } else if (v instanceof COSName n) {
            name(n);
        } else if (v instanceof COSInteger i) {
            word(Long.toString(i.longValue()));
        } else if (v instanceof COSFloat f) {
            word(number(f));
        } else if (v instanceof COSString s) {
            if (strings != null) {
                strings.string(s.getBytes(), this);
            } else {
                Lexical.string(s.getBytes(), out);
            }
            regularEnd = false;
        } else if (v instanceof COSBoolean b) {
            word(b.getValue() ? "true" : "false");
        } else {
            word("null");
        }
    }

    void dictionary(COSDictionary d, Map<COSName, COSBase> replace) throws IOException {
        dictionary(d, replace, java.util.Set.of(), Mode.PLAIN);
    }

    private void dictionary(COSDictionary d, Map<COSName, COSBase> replace, java.util.Set<COSName> without,
            Mode mode) throws IOException {
        if (mode != Mode.PLAIN && collides(d, mode)) {
            mode = Mode.PLAIN;
        }
        Map<COSName, COSBase> replaced = new LinkedHashMap<>();
        if (replace != null) {
            for (Map.Entry<COSName, COSBase> e : replace.entrySet()) {
                replaced.put(mapped(mode, e.getKey()), e.getValue());
            }
        }
        List<Item> items = new ArrayList<>(d.size() + replaced.size());
        Set<COSName> seen = new HashSet<>();
        for (Map.Entry<COSName, COSBase> e : d.entrySet()) {
            COSName key = mapped(mode, e.getKey());
            seen.add(key);
            if (without.contains(e.getKey())) {
                continue;
            }
            COSBase v = replaced.containsKey(key) ? replaced.get(key) : e.getValue();
            if (absent(v) || mode == Mode.IMAGE && defaultFalse(key, v)) {
                continue;
            }
            items.add(new Item(key, v));
        }
        for (Map.Entry<COSName, COSBase> e : replaced.entrySet()) {
            if (!seen.contains(e.getKey()) && !absent(e.getValue())
                    && !(mode == Mode.IMAGE && defaultFalse(e.getKey(), e.getValue()))) {
                items.add(new Item(e.getKey(), e.getValue()));
            }
        }
        items.sort(java.util.Comparator.comparing(i -> i.key().getName()));
        boolean parms = mode == Mode.IMAGE && flateOrLzw(items);
        open("<<");
        for (Item item : items) {
            name(item.key());
            emit(item.key(), item.value(), mode, parms);
        }
        close(">>");
    }

    private static boolean collides(COSDictionary d, Mode mode) {
        Set<COSName> keys = new HashSet<>();
        for (COSName key : d.keySet()) {
            if (!keys.add(mapped(mode, key))) {
                return true;
            }
        }
        return false;
    }

    private static boolean defaultFalse(COSName key, COSBase v) {
        return (COSName.INTERPOLATE.equals(key) || COSName.IMAGE_MASK.equals(key))
                && v instanceof COSBoolean b && !b.getValue();
    }

    private static boolean flateOrLzw(List<Item> items) {
        for (Item item : items) {
            if (!COSName.FILTER.equals(item.key())) {
                continue;
            }
            COSBase v = item.value() instanceof COSObject o ? o.getObject() : item.value();
            if (v instanceof COSName n) {
                COSName f = filterName(n);
                return COSName.FLATE_DECODE.equals(f) || COSName.LZW_DECODE.equals(f);
            }
            if (v instanceof COSArray a) {
                for (int i = 0; i < a.size(); i++) {
                    COSBase el = a.get(i) instanceof COSObject o ? o.getObject() : a.get(i);
                    if (el instanceof COSName n) {
                        COSName f = filterName(n);
                        if (COSName.FLATE_DECODE.equals(f) || COSName.LZW_DECODE.equals(f)) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }
        return false;
    }

    private void emit(COSName key, COSBase v, Mode mode, boolean parms) throws IOException {
        if (mode == Mode.IMAGE && COSName.FILTER.equals(key)) {
            names(v, true);
        } else if (mode == Mode.IMAGE && COSName.COLORSPACE.equals(key)) {
            names(v, false);
        } else if (mode == Mode.IMAGE && parms && COSName.DECODE_PARMS.equals(key)) {
            parms(v);
        } else {
            value(v);
        }
    }

    private void names(COSBase v, boolean filters) throws IOException {
        if (v instanceof COSName n) {
            name(filters ? filterName(n) : colorSpaceName(n));
        } else if (v instanceof COSArray a) {
            open("[");
            for (int i = 0; i < a.size(); i++) {
                COSBase el = a.get(i);
                if (el instanceof COSName n && (filters || i == 0)) {
                    name(filters ? filterName(n) : colorSpaceName(n));
                } else {
                    value(el);
                }
            }
            close("]");
        } else {
            value(v);
        }
    }

    private void parms(COSBase v) throws IOException {
        if (v instanceof COSDictionary d) {
            dictionary(d, null, java.util.Set.of(), Mode.PARMS);
        } else if (v instanceof COSArray a) {
            open("[");
            for (int i = 0; i < a.size(); i++) {
                if (a.get(i) instanceof COSDictionary d) {
                    dictionary(d, null, java.util.Set.of(), Mode.PARMS);
                } else {
                    value(a.get(i));
                }
            }
            close("]");
        } else {
            value(v);
        }
    }

    private static COSName mapped(Mode mode, COSName key) {
        return switch (mode) {
            case IMAGE -> switch (key.getName()) {
                case "W" -> COSName.WIDTH;
                case "H" -> COSName.HEIGHT;
                case "CS" -> COSName.COLORSPACE;
                case "BPC" -> COSName.BITS_PER_COMPONENT;
                case "DP" -> COSName.DECODE_PARMS;
                case "IM" -> COSName.IMAGE_MASK;
                case "I" -> COSName.INTERPOLATE;
                default -> key;
            };
            case PARMS -> switch (key.getName()) {
                case "P" -> COSName.PREDICTOR;
                case "C" -> COSName.COLUMNS;
                case "G" -> COSName.COLORS;
                case "BPC" -> COSName.BITS_PER_COMPONENT;
                case "EP" -> COSName.EARLY_CHANGE;
                default -> key;
            };
            case PLAIN -> key;
        };
    }

    private static COSName filterName(COSName n) {
        return switch (n.getName()) {
            case "Fl" -> COSName.FLATE_DECODE;
            case "LZW" -> COSName.LZW_DECODE;
            case "AHx" -> COSName.ASCII_HEX_DECODE;
            case "A85" -> COSName.ASCII85_DECODE;
            case "RL" -> COSName.RUN_LENGTH_DECODE;
            case "DCT" -> COSName.DCT_DECODE;
            case "CCF" -> COSName.CCITTFAX_DECODE;
            default -> n;
        };
    }

    private static COSName colorSpaceName(COSName n) {
        return switch (n.getName()) {
            case "G" -> DEVICE_GRAY;
            case "RGB" -> DEVICE_RGB;
            case "CMYK" -> DEVICE_CMYK;
            case "I" -> INDEXED;
            default -> n;
        };
    }

    void array(COSArray a) throws IOException {
        open("[");
        for (int i = 0; i < a.size(); i++) {
            value(a.get(i));
        }
        close("]");
    }

    void reference(int number) {
        word(Integer.toString(number));
        word("0");
        word("R");
    }

    void word(String w) {
        if (regularEnd) {
            out.write(' ');
        }
        out.ascii(w);
        regularEnd = true;
    }

    void open(String delimiter) {
        out.ascii(delimiter);
        regularEnd = false;
    }

    void close(String delimiter) {
        out.ascii(delimiter);
        regularEnd = false;
    }

    void name(COSName n) {
        byte[] b;
        b = NAMES.get(n);
        if (b == null) {
            Bytes tmp = new Bytes(n.getName().length() + 4);
            try {
                n.writePDF(tmp);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            b = tmp.toByteArray();
            if (b.length <= MAX_CACHED_NAME_BYTES && NAMES.size() < MAX_CACHED_NAMES) {
                NAMES.put(n, b);
            }
        }
        out.write(b);
        regularEnd = true;
    }

    static boolean cached(COSName n) {
        return NAMES.containsKey(n);
    }

    static boolean absent(COSBase v) {
        return v == null || v instanceof COSNull;
    }

    static String number(COSFloat f) {
        Bytes tmp = new Bytes(24);
        try {
            f.writePDF(tmp);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        String s = new String(tmp.toByteArray(), java.nio.charset.StandardCharsets.ISO_8859_1);
        String n = Lexical.number(s);
        if (n == null) {
            n = Lexical.number(Float.toString(f.floatValue()));
        }
        if (n == null) {
            return "0";
        }
        return n.indexOf('.') < 0 && n.replace("-", "").length() > 9 ? n + "." : n;
    }

}
