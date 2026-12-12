Metadata torture fixture for fix/exp-meta-torture (see MetadataFidelityTest).

input.pdf: one page; Info dict with Title/Author/Subject/Keywords/Creator/Producer,
CreationDate D:20190615102030+02'00', ModDate, /Trapped/True and custom keys
/CustomKey1, /CustomKey2, /GTS_PDFXVersion. XMP packet with duplicated dc:title
descriptions (second one carrying only xml:lang=x-default), fr/de language
alternatives, xmpRights, photoshop, xmpMM DocumentID/InstanceID/History,
exif/IPTC/plus/pdfx properties, a described fx:DocumentType (extension schema)
and undescribed custom properties.

rewritten-2b.pdf / rewritten-4.pdf: converter output at PDF/A-2b and PDF/A-4.

Field survival (input -> 2b | 4):
- Title/Author/Subject/Keywords/Creator/Producer: survive, Info wins over XMP.
- dc:title fr alternative: lost before the fix (duplicate description); survives now.
- dc:description de alternative: survives both.
- dc:creator: 2b/4 = Seq[Info Author, Second Author, Bob Second];
  at PDF/A-1 it stays one joined entry (ISO 19005-1 6.7.3-3).
- CreationDate: survives (+02'00' Info, +02:00 XMP); fractional seconds in XMP do not
  round-trip (PDF date grammar has none). ModDate/ModifyDate/MetadataDate = conversion time.
- Trapped: Info /True wins over XMP False, both levels.
- Custom Info string keys: 2b in Info only; 4 as docinfo: XMP properties (Info dict dropped).
- xmpRights, dc:rights/subject/language/publisher, photoshop whitelist, xmp:Label/Rating,
  xmpMM DocumentID/InstanceID/VersionID/History (repaired at 2b): survive.
- Described fx:DocumentType: survives both. Undescribed fx/custom: dropped at 2b, kept at 4.
- exif, IPTC core, plus, pdfx: dropped at 2b (not predefined), kept verbatim at 4.
