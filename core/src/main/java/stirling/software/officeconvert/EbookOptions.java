package stirling.software.officeconvert;

import java.util.Objects;

public record EbookOptions(boolean chapters, Device device, int flowSizeChars) {

    public enum Device {
        TABLET,
        KINDLE
    }

    /** Chapter length that starts a new file by size alone; 0 means no size split. */
    public static final int DEFAULT_FLOW_SIZE_CHARS = 150_000;

    public EbookOptions {
        Objects.requireNonNull(device, "device");
        if (flowSizeChars < 0) {
            throw new IllegalArgumentException(
                    "flowSizeChars must be 0 (unlimited) or more, not " + flowSizeChars);
        }
    }

    public EbookOptions(boolean chapters, Device device) {
        this(chapters, device, DEFAULT_FLOW_SIZE_CHARS);
    }

    public static EbookOptions defaults() {
        return new EbookOptions(true, Device.TABLET, DEFAULT_FLOW_SIZE_CHARS);
    }

    public EbookOptions chapters(boolean on) {
        return new EbookOptions(on, device, flowSizeChars);
    }

    public EbookOptions device(Device target) {
        return new EbookOptions(chapters, target, flowSizeChars);
    }

    public EbookOptions flowSizeChars(int chars) {
        return new EbookOptions(chapters, device, chars);
    }
}
