package stirling.software.officeconvert.model;

/** One CSS text-shadow layer: offsets and blur in points, opaque colour and alpha. */
public record TextShadow(float x, float y, float blur, int rgb, float alpha) {}
