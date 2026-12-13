ef-recompress synth trio (FD286)
================================

input.pdf   One-page PDF, no encryption dictionary, with one embedded file
            (payload.txt) reached through the catalog name tree:
            /Names << /EmbeddedFiles << /Names [(payload.txt) 5 0 R] >> >>
            The file spec's /EF << /F 6 0 R /UF 6 0 R >> points at an
            /EmbeddedFile stream stored UNCOMPRESSED (no /Filter) whose
            decoded payload is 100,000 bytes: the line
            "embedded attachment line repeated for compression\n" x 2000.
            /Params carries /Size 100000 and /CheckSum <B90FEC9D...>
            (the MD5 of the decoded payload), as the spec requires.
output.pdf  PdfOptimizer.optimize(input.pdf) with default options.
            The EF stream is re-encoded with /Filter/FlateDecode and a
            much smaller /Length; /Params/Size and /CheckSum are unchanged
            because they describe the decoded bytes, which are identical.
            The document has no /Encrypt dictionary, so no encryption
            constraints (EFF/EFOpen/StmF crypt-filter rules) apply.

The test (EmbeddedFileRecompressTest) asserts, on a fresh optimization of
input.pdf and on the stored output.pdf: the EF stream decodes byte-for-byte
to the input payload, its /Filter is FlateDecode, /Length collapses, and
the output file is far smaller than the input.
