I18N torture document printed from HTML by Chrome (torture-chrome.pdf).
Open the PDF to see each line; expected.txt is the logical-order text the
converter extracts from it (Chrome header/footer lines excluded there).

Expected logical text, one source paragraph per line:
  arabic_pure:             مرحبا بالعالم
  arabic_mixed_ltr_base:   Hello مرحبا بالعالم 123 World
  arabic_mixed_rtl_base:   قال الطالب John أمس حصل على 123 نقطة
  arabic_numbers:          السعر 1234 ريال وعدد ٥٦٧
  arabic_presentation:     صلى الله عليه وسلم الله بسم الله   (from presentation forms)
  arabic_join_check:       بسم الله الرحمن الرحيم
  hebrew_pure:             שלום עולם
  hebrew_mixed:            שלום John 123 עולם
  hebrew_niqqud:           שָׁלוֹם עוֹלָם
  hebrew_numbers:          מחיר 1234 שקלים
  devanagari_prebase:      हिन्दी कर्म राष्ट्र क्षत्रिय
  devanagari_conjunct:     विद्यालय संस्कृत क्षमा
  bengali_prebase:         বাংলা কলকাতা
  thai_nospace:            ภาษาไทยไม่มีวรรคตอนแต่ต้องตัดคำให้ถูกต้องและอ่านได้ชัดเจน
  thai_simple:             สวัสดีชาวโลกนี่คือการทดสอบ
  cjk_ja / cjk_zh / cjk_kinsoku: Japanese and Chinese sentences (see source HTML lines in the PDF)
  cjk_nnbsp:               東京<NNBSP>2024年と大阪<NNBSP>123個
  ethiopic:                ሰላም ዓለም እንዴት ነዎት
  mongolian:               ᠮᠣᠩᠭᠣᠯ ᠤᠯᠤᠰ
  mixed_doc_line:          The meeting החלטה התקבלה ביום 2024-01-15 על ידי John Smith

Known residual: the two Thai paragraphs (and the Bengali/Thai boundary)
come out without a paragraph break between them in expected.txt, as
extracted; the words themselves are in logical order.

Known ambiguity: in arabic_mixed_ltr_base a European number run sitting
between Latin and Arabic text has the same visual layout whether it was
written before or after the Arabic run, so extractors (this one, MuPDF,
poppler) all place it before the Arabic run. See WorldScriptsTest.
