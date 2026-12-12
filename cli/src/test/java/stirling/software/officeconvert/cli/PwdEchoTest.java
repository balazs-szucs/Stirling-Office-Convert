package stirling.software.officeconvert.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PwdEchoTest {

    private static final String SECRET = "s3cret-token-value";

    @Test
    void aMistypedPasswordOptionIsNotEchoed() {
        Usage e = org.junit.jupiter.api.Assertions.assertThrows(Usage.class,
                () -> Args.parse(new String[] {"--pasword=" + SECRET, "in.pdf"}));
        assertFalse(e.getMessage().contains(SECRET), e.getMessage());
        assertTrue(e.getMessage().contains("--pasword"), e.getMessage());
    }

    @Test
    void aPasswordTokenSwallowedAsAValueIsNotEchoed() {
        Usage asFormat = org.junit.jupiter.api.Assertions.assertThrows(Usage.class,
                () -> Args.parse(new String[] {"in.pdf", "--format", "--password=" + SECRET}));
        assertFalse(asFormat.getMessage().contains(SECRET), asFormat.getMessage());
        Usage asNumber = org.junit.jupiter.api.Assertions.assertThrows(Usage.class,
                () -> Args.parse(new String[] {"in.pdf", "--dpi", "--password=" + SECRET}));
        assertFalse(asNumber.getMessage().contains(SECRET), asNumber.getMessage());
        assertEquals(2, SplitPhotos.run(new String[] {"--tolerance", "--password=" + SECRET, "x.png"}));
    }
}
