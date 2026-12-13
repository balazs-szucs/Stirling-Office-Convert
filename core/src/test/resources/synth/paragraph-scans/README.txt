Synth trio for paragraph grouping/measuring and paragraph factory scans.

input.pdf  Two-page PDF generated in code by ParagraphScansTest.synthPdf():
           a title, headings, a multi-line body paragraph, a numbered list
           with wrapped items, a bullet list with a wrapped item, a short
           paragraph, then a second page with a body paragraph and a
           restarted numbered list. No wall-clock assertions use this file.

output.txt Expected DOCX paragraph dump (style|list|text, one paragraph per
           line, list as ilvl:numId or empty) produced by converting
           input.pdf with the unmodified base code (origin/main 386b68f87).
           ParagraphScansTest.trioFixtureMatchesTheBaseTextDump reconverts
           input.pdf and requires an extraction identical to this dump, so
           the paragraph-scan optimisation is locked to base-identical
           DOCX text and structure. The same shapes converted to EPUB are
           asserted in ParagraphScansTest.epubCarriesTheSameParagraphTexts.
