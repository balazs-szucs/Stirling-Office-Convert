synth/hyphen-langs — non-English automatic hyphenation (FD332)

input.docx
  Synthetic DOCX with <w:autoHyphenation/> and a 357-twip hyphenation zone
  (word/settings.xml), a justified three-column section, and one justified
  paragraph block per language. Each run carries its language in
  <w:rPr><w:lang w:val="..."/>: de-DE (German), es-ES (Spanish), fr-FR
  (French). Long words are repeated so column breaks fall inside words.

output.pdf
  input.docx converted with OfficeToPdf (the :topdf converter). Expected:
  lines ending in "-" inside all three language blocks, split at the
  languages' own Liang pattern points, e.g.
    de: Bun-desregierung, Verantwor-tung, Kinder-garten
    es: extraordinaria-mente, cual-quier
    fr: res-ponsabilité, interna-tionale, adminis-tration
  Turning autoHyphenation off, or labelling the same German text it-IT
  (no bundled patterns), produces no hyphenated lines; see
  HyphenLangsTest.germanSpanishAndFrenchRunLanguagesHyphenateOnlyWhenEnabled
  and synthFixtureHyphenatesInAllThreeLanguages (HyphenLangsTest.java),
  which re-renders this input.docx and asserts the hyphenated lines.

Patterns
  hyph/de_DE.dic, es_ES.dic, fr_FR.dic come from the hyph-utf8 TeX pattern
  files (CTAN language/hyph-utf8, MIT) via topdf/tools/generate_patterns.py;
  provenance and licences are preserved in the .txt file beside each .dic.
