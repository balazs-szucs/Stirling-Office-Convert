package stirling.software.officeconvert.slides;

import stirling.software.officeconvert.model.Picture;

public record PictureShape(Frame frame, Picture picture, String link, int anchorPage) implements SlideShape {

    public PictureShape(Frame frame, Picture picture) {
        this(frame, picture, null, -1);
    }
}
