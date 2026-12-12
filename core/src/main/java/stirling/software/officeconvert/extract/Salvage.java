package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSDocument;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNull;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdfparser.PDFStreamParser;
import org.apache.pdfbox.pdfwriter.COSWriter;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.pdmodel.encryption.PDEncryption;
import org.apache.pdfbox.pdmodel.encryption.SecurityHandler;
import org.apache.pdfbox.pdmodel.encryption.StandardDecryptionMaterial;
import org.brotli.dec.BrotliInputStream;

public final class Salvage {

    public static final long MAX_BYTES = 256L << 20;

    static final int MAX_OBJECTS = 2_000_000;

    private static final Pattern PAGE = Pattern.compile("/Type\\s*/Page(?![A-Za-z0-9])");

    private static final Pattern CATALOG = Pattern.compile("/Type\\s*/Catalog(?![A-Za-z0-9])");

    private static final Pattern PAGES_REF = Pattern.compile("/Pages\\s+(\\d+)\\s+(\\d+)\\s+R");

    private static final Pattern OBJECT_STREAM = Pattern.compile("/Type\\s*/ObjStm(?![A-Za-z0-9])");

    private static final Pattern COUNT = Pattern.compile("/N\\s+(\\d+)");

    private static final Pattern FIRST = Pattern.compile("/First\\s+(\\d+)");

    private static final Pattern PREV = Pattern.compile("/Prev\\s+(\\d+)");

    private static final int MAX_UNPACKED = 64 << 20;

    public record Rebuilt(int pages, int unpacked) {}

    private Salvage() {}

    public static Rebuilt rebuild(Path in, Path out) throws IOException {
        return rebuild(in, out, false, "");
    }

    public static Rebuilt rebuild(Path in, Path out, String password) throws IOException {
        return rebuild(in, out, false, password);
    }

    public static Rebuilt rebuildEmpty(Path in, Path out, long rootOffset) throws IOException {
        if (rootOffset < 0 || Files.size(in) > MAX_BYTES) {
            return null;
        }
        try (var file = Files.newByteChannel(in)) {
            if (rootOffset >= file.size()) {
                return null;
            }
            file.position(rootOffset);
            var bytes = java.nio.ByteBuffer.allocate((int) Math.min(1 << 16, file.size() - rootOffset));
            while (bytes.hasRemaining() && file.read(bytes) >= 0) {
                PdfFiles.stopIfInterrupted();
            }
            if (!declaresPages(new String(bytes.array(), 0, bytes.position(), StandardCharsets.ISO_8859_1))) {
                return null;
            }
        }
        return rebuild(in, out, true, "");
    }

    public static boolean revisionChainBroken(Path in) throws IOException {
        PdfFiles.stopIfInterrupted();
        long size = Files.size(in);
        if (size == 0 || size > MAX_BYTES) {
            return false;
        }
        try (var channel = Files.newByteChannel(in)) {
            int tailStart = (int) Math.max(0, size - (1 << 16));
            String tail = window(channel, tailStart, (int) (size - tailStart));
            Long prev = prevFromTail(tail);
            if (prev == null) {
                return false;
            }
            if (prev < 0 || prev >= size) {
                return true;
            }
            String at = window(channel, prev, (int) Math.min(4096, size - prev));
            int first = 0;
            while (first < at.length() && whitespace(at.charAt(first) & 0xFF)) {
                first++;
            }
            String head = at.substring(first);
            if (head.startsWith("xref")) {
                return false;
            }
            return !(head.matches("(?s)\\d+\\s+\\d+\\s+obj.*") && at.contains("/XRef"));
        }
    }

    private static String window(java.nio.channels.SeekableByteChannel channel, long at, int length)
            throws IOException {
        java.nio.ByteBuffer bytes = java.nio.ByteBuffer.allocate(length);
        channel.position(at);
        while (bytes.hasRemaining() && channel.read(bytes) >= 0) {
            PdfFiles.stopIfInterrupted();
        }
        return new String(bytes.array(), 0, bytes.position(), StandardCharsets.ISO_8859_1);
    }

    private static Long prevFromTail(String tail) {
        int trailer = tail.lastIndexOf("trailer");
        if (trailer >= 0) {
            int dict = tail.indexOf("<<", trailer);
            if (dict >= 0) {
                Long prev = prevValue(tail.substring(dict, Math.min(tail.length(), dict + (1 << 13))));
                if (prev != null) {
                    return prev;
                }
            }
        }
        int xref = tail.lastIndexOf("/XRef");
        if (xref >= 0) {
            int dict = tail.lastIndexOf("<<", xref);
            if (dict >= 0) {
                return prevValue(tail.substring(dict, Math.min(tail.length(), dict + (1 << 13))));
            }
        }
        return null;
    }

    private static Long prevValue(String chunk) {
        Matcher m = PREV.matcher(chunk);
        if (!m.find()) {
            return null;
        }
        try {
            return Long.parseLong(m.group(1));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Rebuilt rebuild(Path in, Path out, boolean emptyOnly, String password) throws IOException {
        PdfFiles.stopIfInterrupted();
        if (Files.size(in) > MAX_BYTES) {
            return null;
        }
        byte[] data = Files.readAllBytes(in);
        String text = new String(data, StandardCharsets.ISO_8859_1);
        Map<Integer, Integer> generations = new java.util.HashMap<>();
        TreeMap<Integer, Integer> offsets = objects(data, generations);
        if (offsets.isEmpty()) {
            return null;
        }
        Encrypted located = locateEncryption(text, offsets, generations);
        Encrypted encrypted = null;
        if (located != null) {
            encrypted = prepareEncryption(located, password);
            if (encrypted == null) {
                return null;
            }
        }
        Map<Integer, String> bodies = new java.util.HashMap<>();
        Map<Integer, Long> order = new java.util.HashMap<>();
        TreeMap<Integer, String> packed = new TreeMap<>();
        Map<Integer, int[]> packedIn = new java.util.HashMap<>();
        Encrypted ready = encrypted;
        Decryptor decryptor = ready == null ? null
                : (raw, number, generation) -> decryptBytes(ready, raw, number, generation);
        scan(data, text, offsets, bodies, order, packed, packedIn, generations, decryptor);
        packed.keySet().removeAll(offsets.keySet());
        if (offsets.size() + packed.size() > MAX_OBJECTS) {
            return null;
        }
        bodies.putAll(packed);
        List<Integer> pages = new ArrayList<>();
        int catalog = leaves(bodies, order, pages);
        if (pages.isEmpty()) {
            return null;
        }
        pages.sort((a, b) -> Long.compare(order.get(a), order.get(b)));
        if (encrypted != null) {
            return rebuildEncrypted(data, offsets, generations, bodies, packed, packedIn, pages, catalog,
                    encrypted, emptyOnly, out);
        }
        int highest = Math.max(offsets.lastKey(), packed.isEmpty() ? 0 : packed.lastKey());
        int next = highest + 1;
        int pagesNumber = next++;
        int catalogNumber = catalog;
        int catalogGeneration = packed.containsKey(catalog) ? 0 : generations.getOrDefault(catalog, 0);
        int pagesGeneration = 0;
        if (catalog >= 0) {
            Matcher m = PAGES_REF.matcher(packed.containsKey(catalog) ? packed.get(catalog)
                    : objectText(text, offsets, catalog));
            if (m.find()) {
                try {
                    int number = Integer.parseInt(m.group(1));
                    int generation = Integer.parseInt(m.group(2));
                    if (number > 0 && number < 8_000_000 && generation >= 0 && generation < 65535
                            && number != catalog && !pages.contains(number)) {
                        pagesNumber = number;
                        pagesGeneration = generation;
                    } else {
                        catalogNumber = -1;
                    }
                } catch (NumberFormatException e) {
                    catalogNumber = -1;
                }
            } else {
                catalogNumber = -1;
            }
        }
        String inheritedFrom = packed.containsKey(pagesNumber) && pagesGeneration == 0 ? packed.get(pagesNumber)
                : generations.getOrDefault(pagesNumber, -1) == pagesGeneration && offsets.containsKey(pagesNumber)
                        ? text.substring(offsets.get(pagesNumber), Math.min(text.length(),
                                offsets.get(pagesNumber) + (1 << 16)))
                        : null;
        if (emptyOnly && !declaresPages(inheritedFrom)) {
            return null;
        }
        StringBuilder added = new StringBuilder();
        TreeMap<Integer, Long> extra = new TreeMap<>();
        long position = appendPacked(packed, pagesNumber, added, extra, data.length + 1);
        StringBuilder kids = kids(pages, packed, generations);
        String pagesObject = pagesNumber + " " + pagesGeneration + " obj\n<</Type/Pages"
                + inherited(inheritedFrom) + "/Kids[" + kids + "]/Count " + pages.size() + ">>\nendobj\n";
        extra.put(pagesNumber, position);
        added.append(pagesObject);
        position += pagesObject.length();
        if (catalogNumber < 0) {
            catalogNumber = next++;
            catalogGeneration = 0;
            String catalogObject = catalogNumber + " 0 obj\n<</Type/Catalog/Pages " + pagesNumber + " 0 R>>\nendobj\n";
            extra.put(catalogNumber, position);
            added.append(catalogObject);
            position += catalogObject.length();
        }
        TreeMap<Integer, Long> all = new TreeMap<>();
        offsets.forEach((n, o) -> all.put(n, (long) o));
        all.putAll(extra);
        int size = Math.max(all.lastKey(), next - 1) + 1;
        long xref = position;
        StringBuilder table = xrefTable(size, all, extra, generations, pagesNumber, pagesGeneration);
        table.append("trailer\n<</Size ").append(size).append("/Root ").append(catalogNumber)
                .append(' ').append(catalogGeneration).append(" R>>\nstartxref\n").append(xref).append("\n%%EOF\n");
        try (OutputStream os = Files.newOutputStream(out)) {
            os.write(data);
            os.write('\n');
            os.write(added.toString().getBytes(StandardCharsets.ISO_8859_1));
            os.write(table.toString().getBytes(StandardCharsets.ISO_8859_1));
        }
        return new Rebuilt(pages.size(), packed.size());
    }

    private static void scan(byte[] data, String text, TreeMap<Integer, Integer> offsets, Map<Integer, String> bodies,
            Map<Integer, Long> order, TreeMap<Integer, String> packed, Map<Integer, int[]> packedIn,
            Map<Integer, Integer> generations, Decryptor decryptor) throws IOException {
        List<Map.Entry<Integer, Integer>> byOffset = new ArrayList<>(offsets.entrySet());
        byOffset.sort(Map.Entry.comparingByValue());
        BrotliBudget budget = BrotliBudget.create();
        long[] left = {MAX_UNPACKED};
        for (int k = 0; k < byOffset.size(); k++) {
            if ((k & 1023) == 0) {
                PdfFiles.stopIfInterrupted();
            }
            int number = byOffset.get(k).getKey();
            int start = byOffset.get(k).getValue();
            int end = k + 1 < byOffset.size() ? byOffset.get(k + 1).getValue() : data.length;
            String body = text.substring(start, Math.min(end, start + (1 << 16)));
            int stream = body.indexOf("stream");
            String head = stream >= 0 ? body.substring(0, stream) : body;
            bodies.put(number, head);
            order.put(number, (long) start << 20);
            if (stream >= 0 && left[0] > 0 && OBJECT_STREAM.matcher(head).find()) {
                unpack(data, start, Math.min(end, data.length), head, packed, packedIn, order, budget, left,
                        number, generations.getOrDefault(number, 0), decryptor);
            }
        }
    }

    private static int leaves(Map<Integer, String> bodies, Map<Integer, Long> order, List<Integer> pages) {
        int catalog = -1;
        for (Map.Entry<Integer, String> e : bodies.entrySet()) {
            String head = e.getValue();
            if (PAGE.matcher(head).find() && !head.contains("/Kids")) {
                pages.add(e.getKey());
            } else if (CATALOG.matcher(head).find()
                    && (catalog < 0 || order.get(e.getKey()) > order.get(catalog))) {
                catalog = e.getKey();
            }
        }
        return catalog;
    }

    private record Encrypted(int number, int generation, COSDictionary dictionary, int revision, byte[] idFirst,
            byte[] idSecond, SecurityHandler<?> handler) {}

    @FunctionalInterface
    private interface Decryptor {
        byte[] decrypt(byte[] raw, int number, int generation) throws IOException;
    }

    private record Candidate(int position, COSDictionary dictionary) {}

    private static Encrypted locateEncryption(String text, TreeMap<Integer, Integer> offsets,
            Map<Integer, Integer> generations) throws IOException {
        List<Candidate> candidates = new ArrayList<>();
        List<Map.Entry<Integer, Integer>> byOffset = new ArrayList<>(offsets.entrySet());
        byOffset.sort(Map.Entry.comparingByValue());
        for (Map.Entry<Integer, Integer> e : byOffset) {
            int start = e.getValue();
            String head = headText(text, start);
            if (head.contains("/Encrypt") || head.contains("/ID")) {
                COSDictionary dict = parseDictionary(head);
                if (dict != null) {
                    candidates.add(new Candidate(start, dict));
                }
            }
        }
        for (int i = text.indexOf("trailer"); i >= 0; i = text.indexOf("trailer", i + 1)) {
            String tail = text.substring(i, Math.min(text.length(), i + (1 << 16)));
            COSDictionary dict = parseDictionary(tail);
            if (dict != null) {
                candidates.add(new Candidate(i, dict));
            }
            PdfFiles.stopIfInterrupted();
        }
        candidates.sort((a, b) -> Integer.compare(a.position(), b.position()));
        COSBase encryptItem = null;
        byte[] idFirst = null;
        byte[] idSecond = null;
        for (Candidate c : candidates) {
            COSBase item = c.dictionary().getItem(COSName.ENCRYPT);
            if (item != null) {
                encryptItem = item;
            }
            byte[][] ids = idBytes(c.dictionary());
            if (ids[0] != null) {
                idFirst = ids[0];
                idSecond = ids[1];
            }
        }
        if (encryptItem != null) {
            if (encryptItem instanceof COSObject ref) {
                int number = (int) ref.getKey().getNumber();
                int generation = ref.getKey().getGeneration();
                COSDictionary dict = null;
                Integer at = offsets.get(number);
                if (at != null) {
                    dict = parseDictionary(headText(text, at));
                }
                return new Encrypted(number, generation, dict, dict == null ? 0 : dict.getInt(COSName.R, 0),
                        idFirst, idSecond, null);
            }
            if (encryptItem instanceof COSDictionary direct) {
                return new Encrypted(-1, 0, direct, direct.getInt(COSName.R, 0), idFirst, idSecond, null);
            }
            return new Encrypted(-1, 0, null, 0, idFirst, idSecond, null);
        }
        int bestNumber = -1;
        int bestGeneration = 0;
        COSDictionary best = null;
        for (Map.Entry<Integer, Integer> e : byOffset) {
            int start = e.getValue();
            int end = text.indexOf("endobj", start);
            String body = text.substring(start, end < 0 ? Math.min(text.length(), start + (1 << 16))
                    : Math.min(end, start + (1 << 16)));
            if (body.contains("stream") || !(body.contains("/Standard") || body.contains("/PubSec"))) {
                continue;
            }
            COSDictionary dict = parseDictionary(body);
            if (dict == null) {
                continue;
            }
            COSName filter = dict.getCOSName(COSName.FILTER);
            boolean standard = COSName.getPDFName("Standard").equals(filter);
            boolean pubSec = COSName.getPDFName("PubSec").equals(filter);
            if ((standard || pubSec) && (dict.getItem(COSName.getPDFName("O")) != null
                    || dict.getItem(COSName.getPDFName("U")) != null
                    || dict.getItem(COSName.getPDFName("Recipients")) != null)) {
                bestNumber = e.getKey();
                bestGeneration = generations.getOrDefault(e.getKey(), 0);
                best = dict;
            }
        }
        if (best == null) {
            return null;
        }
        return new Encrypted(bestNumber, bestGeneration, best, best.getInt(COSName.R, 0), idFirst, idSecond, null);
    }

    private static Encrypted prepareEncryption(Encrypted located, String password) throws IOException {
        COSDictionary dict = located.dictionary();
        if (dict == null || !COSName.getPDFName("Standard").equals(dict.getCOSName(COSName.FILTER))) {
            return null;
        }
        if (located.revision() < 5 && located.idFirst() == null) {
            return null;
        }
        try {
            PDEncryption encryption = new PDEncryption(dict);
            SecurityHandler<?> handler = encryption.getSecurityHandler();
            COSArray id = new COSArray();
            if (located.idFirst() != null) {
                id.add(new COSString(located.idFirst()));
                id.add(new COSString(located.idSecond() != null ? located.idSecond() : located.idFirst()));
            }
            handler.prepareForDecryption(encryption, id,
                    new StandardDecryptionMaterial(password == null ? "" : password));
            return new Encrypted(located.number(), located.generation(), dict, located.revision(),
                    located.idFirst(), located.idSecond(), handler);
        } catch (InvalidPasswordException e) {
            return null;
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static final int METHOD_NONE = 0;

    private static final int METHOD_RC4 = 1;

    private static final int METHOD_AESV2 = 2;

    private static final int METHOD_AESV3 = 3;

    private static byte[] decryptBytes(Encrypted encrypted, byte[] raw, int number, int generation)
            throws IOException {
        try {
            byte[] fileKey = encrypted.handler().getEncryptionKey();
            if (fileKey == null || fileKey.length == 0) {
                return null;
            }
            int method = streamMethod(encrypted.dictionary());
            if (method == METHOD_NONE) {
                return raw;
            }
            if (method < 0) {
                return null;
            }
            if (method == METHOD_AESV3) {
                return aesDecrypt(fileKey, raw);
            }
            byte[] objectKey = objectKey(fileKey, number, generation, method == METHOD_AESV2);
            if (method == METHOD_AESV2) {
                return aesDecrypt(objectKey, raw);
            }
            return rc4(objectKey, raw);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (Exception | Error e) {
            return null;
        }
    }

    private static int streamMethod(COSDictionary dict) {
        int version = dict.getInt(COSName.V, 0);
        if (version >= 5) {
            return METHOD_AESV3;
        }
        if (version == 4) {
            COSName stmf = dict.getCOSName(COSName.STM_F);
            if (stmf == null || COSName.IDENTITY.equals(stmf)) {
                return METHOD_NONE;
            }
            COSBase filtersBase = dict.getDictionaryObject(COSName.CF);
            COSDictionary filters = filtersBase instanceof COSDictionary d ? d : null;
            COSBase filterBase = filters == null ? null : filters.getDictionaryObject(stmf);
            COSDictionary filter = filterBase instanceof COSDictionary d ? d : null;
            COSName method = filter == null ? null : filter.getCOSName(COSName.getPDFName("CFM"));
            if (method == null) {
                return METHOD_RC4;
            }
            switch (method.getName()) {
                case "None":
                    return METHOD_NONE;
                case "AESV3":
                    return METHOD_AESV3;
                case "AESV2":
                    return METHOD_AESV2;
                case "V1":
                case "V2":
                    return METHOD_RC4;
                default:
                    return -1;
            }
        }
        return METHOD_RC4;
    }

    private static byte[] objectKey(byte[] fileKey, int number, int generation, boolean aes) throws Exception {
        java.security.MessageDigest digest = java.security.MessageDigest.getInstance("MD5");
        digest.update(fileKey);
        digest.update(new byte[] {(byte) number, (byte) (number >> 8), (byte) (number >> 16),
                (byte) generation, (byte) (generation >> 8)});
        if (aes) {
            digest.update(new byte[] {'s', 'A', 'l', 'T'});
        }
        byte[] hash = digest.digest();
        return Arrays.copyOf(hash, Math.min(fileKey.length + 5, 16));
    }

    private static byte[] aesDecrypt(byte[] key, byte[] raw) throws Exception {
        if (raw.length < 32 || (raw.length - 16) % 16 != 0) {
            return null;
        }
        javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(javax.crypto.Cipher.DECRYPT_MODE, new javax.crypto.spec.SecretKeySpec(key, "AES"),
                new javax.crypto.spec.IvParameterSpec(raw, 0, 16));
        return cipher.doFinal(raw, 16, raw.length - 16);
    }

    private static byte[] rc4(byte[] key, byte[] raw) {
        int[] state = new int[256];
        for (int i = 0; i < 256; i++) {
            state[i] = i;
        }
        int j = 0;
        for (int i = 0; i < 256; i++) {
            j = (j + state[i] + (key[i % key.length] & 0xFF)) & 0xFF;
            int swap = state[i];
            state[i] = state[j];
            state[j] = swap;
        }
        byte[] out = new byte[raw.length];
        int i = 0;
        j = 0;
        for (int n = 0; n < raw.length; n++) {
            i = (i + 1) & 0xFF;
            j = (j + state[i]) & 0xFF;
            int swap = state[i];
            state[i] = state[j];
            state[j] = swap;
            out[n] = (byte) (raw[n] ^ state[(state[i] + state[j]) & 0xFF]);
        }
        return out;
    }

    private static Rebuilt rebuildEncrypted(byte[] data, TreeMap<Integer, Integer> offsets,
            Map<Integer, Integer> generations, Map<Integer, String> bodies, TreeMap<Integer, String> packed,
            Map<Integer, int[]> packedIn, List<Integer> pages, int catalog, Encrypted encrypted,
            boolean emptyOnly, Path out) throws IOException {
        int highest = Math.max(offsets.lastKey(), packed.isEmpty() ? 0 : packed.lastKey());
        int next = highest + 1;
        long base = data.length + 1L;
        java.io.ByteArrayOutputStream added = new java.io.ByteArrayOutputStream();
        TreeMap<Integer, Long> appended = new TreeMap<>();
        Map<Integer, Integer> appendedGenerations = new java.util.HashMap<>();
        int pagesNumber = -1;
        int pagesGeneration = 0;
        boolean reuse = false;
        if (catalog >= 0) {
            Matcher m = PAGES_REF.matcher(bodies.getOrDefault(catalog, ""));
            if (m.find()) {
                try {
                    int number = Integer.parseInt(m.group(1));
                    int generation = Integer.parseInt(m.group(2));
                    if (number > 0 && number < 8_000_000 && generation >= 0 && generation < 65535
                            && number != catalog && !pages.contains(number)) {
                        pagesNumber = number;
                        pagesGeneration = generation;
                        reuse = true;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        if (!reuse) {
            pagesNumber = next++;
            pagesGeneration = 0;
        }
        String inheritedFrom = bodies.get(pagesNumber);
        if (emptyOnly && !declaresPages(inheritedFrom)) {
            return null;
        }
        String pagesObject = pagesNumber + " " + pagesGeneration + " obj\n<</Type/Pages"
                + inherited(inheritedFrom) + "/Kids[" + kids(pages, packed, generations) + "]/Count "
                + pages.size() + ">>\nendobj\n";
        appendObject(added, appended, appendedGenerations, pagesNumber, pagesGeneration, pagesObject, base);
        int rootNumber;
        int rootGeneration;
        if (reuse && catalog >= 0) {
            rootNumber = catalog;
            rootGeneration = packed.containsKey(catalog) ? 0 : generations.getOrDefault(catalog, 0);
        } else {
            rootNumber = next++;
            rootGeneration = 0;
            String catalogObject = rootNumber + " 0 obj\n<</Type/Catalog/Pages " + pagesNumber + " "
                    + pagesGeneration + " R>>\nendobj\n";
            appendObject(added, appended, appendedGenerations, rootNumber, rootGeneration, catalogObject, base);
        }
        int encryptNumber = encrypted.number();
        int encryptGeneration = encrypted.generation();
        if (encryptNumber < 0) {
            encryptNumber = next++;
            encryptGeneration = 0;
            java.io.ByteArrayOutputStream dictBytes = new java.io.ByteArrayOutputStream();
            write(encrypted.dictionary(), dictBytes, 0);
            String object = encryptNumber + " 0 obj\n"
                    + dictBytes.toString(StandardCharsets.ISO_8859_1) + "\nendobj\n";
            appendObject(added, appended, appendedGenerations, encryptNumber, encryptGeneration, object, base);
        }
        int xrefNumber = next++;
        int size = xrefNumber + 1;
        long xrefOffset = base + added.size();
        java.io.ByteArrayOutputStream entries = new java.io.ByteArrayOutputStream();
        entry(entries, 0, 0, 65535);
        for (int n = 1; n <= xrefNumber; n++) {
            if (n == xrefNumber) {
                entry(entries, 1, xrefOffset, 0);
            } else if (appended.containsKey(n)) {
                entry(entries, 1, appended.get(n), appendedGenerations.getOrDefault(n, 0));
            } else if (packedIn.containsKey(n)) {
                int[] in = packedIn.get(n);
                entry(entries, 2, in[0], in[1]);
            } else if (offsets.containsKey(n)) {
                entry(entries, 1, offsets.get(n), generations.getOrDefault(n, 0));
            } else {
                entry(entries, 0, 0, 65535);
            }
            if ((n & 1023) == 0) {
                PdfFiles.stopIfInterrupted();
            }
        }
        java.io.ByteArrayOutputStream compressed = new java.io.ByteArrayOutputStream();
        try (java.util.zip.DeflaterOutputStream deflater = new java.util.zip.DeflaterOutputStream(compressed)) {
            deflater.write(entries.toByteArray());
        }
        String idPart;
        if (encrypted.idFirst() != null) {
            String second = hex(encrypted.idSecond() != null ? encrypted.idSecond() : encrypted.idFirst());
            idPart = "/ID[<" + hex(encrypted.idFirst()) + "><" + second + ">]";
        } else if (encrypted.revision() >= 5) {
            idPart = "/ID[<00000000000000000000000000000000><00000000000000000000000000000000>]";
        } else {
            idPart = "";
        }
        String head = xrefNumber + " 0 obj\n<</Type/XRef/Size " + size + "/Root " + rootNumber + " "
                + rootGeneration + " R/Encrypt " + encryptNumber + " " + encryptGeneration + " R" + idPart
                + "/W[1 4 4]/Length " + compressed.size() + "/Filter/FlateDecode>>\nstream\n";
        try (OutputStream os = Files.newOutputStream(out)) {
            os.write(data);
            os.write('\n');
            os.write(added.toByteArray());
            os.write(head.getBytes(StandardCharsets.ISO_8859_1));
            os.write(compressed.toByteArray());
            os.write(("\nendstream\nendobj\nstartxref\n" + xrefOffset + "\n%%EOF\n")
                    .getBytes(StandardCharsets.ISO_8859_1));
        }
        return new Rebuilt(pages.size(), packed.size());
    }

    private static void appendObject(java.io.ByteArrayOutputStream added, TreeMap<Integer, Long> appended,
            Map<Integer, Integer> appendedGenerations, int number, int generation, String object, long base) {
        appended.put(number, base + added.size());
        appendedGenerations.put(number, generation);
        added.writeBytes(object.getBytes(StandardCharsets.ISO_8859_1));
    }

    private static void entry(java.io.ByteArrayOutputStream out, int type, long field2, long field3) {
        out.write(type);
        for (int shift = 24; shift >= 0; shift -= 8) {
            out.write((int) (field2 >>> shift) & 0xFF);
        }
        for (int shift = 24; shift >= 0; shift -= 8) {
            out.write((int) (field3 >>> shift) & 0xFF);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            out.append(Character.forDigit(b >> 4 & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        }
        return out.toString();
    }

    private static String headText(String text, int start) {
        String head = text.substring(start, Math.min(text.length(), start + (1 << 16)));
        int stream = head.indexOf("stream");
        return stream >= 0 ? head.substring(0, stream) : head;
    }

    private static COSDictionary parseDictionary(String chunk) {
        int dict = chunk.indexOf("<<");
        if (dict < 0) {
            return null;
        }
        byte[] bytes = chunk.substring(dict).getBytes(StandardCharsets.ISO_8859_1);
        try (DictionaryParser parser = new DictionaryParser(bytes)) {
            return parser.read();
        } catch (IOException | RuntimeException invalid) {
            return null;
        }
    }

    private static byte[][] idBytes(COSDictionary dict) {
        byte[][] ids = {null, null};
        COSBase item = dict.getItem(COSName.ID);
        if (item instanceof COSObject ref) {
            item = ref.getObject();
        }
        if (item instanceof COSArray array) {
            for (int i = 0; i < Math.min(2, array.size()); i++) {
                COSBase value = array.get(i);
                if (value instanceof COSObject ref) {
                    value = ref.getObject();
                }
                if (value instanceof COSString string) {
                    ids[i] = string.getBytes();
                }
            }
        }
        return ids;
    }

    private static long appendPacked(TreeMap<Integer, String> packed, int pagesNumber, StringBuilder added,
            TreeMap<Integer, Long> extra, long position) {
        for (Map.Entry<Integer, String> e : packed.entrySet()) {
            if (e.getKey() == pagesNumber) {
                continue;
            }
            String object = e.getKey() + " 0 obj\n" + e.getValue() + "\nendobj\n";
            extra.put(e.getKey(), position);
            added.append(object);
            position += object.length();
        }
        return position;
    }

    private static StringBuilder kids(List<Integer> pages, TreeMap<Integer, String> packed,
            Map<Integer, Integer> generations) {
        StringBuilder kids = new StringBuilder();
        for (int p : pages) {
            kids.append(p).append(' ').append(packed.containsKey(p) ? 0 : generations.getOrDefault(p, 0))
                    .append(" R ");
        }
        return kids;
    }

    private static StringBuilder xrefTable(int size, TreeMap<Integer, Long> all, TreeMap<Integer, Long> extra,
            Map<Integer, Integer> generations, int pagesNumber, int pagesGeneration) throws IOException {
        StringBuilder table = new StringBuilder("xref\n0 " + size + "\n0000000000 65535 f\r\n");
        for (int n = 1; n < size; n++) {
            if ((n & 1023) == 0) {
                PdfFiles.stopIfInterrupted();
            }
            Long o = all.get(n);
            int gen = o == null ? 0 : extra.containsKey(n) ? n == pagesNumber ? pagesGeneration : 0
                    : generations.getOrDefault(n, 0);
            if (o == null) {
                table.append("0000000000 65535 f\r\n");
            } else {
                padded(table, o, 10);
                table.append(' ');
                padded(table, gen, 5);
                table.append(" n\r\n");
            }
        }
        return table;
    }

    private static boolean only(String filter, String name) {
        return filter.startsWith("/Filter/" + name) || filter.startsWith("/Filter /" + name)
                || filter.matches("(?s)/Filter\\s*\\[\\s*/" + name + "\\s*\\].*");
    }

    private static void unpack(byte[] data, int start, int end, String head, Map<Integer, String> packed,
            Map<Integer, int[]> packedIn, Map<Integer, Long> order, BrotliBudget budget, long[] left,
            int objStmNumber, int objStmGeneration, Decryptor decryptor) throws IOException {
        int cap = (int) Math.min(MAX_UNPACKED, left[0]);
        Matcher n = COUNT.matcher(head);
        Matcher first = FIRST.matcher(head);
        if (!n.find() || !first.find() || head.contains("/DecodeParms") || head.contains("/DP")) {
            return;
        }
        String filter = head.contains("/Filter") ? head.substring(head.indexOf("/Filter")) : "";
        boolean flate = only(filter, "FlateDecode");
        boolean brotli = only(filter, "BrotliDecode");
        if (!filter.isEmpty() && !flate && !brotli) {
            return;
        }
        int keyword = indexOf(data, "stream", start + head.length(), end);
        if (keyword < 0) {
            return;
        }
        int from = keyword + 6;
        if (from < end && data[from] == '\r') {
            from++;
        }
        if (from < end && data[from] == '\n') {
            from++;
        }
        int stop = indexOf(data, "endstream", from, end);
        if (decryptor != null) {
            Matcher length = Pattern.compile("/Length\\s+(\\d+)").matcher(head);
            if (length.find()) {
                try {
                    int declared = Integer.parseInt(length.group(1));
                    int after = from + declared;
                    while (after < end && (data[after] == '\r' || data[after] == '\n')) {
                        after++;
                    }
                    if (declared >= 0 && from + (long) declared <= end
                            && new String(data, after, Math.min(9, end - after), StandardCharsets.ISO_8859_1)
                                    .startsWith("endstream")) {
                        stop = from + declared;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        byte[] raw = java.util.Arrays.copyOfRange(data, from, stop < 0 ? end : stop);
        if (decryptor != null) {
            raw = decryptor.decrypt(raw, objStmNumber, objStmGeneration);
            if (raw == null) {
                return;
            }
        }
        byte[] decoded;
        boolean complete;
        if (flate) {
            java.util.zip.Inflater inflater = new java.util.zip.Inflater();
            java.io.ByteArrayOutputStream plain = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[256];
            inflater.setInput(raw);
            try {
                while (!inflater.finished() && !inflater.needsInput() && plain.size() < cap) {
                    int got = inflater.inflate(buffer);
                    if (got == 0 && (inflater.needsDictionary() || inflater.needsInput())) {
                        break;
                    }
                    plain.write(buffer, 0, got);
                }
                complete = inflater.finished();
            } catch (java.util.zip.DataFormatException e) {
                complete = false;
            } finally {
                inflater.end();
            }
            decoded = plain.toByteArray();
        } else if (brotli) {
            decoded = brotli(raw, cap, budget);
            if (decoded == null) {
                return;
            }
            complete = true;
        } else {
            decoded = raw;
            complete = true;
        }
        left[0] -= decoded.length;
        int count;
        int offset;
        try {
            count = Integer.parseInt(n.group(1));
            offset = Integer.parseInt(first.group(1));
        } catch (NumberFormatException e) {
            return;
        }
        if (count <= 0 || count > MAX_OBJECTS || offset <= 0 || offset > decoded.length) {
            return;
        }
        String content = new String(decoded, StandardCharsets.ISO_8859_1);
        String[] index = content.substring(0, offset).trim().split("\\s+");
        List<int[]> members = new ArrayList<>();
        for (int i = 0; i + 1 < index.length && members.size() < count; i += 2) {
            try {
                int number = Integer.parseInt(index[i]);
                int at = Integer.parseInt(index[i + 1]);
                if (number <= 0 || number >= 8_000_000 || at < 0 || offset + (long) at > content.length()) {
                    break;
                }
                members.add(new int[] {number, offset + at});
            } catch (NumberFormatException e) {
                break;
            }
        }
        for (int i = 0; i < members.size(); i++) {
            int at = members.get(i)[1];
            boolean last = i + 1 == members.size();
            if (last && !complete) {
                break;
            }
            int to = last ? content.length() : members.get(i + 1)[1];
            if (to <= at) {
                continue;
            }
            String body = content.substring(at, to).strip();
            if (!body.isEmpty() && packed.putIfAbsent(members.get(i)[0], body) == null) {
                order.put(members.get(i)[0], ((long) start << 20) + 1 + i);
                packedIn.putIfAbsent(members.get(i)[0], new int[] {objStmNumber, i});
            }
        }
    }

    private static int indexOf(byte[] data, String word, int from, int end) {
        byte[] w = word.getBytes(StandardCharsets.ISO_8859_1);
        outer:
        for (int i = Math.max(0, from); i + w.length <= end; i++) {
            for (int k = 0; k < w.length; k++) {
                if (data[i + k] != w[k]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static String objectText(String text, TreeMap<Integer, Integer> offsets, int number) {
        int start = offsets.get(number);
        int end = text.indexOf("endobj", start);
        return text.substring(start, end < 0 ? Math.min(text.length(), start + 4096) : end);
    }

    private static void padded(StringBuilder out, long value, int width) {
        String digits = Long.toString(value);
        for (int i = digits.length(); i < width; i++) {
            out.append('0');
        }
        out.append(digits);
    }

    private static boolean declaresPages(String text) {
        if (text == null) {
            return false;
        }
        int end = Math.min(text.length(), 1 << 16);
        int start = text.indexOf("<<");
        if (start < 0 || start >= end) {
            return false;
        }
        byte[] data = text.substring(start, end).getBytes(StandardCharsets.ISO_8859_1);
        try (DictionaryParser parser = new DictionaryParser(data)) {
            return parser.read().getInt(COSName.COUNT, 0) > 0;
        } catch (IOException | RuntimeException invalid) {
            return false;
        }
    }

    private static String inherited(String text) {
        if (text == null) {
            return "";
        }
        int end = Math.min(text.length(), 1 << 16);
        int start = text.indexOf("<<");
        if (start < 0 || start >= end) {
            return "";
        }
        byte[] data = text.substring(start, end).getBytes(StandardCharsets.ISO_8859_1);
        try (DictionaryParser parser = new DictionaryParser(data)) {
            COSDictionary source = parser.read();
            COSDictionary values = new COSDictionary();
            for (COSName name : new COSName[] {COSName.RESOURCES, COSName.MEDIA_BOX, COSName.CROP_BOX, COSName.ROTATE}) {
                values.setItem(name, source.getItem(name));
            }
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            write(values, out, 0);
            String dictionary = out.toString(StandardCharsets.ISO_8859_1).strip();
            return dictionary.substring(2, dictionary.length() - 2);
        } catch (IOException | RuntimeException invalid) {
            return "";
        }
    }

    public static final class DictionaryParser extends PDFStreamParser implements AutoCloseable {

        public DictionaryParser(byte[] data) {
            super(data);
            document = new COSDocument();
        }

        public COSDictionary read() throws IOException {
            return parseCOSDictionary(false);
        }

        public long position() throws IOException {
            return source.getPosition();
        }

        @Override
        public void close() throws IOException {
            try {
                document.close();
            } finally {
                super.close();
            }
        }
    }

    private static TreeMap<Integer, Integer> objects(byte[] d, Map<Integer, Integer> generations) throws IOException {
        TreeMap<Integer, Integer> found = new TreeMap<>();
        for (int i = 0; i + 3 <= d.length; i++) {
            if ((i & 4095) == 0) {
                PdfFiles.stopIfInterrupted();
            }
            if (d[i] != 'o' || d[i + 1] != 'b' || d[i + 2] != 'j') {
                continue;
            }
            if (i + 3 < d.length && regular(d[i + 3] & 0xFF)) {
                continue;
            }
            int p = i - 1;
            if (p < 0 || !whitespace(d[p] & 0xFF)) {
                continue;
            }
            while (p >= 0 && whitespace(d[p] & 0xFF)) {
                p--;
            }
            int genEnd = p;
            while (p >= 0 && d[p] >= '0' && d[p] <= '9') {
                p--;
            }
            if (p == genEnd || p < 0 || !whitespace(d[p] & 0xFF) || genEnd - p > 5) {
                continue;
            }
            int genStart = p + 1;
            while (p >= 0 && whitespace(d[p] & 0xFF)) {
                p--;
            }
            int numEnd = p;
            while (p >= 0 && d[p] >= '0' && d[p] <= '9') {
                p--;
            }
            if (p == numEnd || numEnd - p > 9 || p >= 0 && regular(d[p] & 0xFF)) {
                continue;
            }
            int number = Integer.parseInt(new String(d, p + 1, numEnd - p, StandardCharsets.ISO_8859_1));
            int gen = Integer.parseInt(new String(d, genStart, genEnd - genStart + 1, StandardCharsets.ISO_8859_1));
            if (number > 0 && number < 8_000_000 && gen < 65535) {
                found.put(number, p + 1);
                generations.put(number, gen);
                if (found.size() > MAX_OBJECTS) {
                    return new TreeMap<>();
                }
            }
        }
        return found;
    }

    static byte[] brotli(byte[] raw, int cap, BrotliBudget budget) throws IOException {
        java.io.ByteArrayOutputStream plain = new java.io.ByteArrayOutputStream();
        try (BrotliInputStream z = new BrotliInputStream(new java.io.ByteArrayInputStream(raw))) {
            byte[] buffer = new byte[1 << 16];
            int n;
            while ((n = z.read(buffer, 0, buffer.length)) > 0) {
                PdfFiles.stopIfInterrupted();
                if (plain.size() + (long) n > cap || !budget.take(n)) {
                    return null;
                }
                plain.write(buffer, 0, n);
            }
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            return null;
        }
        return plain.toByteArray();
    }

    private static void write(COSBase value, OutputStream out, int depth) throws IOException {
        if (depth > 64) {
            throw new IOException("nested too deeply");
        }
        if (value instanceof COSObject ref) {
            out.write((ref.getKey().getNumber() + " " + ref.getKey().getGeneration() + " R ")
                    .getBytes(StandardCharsets.ISO_8859_1));
        } else if (value instanceof COSDictionary d) {
            out.write("<<".getBytes(StandardCharsets.ISO_8859_1));
            for (Map.Entry<COSName, COSBase> e : d.entrySet()) {
                if (e.getValue() != null) {
                    e.getKey().writePDF(out);
                    out.write(' ');
                    write(e.getValue(), out, depth + 1);
                }
            }
            out.write(">>".getBytes(StandardCharsets.ISO_8859_1));
        } else if (value instanceof COSArray a) {
            out.write('[');
            for (COSBase item : a) {
                write(item, out, depth + 1);
            }
            out.write(']');
        } else if (value instanceof COSName name) {
            name.writePDF(out);
        } else if (value instanceof COSString text) {
            COSWriter.writeString(text, out);
        } else if (value instanceof COSInteger n) {
            n.writePDF(out);
        } else if (value instanceof COSFloat n) {
            n.writePDF(out);
        } else if (value instanceof COSBoolean b) {
            b.writePDF(out);
        } else {
            COSNull.NULL.writePDF(out);
        }
        out.write(' ');
    }

    private static boolean whitespace(int c) {
        return c == 0 || c == 9 || c == 10 || c == 12 || c == 13 || c == 32;
    }

    private static boolean regular(int c) {
        return !whitespace(c) && c != '(' && c != ')' && c != '<' && c != '>' && c != '[' && c != ']' && c != '{'
                && c != '}' && c != '/' && c != '%';
    }
}
