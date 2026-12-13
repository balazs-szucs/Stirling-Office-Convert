FD238 object-stream packing thresholds -- synth trio
======================================================

input.pdf (48693 bytes, PDF 1.4, classic xref table)
    30 pages x 10 text annots. Every annot's /Contents is the same indirect
    string object (obj 4): 2000 pseudo-random letters from a seeded PRNG
    (Python random.Random(238); regenerate by
    rebuilding the object graph: catalog, pages, one Type1 font, the shared
    string, then per page one content stream + 10 annot dicts + page dict).
    Page and annot dicts carry /Type (identity types), so the optimizer
    never inlines them: 334 live non-stream objects are packable.

output.pdf (4692 bytes, PDF 1.5)
    PdfOptimizer with default effort and alwaysRewrite(true) on input.pdf.
    Exactly one object stream holds all 334 packed objects (n=334,
    raw 32902 bytes), and the shared string is a packed member referenced
    300 times instead of being copied into every annot body.

What this pins (FD238, measured on a 19-document probe corpus, real
optimizer bytes; see subagents/fd238-objstmthresholds/REPORT.md):
  * Groups of 1024 packed objects (was 256) with a final group under 128
    objects merged into the previous group. A tiny trailing object stream
    pays a full wrapper (~90 bytes) and compresses alone worse than its
    objects do at the end of the preceding stream. Corpus deltas vs the
    old policy: pages512 3439->2731, quads 7607->6559, pages257 1923->1599,
    annots1k 6192->5993; no corpus case regressed. Splitting groups at
    8-64 KiB raw instead was measured worse everywhere (repetitive bodies
    match their neighbours inside the shared Flate stream; the 32 KiB
    deflate window expires long before a group is spent), so raw size is
    capped only at 16 MiB to bound bytes held per packing job.
  * A scalar (string/number/name) referenced more than once is stored once
    as a packed/plain object when (refs-1)*bodyBytes > refs*10 + 16,
    instead of always being substituted inline at every reference.
    Corpus: 200 annots sharing one 1000-byte string 3567->2426 bytes
    (random contents) and 2587->1723 (repetitive contents).

qpdf --check (qpdf 12.4.2) passes on both files.
ObjStmThresholdsTest asserts the sizes above, the single object stream
(n>=300, decoded size within the raw cap) and that all 300 annots still
read the same 2000-byte string.

Python/zlib simulation of this exact input (packed bytes only):
old policy (256/group, string inlined) 12751; grouping only 6233;
scalar only 10725; both (shipped) 6238. Java's Squeeze deflater beats
zlib here, hence the smaller real output.
