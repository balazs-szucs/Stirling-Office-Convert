package stirling.software.officeconvert.signatures;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A minimal, bounded DER reader for the parts of a CMS SignedData blob this
 * package inspects. It is deliberately not a general ASN.1 parser: only
 * definite lengths are accepted, lengths are capped at four octets, and every
 * node is checked against the end of its enclosing value.
 */
final class Der {

    private Der() {}

    static final class Node {

        final int tagClass;
        final boolean constructed;
        final int tag;
        final int start;
        final int headerLength;
        final int length;

        Node(int tagClass, boolean constructed, int tag, int start, int headerLength, int length) {
            this.tagClass = tagClass;
            this.constructed = constructed;
            this.tag = tag;
            this.start = start;
            this.headerLength = headerLength;
            this.length = length;
        }

        int contentStart() {
            return start + headerLength;
        }

        int end() {
            return contentStart() + length;
        }

        boolean is(int wantedClass, boolean wantedConstructed, int wantedTag) {
            return tagClass == wantedClass && constructed == wantedConstructed && tag == wantedTag;
        }
    }

    private static Node node(int tagClass, boolean constructed, int tag, int start, int header, int length) {
        return new Node(tagClass, constructed, tag, start, header, length);
    }

    static Node read(byte[] bytes, int offset, int limit) throws IOException {
        if (offset < 0 || offset >= limit || limit > bytes.length) {
            throw new IOException("DER value ends before it starts");
        }
        int at = offset;
        int first = bytes[at++] & 0xff;
        int tagClass = first >>> 6;
        boolean constructed = (first & 0x20) != 0;
        int tag = first & 0x1f;
        if (tag == 0x1f) {
            tag = 0;
            int extra = 0;
            while (true) {
                if (at >= limit || extra++ > 4) {
                    throw new IOException("DER tag is truncated");
                }
                int b = bytes[at++] & 0xff;
                tag = (tag << 7) | (b & 0x7f);
                if ((b & 0x80) == 0) {
                    break;
                }
            }
        }
        if (at >= limit) {
            throw new IOException("DER length is truncated");
        }
        int lengthByte = bytes[at++] & 0xff;
        long length;
        if ((lengthByte & 0x80) == 0) {
            length = lengthByte;
        } else {
            int octets = lengthByte & 0x7f;
            if (octets == 0 || octets > 4 || at + octets > limit) {
                throw new IOException("DER length is truncated or indefinite");
            }
            length = 0;
            for (int i = 0; i < octets; i++) {
                length = (length << 8) | (bytes[at++] & 0xffL);
            }
        }
        if (length > limit - at) {
            throw new IOException("DER value runs past the end of its enclosing value");
        }
        return node(tagClass, constructed, tag, offset, at - offset, (int) length);
    }

    /** The TLVs that fill {@code from..to}, in order. */
    static List<Node> values(byte[] bytes, int from, int to) throws IOException {
        List<Node> out = new ArrayList<>();
        int at = from;
        while (at < to) {
            Node node = read(bytes, at, to);
            out.add(node);
            at = node.end();
            if (out.size() > 4096) {
                throw new IOException("DER value has too many elements");
            }
        }
        if (at != to) {
            throw new IOException("DER value does not end on a value boundary");
        }
        return out;
    }

    static List<Node> children(byte[] bytes, Node parent) throws IOException {
        return values(bytes, parent.contentStart(), parent.end());
    }

    static byte[] content(byte[] bytes, Node node) {
        return Arrays.copyOfRange(bytes, node.contentStart(), node.end());
    }

    static byte[] raw(byte[] bytes, Node node) {
        return Arrays.copyOfRange(bytes, node.start, node.end());
    }

    static String oid(byte[] bytes, Node node) throws IOException {
        byte[] content = content(bytes, node);
        if (content.length == 0) {
            throw new IOException("DER OBJECT IDENTIFIER is empty");
        }
        StringBuilder out = new StringBuilder();
        int first = content[0] & 0xff;
        out.append(Math.min(first / 40, 2)).append('.');
        out.append(first < 80 ? first % 40 : first - 80);
        long value = 0;
        boolean open = false;
        for (int i = 1; i < content.length; i++) {
            int b = content[i] & 0xff;
            value = (value << 7) | (b & 0x7f);
            open = true;
            if ((b & 0x80) == 0) {
                out.append('.').append(value);
                value = 0;
                open = false;
            }
        }
        if (open) {
            throw new IOException("DER OBJECT IDENTIFIER is truncated");
        }
        return out.toString();
    }
}
