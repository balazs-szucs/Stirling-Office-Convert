package stirling.software.officeconvert;

import java.io.IOException;

/**
 * The PDF was opened, but its permissions deny copying or extracting its content, so a conversion that would
 * extract that content refuses instead of silently producing it. Opening with the owner password grants every
 * permission and does not raise this.
 */
public class CopyPermissionDeniedException extends IOException {

    public CopyPermissionDeniedException() {
        super("The PDF permissions deny the copy permission: copying or extracting its content is not allowed,"
                + " so it cannot be converted here. Open it with the owner password to convert it.");
    }

    public CopyPermissionDeniedException(String message) {
        super(message);
    }
}
