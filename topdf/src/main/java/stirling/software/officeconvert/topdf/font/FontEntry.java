package stirling.software.officeconvert.topdf.font;

import java.io.IOException;
import java.lang.ref.SoftReference;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

final class FontEntry {

    private final Path file;

    private final byte[] data;

    private final int index;

    private final long offset;

    private final String postScriptName;

    private final String family;

    private final String subfamily;

    private final String fullName;

    private final List<String> legacyFamilies;

    private final List<String> typographicFamilies;

    private final int weight;

    private final boolean bold;

    private final boolean italic;

    private final boolean symbolCmap;

    private final boolean noSubsetting;

    private final boolean postScript;

    private final long codePageRange1;

    private boolean outlinesChecked;

    private final String unusable;

    private volatile int[] coverage;

    private SoftReference<FontProgram> program;

    private IOException broken;

    private long retryAt;

    private int failures;

    FontEntry(Path file, byte[] data, int index, long offset, String postScriptName, String family, String subfamily,
            String fullName, List<String> legacyFamilies, List<String> typographicFamilies, int weight, boolean bold,
            boolean italic, boolean symbolCmap, boolean noSubsetting, boolean postScript, long codePageRange1,
            String unusable) {
        this.file = file;
        this.data = data;
        this.index = index;
        this.offset = offset;
        this.postScriptName = postScriptName;
        this.family = family;
        this.subfamily = subfamily == null ? "Regular" : subfamily;
        this.fullName = fullName == null ? family : fullName;
        this.legacyFamilies = legacyFamilies;
        this.typographicFamilies = typographicFamilies;
        this.weight = weight;
        this.bold = bold;
        this.italic = italic;
        this.symbolCmap = symbolCmap;
        this.noSubsetting = noSubsetting;
        this.postScript = postScript;
        this.codePageRange1 = codePageRange1;
        this.unusable = unusable;
    }

    /**
     * OS/2 ulCodePageRange1, or 0 when the OS/2 table is too short to carry it (it sits at byte 78, past the
     * version-0 table). Bits 17-21 name the CJK code pages 932, 936, 949, 950 and 1361.
     */
    long codePageRange1() {
        return codePageRange1;
    }

    Path file() {
        return file;
    }

    byte[] data() {
        return data;
    }

    int index() {
        return index;
    }

    long offset() {
        return offset;
    }

    String postScriptName() {
        return postScriptName;
    }

    String family() {
        return family;
    }

    String subfamily() {
        return subfamily;
    }

    String fullName() {
        return fullName;
    }

    List<String> legacyFamilies() {
        return legacyFamilies;
    }

    List<String> typographicFamilies() {
        return typographicFamilies;
    }

    int weight() {
        return weight;
    }

    boolean bold() {
        return bold || weight >= 600;
    }

    boolean italic() {
        return italic;
    }

    boolean symbolCmap() {
        return symbolCmap;
    }

    boolean noSubsetting() {
        return noSubsetting;
    }

    boolean postScript() {
        return postScript;
    }

    String unusable() {
        return unusable;
    }

    boolean usable() {
        synchronized (this) {
            return unusable == null && (broken == null || Failures.due(retryAt));
        }
    }

    // A failure kept until the JVM stops; others are retried after a while
    boolean failedForGood() {
        synchronized (this) {
            return broken != null && retryAt == Failures.NEVER;
        }
    }

    boolean mayCover(int codePoint) {
        int[] ranges = coverage;
        if (ranges == null) {
            ranges = FontScanner.coverage(this);
            coverage = ranges;
        }
        int lo = 0;
        int hi = ranges.length / 2 - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (ranges[2 * mid + 1] < codePoint) {
                lo = mid + 1;
            } else if (ranges[2 * mid] > codePoint) {
                hi = mid - 1;
            } else {
                return true;
            }
        }
        return false;
    }

    synchronized FontProgram program() throws IOException {
        if (broken != null && !Failures.due(retryAt)) {
            throw broken;
        }
        FontProgram p = program == null ? null : program.get();
        if (p == null) {
            try {
                if (postScript && !outlinesChecked) {
                    FontScanner.checkCff(this, FontProgram.MAX_WHOLE_BYTES);
                    outlinesChecked = true;
                }
                p = FontProgram.load(this);
            } catch (IOException | RuntimeException e) {
                if (Failures.interrupted(e)) {
                    throw e;
                }
                broken = new IOException("The font " + describe() + " could not be read: " + e.getMessage(), e);
                retryAt = parseFailure(e) || ++failures >= Failures.MAX_RETRIES ? Failures.NEVER : Failures.retryAt();
                throw broken;
            }
            broken = null;
            failures = 0;
            program = new SoftReference<>(p);
        }
        return p;
    }

    // Bytes in memory, or a file that still reads, fail the same way every time; a locked file may not
    private boolean parseFailure(Exception e) {
        if (file == null || e instanceof RuntimeException) {
            return true;
        }
        if (Failures.fileSystem(e)) {
            return false;
        }
        try (SeekableByteChannel ch = Files.newByteChannel(file)) {
            ch.position(Math.max(0, ch.size() - 1)).read(ByteBuffer.allocate(1));
            return true;
        } catch (IOException | RuntimeException unreadable) {
            return false;
        }
    }

    String describe() {
        String where = file != null ? file.getFileName().toString() : "embedded in the document";
        return family + " " + subfamily + " (" + where + ")";
    }

    @Override
    public String toString() {
        return describe();
    }
}
