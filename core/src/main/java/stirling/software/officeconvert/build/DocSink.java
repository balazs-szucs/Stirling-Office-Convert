package stirling.software.officeconvert.build;

import java.io.IOException;
import java.util.List;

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

    void begin(StyleSheet styles, HeaderFooterSet running);

    /** Document metadata beyond the title and author that {@link #finish} carries, told to the sink before it
     * finishes so package properties can use it; sinks that have no place for a value ignore it. Any value may
     * be null. */
    default void metadata(String description, String date, String language, String subtitle) {
    }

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
