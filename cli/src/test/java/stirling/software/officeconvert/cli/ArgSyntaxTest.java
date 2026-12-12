package stirling.software.officeconvert.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ArgSyntaxTest {

    @TempDir
    Path dir;

    record Result(int code, String out, String err) {}

    private static Result runMain(String... args) {
        PrintStream oldOut = System.out;
        PrintStream oldErr = System.err;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
            System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
            int code = Main.run(args);
            return new Result(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
        } finally {
            System.setOut(oldOut);
            System.setErr(oldErr);
        }
    }

    @Test
    void equalsAndAttachedFormsParseLikeTheSpaceForm() throws Usage {
        assertEquals("txt", Args.parse(new String[] {"in.pdf", "--format=txt"}).format());
        assertEquals("secret123", Args.parse(new String[] {"in.pdf", "--password=secret123"}).password());
        assertEquals(Path.of("out.txt"), Args.parse(new String[] {"in.pdf", "-oout.txt"}).output());
        assertEquals(Path.of("out.txt"), Args.parse(new String[] {"in.pdf", "--output=out.txt"}).output());
        Args pages = Args.parse(new String[] {"in.pdf", "--pages=-5"});
        assertEquals(0, pages.first());
        assertEquals(5, pages.last());
    }

    @Test
    void dashdashMakesTheRestPositional() throws Usage {
        Args a = Args.parse(new String[] {"--", "-dash.pdf", "--quiet"});
        assertEquals(List.of(Path.of("-dash.pdf"), Path.of("--quiet")), a.inputs());
        assertFalse(a.quiet());
        assertEquals(List.of(Path.of("in.pdf")), Args.parse(new String[] {"in.pdf", "--", "--quiet"}).inputs().stream()
                .filter(p -> p.equals(Path.of("in.pdf"))).toList());
    }

    @Test
    void emptyPathsAreUsageErrorsNotTheWorkingDirectory() {
        assertEquals("an empty path was given; name a file or folder",
                assertThrows(Usage.class, () -> Args.parse(new String[] {""})).getMessage());
        assertEquals("an empty path was given; name a file or folder",
                assertThrows(Usage.class, () -> Args.parse(new String[] {"in.pdf", "-o", ""})).getMessage());
        Result r = runMain("");
        assertEquals(2, r.code(), r.err());
        assertTrue(r.err().contains("empty path"), r.err());
        assertFalse(r.err().contains("nothing to convert"), r.err());
    }

    @Test
    void anOptionDoesNotSwallowTheNextOptionAsItsValue() throws Usage {
        assertEquals("--password needs a value, not the option --quiet (write --password=--quiet for a literal value)",
                assertThrows(Usage.class, () -> Args.parse(new String[] {"in.pdf", "--password", "--quiet"}))
                        .getMessage());
        assertEquals("-o needs a value, not the option --quiet (write -o=--quiet for a literal value)",
                assertThrows(Usage.class, () -> Args.parse(new String[] {"in.pdf", "-o", "--quiet"})).getMessage());
        assertEquals("--quiet", Args.parse(new String[] {"in.pdf", "--password=--quiet"}).password());
        assertEquals("-quiet", Args.parse(new String[] {"in.pdf", "--password", "-quiet"}).password());
        Args negative = Args.parse(new String[] {"in.pdf", "--pages", "-5"});
        assertEquals(5, negative.last());
    }

    @Test
    void splitPhotosSharesTheSyntax() {
        assertEquals(1, SplitPhotos.run(new String[] {"--min_area=5", dir.resolve("nope.png").toString()}));
        assertEquals(2, SplitPhotos.run(new String[] {"--dpi=NaN", dir.resolve("nope.png").toString()}));
        assertEquals(1, SplitPhotos.run(new String[] {"--", "-x.png"}));
        assertEquals(2, SplitPhotos.run(new String[] {"--tolerance", "--quiet", dir.resolve("nope.png").toString()}));
    }
}
