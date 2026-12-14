package stirling.software.officeconvert.optimize;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Removes the ICC tags that cannot change how a colour is rendered, from LUT-based profiles only.
 *
 * <p>A profile is eligible only when it carries a lookup-table tag ({@code A2B0}-{@code A2B2},
 * {@code B2A0}-{@code B2A2}, {@code mAB } or {@code mBA }): those tables are the transform a renderer
 * uses, so discarding the tags around them cannot move a pixel. Matrix/TRC profiles are returned
 * unchanged, because there the XYZ and tone-curve tags <em>are</em> the transform.
 *
 * <p>Kept, byte for byte: the LUT tags above, {@code gamt} and {@code pre0}-{@code pre3} (the other
 * transforms), {@code rXYZ}/{@code gXYZ}/{@code bXYZ}, {@code wtpt}/{@code bkpt},
 * {@code rTRC}/{@code gTRC}/{@code bTRC}/{@code kTRC}, {@code chad}, {@code chrm}, {@code clro} and
 * {@code clrt} (channel order and colourant names the tables are read through), {@code ndin} and
 * {@code vcgt}, and {@code desc}/{@code cprt} (the human-readable description and copyright, kept
 * even though they can be large: they are what identifies the profile to a person). Everything
 * else is dropped: {@code targ}, {@code meta}, {@code tech} and any private or custom tag.
 * The 128-byte header is kept as it was (its manufacturer, model and creator fields are fixed
 * four-byte codes), except that the size is recomputed and the profile ID is zeroed: an MD5 of the
 * old contents would be a lie about the new ones, and zero means "not calculated".
 *
 * <p>Returns {@code null} -- the caller keeps the profile exactly as it was -- when the bytes are
 * not a well-formed profile of exactly the declared size, when no LUT tag is present, or when
 * there is nothing to strip. Profiles too large for the in-memory recode path are likewise left
 * alone by the caller.
 */
final class IccTrim {

    private static final int HEADER_BYTES = 128;

    private static final int ID_AT = 84;

    private static final int ID_BYTES = 16;

    private static final Set<String> LUT_TAGS = Set.of("A2B0", "A2B1", "A2B2", "B2A0", "B2A1", "B2A2",
            "mAB ", "mBA ");

    private static final Set<String> KEPT_TAGS = Set.of("A2B0", "A2B1", "A2B2", "B2A0", "B2A1", "B2A2",
            "mAB ", "mBA ", "gamt", "pre0", "pre1", "pre2", "pre3", "rXYZ", "gXYZ", "bXYZ", "wtpt", "bkpt",
            "rTRC", "gTRC", "bTRC", "kTRC", "chad", "chrm", "clro", "clrt", "ndin", "vcgt", "desc", "cprt");

    private record Tag(String signature, int offset, int size) {}

    private IccTrim() {}

    static byte[] trim(byte[] profile) {
        if (profile.length < HEADER_BYTES + 4) {
            return null;
        }
        ByteBuffer buf = ByteBuffer.wrap(profile);
        if (buf.getInt(0) != profile.length || !"acsp".equals(signature(profile, 36))) {
            return null;
        }
        int count = buf.getInt(HEADER_BYTES);
        long tableEnd = HEADER_BYTES + 4L + 12L * count;
        if (count < 0 || tableEnd > profile.length) {
            return null;
        }
        List<Tag> tags = new ArrayList<>(count);
        Set<String> seen = new HashSet<>();
        boolean lut = false;
        boolean stripped = false;
        for (int k = 0; k < count; k++) {
            int at = HEADER_BYTES + 4 + k * 12;
            String sig = signature(profile, at);
            int offset = buf.getInt(at + 4);
            int size = buf.getInt(at + 8);
            if (offset < tableEnd || size < 0 || (long) offset + size > profile.length
                    || !seen.add(sig)) {
                return null;
            }
            tags.add(new Tag(sig, offset, size));
            lut |= LUT_TAGS.contains(sig);
            stripped |= !KEPT_TAGS.contains(sig);
        }
        if (!lut || !stripped) {
            return null;
        }
        List<Tag> kept = new ArrayList<>();
        for (Tag tag : tags) {
            if (KEPT_TAGS.contains(tag.signature())) {
                kept.add(tag);
            }
        }
        int dataAt = (int) (HEADER_BYTES + 4L + 12L * kept.size());
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        Map<Long, Integer> shared = new HashMap<>();
        int[] offsets = new int[kept.size()];
        int end = 0;
        for (int k = 0; k < kept.size(); k++) {
            Tag tag = kept.get(k);
            long range = ((long) tag.offset() << 32) | (tag.size() & 0xFFFF_FFFFL);
            Integer existing = shared.get(range);
            if (existing != null) {
                offsets[k] = existing;
                continue;
            }
            offsets[k] = dataAt + body.size();
            shared.put(range, offsets[k]);
            body.write(profile, tag.offset(), tag.size());
            end = body.size();
            int pad = (4 - tag.size() % 4) % 4;
            body.write(new byte[pad], 0, pad);
        }
        int total = dataAt + end;
        if (total >= profile.length) {
            return null;
        }
        byte[] out = new byte[total];
        System.arraycopy(profile, 0, out, 0, HEADER_BYTES);
        Arrays.fill(out, ID_AT, ID_AT + ID_BYTES, (byte) 0);
        ByteBuffer head = ByteBuffer.wrap(out);
        head.putInt(0, total);
        head.putInt(HEADER_BYTES, kept.size());
        for (int k = 0; k < kept.size(); k++) {
            int at = HEADER_BYTES + 4 + k * 12;
            byte[] sig = kept.get(k).signature().getBytes(StandardCharsets.US_ASCII);
            System.arraycopy(sig, 0, out, at, 4);
            head.putInt(at + 4, offsets[k]);
            head.putInt(at + 8, kept.get(k).size());
        }
        System.arraycopy(body.toByteArray(), 0, out, dataAt, end);
        return out;
    }

    private static String signature(byte[] profile, int at) {
        return new String(profile, at, 4, StandardCharsets.US_ASCII);
    }
}
