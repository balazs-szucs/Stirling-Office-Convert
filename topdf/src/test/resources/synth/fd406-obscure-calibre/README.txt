Obscure Calibre formats and UOF: supported-by-content vs refused-by-name (FD406).

input.uot is a minimal UOF 1.0 text document (single XML file, the 2003 UOF
namespace, one segment holding "FD406 UOF1 body"), synthesised in code in
subagents/fd406-txtrz/work/synth.py. SOC converts UOF 1.0 by sniffing its
content, whatever the file is named (.uot, .txt, .html, .xml, .zip all reach
the UOF reader); output.pdf is input.uot converted by :topdf and still
extracts the body text.

The refused kinds have no output.pdf by design; they are refused with the
format named in the message, by title (.txtz/.txtrz/.cbc/.cbz) and by
content (the same bytes renamed .zip, .epub, .txt or .docx):

  TXTZ  Calibre zipped text: index.txt (or .md/.textile) + metadata.opf.
        (.txtrz has no Calibre plugin; it is read as a misnamed .txtz.)
  CBC   a ZIP holding comic archives plus comics.txt listing
        "filename:title" lines - including a title-only comics.txt whose
        listed comics are missing.
  CBZ   a comic archive: page images plus ComicInfo.xml.
  UOF 2.0  a ZIP whose uof.xml (root, nested, "./" or upper-case) declares
        the 2009 UOF namespace. UOF 1.0 above is supported; 2.0 is refused
        with the UOF 1.0 / .docx remedy.

An archive holding only metadata.opf (TXTZ title-only) or only page images
(no ComicInfo.xml) is not named by content - those shapes are also how other
zip packages start - and keeps the generic ZIP package refusal. Obscure
Calibre cross-check: the installed ebook-convert converts the TXTZ, CBC and
CBZ synths used while probing, errors on the title-only CBC ("has no
comics"), and has no plugin for .txtrz or for UOF.

See ObscureCalibreFormatsTest for the refusal assertions behind this sample.
