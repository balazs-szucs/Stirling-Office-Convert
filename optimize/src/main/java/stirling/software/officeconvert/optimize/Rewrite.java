package stirling.software.officeconvert.optimize;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSDocument;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSObjectKey;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;

import stirling.software.officeconvert.extract.BrotliBudget;
import stirling.software.officeconvert.extract.PdfFiles;

final class Rewrite {

    static final int OBJECTS_PER_STREAM = 256;

    static final int MAX_INLINE_DEPTH = 8;

    static final int MAX_THREADS = 4;

    static final int INLINE_JOB_BYTES = 8 << 20;

    static final long WINDOW_DECODED_BYTES = Recoder.MAX_DECODED_BYTES / MAX_THREADS;

    private static final byte[] NULL = {'n', 'u', 'l', 'l'};

    private static final COSName THUMB = COSName.getPDFName("Thumb");

    private static final COSName OUTLINES = COSName.getPDFName("Outlines");

    private static final COSName PAGE_MODE = COSName.getPDFName("PageMode");

    private final Index index;

    private final Source source;

    private final PdfOptimizer.Options options;

    private final Spill spill;

    private final Recorder recorder;

    private Encryption encryption;

    private Map<Integer, List<Cleanup.Removal>> removals = Map.of();

    private Fonts fonts = Fonts.none();

    private int[] spilled;

    private byte[][] digests;

    private int[] edgeStart;

    private int[] edgeTargets;

    private int[] rep;

    private boolean[] live;

    private boolean[] inline;

    private int[] numbers;

    private int recoded;

    private int storedMetadata = -2;

    private int cutOff;

    private int oversized;

    private int brotli;

    private BrotliBudget brotliBudget;

    private Rewrite(Index index, Source source, PdfOptimizer.Options options, Spill spill, boolean encrypted) {
        this.index = index;
        this.source = source;
        this.options = options;
        this.spill = spill;
        this.recorder = new Recorder(index, encrypted, options.keepPrivateData() ? Set.of()
                : Set.of(Cleanup.PIECE_INFO));
    }

    record Run(PdfOptimizer.Result result, boolean repaired) {}

    static Run run(PDDocument doc, OutputStream os, PdfOptimizer.Options options, long inputBytes)
            throws IOException {
        Encryption encryption = Encryption.of(doc, options.password());
        COSDocument cos = doc.getDocument();
        COSDictionary trailer = cos.getTrailer();
        if (!(trailer.getItem(COSName.ROOT) instanceof COSObject rootRef) || rootRef.getKey() == null) {
            throw new IOException("The PDF has no document catalog");
        }
        Source source = new Source(cos);
        Index index = new Index();
        Roles roles = new Roles(index);
        List<String> warnings = new ArrayList<>();
        try (Spill spill = new Spill()) {
            Rewrite r = new Rewrite(index, source, options, spill, encryption != null);
            r.encryption = encryption;
            r.brotliBudget = BrotliBudget.of(doc);
            int root = index.id(rootRef.getKey());
            int info = trailer.getItem(COSName.INFO) instanceof COSObject infoRef && infoRef.getKey() != null
                    ? index.id(infoRef.getKey()) : -1;
            List<COSObjectKey> order = source.keys();
            int recovered = r.index(order, roles);
            source.release();
            if (roles.signed) {
                return new Run(new PdfOptimizer.Result(inputBytes, 0, false, 0, 0, 0,
                        List.of("The PDF is signed; it was left unchanged because rewriting it would invalidate its"
                                + " signatures")), false);
            }
            if (index.kind(root) != Index.DICT) {
                throw new IOException("The PDF has no document catalog");
            }
            if ((options.images() != null || options.grayscale()) && encryption == null) {
                r.lossy(doc, order, warnings);
            } else if (options.images() != null || options.grayscale()) {
                warnings.add("The PDF is encrypted, so its images and colours were kept as they are");
            }
            List<String> repairs = new ArrayList<>();
            if (source.rebuilt()) {
                repairs.add("its cross-reference table was rebuilt");
            }
            if (recovered > 0) {
                repairs.add(recovered + (recovered == 1 ? " object missing from it was"
                        : " objects missing from it were") + " found by scanning the file");
            }
            if (r.cutOff > 0) {
                repairs.add(r.cutOff + (r.cutOff == 1 ? " font program cut off by the end of the file was"
                        : " font programs cut off by the end of the file were") + " recovered");
            }
            repairs.addAll(PageTree.repair(index, source, r.recorder, roles, root));
            if (!repairs.isEmpty()) {
                warnings.add("The PDF was damaged and has been repaired: " + String.join("; ", repairs));
            }
            if (info >= 0 && index.kind(info) != Index.DICT) {
                info = -1;
            }
            Resolver resolver = new Resolver(source, index);
            Resolver.Found dr;
            // Read-only walks: unpack each object stream once instead of once per object read
            source.keepContainers(true);
            try {
                roles.resolve(resolver, root);
                dr = resolver.find(new Roles.Loc(root, new Object[] {COSName.ACRO_FORM, COSName.DR}));
                r.removals = Cleanup.unusedResources(roles, resolver, source, index, dr == null ? null : dr.loc(),
                        r.brotliBudget);
                if (source.load(index.key(root)) instanceof COSDictionary catalogDict
                        && !catalogDict.containsKey(COSName.THREADS)) {
                    r.removals = Cleanup.withoutBeads(r.removals, roles);
                }
                r.removals = Cleanup.withoutDeadDestinations(r.removals, roles, index, source, root);
            } finally {
                source.keepContainers(false);
            }
            r.prune();
            r.fonts = Fonts.of(roles, resolver, source, index, dr == null ? null : dr.loc(), r.recorder, r.removals,
                    r.brotliBudget);
            COSBase catalog = source.load(index.key(root));
            int pdfaPart = catalog instanceof COSDictionary c ? Roles.pdfaPart(c) : 0;
            boolean objectStreams = !(catalog instanceof COSDictionary) || pdfaPart != 1;
            if (pdfaPart == 0 && catalog instanceof COSDictionary c2) {
                r.storedMetadata = c2.getItem(COSName.METADATA) instanceof COSObject m && m.getKey() != null
                        ? index.find(m.getKey()) : -1;
            }
            float version = Math.max(cos.getVersion(), objectStreams ? 1.5f : 1.0f);
            COSBase id = trailer.getItem(COSName.ID) instanceof COSObject o ? o.getObject() : trailer.getItem(COSName.ID);
            r.plan(order, roles, new int[] {root, info});
            r.merge(root, info);
            int rootNode = r.rep[root];
            int infoNode = info < 0 ? -1 : r.rep[info];
            r.liveness(rootNode, infoNode, roles.indirect);
            CountingOutput out = new CountingOutput(os);
            if (r.brotliBudget.spent()) {
                warnings.add("Streams past the point where " + r.brotliBudget.exhausted()
                        + " were kept as stored, still compressed with BrotliDecode");
            }
            if (r.oversized > 0) {
                warnings.add(r.oversized + (r.oversized == 1 ? " stream decodes" : " streams decode")
                        + " past the size limit and " + (r.oversized == 1 ? "was" : "were") + " kept as stored");
            }
            boolean brotli = r.brotli > 0 || PdfFiles.decodedBrotli(doc);
            if (brotli) {
                warnings.add("The PDF uses BrotliDecode, which many viewers cannot read yet; its streams were"
                        + " re-encoded with Flate");
            }
            int objects;
            LinPlan lin = null;
            if (options.linearize() && encryption == null && options.images() == null
                    && !options.grayscale() && repairs.isEmpty()) {
                try {
                    lin = r.planLinearized(doc, rootNode, trailer);
                } catch (IOException | RuntimeException e) {
                    lin = null;
                }
                if (lin == null) {
                    warnings.add("The PDF could not be linearized safely; it was optimized without"
                            + " linearization");
                }
            } else if (options.linearize()) {
                warnings.add(encryption != null
                        ? "The PDF is encrypted, so it was optimized without linearization"
                        : options.images() != null || options.grayscale()
                                ? "Linearization was requested together with image changes, so the PDF was"
                                        + " optimized without linearization"
                                : "The PDF had to be repaired, so it was optimized without linearization");
            }
            if (lin != null) {
                java.util.Arrays.fill(r.inline, false);
                r.numbers = lin.numbers;
                objects = r.writeLinearized(out, version, rootNode, infoNode,
                        id instanceof COSArray a ? a : null, lin);
            } else {
                objects = r.write(out, version, objectStreams, rootNode, infoNode,
                        id instanceof COSArray a ? a : null);
            }
            int merged = 0;
            for (int i = 0; i < index.size(); i++) {
                if (r.rep[i] != i && r.live[r.rep[i]] && container(index.kind(i))) {
                    merged++;
                }
            }
            return new Run(new PdfOptimizer.Result(inputBytes, out.position(), true, objects, merged, r.recoded,
                    warnings), !repairs.isEmpty() || brotli);
        }
    }

    private static boolean container(byte kind) {
        return kind == Index.DICT || kind == Index.ARRAY || kind == Index.STREAM;
    }

    private int index(List<COSObjectKey> order, Roles roles) throws IOException {
        Source.Visitor visitor = (key, object) -> {
            int id = index.id(key);
            recorder.record(id, object, null);
            roles.collect(id, object);
        };
        source.load(order, visitor);
        int scanned = 0;
        int recovered = 0;
        while (scanned < index.size()) {
            List<COSObjectKey> missing = new ArrayList<>();
            int end = index.size();
            for (; scanned < end; scanned++) {
                if (index.kind(scanned) == Index.UNSEEN) {
                    missing.add(index.key(scanned));
                }
                if ((scanned & 1023) == 0) {
                    PdfFiles.stopIfInterrupted();
                }
            }
            List<COSObjectKey> added = source.recover(missing, visitor);
            recovered += added.size();
            order.addAll(added);
            PdfFiles.stopIfInterrupted();
        }
        List<COSObjectKey> programs = new ArrayList<>();
        for (int id : roles.trueType) {
            if (encryption == null && (index.kind(id) == Index.UNSEEN || index.kind(id) == Index.MISSING)) {
                programs.add(index.key(id));
            }
        }
        for (Map.Entry<COSObjectKey, Long> e : source.locate(programs).entrySet()) {
            COSStream damaged = source.cutOff(e.getValue());
            byte[] data = damaged == null ? null : Truncated.decoded(damaged, Recoder.MAX_DECODED_BYTES);
            byte[] font = data == null ? null : Sfnt.complete(data);
            if (font != null) {
                COSStream fixed = Truncated.rebuilt(damaged, font);
                source.inject(e.getKey(), fixed);
                visitor.visit(e.getKey(), fixed);
                order.add(e.getKey());
                cutOff++;
            }
        }
        return recovered;
    }

    private void lossy(PDDocument doc, List<COSObjectKey> order, List<String> warnings) throws IOException {
        long next = 1;
        for (int i = 0; i < index.size(); i++) {
            next = Math.max(next, index.key(i).getNumber() + 1);
        }
        Fresh fresh = new Fresh(next);
        List<COSBase> changed = new ArrayList<>();
        Set<COSStream> images = Set.of();
        if (options.grayscale()) {
            Grayscale.Applied gray = Grayscale.apply(doc, fresh);
            changed.addAll(gray.changed());
            images = gray.images();
            if (gray.unconverted() > 0) {
                warnings.add(gray.unconverted() == 1 ? "1 colour could not be converted to gray and was kept"
                        : gray.unconverted() + " colours could not be converted to gray and were kept");
            }
        }
        Downsample.Applied applied = Downsample.apply(doc, options.images(), options.grayscale(), images, fresh);
        changed.addAll(applied.images());
        if (applied.failed() > 0) {
            warnings.add(applied.failed() == 1 ? "1 image could not be re-encoded and was kept as it is"
                    : applied.failed() + " images could not be re-encoded and were kept as they are");
        }
        if (applied.colourKeyed() > 0) {
            warnings.add(applied.colourKeyed() == 1 ? "1 image could not be converted to gray and was kept in colour"
                    : applied.colourKeyed() + " images could not be converted to gray and were kept in colour");
        }
        for (COSBase object : changed) {
            int id = object.getKey() == null ? -1 : index.find(object.getKey());
            if (id >= 0) {
                source.inject(object.getKey(), object);
                recorder.record(id, object, null);
            }
        }
        for (Map.Entry<COSObjectKey, COSBase> e : fresh.created().entrySet()) {
            int id = index.id(e.getKey());
            source.inject(e.getKey(), e.getValue());
            recorder.record(id, e.getValue(), null);
            order.add(e.getKey());
        }
    }

    private void prune() throws IOException {
        List<COSObjectKey> stored = new ArrayList<>();
        for (int id : removals.keySet()) {
            if (index.kind(id) == Index.STREAM) {
                continue;
            }
            if (source.injected(index.key(id))) {
                prune(id, source.load(index.key(id)));
            } else {
                stored.add(index.key(id));
            }
        }
        // Each key gets its own fresh object, but every object stream is unpacked only once
        source.load(stored, (key, fresh) -> prune(index.id(key), fresh));
    }

    private void prune(int id, COSBase fresh) throws IOException {
        Cleanup.apply(fresh, removals.get(id));
        recorder.record(id, fresh, null);
    }

    private record Pending(int node, COSStream stream, Future<Done> plan, boolean windowed, Fonts.Rebuilt font) {}

    private record Done(COSStream stream, Recoder.Plan plan, Fonts.Rebuilt font) {}

    private Future<Done> submit(ExecutorService pool, COSStream s, Recoder.Job job, long limit, Fonts.Work work,
            Recoder.Kind kind) {
        return pool.submit(() -> {
            PdfFiles.stopIfInterrupted();
            Fonts.Rebuilt font = work == null ? null : work.run();
            if (font != null) {
                Recoder.Job smaller = Recoder.prepare(font.stream(), kind, null, brotliBudget);
                if (smaller != null) {
                    return new Done(font.stream(), Recoder.plan(smaller, options.effort(), limit), font);
                }
            }
            return new Done(s, Recoder.plan(job, options.effort(), limit), null);
        });
    }

    private boolean[] reachable(int[] roots) {
        boolean[] seen = new boolean[index.size()];
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        for (int r : roots) {
            if (r >= 0 && !seen[r]) {
                seen[r] = true;
                queue.add(r);
            }
        }
        while (!queue.isEmpty()) {
            int n = queue.poll();
            for (int e : index.edges(n)) {
                if (!seen[e]) {
                    seen[e] = true;
                    queue.add(e);
                }
            }
        }
        return seen;
    }

    private void plan(List<COSObjectKey> order, Roles roles, int[] roots) throws IOException {
        int n = index.size();
        spilled = new int[n];
        digests = new byte[n][];
        java.util.Arrays.fill(spilled, -1);
        MessageDigest sha = sha256();
        int threads = Math.max(1, Math.min(Runtime.getRuntime().availableProcessors(), MAX_THREADS));
        ExecutorService pool = new java.util.concurrent.ForkJoinPool(threads);
        ArrayDeque<Pending> window = new ArrayDeque<>();
        List<Pending> retry = new ArrayList<>();
        boolean[] reached = reachable(roots);
        List<COSObjectKey> streams = new ArrayList<>();
        for (COSObjectKey key : order) {
            int id = index.find(key);
            if (id >= 0 && reached[id] && index.kind(id) == Index.STREAM) {
                streams.add(key);
            }
        }
        try {
            for (COSObjectKey key : streams) {
                PdfFiles.stopIfInterrupted();
                int i = index.find(key);
                if (!(source.load(key) instanceof COSStream stored)) {
                    index.kind(i, Index.MISSING);
                    continue;
                }
                COSStream s = stored;
                if (encryption != null && encryption.encrypts(s) && Encryption.usesCryptFilter(s)) {
                    throw new IOException(
                            "The PDF names crypt filters on its streams, which this optimizer does not write");
                }
                List<Cleanup.Removal> drop = removals.get(i);
                if (drop != null) {
                    Cleanup.apply(s, drop);
                }
                Recoder.Kind kind = kind(i, roles);
                Recoder.Job job = Recoder.prepare(s, kind, kind == Recoder.Kind.IMAGE ? Roles.layout(s) : null,
                        brotliBudget);
                if (job == null) {
                    large(i, s, kind, sha);
                    continue;
                }
                Fonts.Work work = fonts.prepare(i, s, options.effort());
                if (job.raw().length > INLINE_JOB_BYTES || work != null && work.decoded() > WINDOW_DECODED_BYTES) {
                    while (!window.isEmpty()) {
                        finish(window.poll(), sha, retry);
                    }
                    finish(new Pending(i, s, submit(pool, s, job, Recoder.MAX_DECODED_BYTES, work, kind), false,
                            null), sha, retry);
                    continue;
                }
                window.add(new Pending(i, s, submit(pool, s, job, WINDOW_DECODED_BYTES, work, kind), true, null));
                while (window.size() > threads * 2) {
                    finish(window.poll(), sha, retry);
                }
            }
            while (!window.isEmpty()) {
                finish(window.poll(), sha, retry);
            }
            for (Pending p : retry) {
                PdfFiles.stopIfInterrupted();
                Recoder.Job job = Recoder.prepare(p.stream(), kind(p.node(), roles),
                        kind(p.node(), roles) == Recoder.Kind.IMAGE ? Roles.layout(p.stream()) : null, brotliBudget);
                if (job == null) {
                    large(p.node(), p.stream(), kind(p.node(), roles), sha);
                    continue;
                }
                finish(new Pending(p.node(), p.stream(), submit(pool, p.stream(), job, Recoder.MAX_DECODED_BYTES,
                        null, kind(p.node(), roles)), false, p.font()), sha, retry);
            }
        } finally {
            close(pool);
        }
    }

    private Recoder.Kind kind(int i, Roles roles) {
        return index.has(i, Index.METADATA) && (storedMetadata == -2 || storedMetadata == i) ? Recoder.Kind.KEEP
                : roles.startsInDefaultState(i) ? Recoder.Kind.PAGE_CONTENT
                : roles.content.contains(i) ? Recoder.Kind.CONTENT
                : index.has(i, Index.IMAGE) ? Recoder.Kind.IMAGE
                : roles.trueType.contains(i) ? Recoder.Kind.TRUETYPE : Recoder.Kind.OTHER;
    }

    private void finish(Pending p, MessageDigest sha, List<Pending> retry) throws IOException {
        try {
            Done done = p.plan().get();
            Fonts.Rebuilt font = done.font() != null ? done.font() : p.font();
            if (done.plan().data() == null && p.windowed()) {
                retry.add(new Pending(p.node(), done.stream(), null, false, font));
                return;
            }
            if (font != null) {
                fonts.apply(font);
            }
            store(p.node(), done.stream(), done.plan(), sha);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new java.io.InterruptedIOException("Interrupted while optimizing");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException io) {
                throw io;
            }
            if (cause instanceof RuntimeException r) {
                throw r;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw new IOException(cause);
        }
    }

    private boolean large(int i, COSStream s, Recoder.Kind kind, MessageDigest sha) throws IOException {
        Streamed.Result big = Streamed.recode(s, kind, kind == Recoder.Kind.IMAGE ? Roles.layout(s) : null,
                s.getInt(COSName.HEIGHT, -1), spill, sha, options.effort());
        if (big != null) {
            spilled[i] = big.spilled();
            digests[i] = big.digest();
            recorder.record(i, s, big.replace());
            recoded++;
            return true;
        }
        try (InputStream in = s.createRawInputStream()) {
            spilled[i] = spill.put(in, sha);
        }
        digests[i] = sha.digest();
        recorder.record(i, s, Map.of(COSName.LENGTH, COSInteger.get(spill.length(spilled[i]))));
        return false;
    }

    private void store(int i, COSStream s, Recoder.Plan p, MessageDigest sha) throws IOException {
        if (p.data() == null) {
            if (!large(i, s, index.has(i, Index.IMAGE) ? Recoder.Kind.IMAGE : Recoder.Kind.OTHER, sha)) {
                oversized++;
            }
            return;
        }
        spilled[i] = spill.put(p.data());
        digests[i] = sha.digest(p.data());
        boolean wasBrotli = p.recoded() && Filters.brotli(s.getItem(COSName.FILTER))
                && !Filters.brotli(p.replace().get(COSName.FILTER));
        recorder.record(i, s, p.replace());
        if (p.recoded()) {
            recoded++;
        }
        if (wasBrotli) {
            brotli++;
        }
    }

    private void merge(int root, int info) throws IOException {
        int n = index.size();
        long[] signatures = new long[2 * n];
        edgeStart = new int[n + 1];
        for (int i = 0; i < n; i++) {
            int count = 0;
            if (container(index.kind(i))) {
                for (int k = 0; k < index.holeCount(i); k++) {
                    count += index.holeRef(i, k) >= 0 ? 1 : 0;
                }
            }
            edgeStart[i + 1] = edgeStart[i] + count;
        }
        edgeTargets = new int[edgeStart[n]];
        for (int i = 0; i < n; i++) {
            if (container(index.kind(i))) {
                int at = edgeStart[i];
                for (int k = 0; k < index.holeCount(i); k++) {
                    if (index.holeRef(i, k) >= 0) {
                        edgeTargets[at++] = index.holeRef(i, k);
                    }
                }
            }
        }
        boolean[] mergeable = new boolean[n];
        MessageDigest sha = sha256();
        for (int i = 0; i < n; i++) {
            if ((i & 4095) == 0) {
                PdfFiles.stopIfInterrupted();
            }
            byte kind = index.kind(i);
            byte[] body = index.bytes(i);
            sha.update(kind);
            length(sha, body == null ? -1 : body.length);
            if (body != null) {
                sha.update(body);
            }
            length(sha, index.holeCount(i));
            for (int k = 0; k < index.holeCount(i); k++) {
                length(sha, index.holeAt(i, k));
                sha.update((byte) (index.holeRef(i, k) < 0 ? 1 : 0));
            }
            byte[][] strings = index.strings(i);
            length(sha, strings == null ? -1 : strings.length);
            if (strings != null) {
                for (byte[] s : strings) {
                    length(sha, s.length);
                    sha.update(s);
                }
            }
            length(sha, digests == null || digests[i] == null ? -1 : digests[i].length);
            if (digests != null && digests[i] != null) {
                sha.update(digests[i]);
            }
            java.nio.ByteBuffer digest = java.nio.ByteBuffer.wrap(sha.digest());
            signatures[2 * i] = digest.getLong();
            signatures[2 * i + 1] = digest.getLong();
            mergeable[i] = i != root && i != info && (index.has(i, Index.VALUE_LIKE) || kind == Index.STREAM
                    || kind == Index.SCALAR || kind == Index.MISSING || kind == Index.UNSEEN);
        }
        rep = Merge.representatives(signatures, edgeStart, edgeTargets, mergeable);
    }

    private static void length(MessageDigest sha, int value) {
        sha.update((byte) (value >>> 24));
        sha.update((byte) (value >>> 16));
        sha.update((byte) (value >>> 8));
        sha.update((byte) value);
    }

    private void liveness(int root, int info, Set<Integer> indirect) {
        int n = index.size();
        live = new boolean[n];
        int[] refs = new int[n];
        int[] queue = new int[n];
        int head = 0;
        int tail = 0;
        live[root] = true;
        queue[tail++] = root;
        if (info >= 0 && !live[info]) {
            live[info] = true;
            queue[tail++] = info;
        }
        while (head < tail) {
            int r = queue[head++];
            for (int e = edgeStart[r]; e < edgeStart[r + 1]; e++) {
                int t = rep[edgeTargets[e]];
                refs[t]++;
                if (!live[t]) {
                    live[t] = true;
                    queue[tail++] = t;
                }
            }
        }
        inline = new boolean[n];
        for (int i = 0; i < n; i++) {
            byte kind = index.kind(i);
            inline[i] = live[i] && refs[i] == 1 && i != root && i != info && (kind == Index.DICT || kind == Index.ARRAY)
                    && index.has(i, Index.VALUE_LIKE) && !indirect.contains(i);
        }
        boolean[] onPath = new boolean[n];
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int i = 0; i < n; i++) {
                if (live[i] && !inline[i] && container(index.kind(i))) {
                    changed |= demote(i, onPath);
                }
            }
        }
    }

    private boolean demote(int top, boolean[] onPath) {
        boolean changed = false;
        ArrayDeque<int[]> stack = new ArrayDeque<>();
        stack.push(new int[] {top, 0, 0});
        onPath[top] = true;
        while (!stack.isEmpty()) {
            int[] frame = stack.peek();
            int node = frame[0];
            if (frame[1] >= edgeStart[node + 1] - edgeStart[node]) {
                onPath[node] = false;
                stack.pop();
                continue;
            }
            int t = rep[edgeTargets[edgeStart[node] + frame[1]++]];
            if (!inline[t]) {
                continue;
            }
            if (onPath[t] || frame[2] + 1 > MAX_INLINE_DEPTH) {
                inline[t] = false;
                changed = true;
                continue;
            }
            onPath[t] = true;
            stack.push(new int[] {t, 0, frame[2] + 1});
        }
        return changed;
    }

    private void emit(int node, Bytes out, int number, int depth) throws IOException {
        byte[] body = index.bytes(node);
        if (body == null) {
            out.write(NULL);
            return;
        }
        int holes = index.holeCount(node);
        byte[][] strings = index.strings(node);
        int pos = 0;
        int string = 0;
        for (int k = 0; k < holes; k++) {
            int at = index.holeAt(node, k);
            out.write(body, pos, at - pos);
            pos = at;
            int start = out.size();
            int ref = index.holeRef(node, k);
            if (ref < 0) {
                byte[] raw = strings[string++];
                Lexical.string(encryption != null && number > 0 ? encryption.string(raw, number) : raw, out);
            } else {
                substitute(ref, out, number, depth);
            }
            space(out, start, body, pos);
        }
        out.write(body, pos, body.length - pos);
    }

    private void substitute(int target, Bytes out, int number, int depth) throws IOException {
        int t = rep[target];
        byte kind = index.kind(t);
        boolean regularBefore = endsAfterRegular(out);
        if (kind == Index.SCALAR || inline[t] && depth < MAX_INLINE_DEPTH * 2) {
            byte[] body = index.bytes(t);
            if (regularBefore && body != null && body.length > 0 && Lexical.regular(body[0] & 0xFF)) {
                out.write(' ');
            }
            emit(t, out, number, depth + 1);
            return;
        }
        if (regularBefore) {
            out.write(' ');
        }
        if (container(kind) && numbers[t] > 0) {
            out.ascii(numbers[t] + " 0 R");
        } else {
            out.write(NULL);
        }
    }

    private static void space(Bytes out, int start, byte[] body, int pos) {
        if (out.size() > start && pos < body.length && endsAfterRegular(out) && Lexical.regular(body[pos] & 0xFF)) {
            out.write(' ');
        }
    }

    private static boolean endsAfterRegular(Bytes out) {
        if (out.size() == 0) {
            return false;
        }
        int last = out.at(out.size() - 1) & 0xFF;
        return Lexical.regular(last) || last == '/';
    }

    // Linearization (fast web view) categories, in precedence order. Mirrors the reference
    // model: an object reached from several users keeps the category decided by the fold rules
    // below, which is what makes page groups and shared entries contiguous in the output.
    private static final int C_ROOT = 0;
    private static final int C_OPEN = 1;
    private static final int C_FP_SHARED = 2;
    private static final int C_FP_PRIVATE = 3;
    private static final int C_OP_SHARED = 4;
    private static final int C_OP_PRIVATE = 5;
    private static final int C_THUMB_SHARED = 6;
    private static final int C_THUMB_PRIVATE = 7;
    private static final int C_PAGES_OBJ = 8;
    private static final int C_OUTLINES_OBJ = 9;
    private static final int C_OUTLINES = 10;
    private static final int C_OTHER = 11;

    private static final class LinPlan {
        List<Integer> part4;
        List<Integer> part6;
        List<List<Integer>> part7Groups;
        List<Integer> part8;
        List<Integer> part9;
        List<Integer> pageReps;
        List<List<Integer>> pageSharedIds;
        int[] pageNobjects;
        List<Integer> sharedReps;
        boolean outlinesFirst;
        int outlinesFirstRep = -1;
        int outlinesCount;
        int[] numbers;
        int linNum;
        int hintNum;
        int sizeFirst;
        int sizeSecond;
        int secondEnd;
    }

    private record LinPass(long firstXref, long hintInsert, long part6End, long mainXref,
            long mainNewline, long total) {}

    private record LinValues(long fileSize, long hintOffset, long hintLength, long firstEnd,
            long trailerNewline, long mainPrev) {}

    private final class LinPlanner {
        private final int[] linCat;
        private final int[] linPage;
        private final boolean[] reachedRep;
        private final List<TreeSet<Integer>> pageReached = new ArrayList<>();

        LinPlanner() {
            int n = index.size();
            linCat = new int[n];
            linPage = new int[n];
            reachedRep = new boolean[n];
            java.util.Arrays.fill(linCat, C_OTHER);
            java.util.Arrays.fill(linPage, -1);
        }

        private record Frame(COSBase value, boolean top, int userCat, int userPage,
                boolean pageUser) {}

        private void fold(int repId, int otherCat, int otherPage, boolean top) {
            int cat = otherCat;
            if (top && cat == C_OUTLINES) {
                cat = C_OUTLINES_OBJ;
            }
            int thisCat = linCat[repId];
            int thisPage = linPage[repId];
            int min = Math.min(thisCat, cat);
            int max = Math.max(thisCat, cat);
            linPage[repId] = thisPage <= 0 || otherPage <= 0 ? Math.max(thisPage, otherPage)
                    : Math.min(thisPage, otherPage);
            int folded;
            if (min <= C_FP_SHARED) {
                folded = min;
            } else if (min == C_FP_PRIVATE) {
                folded = max == C_OP_PRIVATE || max == C_OP_SHARED ? C_FP_SHARED : C_FP_PRIVATE;
            } else if (min == C_OP_SHARED) {
                folded = C_OP_SHARED;
            } else if (min == C_OP_PRIVATE) {
                folded = max == C_OP_PRIVATE && thisPage != otherPage ? C_OP_SHARED
                        : C_OP_PRIVATE;
            } else if (min == C_THUMB_SHARED) {
                folded = C_THUMB_SHARED;
            } else if (min == C_THUMB_PRIVATE) {
                folded = max == C_THUMB_PRIVATE && thisPage != otherPage ? C_THUMB_SHARED
                        : C_THUMB_PRIVATE;
            } else {
                folded = min;
            }
            linCat[repId] = folded;
        }

        private void pushChildren(ArrayDeque<Frame> stack, COSBase base, Frame frame,
                boolean isPageNode) {
            if (base instanceof COSArray array) {
                for (int i = array.size() - 1; i >= 0; i--) {
                    stack.push(new Frame(array.get(i), false, frame.userCat(), frame.userPage(),
                            frame.pageUser()));
                }
            } else if (base instanceof COSDictionary dict) {
                List<Map.Entry<COSName, COSBase>> entries = new ArrayList<>(dict.entrySet());
                for (int i = entries.size() - 1; i >= 0; i--) {
                    Map.Entry<COSName, COSBase> e = entries.get(i);
                    if (isPageNode && COSName.PARENT.equals(e.getKey())) {
                        continue;
                    }
                    if (isPageNode && THUMB.equals(e.getKey())) {
                        stack.push(new Frame(e.getValue(), false, C_THUMB_PRIVATE,
                                frame.userPage(), false));
                    } else {
                        stack.push(new Frame(e.getValue(), false, frame.userCat(),
                                frame.userPage(), frame.pageUser()));
                    }
                }
            }
        }

        private void traverse(COSBase start, int userCat, int userPage, boolean pageUser,
                int collectPage, Set<Integer> visited) throws IOException {
            ArrayDeque<Frame> stack = new ArrayDeque<>();
            stack.push(new Frame(start, true, userCat, userPage, pageUser));
            long guard = 0;
            while (!stack.isEmpty()) {
                if (++guard > 50_000_000L) {
                    throw new IllegalStateException("linearization traversal too large");
                }
                Frame frame = stack.pop();
                COSBase value = frame.value();
                if (value instanceof COSObject ref) {
                    COSObjectKey key = ref.getKey();
                    if (key == null) {
                        continue;
                    }
                    int id = index.find(key);
                    if (id < 0 || !visited.add(id)) {
                        continue;
                    }
                    COSBase resolved = source.load(key);
                    int hops = 0;
                    while (resolved instanceof COSObject chained && chained.getKey() != null
                            && ++hops < 16) {
                        resolved = source.load(chained.getKey());
                    }
                    boolean isPageNode = false;
                    if (!(resolved instanceof COSStream) && resolved instanceof COSDictionary dict) {
                        COSName type = dict.getCOSName(COSName.TYPE);
                        if (COSName.PAGE.equals(type)) {
                            if (!frame.top()) {
                                continue;
                            }
                            isPageNode = true;
                        } else if (frame.pageUser() && COSName.PAGES.equals(type)) {
                            continue;
                        }
                    }
                    int repId = rep[id];
                    fold(repId, frame.userCat(), frame.userPage(), frame.top());
                    reachedRep[repId] = true;
                    if (frame.pageUser() && collectPage >= 0) {
                        pageReached.get(collectPage).add(repId);
                    }
                    pushChildren(stack, resolved, frame, isPageNode);
                } else {
                    pushChildren(stack, value, frame, false);
                }
            }
        }

        private COSDictionary resolveDict(COSBase value) throws IOException {
            if (value instanceof COSDictionary dict) {
                return dict;
            }
            if (value instanceof COSObject ref && ref.getKey() != null) {
                COSBase resolved = source.load(ref.getKey());
                return resolved instanceof COSDictionary dict ? dict : null;
            }
            return null;
        }

        private void inheritedResources(COSObjectKey pageKey, int userCat, int userPage,
                int collectPage, Set<Integer> visited) throws IOException {
            COSDictionary current = resolveDict(source.load(pageKey));
            if (current == null) {
                return;
            }
            Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            for (int depth = 0; depth < 512; depth++) {
                COSDictionary ancestor = resolveDict(current.getItem(COSName.PARENT));
                if (ancestor == null) {
                    return;
                }
                if (!seen.add(ancestor)) {
                    return;
                }
                COSBase resources = ancestor.getItem(COSName.RESOURCES);
                if (resources != null) {
                    traverse(resources, userCat, userPage, true, collectPage, visited);
                }
                current = ancestor;
            }
            throw new IllegalStateException("page tree too deep to linearize");
        }

        private int repOf(COSBase value) throws IOException {
            if (value instanceof COSObject ref && ref.getKey() != null) {
                int id = index.find(ref.getKey());
                return id < 0 ? -1 : rep[id];
            }
            return -1;
        }

        private List<Integer> byCategory(int cat) {
            List<Integer> found = new ArrayList<>();
            for (int i = 0; i < index.size(); i++) {
                if (rep[i] == i && live[i] && container(index.kind(i)) && linCat[i] == cat) {
                    found.add(i);
                }
            }
            return found;
        }

        private static int rootKeyCategory(COSName key) {
            if (COSName.PAGES.equals(key)) {
                return C_PAGES_OBJ;
            }
            if (OUTLINES.equals(key)) {
                return C_OUTLINES;
            }
            if (COSName.getPDFName("ViewerPreferences").equals(key)
                    || PAGE_MODE.equals(key) || COSName.getPDFName("Threads").equals(key)
                    || COSName.getPDFName("OpenAction").equals(key)
                    || COSName.getPDFName("AcroForm").equals(key)) {
                return C_OPEN;
            }
            return C_OTHER;
        }

        LinPlan plan(PDDocument doc, int rootRep, COSDictionary trailer) throws IOException {
            List<COSObject> pageRefs = new ArrayList<>();
            List<COSObjectKey> pageKeys = new ArrayList<>();
            for (PDPage page : doc.getPages()) {
                COSDictionary pageDict = page.getCOSObject();
                if (pageDict == null || pageDict.getKey() == null) {
                    return null;
                }
                pageRefs.add(new COSObject(pageDict, pageDict.getKey()));
                pageKeys.add(pageDict.getKey());
            }
            int npages = pageRefs.size();
            if (npages == 0) {
                return null;
            }
            LinPlan plan = new LinPlan();
            plan.pageReps = new ArrayList<>();
            Set<Integer> seenPages = new HashSet<>();
            for (COSObjectKey key : pageKeys) {
                int id = index.find(key);
                if (id < 0) {
                    return null;
                }
                int pageRep = rep[id];
                if (!live[pageRep] || !container(index.kind(pageRep)) || !seenPages.add(pageRep)) {
                    return null;
                }
                plan.pageReps.add(pageRep);
                pageReached.add(new TreeSet<>());
            }
            for (int i = 0; i < npages; i++) {
                int cat = i == 0 ? C_FP_PRIVATE : C_OP_PRIVATE;
                Set<Integer> visited = new HashSet<>();
                traverse(pageRefs.get(i), cat, i, true, i, visited);
                inheritedResources(pageKeys.get(i), cat, i, i, visited);
            }
            for (Map.Entry<COSName, COSBase> e : trailer.entrySet()) {
                if (COSName.ROOT.equals(e.getKey())) {
                    continue;
                }
                int cat = COSName.ENCRYPT.equals(e.getKey()) ? C_OPEN : C_OTHER;
                traverse(e.getValue(), cat, -1, false, -1, new HashSet<>());
            }
            COSDictionary catalog = resolveDict(source.load(index.key(rootRep)));
            if (catalog == null) {
                return null;
            }
            for (Map.Entry<COSName, COSBase> e : catalog.entrySet()) {
                traverse(e.getValue(), rootKeyCategory(e.getKey()), -1, false, -1,
                        new HashSet<>());
            }
            fold(rootRep, C_ROOT, -1, true);
            reachedRep[rootRep] = true;
            for (int i = 0; i < index.size(); i++) {
                if (reachedRep[i] && live[i] && !container(index.kind(i))) {
                    return null;
                }
            }
            boolean[] placed = new boolean[index.size()];
            java.util.function.Consumer<List<Integer>> mark = list -> {
                for (int r : list) {
                    placed[r] = true;
                }
            };
            plan.part4 = new ArrayList<>();
            plan.part4.add(rootRep);
            for (int r : byCategory(C_OPEN)) {
                if (r != rootRep) {
                    plan.part4.add(r);
                }
            }
            if (linCat[rootRep] != C_ROOT || linCat[plan.pageReps.get(0)] != C_FP_PRIVATE) {
                return null;
            }
            plan.outlinesFirst = COSName.getPDFName("UseOutlines")
                    .equals(catalog.getCOSName(PAGE_MODE)) && catalog.containsKey(OUTLINES);
            plan.part6 = new ArrayList<>();
            plan.part6.add(plan.pageReps.get(0));
            for (int r : byCategory(C_FP_PRIVATE)) {
                if (r != plan.pageReps.get(0)) {
                    plan.part6.add(r);
                }
            }
            plan.part6.addAll(byCategory(C_FP_SHARED));
            // The outline hint table is required whenever outline objects exist, wherever they
            // are placed (part 6 for /UseOutlines, part 9 otherwise); only the placement differs.
            List<Integer> outlinesObj = byCategory(C_OUTLINES_OBJ);
            List<Integer> outlines = byCategory(C_OUTLINES);
            if (!outlinesObj.isEmpty()) {
                plan.outlinesFirstRep = outlinesObj.get(0);
            } else if (!outlines.isEmpty()) {
                plan.outlinesFirstRep = outlines.get(0);
            }
            plan.outlinesCount = outlinesObj.size() + outlines.size();
            if (plan.outlinesFirst) {
                plan.part6.addAll(outlinesObj);
                plan.part6.addAll(outlines);
            }
            plan.part7Groups = new ArrayList<>();
            for (int i = 1; i < npages; i++) {
                int pageRep = plan.pageReps.get(i);
                if (linCat[pageRep] != C_OP_PRIVATE || linPage[pageRep] != i) {
                    return null;
                }
                List<Integer> group = new ArrayList<>();
                group.add(pageRep);
                for (int r = 0; r < index.size(); r++) {
                    if (rep[r] == r && live[r] && container(index.kind(r))
                            && linCat[r] == C_OP_PRIVATE && linPage[r] == i && r != pageRep) {
                        group.add(r);
                    }
                }
                plan.part7Groups.add(group);
            }
            plan.part8 = byCategory(C_OP_SHARED);
            plan.part9 = new ArrayList<>(byCategory(C_PAGES_OBJ));
            for (int i = 0; i < npages; i++) {
                COSDictionary pageDict = resolveDict(source.load(pageKeys.get(i)));
                int thumbRep = pageDict == null ? -1 : repOf(pageDict.getItem(THUMB));
                if (thumbRep >= 0 && linCat[thumbRep] == C_THUMB_PRIVATE
                        && linPage[thumbRep] == i) {
                    plan.part9.add(thumbRep);
                    for (int r : byCategory(C_THUMB_PRIVATE)) {
                        if (linPage[r] == i && r != thumbRep) {
                            plan.part9.add(r);
                        }
                    }
                }
            }
            plan.part9.addAll(byCategory(C_THUMB_SHARED));
            if (!plan.outlinesFirst) {
                plan.part9.addAll(outlinesObj);
                plan.part9.addAll(outlines);
            }
            plan.part9.addAll(byCategory(C_OTHER));
            mark.accept(plan.part4);
            mark.accept(plan.part6);
            for (List<Integer> group : plan.part7Groups) {
                mark.accept(group);
            }
            mark.accept(plan.part8);
            mark.accept(plan.part9);
            List<Integer> tail = new ArrayList<>();
            int liveContainers = 0;
            for (int i = 0; i < index.size(); i++) {
                if (rep[i] == i && live[i] && container(index.kind(i))) {
                    liveContainers++;
                    if (!placed[i]) {
                        if (linCat[i] != C_OTHER) {
                            return null;
                        }
                        tail.add(i);
                    }
                }
            }
            Set<Integer> placedOnce = new HashSet<>();
            int placedCount = 0;
            List<List<Integer>> allParts = new ArrayList<>();
            allParts.add(plan.part4);
            allParts.add(plan.part6);
            allParts.addAll(plan.part7Groups);
            allParts.add(plan.part8);
            allParts.add(plan.part9);
            allParts.add(tail);
            for (List<Integer> part : allParts) {
                for (int r : part) {
                    if (!placedOnce.add(r)) {
                        return null;
                    }
                    placedCount++;
                }
            }
            if (placedCount != liveContainers) {
                return null;
            }
            plan.part9.addAll(tail);
            plan.sharedReps = new ArrayList<>(plan.part6);
            plan.sharedReps.addAll(plan.part8);
            int[] sharedIndex = new int[index.size()];
            java.util.Arrays.fill(sharedIndex, -1);
            for (int i = 0; i < plan.sharedReps.size(); i++) {
                sharedIndex[plan.sharedReps.get(i)] = i;
            }
            plan.pageSharedIds = new ArrayList<>();
            plan.pageSharedIds.add(List.of());
            for (int i = 1; i < npages; i++) {
                List<Integer> ids = new ArrayList<>();
                for (int r : pageReached.get(i)) {
                    if (linCat[r] == C_FP_SHARED || linCat[r] == C_OP_SHARED) {
                        if (sharedIndex[r] < 0) {
                            return null;
                        }
                        ids.add(sharedIndex[r]);
                    }
                }
                plan.pageSharedIds.add(ids);
            }
            plan.pageNobjects = new int[npages];
            plan.pageNobjects[0] = plan.part6.size();
            for (int i = 1; i < npages; i++) {
                plan.pageNobjects[i] = plan.part7Groups.get(i - 1).size();
            }
            plan.numbers = new int[index.size()];
            int next = 1;
            for (List<Integer> group : plan.part7Groups) {
                for (int r : group) {
                    plan.numbers[r] = next++;
                }
            }
            for (int r : plan.part8) {
                plan.numbers[r] = next++;
            }
            for (int r : plan.part9) {
                plan.numbers[r] = next++;
            }
            plan.secondEnd = next - 1;
            plan.sizeSecond = next;
            plan.linNum = next++;
            for (int r : plan.part4) {
                plan.numbers[r] = next++;
            }
            plan.hintNum = next++;
            for (int r : plan.part6) {
                plan.numbers[r] = next++;
            }
            plan.sizeFirst = next;
            return plan;
        }
    }

    private LinPlan planLinearized(PDDocument doc, int rootRep, COSDictionary trailer)
            throws IOException {
        return new LinPlanner().plan(doc, rootRep, trailer);
    }

    private static String pad(long value) {
        return pad(value, 20);
    }

    private static String pad(long value, int width) {
        String digits = Long.toString(value);
        return digits.length() >= width ? digits : "0".repeat(width - digits.length()) + digits;
    }

    private HintTable.Built hintFor(LinPlan plan, long[] offsets, long[] lengths) throws IOException {
        int npages = plan.pageReps.size();
        List<HintTable.PageHint> pages = new ArrayList<>();
        for (int i = 0; i < npages; i++) {
            int firstNum = plan.numbers[plan.pageReps.get(i)];
            int count = plan.pageNobjects[i];
            long length = 0;
            for (int k = 0; k < count; k++) {
                int num = firstNum + k;
                if (num < 1 || num >= lengths.length || lengths[num] == 0) {
                    throw new IOException("linearization page group is not contiguous");
                }
                length += lengths[num];
            }
            pages.add(new HintTable.PageHint(count, length,
                    i == 0 ? List.of() : plan.pageSharedIds.get(i)));
        }
        List<Long> sharedLengths = new ArrayList<>();
        for (int r : plan.sharedReps) {
            long len = lengths[plan.numbers[r]];
            if (len == 0) {
                throw new IOException("linearization shared object has no written length");
            }
            sharedLengths.add(len);
        }
        int firstSharedObj = plan.part8.isEmpty() ? 0 : plan.numbers[plan.part8.get(0)];
        long firstSharedOffset = plan.part8.isEmpty() ? 0 : offsets[firstSharedObj];
        HintTable.Generic outline = null;
        if (plan.outlinesCount > 0 && plan.outlinesFirstRep >= 0) {
            int firstNum = plan.numbers[plan.outlinesFirstRep];
            long groupLength = 0;
            for (int k = 0; k < plan.outlinesCount; k++) {
                int num = firstNum + k;
                if (num < 1 || num >= lengths.length || lengths[num] == 0) {
                    throw new IOException("linearization outlines group is not contiguous");
                }
                groupLength += lengths[num];
            }
            outline = new HintTable.Generic(firstNum, offsets[firstNum], plan.outlinesCount,
                    groupLength);
        }
        return HintTable.build(pages, offsets[plan.numbers[plan.pageReps.get(0)]],
                sharedLengths, firstSharedObj, firstSharedOffset, plan.part6.size(), outline);
    }

    private byte[] hintObject(int number, HintTable.Built built) throws IOException {
        byte[] compressed = Deflate.best(built.content(),
                options.effort() == PdfOptimizer.Effort.MAX ? PdfOptimizer.Effort.MAX
                        : PdfOptimizer.Effort.FAST);
        Bytes b = new Bytes(compressed.length + 160);
        b.ascii(number + " 0 obj\n<< /Filter /FlateDecode /S " + built.sharedOffset()
                + (built.outlineOffset() >= 0 ? " /O " + built.outlineOffset() : "")
                + " /Length " + compressed.length + " >>stream\n");
        b.write(compressed);
        b.ascii("\nendstream\nendobj\n");
        return b.toByteArray();
    }

    private void xrefSection(CountingOutput out, int first, int last, boolean pass1,
            LinPlan plan, long[] pass1Offsets, long hintInsert, long hintLength)
            throws IOException {
        out.ascii("xref\n" + first + " " + (last - first + 1) + "\n");
        for (int num = first; num <= last; num++) {
            long offset = 0;
            if (!pass1) {
                if (num == plan.hintNum) {
                    offset = hintInsert;
                } else {
                    offset = pass1Offsets[num];
                    if (offset >= hintInsert) {
                        offset += hintLength;
                    }
                }
            }
            out.ascii(pad(offset, 10) + " 00000 n\r\n");
        }
    }

    private LinPass linPass(CountingOutput out, float version, int root, int info, String idPart,
            LinPlan plan, LinValues values, byte[] hintObject, long[] offsets, long[] lengths,
            long[] pass1Offsets) throws IOException {
        boolean pass1 = values == null;
        out.ascii(versionHeader(Math.max(version, 1.4f)));
        out.write(new byte[] {'%', (byte) 0xE2, (byte) 0xE3, (byte) 0xCF, (byte) 0xD3, '\n'});
        String linDict = "<< /Linearized 1 /L " + pad(pass1 ? 0 : values.fileSize())
                + " /H [ " + pad(pass1 ? 0 : values.hintOffset()) + " "
                + pad(pass1 ? 0 : values.hintLength()) + " ] /O "
                + pad(pass1 ? 0 : plan.numbers[plan.pageReps.get(0)]) + " /E "
                + pad(pass1 ? 0 : values.firstEnd()) + " /N " + pad(plan.pageReps.size())
                + " /T " + pad(pass1 ? 0 : values.trailerNewline()) + " >>";
        offsets[plan.linNum] = out.position();
        out.ascii(plan.linNum + " 0 obj\n" + linDict + "\nendobj\n");
        long firstXref = out.position();
        xrefSection(out, plan.linNum, plan.sizeFirst - 1, pass1, plan, pass1Offsets,
                pass1 ? 0 : values.hintOffset(), pass1 ? 0 : values.hintLength());
        out.ascii("trailer\n<<" + trailerHead(plan.sizeFirst, root, info, 0) + "/Prev "
                + pad(pass1 ? 0 : values.mainPrev()) + idPart + " >>\nstartxref\n0\n%%EOF\n");
        writePlain(out, plan.part4, offsets, lengths);
        long hintInsert = out.position();
        if (!pass1) {
            offsets[plan.hintNum] = out.position();
            out.write(hintObject);
        }
        writePlain(out, plan.part6, offsets, lengths);
        long part6End = out.position();
        for (List<Integer> group : plan.part7Groups) {
            writePlain(out, group, offsets, lengths);
        }
        writePlain(out, plan.part8, offsets, lengths);
        writePlain(out, plan.part9, offsets, lengths);
        long mainXref = out.position();
        String head = "xref\n0 " + plan.sizeSecond + "\n";
        long mainNewline = mainXref + head.length() - 1;
        out.ascii(head);
        out.ascii("0000000000 65535 f\r\n");
        for (int num = 1; num <= plan.secondEnd; num++) {
            out.ascii(pass1 ? "0000000000 00000 n\r\n" : pad(offsets[num], 10) + " 00000 n\r\n");
        }
        out.ascii("trailer\n<< /Size " + plan.sizeSecond + idPart + " >>\n");
        out.ascii("startxref\n" + firstXref + "\n%%EOF\n");
        return new LinPass(firstXref, hintInsert, part6End, mainXref, mainNewline,
                out.position());
    }

    private int writeLinearized(CountingOutput out, float version, int root, int info,
            COSArray id, LinPlan plan) throws IOException {
        Bytes trailerIdBytes = trailerId(id);
        String idPart = trailerIdBytes.size() > 0 ? "/ID"
                + new String(trailerIdBytes.toByteArray(),
                        java.nio.charset.StandardCharsets.ISO_8859_1) : "";
        long[] offsets = new long[plan.sizeFirst];
        long[] lengths = new long[plan.sizeFirst];
        LinPass first = linPass(new CountingOutput(OutputStream.nullOutputStream()), version,
                root, info, idPart, plan, null, null, offsets, lengths, null);
        HintTable.Built built = hintFor(plan, offsets, lengths);
        byte[] hintObject = hintObject(plan.hintNum, built);
        long hintLength = hintObject.length;
        LinValues values = new LinValues(first.total() + hintLength, first.hintInsert(),
                hintLength, first.part6End() + hintLength, first.mainNewline() + hintLength,
                first.mainXref() + hintLength);
        long[] offsets2 = new long[plan.sizeFirst];
        LinPass second = linPass(out, version, root, info, idPart, plan, values, hintObject,
                offsets2, null, offsets);
        if (second.total() != values.fileSize()) {
            throw new IOException("linearized output size mismatch: expected " + values.fileSize()
                    + " but wrote " + second.total());
        }
        out.flush();
        return plan.sizeFirst - 1;
    }

    private int write(CountingOutput out, float version, boolean objectStreams, int root, int info, COSArray id)
            throws IOException {
        int n = index.size();
        List<Integer> packed = new ArrayList<>();
        List<Integer> plain = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (!live[i] || inline[i] || !container(index.kind(i))) {
                continue;
            }
            if (index.kind(i) == Index.STREAM || !objectStreams) {
                plain.add(i);
            } else {
                packed.add(i);
            }
        }
        packed.sort(Comparator.comparing((Integer i) -> index.group(i) == null ? "" : index.group(i))
                .thenComparingInt(i -> i));
        numbers = new int[n];
        int containers = (packed.size() + OBJECTS_PER_STREAM - 1) / OBJECTS_PER_STREAM;
        int firstContainer = packed.size() + 1;
        int next = number(packed, plain, containers);
        int encryptNumber = encryption != null ? next++ : 0;
        int xrefNumber = objectStreams ? next++ : 0;
        int size = next;
        long[] offsets = new long[size];
        int[] containerOf = new int[size];
        int[] indexIn = new int[size];
        out.ascii(versionHeader(version));
        out.write(new byte[] {'%', (byte) 0xE2, (byte) 0xE3, (byte) 0xCF, (byte) 0xD3, '\n'});
        writePlain(out, plain, offsets, null);
        writeObjectStreams(out, packed, containers, firstContainer, offsets, containerOf, indexIn);
        if (encryption != null) {
            writeEncryptDict(out, encryptNumber, offsets);
        }
        Bytes trailerId = trailerId(id);
        String head = trailerHead(size, root, info, encryptNumber);
        if (objectStreams) {
            xrefStream(out, size, xrefNumber, offsets, containerOf, indexIn, head, trailerId);
        } else {
            xrefTable(out, size, offsets, head, trailerId);
        }
        out.flush();
        return size - 1;
    }

    private int number(List<Integer> packed, List<Integer> plain, int containers) {
        int next = 1;
        for (int i : packed) {
            numbers[i] = next++;
        }
        next += containers;
        for (int i : plain) {
            numbers[i] = next++;
        }
        return next;
    }

    private void writePlain(CountingOutput out, List<Integer> plain, long[] offsets, long[] lengths)
            throws IOException {
        Bytes b = new Bytes(1 << 16);
        int written = 0;
        for (int i : plain) {
            if ((++written & 255) == 0) {
                PdfFiles.stopIfInterrupted();
            }
            int number = numbers[i];
            long objStart = out.position();
            offsets[number] = objStart;
            b.reset();
            b.ascii(number + " 0 obj\n");
            emit(i, b, number, 0);
            if (index.kind(i) == Index.STREAM) {
                if (encryption == null) {
                    b.ascii("stream\n");
                    b.writeTo(out);
                    spill.copy(spilled[i], out);
                } else {
                    int length = spill.length(spilled[i]);
                    boolean encrypted = encryption.encrypts(index.has(i, Index.METADATA));
                    long stored = encrypted ? encryption.encryptedLength(length) : length;
                    byte[] dict = b.toByteArray();
                    b.reset();
                    b.write(lengthReplaced(dict, length, stored));
                    b.ascii("stream\n");
                    b.writeTo(out);
                    long start = out.position();
                    if (encrypted) {
                        try (OutputStream c = encryption.encrypting(out, number)) {
                            spill.copy(spilled[i], c);
                        }
                    } else {
                        spill.copy(spilled[i], out);
                    }
                    if (out.position() - start != stored) {
                        throw new IOException("A stream was encrypted to " + (out.position() - start)
                                + " bytes where " + stored + " were expected");
                    }
                }
                out.ascii("\nendstream\nendobj\n");
            } else {
                b.ascii("\nendobj\n");
                b.writeTo(out);
            }
            if (lengths != null) {
                lengths[number] = out.position() - objStart;
            }
        }
    }

    private void writeObjectStreams(CountingOutput out, List<Integer> packed, int containers, int firstContainer,
            long[] offsets, int[] containerOf, int[] indexIn) throws IOException {
        ExecutorService pool = containers > 1 && Runtime.getRuntime().availableProcessors() > 1
                ? Executors.newFixedThreadPool(Math.min(MAX_THREADS, Runtime.getRuntime().availableProcessors()),
                        Thread.ofPlatform().name("pdf-optimize-pack-", 0).daemon().factory()) : null;
        try {
            ArrayDeque<Future<byte[]>> queue = new ArrayDeque<>();
            ArrayDeque<int[]> meta = new ArrayDeque<>();
            for (int c = 0; c <= containers; c++) {
                if (c < containers) {
                    PdfFiles.stopIfInterrupted();
                    Bytes body = new Bytes(1 << 16);
                    StringBuilder idx = new StringBuilder();
                    int from = c * OBJECTS_PER_STREAM;
                    int to = Math.min(packed.size(), from + OBJECTS_PER_STREAM);
                    for (int k = from; k < to; k++) {
                        int node = packed.get(k);
                        if (k > from) {
                            idx.append(' ');
                            if (body.size() > 0 && Lexical.regular(body.at(body.size() - 1) & 0xFF)) {
                                body.write(' ');
                            }
                        }
                        idx.append(numbers[node]).append(' ').append(body.size());
                        containerOf[numbers[node]] = firstContainer + c;
                        indexIn[numbers[node]] = k - from;
                        emit(node, body, 0, 0);
                    }
                    idx.append('\n');
                    Bytes raw = new Bytes(idx.length() + body.size());
                    raw.ascii(idx.toString());
                    body.writeTo(raw);
                    byte[] data = raw.toByteArray();
                    int number = firstContainer + c;
                    java.util.concurrent.Callable<byte[]> job = () -> {
                        PdfFiles.stopIfInterrupted();
                        byte[] z = Deflate.best(data, options.effort());
                        return encryption != null ? encryption.encrypt(z, number) : z;
                    };
                    queue.add(pool != null ? pool.submit(job) : java.util.concurrent.CompletableFuture
                            .completedFuture(job.call()));
                    meta.add(new int[] {number, to - from, idx.length()});
                }
                while (!queue.isEmpty() && (c == containers || queue.size() > 2 * MAX_THREADS)) {
                    byte[] data = get(queue.poll());
                    int[] m = meta.poll();
                    offsets[m[0]] = out.position();
                    out.ascii(m[0] + " 0 obj\n<</Type/ObjStm/N " + m[1] + "/First " + m[2]
                            + "/Filter/FlateDecode/Length " + data.length + ">>stream\n");
                    out.write(data);
                    out.ascii("\nendstream\nendobj\n");
                }
            }
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(e);
        } finally {
            if (pool != null) {
                close(pool);
            }
        }
    }

    private void writeEncryptDict(CountingOutput out, int encryptNumber, long[] offsets) throws IOException {
        offsets[encryptNumber] = out.position();
        Bytes e = new Bytes(512);
        e.ascii(encryptNumber + " 0 obj\n");
        new Syntax((ref, s) -> s.value(ref.getObject())).into(e).dictionary(encryption.dictionary, null);
        e.ascii("\nendobj\n");
        e.writeTo(out);
    }

    private static Bytes trailerId(COSArray id) throws IOException {
        Bytes trailerId = new Bytes(96);
        if (id != null) {
            new Syntax((ref, s) -> s.word("null")).into(trailerId).value(id);
        }
        return trailerId;
    }

    private String trailerHead(int size, int root, int info, int encryptNumber) {
        return "/Size " + size + "/Root " + numbers[root] + " 0 R" + (info >= 0 && numbers[info] > 0
                ? "/Info " + numbers[info] + " 0 R" : "") + (encryption != null ? "/Encrypt " + encryptNumber + " 0 R"
                : "");
    }

    // Waits for pool tasks to stop so this worker stays alive, and counted as stuck, while they still run.
    static void close(ExecutorService pool) {
        boolean interrupted = false;
        pool.shutdownNow();
        while (!pool.isTerminated()) {
            try {
                if (!pool.awaitTermination(1, java.util.concurrent.TimeUnit.SECONDS)) {
                    pool.shutdownNow();
                }
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static byte[] get(Future<byte[]> f) throws IOException {
        try {
            return f.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new java.io.InterruptedIOException("Interrupted while optimizing");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException io) {
                throw io;
            }
            if (e.getCause() instanceof RuntimeException r) {
                throw r;
            }
            throw new IOException(e.getCause());
        }
    }

    private static byte[] lengthReplaced(byte[] dict, int oldLength, long newLength) {
        String s = new String(dict, java.nio.charset.StandardCharsets.ISO_8859_1);
        String from = "/Length " + oldLength;
        int at = s.lastIndexOf(from);
        if (at < 0) {
            return dict;
        }
        return (s.substring(0, at) + "/Length " + newLength + s.substring(at + from.length()))
                .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
    }

    private void xrefStream(CountingOutput out, int size, int self, long[] offsets, int[] containerOf,
            int[] indexIn, String head, Bytes id) throws IOException {
        long start = out.position();
        offsets[self] = start;
        long maxField = 0;
        int maxIndex = 0;
        for (int k = 1; k < size; k++) {
            maxField = Math.max(maxField, containerOf[k] != 0 ? containerOf[k] : offsets[k]);
            maxIndex = Math.max(maxIndex, indexIn[k]);
        }
        int w2 = bytesFor(maxField);
        int w3 = Math.max(1, bytesFor(maxIndex));
        int row = 1 + w2 + w3;
        byte[] rows = new byte[size * row];
        for (int k = 0; k < w3; k++) {
            rows[1 + w2 + k] = (byte) 0xFF;
        }
        for (int k = 1; k < size; k++) {
            int p = k * row;
            boolean inStream = containerOf[k] != 0;
            rows[p] = (byte) (inStream ? 2 : 1);
            put(rows, p + 1, w2, inStream ? containerOf[k] : offsets[k]);
            put(rows, p + 1 + w2, w3, inStream ? indexIn[k] : 0);
        }
        byte[] data = Deflate.best(Predictors.encodePng(rows, new Predictors.Layout(1, 8, row), Predictors.UP),
                options.effort() == PdfOptimizer.Effort.MAX ? PdfOptimizer.Effort.MAX : PdfOptimizer.Effort.FAST);
        boolean usePredictor = true;
        out.ascii(self + " 0 obj\n<</Type/XRef" + head + "/W[1 " + w2 + " " + w3 + "]");
        if (id.size() > 0) {
            out.ascii("/ID");
            id.writeTo(out);
        }
        out.ascii("/Filter/FlateDecode" + (usePredictor ? "/DecodeParms<</Predictor 12/Columns " + row + ">>" : "")
                + "/Length " + data.length + ">>stream\n");
        out.write(data);
        out.ascii("\nendstream\nendobj\nstartxref\n" + start + "\n%%EOF\n");
    }

    private void xrefTable(CountingOutput out, int size, long[] offsets, String head, Bytes id) throws IOException {
        long start = out.position();
        StringBuilder b = new StringBuilder(size * 20 + 64);
        b.append("xref\n0 ").append(size).append('\n').append("0000000000 65535 f\r\n");
        for (int k = 1; k < size; k++) {
            String o = Long.toString(offsets[k]);
            b.append("0".repeat(Math.max(0, 10 - o.length()))).append(o).append(" 00000 n\r\n");
        }
        out.ascii(b.toString());
        out.ascii("trailer\n<<" + head);
        if (id.size() > 0) {
            out.ascii("/ID");
            id.writeTo(out);
        }
        out.ascii(">>\nstartxref\n" + start + "\n%%EOF\n");
    }

    private static int bytesFor(long v) {
        int w = 1;
        while (w < 8 && v >= 1L << (8 * w)) {
            w++;
        }
        return w;
    }

    private static void put(byte[] rows, int at, int width, long value) {
        for (int k = 0; k < width; k++) {
            rows[at + k] = (byte) (value >>> (8 * (width - 1 - k)));
        }
    }

    private static String versionHeader(float version) {
        float v = Math.min(version, 2.0f);
        return "%PDF-" + String.format(Locale.ROOT, "%.1f", v < 1.0f ? 1.4f : v) + "\n";
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static final class CountingOutput extends OutputStream {

        private final OutputStream out;

        private long position;

        CountingOutput(OutputStream out) {
            this.out = out;
        }

        long position() {
            return position;
        }

        void ascii(String s) throws IOException {
            write(s.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
        }

        @Override
        public void write(int b) throws IOException {
            out.write(b);
            position++;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
            position += len;
        }

        @Override
        public void flush() throws IOException {
            out.flush();
        }
    }
}
