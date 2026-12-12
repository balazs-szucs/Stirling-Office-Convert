package stirling.software.officeconvert.topdf.markdown;

import org.commonmark.internal.FencedCodeBlockParser;
import org.commonmark.node.Block;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.parser.SourceLine;
import org.commonmark.parser.block.AbstractBlockParser;
import org.commonmark.parser.block.BlockContinue;
import org.commonmark.parser.block.BlockParserFactory;
import org.commonmark.parser.block.BlockStart;
import org.commonmark.parser.block.MatchedBlockParser;
import org.commonmark.parser.block.ParserState;
import org.commonmark.text.Characters;

/**
 * Fenced code blocks with column-based stripping of the opening fence indentation.
 *
 * <p>CommonMark removes up to the opening indentation from each content line, measured in
 * columns, so a tab that is only partly removed leaves spaces behind. The stock parser removes
 * only space characters and leaves tabs untouched. Opening, info string handling and line
 * accumulation stay with the stock parser; only continuing a block differs.
 */
final class Fences {

    private Fences() {}

    static final class Factory implements BlockParserFactory {

        @Override
        public BlockStart tryStart(ParserState state, MatchedBlockParser matched) {
            int indent = state.getIndent();
            if (indent >= 4) {
                return BlockStart.none();
            }
            CharSequence line = state.getLine().getContent();
            int index = state.getNextNonSpaceIndex();
            int backticks = Characters.skip('`', line, index, line.length()) - index;
            if (backticks >= 3) {
                // An info string after a backtick fence may not contain backticks.
                if (Characters.find('`', line, index + backticks) != -1) {
                    return BlockStart.none();
                }
                return start('`', backticks, indent, index);
            }
            int tildes = Characters.skip('~', line, index, line.length()) - index;
            if (tildes < 3) {
                return BlockStart.none();
            }
            return start('~', tildes, indent, index);
        }

        private static BlockStart start(char fenceChar, int fenceLength, int indent, int index) {
            Parser parser = new Parser(new FencedCodeBlockParser(fenceChar, fenceLength, indent),
                    fenceChar, fenceLength, indent);
            return BlockStart.of(parser).atIndex(index + fenceLength);
        }
    }

    private static final class Parser extends AbstractBlockParser {

        private final FencedCodeBlockParser delegate;

        private final char fenceChar;

        private final int openingLength;

        private final int indent;

        private Parser(FencedCodeBlockParser delegate, char fenceChar, int openingLength, int indent) {
            this.delegate = delegate;
            this.fenceChar = fenceChar;
            this.openingLength = openingLength;
            this.indent = indent;
        }

        @Override
        public Block getBlock() {
            return delegate.getBlock();
        }

        @Override
        public BlockContinue tryContinue(ParserState state) {
            CharSequence line = state.getLine().getContent();
            int nextNonSpace = state.getNextNonSpaceIndex();
            if (state.getIndent() < 4 && nextNonSpace < line.length() && closing(line, nextNonSpace)) {
                return BlockContinue.finished();
            }
            int strip = Math.min(indent, state.getIndent());
            // Staying put keeps a tab partly consumed by a container as it is, as the stock parser does.
            return strip == 0 ? BlockContinue.atIndex(state.getIndex())
                    : BlockContinue.atColumn(state.getColumn() + strip);
        }

        private boolean closing(CharSequence line, int index) {
            int fences = Characters.skip(fenceChar, line, index, line.length()) - index;
            if (fences < openingLength) {
                return false;
            }
            if (Characters.skipSpaceTab(line, index + fences, line.length()) != line.length()) {
                return false;
            }
            ((FencedCodeBlock) getBlock()).setClosingFenceLength(fences);
            return true;
        }

        @Override
        public void addLine(SourceLine line) {
            delegate.addLine(line);
        }

        @Override
        public void closeBlock() {
            delegate.closeBlock();
        }
    }
}
