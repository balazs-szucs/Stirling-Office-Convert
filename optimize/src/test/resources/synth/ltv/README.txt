FD488 ltv fixture: DSS/LTV (document security store) preservation through :optimize.

input.pdf is a hand-written synthetic 1-page PDF (Type1 Helvetica text
"LTV DSS probe page") carrying a fake but structurally complete DSS:

  Catalog /DSS -> indirect DSS dict
    /Type /DSS
    /Certs  [stream "FAKE-CERT-DER-0001-DSS-CERT-BYTES" x3]
    /OCSPs [stream "FAKE-OCSP-RESPONSE-DSS-OCSP-BYTES" x3]
    /CRLs  [stream "FAKE-CRL-DSS-CRL-BYTES" x3]
    /VRI << /0123456789ABCDEF0123456789ABCDEF01234567 ->
             indirect VRI entry dict
               /Cert [stream "FAKE-VRI-CERT-BYTES-101010" x3]
               /OCSP [stream "FAKE-VRI-OCSP-BYTES-202020" x3]
               /CRL  [stream "FAKE-VRI-CRL-BYTES-303030" x3]
               /TU (D:20261213000000Z) >>

The VRI key is a fake 40-hex signature-Contents hash; no real signature,
certificate, OCSP response or CRL is involved, and nothing here is meant
to validate. The point is only whether the DSS subtree (keys, stream
bytes, VRI key and /TU date) survives a rewrite with its references
resolving to the same decoded bytes.

Probe findings on the base code (before FD488):
  * Unsigned DSS through :optimize (alwaysRewrite): preserved. The DSS
    dict, VRI entry and all six streams survive; streams are re-encoded
    with FlateDecode but decode byte-for-byte to the input bytes, and
    every reference resolves. (The raw output packs the dicts into an
    object stream, so "/DSS" does not appear in plain text search.)
  * Signed LTV through :optimize: the file is left byte-for-byte
    unchanged (existing signed bail-out), so the DSS is preserved, but
    the warning only said signatures would be invalidated - it never
    named the DSS/LTV revocation information being kept with them.
  * Through :pdfa: an unsigned DSS is likewise preserved verbatim. But
    a signed DSS was BROKEN by conversion: Signatures.run removed the
    signature (/V), /Perms and SigFlags, yet left the catalog /DSS in
    place - VRI revocation data keyed by the hash of a signature that
    no longer exists in the file, with no mention of it in the warning.

Fix (FD488):
  * :optimize Roles now recognises /Type/DSS as an identity type (the
    DSS dict is never inlined or merged away) and records DSS presence;
    the signed bail-out warning names the document security store
    (DSS/LTV revocation information) when one is present.
  * :pdfa Signatures now removes the catalog /DSS together with the
    signatures it validated, and the removal warning names it:
    "Removed digital signatures and their document security store
    (DSS/LTV revocation information), which no longer match ...".
    An unsigned DSS (nothing stripped) is still preserved verbatim.

output.pdf was made from input.pdf by this branch's optimizer:

    PdfOptimizer.optimize(input.pdf, output.pdf,
        Options.defaults().alwaysRewrite(true))

i.e. the always-rewrite path, so the output is a genuine rewrite (new
object numbers, object streams, FlateDecode streams), not a copy of the
input. Compare DSS structure and decoded stream bytes, not raw bytes.

Covered in code by:
  optimize: LtvPreservationTest.unsignedDssSurvivesRewriteVerbatim,
            LtvPreservationTest.synthTrioOutputIsTheOptimizedInput,
            LtvPreservationTest.signedLtvDocumentIsLeftUnchangedAndTheDssIsNamed
            (the signed case is built in-test with RawPdf: Sig dict with
            ByteRange/Contents, SigFlags, /Perms/DocMDP and a Widget
            signature field around the same fake DSS)
  pdfa:     LtvPreservationTest.unsignedDssIsPreservedVerbatim,
            LtvPreservationTest.signedDssIsRemovedWithItsSignatureAndNamed
            (both built in-test with PDFBox around a text page)
