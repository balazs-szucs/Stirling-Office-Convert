Unrepairable ICC colour profiles must not be labelled PDF/A.

input.pdf shows "Hello" text and a filled rectangle in an ICCBased colour
space whose profile stream is garbage bytes ("NOTANICC" repeated) with
/N 2 and /Alternate /DeviceRGB. Converting it to any PDF/A level with the
pre-fix converter wrote a file labelled PDF/A-1b/2b/2u/3b/3u/4 with exit
status OK and only a note ("An ICC colour profile is not valid for PDF/A
and has no replacement"); veraPDF 1.30 failed that output at every level:
PDF/A-1 rules 6.2.3.2-1 and 6.2.3.2-2, PDF/A-2/3/4 rule 6.2.4.2-1. The
fixed converter refuses (no output file is written, CLI reports FAIL),
because labelling it PDF/A would be a dishonest claim.

input-wrong-n.pdf is the repairable variant: the same layout, but the
ICCBased stream holds a valid sRGB profile while /N says 2. Pre-fix, the
PDF/A-1b output kept /N 2 and failed veraPDF rule 6.2.3.2-2 (PDF/A-2 and
PDF/A-4 happened to pass). pdfa-output.pdf is the fixed converter's PDF/A-1b
output for input-wrong-n.pdf: /N is corrected to the profile's 3
components (with a warning), and veraPDF 1.30 -f 1b passes it with no
failed checks. qpdf --check finds no syntax errors in either file.

Open input.pdf and input-wrong-n.pdf side by side: same text and
rectangle. Compare the ICCBased colour spaces in a content editor
(qpdf --qdf) to see the garbage profile in input.pdf and the corrected
/N in pdfa-output.pdf. The regression test is UnverifiedRefusalTest in the
pdfa module tests.
