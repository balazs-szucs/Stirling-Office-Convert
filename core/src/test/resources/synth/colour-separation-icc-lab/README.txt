Colour torture page for fix/colour-separation-icc-lab.
Open input.pdf and output.svg side by side; swatch centres were sampled at 72 dpi.

Swatch          Expected (MuPDF/Ghostscript)        Fixed converter        Pre-fix converter
SepNone_t1      white (255,255,255) both            white                  black (tint transform applied)
SepNone_t.5     white both                          white                  dark (transform applied)
SepAll_t1       black (0,0,0) both                  black                  K-only (35,31,32)
SepAll_t.5      GS gray 127 (MuPDF (0,65,74))       gray 128 (1-tint)      (147,149,152)
Spot_t1 control cyan (0,174,239) both               cyan                   cyan
ICCNLie3_mix    alternate DeviceRGB (51,102,204)*   (51,102,204)           white (operator dropped)
LabD65_mid      (130,113,136) both                 (128,114,136)          (119,115,157)
LabD50_mid      (130,113,136) both                 (130,113,136)          (130,113,136)

* ICC profile declares /N 3 but is a 4-component CMYK profile; ISO 32000-1
  8.6.5.4 requires the Alternate colour space. MuPDF renders (51,102,204)
  when its profile cache is warm and (67,103,177) cold; PDFium renders
  (51,102,204). Pre-fix, PDFBox counted 4 components from the profile, the
  scn operator was dropped, and PageSvg fell back to the initial black.

output.svg was produced by the fixed converter (pdf -> svg).
