Separation/DeviceN with a Lab alternate (pc18 probe, 2026-12-12)

input.pdf is the pc18 probe PDF (2 pages, labelled swatches). Page 1 row 1
holds the cases this fixture pins; output.svg is page 1 after
fix/pc18-separation-lab-alternate (stacked on fix/colour-separation-icc-lab).

Swatch            Before (PDFBox Lab)   After        Ghostscript (formula)
SepLabD65_t1      #77739d (119,115,157) #807288      (130,113,136)
SepLabD65_t.5     #afb8df (175,184,223) #beb6c2      (191,182,194)
SepLab_t1 (D50)   #cd11e0 (205,17,224)  #cc11e0      (204,17,224)
SepLab_t0         #ffffff               #ffffff      (255,255,255)

MuPDF is not used as oracle for the /SpotX swatches: it caches Separation
spaces by colourant name, so SepLab_t1, SepLabD65_t1 and SepSpotCMYK_t1 all
rendered the identical pixel (164,73,156) in the probe.
