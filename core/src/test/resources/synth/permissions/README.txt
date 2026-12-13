FD450 synth fixture: PDF copy permission denied

input.pdf
  One-page PDF, Helvetica text:
    Permission protected sample
    Copying is denied by this PDF's permissions.
  Document title: FD450 copy-denied sample
  Protected with PDFBox StandardProtectionPolicy, 128-bit AES:
    owner password: ownerpw
    user password:  userpw
  AccessPermission: canExtractContent=false,
  canExtractForAccessibility=false. Print/modify and the other
  bits are left allowed, so a refusal can only be attributed to
  the copy (extract) bit.

output.txt
  The text a lawful conversion produces when the file is opened
  with the owner password. The user password (or, for variants
  with an empty user password, opening with no password) must
  instead be refused for TXT/DOCX/EPUB and the other
  content-extracting conversions, with no output written.

Policy (FD450)
  Content-extracting conversions require the PDF copy permission
  (Permission bit 5, canExtractContent). Opening with the owner
  password grants every permission and is always allowed.
  Opening with the user password while copy is denied is refused
  with CopyPermissionDeniedException naming the copy permission.
  The separate extract-for-accessibility bit does not satisfy a
  general office conversion. Print/modify bits alone do not
  block extraction. Storage/metadata opens that keep the PDF
  itself (PdfFiles.openAsStored/openUnrepaired, pageCount, and
  the optimizer, which preserves the encryption and permissions)
  are unaffected.
