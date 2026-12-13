Synth trio: DeviceN / Separation total-ink handling in :optimize (FD514R)

input.pdf (1360 bytes, hand-written raw PDF, one 200x400pt page)
    Four spot spaces / direct fills, eight rects (x, y from bottom-left):
      /SepCMYK   Separation SpotCyan, alt DeviceCMYK, FunctionType 2
                 C0 [0 0 0 0] -> C1 [1 1 1 1]
                 tint 1.0 at (10,310)   alt ink [1 1 1 1]    = 400%
                 tint 0.5 at (10,220)   alt ink [.5 .5 .5 .5] = 200%
      /DevNCMYK  DeviceN [SpotA SpotB SpotC SpotD], alt DeviceCMYK,
                 FunctionType 4 "{ add add add dup dup dup }" (Range clamps)
                 tints 1 1 1 1  at (100,310) alt [1 1 1 1]    = 400%
                 tints .25 0 0 0 at (100,220) alt [.25]*4     = 100%
      /DevNRGB   DeviceN [SpotA SpotB], alt DeviceRGB,
                 FunctionType 0 sampled table (white/green/blue/black):
                 tints 1 0 at (10,130), tints 1 1 at (100,130)
      direct DeviceCMYK "k" fills (author-intent ink, no alternate):
                 1 1 1 1 at (10,40) = 400%,  1 0 0 0 at (100,40) = 100%
    Every spot rect above renders through its alternate, so rendered RGB
    black is expected for the 400% rects; the press ink is the alternate
    CMYK tuple, which is what the scan evaluates.

output.pdf (992 bytes)
    PdfOptimizer.optimize(input.pdf, Options.defaults()) from this tree:
    the structural rewrite drops 1360 -> 992 bytes, draws identically
    (rendered pixels match input.pdf exactly), and preserves both spot
    spaces verbatim, so their full-tint alternate ink is still 400%.
    Preservation is intentional (the rewrite must not change how a page
    draws, and flattening spots would drop their plates), but it is no
    longer silent: the Result carries the named warning
      "2 Separation/DeviceN colour spaces can lay down more than 300%
       total ink in their CMYK alternate space at full tint; the
       optimizer does not cap spot-colour ink, so check it before printing"
    The RGB-alternate DeviceN and the direct DeviceCMYK fills are NOT
    counted: RGB alternates cannot exceed 300% even with no black
    generation, and direct CMYK ink is what the author wrote, not an
    alternate conversion.

Conversions the optimizer does perform stay bounded (probe, FD514R):
    --grayscale:    spot colours convert through rendered RGB to
                    DeviceGray; output rendered pixels are neutral and
                    the gray (K) ink is at most 100%. No ink warning.
    --images:       DeviceN/Separation images convert through rendered
                    RGB to gray/sRGB; a naive no-GCR CMYK estimate from
                    the rendered pixels tops out at 300% (black),
                    full-GCR at 200%. The optimizer emits no CMYK
                    colour space except preserving the source one.
    --pdfa (probe only, other lane): PDF/A-2b also preserves these
    spaces (its DeviceN reduction only fires past its colourant cap)
    and does not name total ink; recorded in the FD514R report.

Regenerate output.pdf by running the default optimizer on input.pdf.
InkLimitTest locks: warning text/count, input/output rendering equality,
full-tint alternate sums (400%/400%), grayscale neutrality and bound,
a low-ink Separation (75%) not warning, and a DeviceN image that the
grayscale conversion bounds to DeviceGray.
