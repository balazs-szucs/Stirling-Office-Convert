FD611 synth hostile CFF fixtures (each 100-101 bytes, built the same way as
valid.cff: 3 glyphs, format-0 charset, one local subr; only the named
DICT claim differs from valid.cff):

valid.cff                      control: hollow() must return a subset
private-size-lies.cff          Private DICT size claims ~5 KB past EOF
private-size-overflow.cff      Private DICT size claims Integer.MAX_VALUE
truncated-final-byte.cff       valid.cff minus the final local-subr byte
encoding-offset-near-eof.cff   Encoding offset points 2 bytes before EOF

Consumed by stirling.software.officeconvert.fonts.FontSafetyTest (trio).
