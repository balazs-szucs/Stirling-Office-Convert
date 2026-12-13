Overprint simulation (OP / op / OPM) — synthetic probe
=======================================================

input.pdf   Hand-built one-page PDF (400x520pt, no compression) with ten
            rows. Each row paints a base rectangle (x=20..140) and then an
            overpaint (x=80..200); the overlap sample point is x=110.
            ExtGState dictionaries OPM0/OPM1/OPM3/OPONLY1/OP1op0M1/OPM1A05
            set OP, op, OPM and the constant alphas ca/CA.
output.png  MuPDF 1.28.5 reference render: `mutool draw -M 1` (overprint
            simulation on) at 72dpi. With `-M 0` (preview off) every CMYK
            overlap below is plain magenta ec008c.

Row layout (sample y is from the top of the 400x520 render, x=110):

  #  case                    overlap, MuPDF -M 1   semantics
  0  cmyk-opm1-fill          2e3092 (blue)         OPM 1 protects C (source 0)
  1  cmyk-opm0-fill          ec008c (magenta)      OPM 0 paints all components
  2  cmyk-opm3-fill          2e3092 (blue)         OPM 3 behaves like OPM 1
  3  cmyk-control-fill       ec008c (magenta)      no ExtGState
  4  cmyk-OPonly-opm1-fill   2e3092 (blue)         OP alone also sets op
  5  cmyk-opfalse-opm1-fill  ec008c (magenta)      op=false disables fill overprint
  6  cmyk-opm1-stroke        2e3092 (blue)         stroking OP+OPM1 on magenta stroke
  7  cmyk-control-stroke     ec008c (magenta)      stroke without ExtGState
  8  cmyk-opm1-alpha05-fill  0072bc                ca=0.5: C protected, M blended 50%
  9  rgb-opm1-fill           6abd45 in MuPDF -M 1  DeviceRGB never protects; MuPDF's
                                                  CMYK round-trip shifts the colour,
                                                  SOC keeps the direct RGB value 00ff00

Base cyan (DeviceCMYK 1 0 0 0) renders 00aeef and magenta (0 1 0 0) ec008c
in both MuPDF and SOC (PDFBox CGATS ICC profile). The protected overlaps
merge to CMYK (1,1,0,0) = blue; SOC converts the RGB destination back
through the same ICC profile, so its blue differs from MuPDF's 2e3092
(SOC: 2b2c8a; alpha row SOC: 005ca6 vs MuPDF 0072bc) — OverprintTest pins
SOC's exact pixels.

Semantics implemented (SOC GuardedRenderer + PageSvg):
  * stroking paint overprints iff OP, non-stroking iff op; an ExtGState with
    OP but no op sets non-stroking from OP (PDFBox needs the repair in
    Overprint.fixDefault).
  * protection iff OPM is odd (1, 3, ...); OPM 0/2 paint every component.
    Absent OPM keeps the previous mode (initial 0).
  * only solid DeviceCMYK paint protects zero components; DeviceRGB,
    DeviceGray, ICC/calibrated spaces, patterns, shadings and images paint
    normally. PageSvg rasterises protected solid shapes against a replayed
    solid backdrop and falls back to a normal path for anything else.
