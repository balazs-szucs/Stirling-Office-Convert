package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.io.InterruptedIOException;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.pdfbox.contentstream.operator.Operator;

final class BrokenOperators {

    private static final Log LOG = LogFactory.getLog(BrokenOperators.class);

    private BrokenOperators() {}

    static void brokenStream(IOException e) throws IOException {
        if (e instanceof InterruptedIOException) {
            throw e;
        }
        LOG.debug("Content stream broke off; keeping what came before", e);
    }

    // A self-referencing ICCBased alternate colour space recurses until the stack gives out inside PDFBox; by the time it
    static void skip(Operator operator, StackOverflowError e) {
        LOG.debug("Skipped an operator that overflowed the stack: " + operator.getName(), e);
    }

    static void skip(Operator operator, Exception e) throws InterruptedIOException {
        if (e instanceof InterruptedIOException stop) {
            throw stop;
        }
        if (e instanceof PageTooComplexException tooMuch) {
            throw tooMuch;
        }
        LOG.debug("Skipped a broken " + operator.getName() + " operator", e);
    }
}
