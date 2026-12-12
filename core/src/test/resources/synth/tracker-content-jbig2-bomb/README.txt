One-page PDF whose /Contents array has a plain text stream and a JBIG2Decode stream.
The plain stream draws "kept"; the JBIG2 stream must be skipped as content.
Before the fix the image codec was run over the stream as page content.
output.pdf was made from input.pdf by this branch's CLI.
