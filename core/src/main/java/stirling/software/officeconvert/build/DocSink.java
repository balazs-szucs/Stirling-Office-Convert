package stirling.software.officeconvert.build;

import java.io.IOException;
import java.util.List;

import org.apache.commons.logging.LogFactory;

import stirling.software.officeconvert.extract.FileAttachments;
import stirling.software.officeconvert.extract.Warnings;
import stirling.software.officeconvert.model.Block;
import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.Picture.MediaRef;
import stirling.software.officeconvert.model.Section;
import stirling.software.officeconvert.model.StyleSheet;

public interface DocSink {

    MediaRef media(byte[] bytes, String ext, int pixelWidth, int pixelHeight, Object key)
            throws IOException;

    MediaRef media(Object key);

    default boolean showsPictures() {
        return true;
    }

    /**
     * A file carried by a page FileAttachment annotation. Sinks with no place for such a file say so by name instead of
     * dropping it silently; sinks that can carry package parts override this.
     */
    default void attachment(FileAttachments.Attachment file) throws IOException {
        Warnings.leftOut(LogFactory.getLog(DocSink.class),
                "File attachment '" + file.fileName() + "' was left out of the output");
    }

    void begin(StyleSheet styles, HeaderFooterSet running);

    void block(Block block) throws IOException;

    void footnote(int id, List<Paragraph> paragraphs);

    record HeaderFooterSet(
            List<Paragraph> header,
            List<Paragraph> footer,
            List<Paragraph> evenHeader,
            List<Paragraph> evenFooter,
            boolean titlePage,
            List<Paragraph> firstHeader,
            List<Paragraph> firstFooter) {

        public HeaderFooterSet(List<Paragraph> header, List<Paragraph> footer, List<Paragraph> evenHeader,
                List<Paragraph> evenFooter, boolean titlePage) {
            this(header, footer, evenHeader, evenFooter, titlePage, List.of(), List.of());
        }
    }

    void finish(
            Section last,
            HeaderFooterSet running,
            Numbering numbering,
            StyleSheet styles,
            String title,
            String author)
            throws IOException;
}
