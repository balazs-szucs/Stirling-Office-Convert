FD550 synth trio: the PDF/UA-2 claim lane (--ua 2 with --pdfa 4)

Files
-----
input.pdf   A one-page, already tagged PDF (Document > P > MCID 0, ParentTree,
            /Tabs /S, /MarkInfo Marked, /Lang en) made with pikepdf
            (make_synth.py in the FD550 subagent report). Its XMP carries no
            pdfaid and no pdfuaid, so any pdfuaid in pdfa.pdf was stamped by
            the converter, not preserved from the input.
pdfa.pdf    input.pdf converted with the CLI:
              office-convert input.pdf --pdfa 4 --ua 2 -o pdfa.pdf
            Header %PDF-2.0. XMP carries pdfaid:part=4/rev=2020 plus the
            stamped identification, exactly once:
              xmlns:pdfuaid="http://www.aiim.org/pdfua/ns/id/"
              <pdfuaid:part>2</pdfuaid:part><pdfuaid:rev>2024</pdfuaid:rev>
            veraPDF 1.30.3, flavour 4: compliant (0 failed rules).
README.txt  This file.

What the claim is, and is not
-----------------------------
--ua 2 stamps only the PDF/UA-2 identification schema (pdfuaid:part=2,
pdfuaid:rev=2024, ISO 14289-2 clause 5) on a PDF/A-4 copy of an already
tagged PDF. It pairs with --pdfa 4 only: the CLI refuses it without
--pdfa 4 and with any other PDF/A level (usage error), the library refuses
it in Options, and a PDF with no structure tree referring to marked
content is refused instead of stamped. Without --ua, a PDF/A-4 conversion
still preserves an incoming pdfuaid exactly as before, and levels below
PDF/A-4 still strip one (a PDF 1.x file cannot be PDF/UA-2).

Stamping is NOT a PDF/UA-2 compliance check, and no output of this
converter should be called PDF/UA-2 compliant on the strength of the
stamp. On this minimal synth veraPDF 1.30.3 flavour ua2 still fails
exactly one rule, 8.2.5.2-1: the Document element is not in the PDF 2.0
namespace. The remaining FD492 gaps (G2-G8, subagents/fd492-ua2/REPORT.md)
are unchanged by this lane:

  G2  Namespaces are not read or written: no /NS or RoleMapNS resolution,
      no PDF 2.0 namespace on Document. (At PDF/A-4 the structure tree is
      preserved verbatim, so UA-2 types survive; at 2a/3a Tagging still
      role-maps the UA-2-only types to NonStruct.)
  G3  Generators do not wrap content in a single PDF-2.0-namespace
      Document element (pdfa conversion checks no tree shape at A4).
  G4  Structure destinations are not created (every intra-document
      destination still points at a page).
  G5  The UA-2 annotation rules are not checked or repaired (Popup in the
      tree, annot Contents/TU, one widget per Form, AFRelationship/Desc
      on file attachments). At A4 the existing PDF/A allowlist still
      removes Sound/Movie-family annotations.
  G6  Generic H and default-namespace Note are not flagged; they pass
      through A4 untouched (both are forbidden types in UA-2).
  G7  No FENote/Reference machinery and no Title/Aside/Em/Strong/MathML
      emission in the generators.
  G8  No ListNumbering is emitted or checked when Lbl is present.

So: the stamp makes the file identifiable as claiming PDF/UA-2 and makes
the clause-5 identification rules pass; the gaps above mean a stamped
richer document can still fail UA-2 validation (as this synth does, by
one rule). Validate stamped files with a UA-2 validator (e.g. veraPDF
flavour ua2) before relying on the claim. The converter says the same in
Result.unverified() for every stamped conversion.

Tests: pdfa/src/test/java/.../Ua2ClaimTest.java (synthTrioCarriesTheClaim-
AndStaysPdfA4Compliant converts input.pdf afresh and checks pdfa.pdf).
