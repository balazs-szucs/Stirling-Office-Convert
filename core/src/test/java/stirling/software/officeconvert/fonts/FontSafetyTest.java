package stirling.software.officeconvert.fonts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Hostile CFF claims must be refused, never zero-padded or amplified
 * into a huge allocation. Fixtures live in synth/font-safety/ (see README.txt).
 */
class FontSafetyTest {

    private static byte[] fixture(String name) throws IOException {
        try (InputStream in = FontSafetyTest.class.getResourceAsStream("/synth/font-safety/" + name)) {
            if (in == null) {
                throw new IOException("missing fixture " + name);
            }
            return in.readAllBytes();
        }
    }

    @Test
    void hollowRefusesPrivateSizesThatRunPastTheEndOfTheFile() throws IOException {
        for (String name : new String[] {"private-size-lies.cff", "private-size-overflow.cff"}) {
            byte[] cff = fixture(name);
            assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
                assertNull(CffSubset.hollow(cff, Set.of(0)), name);
                assertNull(CffSubset.seacComponents(cff, Set.of(1, 2)), name);
            });
        }
        assertNotNull(CffSubset.hollow(fixture("valid.cff"), Set.of(0)), "valid control");
    }

    @Test
    void hollowRefusesTruncatedAndPaddedBlocksInsteadOfCopyingThem() throws IOException {
        assertNull(CffSubset.hollow(fixture("truncated-final-byte.cff"), Set.of(0)),
                "a missing final subr byte must not be zero-padded");
        assertNull(CffSubset.hollow(fixture("encoding-offset-near-eof.cff"), Set.of(0)),
                "an encoding that runs past EOF must not be zero-padded");
        assertNotNull(CffSubset.hollow(fixture("valid.cff"), Set.of(0)), "valid control");
    }

    @Test
    void dictOperandsRefuseTruncationAndStopAtTheirDeclaredEnd() {
        assertThrows(IllegalArgumentException.class, () -> operand(new byte[] {28, 0}, 2));
        assertThrows(IllegalArgumentException.class, () -> operand(new byte[] {29, 0, 0}, 3));
        assertThrows(IllegalArgumentException.class, () -> operand(new byte[] {(byte) 247}, 1));
        // Bytes past the declared end belong to the next item and must not be read.
        assertThrows(IllegalArgumentException.class, () -> operand(new byte[] {28, 0, 5}, 2));
        int[] p = {0};
        assertEquals(5, CffCodec.dictOperand(new byte[] {28, 0, 5}, p, 3));
        assertEquals(3, p[0]);
    }

    private static int operand(byte[] d, int end) {
        return CffCodec.dictOperand(d, new int[] {0}, end);
    }
}
