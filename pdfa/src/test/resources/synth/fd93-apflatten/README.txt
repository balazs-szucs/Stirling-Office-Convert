FD93 synth trio — annotation appearance flattening (PDF/A conversion).

input.pdf     Synthetic 400x400 page (see gen_fixture.py): blue background plus a
              Redact, an unknown-subtype (CustomThing) and a FileAttachment
              annotation, each with a solid-colour appearance, and an AP-less
              Stamp named /Approved with /C[1 0 0].
expected.txt  What a PDF/A-1b conversion must leave behind: the three removed
              annotations' appearances drawn into the page content, and the
              stamp kept with a generated APPROVED appearance.

Covered by AnnotationFlattenTest.synthTrioBakesRemovedAnnotationsAndDrawsTheStamp
in pdfa/src/test.
