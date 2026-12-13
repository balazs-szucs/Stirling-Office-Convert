package stirling.software.officeconvert;

import java.util.Objects;

public record EbookOptions(boolean chapters, Device device, boolean justify, float minimumLineHeight) {

    public enum Device {
        TABLET,
        KINDLE
    }

    public static final float MIN_LINE_HEIGHT = 0.5f;

    public static final float MAX_LINE_HEIGHT = 4f;

    public EbookOptions {
        Objects.requireNonNull(device, "device");
        if (!(minimumLineHeight == 0 || minimumLineHeight >= MIN_LINE_HEIGHT && minimumLineHeight <= MAX_LINE_HEIGHT)) {
            throw new IllegalArgumentException("The minimum line height must be 0 (none) or " + MIN_LINE_HEIGHT
                    + " to " + MAX_LINE_HEIGHT + ", was " + minimumLineHeight);
        }
    }

    public static EbookOptions defaults() {
        return new EbookOptions(true, Device.TABLET, false, 0);
    }

    public EbookOptions chapters(boolean on) {
        return new EbookOptions(on, device, justify, minimumLineHeight);
    }

    public EbookOptions device(Device target) {
        return new EbookOptions(chapters, target, justify, minimumLineHeight);
    }

    public EbookOptions justify(boolean on) {
        return new EbookOptions(chapters, device, on, minimumLineHeight);
    }

    public EbookOptions minimumLineHeight(float ratio) {
        return new EbookOptions(chapters, device, justify, ratio);
    }
}
