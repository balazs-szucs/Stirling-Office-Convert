#!/usr/bin/env bash
# oracle-gate.sh, external-oracle check for Stirling Office Convert.
# Kept with the tests (core/src/test/resources/oracle/); there is deliberately
# no CI workflow for it, so it never blocks a pull request. Run it locally.
#
# Runs the built CLI over generated fixtures (and optionally PDFs from an
# external fixture dir), then cross-checks the outputs with independent
# oracles that are never linked into the converter:
#   * mutool (MuPDF) text extraction is the reference text for recall scoring
#   * qpdf --check validates every PDF the converter *writes*
#   * zip/XML integrity validates every .docx the converter writes
#   * LibreOffice (optional, off by default) re-opens the .docx outputs
#
# A check FAILS the gate when the converter's text recall against the oracle
# drops below --min-recall, when a written PDF fails qpdf, when a written
# .docx is not a structurally sound zip/XML package, or when the converter
# exits non-zero. A missing required oracle also fails the gate: a silent
# skip is exactly the failure mode this gate exists to prevent.
#
# Local use:
#   brew install mupdf qpdf            # macOS;  Debian/Ubuntu: apt install mupdf-tools qpdf
#   ./gradlew :cli:jar --no-daemon     # or let this script build it if missing
#   bash core/src/test/resources/oracle/oracle-gate.sh
#   bash core/src/test/resources/oracle/oracle-gate.sh --fixtures /path/to/synth-fixtures
#
# Options:
#   --fixtures DIR          Also convert every *.pdf (depth <= 2) under DIR.
#                           DIR/oracle-known-failures.txt may list basenames
#                           that are expected to fail (one per line,
#                           whitespace-separated reason after the name);
#                           those report XFAIL instead of FAIL.
#   --jar JAR               CLI jar (default cli/build/libs/stirling-office-convert-cli.jar;
#                           built with gradle when missing unless --no-build)
#   --min-recall FLOAT      Bag-of-words recall threshold (default 0.80)
#   --report-dir DIR        Report output (default build/oracle-report)
#   --with-libreoffice      Also re-open .docx outputs with soffice if present
#   --allow-missing-oracles Missing mutool/qpdf warns and skips (exit 0)
#   --no-build              Never build the jar; fail if it is missing
#   --keep-work             Keep the scratch dir (path printed at the end)
#   -h, --help
#
# Environment:
#   ORACLE_REQUIRED=1       (default) missing oracle = gate failure
#   ORACLE_MIN_RECALL, ORACLE_JAR, ORACLE_FIXTURES, ORACLE_REPORT_DIR,
#   ORACLE_WITH_LIBREOFFICE=1, ORACLE_KEEP_WORK=1, ORACLE_MAX_EXTERNAL=N
#   MUTOOL, QPDF, SOFFICE   Oracle binary paths (default: from PATH)
#   JAVA_TOOL_OPTIONS       Defaults to -Djava.awt.headless=true when unset
#
# Exit status: 0 = pass (XFAIL/WARN/SKIP allowed, all printed),
#              1 = oracle disagreement or missing required oracle,
#              2 = usage error / missing jar with --no-build.
# See docs/oracle-gate.md.

set -uo pipefail

export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:--Djava.awt.headless=true}"

# This script lives in the test resources, so walk up to the repository root
# (the directory holding settings.gradle.kts) instead of assuming a fixed depth.
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
while [ "$ROOT" != "/" ] && [ ! -f "$ROOT/settings.gradle.kts" ]; do ROOT="$(dirname "$ROOT")"; done
MUTOOL="${MUTOOL:-mutool}"
QPDF="${QPDF:-qpdf}"
SOFFICE="${SOFFICE:-soffice}"
JAR="${ORACLE_JAR:-$ROOT/cli/build/libs/stirling-office-convert-cli.jar}"
FIXTURE_DIR="${ORACLE_FIXTURES:-}"
MIN_RECALL="${ORACLE_MIN_RECALL:-0.80}"
REPORT_DIR="${ORACLE_REPORT_DIR:-$ROOT/build/oracle-report}"
REQUIRED="${ORACLE_REQUIRED:-1}"
WITH_LO="${ORACLE_WITH_LIBREOFFICE:-0}"
KEEP_WORK="${ORACLE_KEEP_WORK:-0}"
MAX_EXTERNAL="${ORACLE_MAX_EXTERNAL:-20}"
BUILD_IF_MISSING=1

usage() { awk 'NR==1{next} /^#/{sub(/^# ?/,""); print; next} {exit}' "${BASH_SOURCE[0]}"; }

while [ $# -gt 0 ]; do
  case "$1" in
    --fixtures) FIXTURE_DIR="${2:?--fixtures needs a directory}"; shift 2 ;;
    --jar) JAR="${2:?--jar needs a path}"; shift 2 ;;
    --min-recall) MIN_RECALL="${2:?--min-recall needs a value}"; shift 2 ;;
    --report-dir) REPORT_DIR="${2:?--report-dir needs a path}"; shift 2 ;;
    --with-libreoffice) WITH_LO=1; shift ;;
    --allow-missing-oracles) REQUIRED=0; shift ;;
    --no-build) BUILD_IF_MISSING=0; shift ;;
    --keep-work) KEEP_WORK=1; shift ;;
    -h|--help) usage; exit 0 ;;
    *) echo "oracle-gate: unknown argument: $1" >&2; usage >&2; exit 2 ;;
  esac
done

case "$MIN_RECALL" in
  *[!0-9.]*|"") echo "oracle-gate: --min-recall must be a number, got: $MIN_RECALL" >&2; exit 2 ;;
esac

mkdir -p "$REPORT_DIR/files"
REPORT="$REPORT_DIR/oracle-report.txt"
: > "$REPORT"
say() { printf '%s\n' "$*" | tee -a "$REPORT"; }
warn() { printf 'WARN: %s\n' "$*" | tee -a "$REPORT" >&2; }

WORK="$(mktemp -d "${TMPDIR:-/tmp}/oracle-gate.XXXXXX")"
cleanup() { [ "$KEEP_WORK" = 1 ] || rm -rf "$WORK"; }
trap cleanup EXIT

# --- prerequisites -----------------------------------------------------------
missing=""
command -v "$MUTOOL" >/dev/null 2>&1 || missing="$missing mutool(mupdf-tools)"
command -v "$QPDF" >/dev/null 2>&1 || missing="$missing qpdf"
command -v python3 >/dev/null 2>&1 || missing="$missing python3"
if [ -n "$missing" ]; then
  if [ "$REQUIRED" = 1 ]; then
    say "FAIL prerequisite: missing oracle tool(s):$missing"
    say "  install: sudo apt-get install -y mupdf-tools qpdf   (or: brew install mupdf qpdf)"
    say "  or re-run with --allow-missing-oracles to skip explicitly (never silent)."
    exit 1
  fi
  warn "missing:$missing, ORACLE GATE SKIPPED via explicit --allow-missing-oracles/ORACLE_REQUIRED=0"
  exit 0
fi

if [ ! -f "$JAR" ]; then
  if [ "$BUILD_IF_MISSING" != 1 ]; then
    echo "oracle-gate: jar not found: $JAR (and --no-build given)" >&2; exit 2
  fi
  say "jar missing; building: ./gradlew :cli:jar --no-daemon --max-workers=2"
  if ! (cd "$ROOT" && ./gradlew :cli:jar --no-daemon --max-workers=2) >"$WORK/build.log" 2>&1; then
    tail -n 40 "$WORK/build.log" | tee -a "$REPORT"; say "FAIL prerequisite: CLI jar build failed"; exit 1
  fi
  [ -f "$JAR" ] || { say "FAIL prerequisite: expected jar still missing: $JAR"; exit 1; }
fi

have_lo=0
if [ "$WITH_LO" = 1 ]; then
  command -v "$SOFFICE" >/dev/null 2>&1 && have_lo=1 || \
    warn "LibreOffice requested (--with-libreoffice) but $SOFFICE not found; LO checks skipped (LO is never required)"
fi

# --- helpers -----------------------------------------------------------------
cat > "$WORK/make_fixtures.py" <<'PY'
import sys
def esc(s): return s.replace("\\", r"\\").replace("(", r"\(").replace(")", r"\)")
def make_pdf(path, pages):
    objs = []  # bytes per object, 1-indexed by position
    font = 3
    kids = []
    page_obj = 4
    content_obj = {}
    for i in range(len(pages)):
        kids.append(page_obj + 2 * i); content_obj[page_obj + 2 * i] = page_obj + 2 * i + 1
    objs.append(b"<< /Type /Catalog /Pages 2 0 R >>")                       # 1
    kids_s = " ".join("%d 0 R" % k for k in kids)
    objs.append(("<< /Type /Pages /Count %d /Kids [%s] >>" % (len(pages), kids_s)).encode())  # 2
    objs.append(b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")  # 3
    for i, lines in enumerate(pages):
        pno = page_obj + 2 * i
        stream = ["BT /F1 18 Tf 72 720 Td 22 TL"]
        for j, line in enumerate(lines):
            if j: stream.append("T*")
            stream.append("(%s) Tj" % esc(line))
        stream.append("ET")
        body = ("\n".join(stream) + "\n").encode("latin-1")
        objs.append(("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] "
                     "/Resources << /Font << /F1 %d 0 R >> >> /Contents %d 0 R >>"
                     % (font, pno + 1)).encode())
        objs.append(b"<< /Length %d >>\nstream\n" % len(body) + body + b"endstream")
    out = bytearray(b"%PDF-1.4\n")
    offsets = []
    for i, body in enumerate(objs, 1):
        offsets.append(len(out))
        out += b"%d 0 obj\n" % i + body + b"\nendobj\n"
    xref = len(out)
    out += b"xref\n0 %d\n0000000000 65535 f \n" % (len(objs) + 1)
    for off in offsets:
        out += b"%010d 00000 n \n" % off
    out += b"trailer\n<< /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n" % (len(objs) + 1, xref)
    open(path, "wb").write(bytes(out))

outdir = sys.argv[1]
make_pdf(outdir + "/gen-plain.pdf", [[
    "Alpha bravo charlie",
    "Second line here",
    "Numbers 12345 ready",
]])
make_pdf(outdir + "/gen-two-pages.pdf", [
    ["First page alpha words"],
    ["Second page beta words"],
])
open(outdir + "/gen-plain.txt", "w").write(
    "Alpha bravo charlie\nSecond line here\nNumbers 12345 ready\n")
PY

cat > "$WORK/score.py" <<'PY'
import re, sys, zipfile
from collections import Counter
import xml.etree.ElementTree as ET

def tokens(text):
    # Unicode-aware: [^\W_] keeps letters/digits of every script (Arabic,
    # Devanagari, CJK, ...) instead of silently scoring them oracle-empty.
    return Counter(re.findall(r"[^\W_]+", text.lower()))

def recall(oracle_text, cand_text):
    o, c = tokens(oracle_text), tokens(cand_text)
    total = sum(o.values())
    if total == 0:
        return None
    hit = sum(min(n, c.get(tok, 0)) for tok, n in o.items())
    return hit / total

def read_text(path):
    return open(path, encoding="utf-8", errors="ignore").read()

mode, oracle_path, cand_path = sys.argv[1], sys.argv[2], sys.argv[3]
oracle = read_text(oracle_path)
xml_bytes = None
if mode == "docx":
    # Structure first: even when the oracle is empty (salvage cases), a
    # written .docx must still be a sound zip/XML package.
    try:
        z = zipfile.ZipFile(cand_path)
        if z.testzip() is not None:
            print("zip-corrupt"); sys.exit(3)
        xml_bytes = z.read("word/document.xml")  # KeyError -> structural fail
        ET.fromstring(xml_bytes)                 # malformed XML -> fail
    except Exception as e:
        print("docx-structure-fail: %s" % e); sys.exit(3)
if len(tokens(oracle)) == 0:
    print("oracle-empty"); sys.exit(0)
if mode == "text":
    r = recall(oracle, read_text(cand_path))
elif mode == "docx":
    cand = " ".join(t for t in re.split(r"<[^>]+>", xml_bytes.decode("utf-8", "ignore")))
    r = recall(oracle, cand)
else:
    print("bad-mode"); sys.exit(2)
print("%.3f" % r)
PY

PASS=0; FAIL=0; XFAIL=0; XPASS=0; WARN=0
record() { # verdict label detail
  printf '%-28s %-6s %s\n' "$2" "$1" "$3" | tee -a "$REPORT"
}

XF=""
[ -n "$FIXTURE_DIR" ] && [ -f "$FIXTURE_DIR/oracle-known-failures.txt" ] && \
  XF="$(awk '{print $1}' "$FIXTURE_DIR/oracle-known-failures.txt")"
is_xfail() { # basename, generated fixtures are never xfail-eligible
  case "$1" in gen-*) return 1 ;; esac
  for x in $XF; do [ "$x" = "$1" ] && return 0; done; return 1
}
xfail_or_fail() { is_xfail "$1" && echo XFAIL || echo FAIL; }

run_soc() { # run_soc <input> <output> [extra args...]; log at $WORK/last-soc.log
  local in="$1" out="$2"; shift 2
  java -jar "$JAR" "$in" "$@" -o "$out" >"$WORK/last-soc.log" 2>&1
  return $?
}
save_fail() { # copy failing artifacts into the report dir for CI upload
  local src="$1" dst="$2"
  [ -f "$src" ] && cp "$src" "$REPORT_DIR/files/$dst" 2>/dev/null || true
}
check_recall() { # check_recall <fixture-basename> <kind:txt|docx> <oracle.txt> <candidate> [label-kind]
  local base="$1" kind="$2" oracle="$3" cand="$4" scored rc verdict r mode="$2" lkind="${5:-$2}"
  [ "$kind" = txt ] && mode=text
  scored="$(python3 "$WORK/score.py" "$mode" "$oracle" "$cand" 2>/dev/null)"; rc=$?
  if [ "$scored" = "oracle-empty" ]; then
    # Oracle extracts nothing (e.g. intentionally corrupt synth input that
    # only SOC's salvage can open): SOC output present = beyond-oracle, pass.
    case "$kind" in
      txt)  [ -s "$cand" ] && { record WARN "$base:$lkind" "oracle text empty; SOC produced $(wc -c <"$cand" | tr -d ' ') bytes"; WARN=$((WARN+1)); return; } ;;
      docx) [ -f "$cand" ] && { record WARN "$base:$lkind" "oracle text empty; SOC docx produced"; WARN=$((WARN+1)); return; } ;;
    esac
    verdict="$(xfail_or_fail "$base")"; record "$verdict" "$base:$lkind" "oracle text empty and no SOC output"; eval "${verdict}=\$(( ${verdict} + 1 ))"; return
  fi
  if [ $rc -ne 0 ] || [ -z "$scored" ]; then
    verdict="$(xfail_or_fail "$base")"; record "$verdict" "$base:$lkind" "structural check failed (${scored:-no score})"; eval "${verdict}=\$(( ${verdict} + 1 ))"; save_fail "$cand" "$base.$kind.fail"; return
  fi
  r="$scored"
  if python3 -c "import sys; sys.exit(0 if float(sys.argv[1]) >= float(sys.argv[2]) else 1)" "$r" "$MIN_RECALL"; then
    if is_xfail "$base"; then record XPASS "$base:$lkind" "recall $r >= $MIN_RECALL (was expected to fail; remove from known-failures)"; XPASS=$((XPASS+1));
    else record PASS "$base:$lkind" "recall $r >= $MIN_RECALL"; PASS=$((PASS+1)); fi
  else
    verdict="$(xfail_or_fail "$base")"; record "$verdict" "$base:$lkind" "recall $r < $MIN_RECALL"; eval "${verdict}=\$(( ${verdict} + 1 ))"; save_fail "$cand" "$base.$kind.fail"; save_fail "$oracle" "$base.oracle.txt"
  fi
}
check_qpdf() { # check_qpdf <fixture-basename> <kind> <pdf-the-converter-wrote>
  local base="$1" kind="$2" pdf="$3" verdict
  if "$QPDF" --check "$pdf" >"$WORK/last-qpdf.log" 2>&1; then
    record PASS "$base:$kind" "qpdf --check clean"; PASS=$((PASS+1))
  else
    verdict="$(xfail_or_fail "$base")"; record "$verdict" "$base:$kind" "qpdf --check failed"; eval "${verdict}=\$(( ${verdict} + 1 ))"; save_fail "$pdf" "$base.$kind.fail.pdf"
  fi
}
# input qpdf result is informational only: corrupt synth inputs are the point
# of salvage tests; only converter *outputs* must be qpdf-clean.

oracle_text() { # oracle_text <pdf> <out.txt> ; never fails the gate by itself
  "$MUTOOL" draw -F txt -o "$2" "$1" >"$WORK/last-mutool.log" 2>&1 || true
  [ -f "$2" ] || : > "$2"
}

check_pdf_fixture() { # check_pdf_fixture <pdf> <xfail-eligible-as-derived>
  local pdf="$1" base label oracle_txt soc_txt soc_docx rc verdict
  base="$(basename "$pdf")"; label="${base%.pdf}"
  oracle_txt="$WORK/$label.oracle.txt"; oracle_text "$pdf" "$oracle_txt"
  say "== $base  (mutool tokens: $(python3 -c "import re,sys;print(len(re.findall(r'[^\W_]+',open(sys.argv[1],errors='ignore').read().lower())))" "$oracle_txt"))"

  soc_txt="$WORK/out/$label.txt"; rc=0; rm -f "$soc_txt"
  run_soc "$pdf" "$soc_txt" || rc=$?
  if [ $rc -ne 0 ]; then verdict="$(xfail_or_fail "$base")"; record "$verdict" "$label:txt" "SOC pdf->txt exited $rc"; eval "${verdict}=\$(( ${verdict} + 1 ))"; tail -n 3 "$WORK/last-soc.log" | tee -a "$REPORT";
  elif [ -f "$soc_txt" ]; then check_recall "$base" txt "$oracle_txt" "$soc_txt";
  else verdict="$(xfail_or_fail "$base")"; record "$verdict" "$label:txt" "SOC pdf->txt produced no output"; eval "${verdict}=\$(( ${verdict} + 1 ))"; fi

  soc_docx="$WORK/out/$label.docx"; rc=0; rm -f "$soc_docx"
  run_soc "$pdf" "$soc_docx" || rc=$?
  if [ $rc -ne 0 ]; then verdict="$(xfail_or_fail "$base")"; record "$verdict" "$label:docx" "SOC pdf->docx exited $rc"; eval "${verdict}=\$(( ${verdict} + 1 ))"; tail -n 3 "$WORK/last-soc.log" | tee -a "$REPORT";
  elif [ -f "$soc_docx" ]; then check_recall "$base" docx "$oracle_txt" "$soc_docx";
  else verdict="$(xfail_or_fail "$base")"; record "$verdict" "$label:docx" "SOC pdf->docx produced no output"; eval "${verdict}=\$(( ${verdict} + 1 ))"; fi

  if [ "$WITH_LO" = 1 ] && [ "$have_lo" = 1 ] && [ -f "$soc_docx" ]; then
    local lo_dir="$WORK/lo-$label"; mkdir -p "$lo_dir"
    if "$SOFFICE" --headless --norestore --convert-to pdf --outdir "$lo_dir" "$soc_docx" >"$WORK/last-lo.log" 2>&1 && [ -f "$lo_dir/$label.pdf" ]; then
      record PASS "$label:libreoffice" "LibreOffice re-opened SOC docx"; PASS=$((PASS+1))
    else record WARN "$label:libreoffice" "LibreOffice could not re-open SOC docx (advisory only)"; WARN=$((WARN+1)); tail -n 3 "$WORK/last-lo.log" | tee -a "$REPORT"; fi
  fi
}

# --- run ---------------------------------------------------------------------
say "oracle-gate: jar=$JAR"
say "oracle-gate: mutool=$($MUTOOL --version 2>&1 | head -n 1) qpdf=$($QPDF --version 2>&1 | head -n 1) min-recall=$MIN_RECALL required=$REQUIRED libreoffice=$WITH_LO"
mkdir -p "$WORK/out"
python3 "$WORK/make_fixtures.py" "$WORK"

for pdf in "$WORK"/gen-plain.pdf "$WORK"/gen-two-pages.pdf; do
  check_pdf_fixture "$pdf"
done

if [ -n "$FIXTURE_DIR" ]; then
  [ -d "$FIXTURE_DIR" ] || { say "FAIL prerequisite: --fixtures dir not found: $FIXTURE_DIR"; exit 1; }
  count=0
  find "$FIXTURE_DIR" -maxdepth 2 -name '*.pdf' -type f | sort > "$WORK/external.txt"
  while IFS= read -r pdf; do
    count=$((count+1)); [ $count -le "$MAX_EXTERNAL" ] || { say "SKIP external fixtures beyond ORACLE_MAX_EXTERNAL=$MAX_EXTERNAL"; break; }
    check_pdf_fixture "$pdf"
  done < "$WORK/external.txt"
fi

# Reverse direction: SOC writes the PDF here, so qpdf must be clean on it and
# MuPDF must recover the source words from it.
for spec in "txt2pdf:$WORK/gen-plain.txt:$WORK/gen-plain.txt" \
            "pdfa2b:$WORK/gen-plain.pdf:$WORK/gen-plain.oracle.txt"; do
  kind="${spec%%:*}"; rest="${spec#*:}"; input="${rest%%:*}"; expected="${rest#*:}"
  [ -f "$expected" ] || oracle_text "$input" "$expected"
  out="$WORK/gen-$kind.pdf"; rc=0
  if [ "$kind" = txt2pdf ]; then run_soc "$input" "$out" || rc=$?;
  else run_soc "$input" "$out" --pdfa 2b || rc=$?; fi
  if [ $rc -ne 0 ] || [ ! -f "$out" ]; then
    record FAIL "gen-plain:$kind" "SOC conversion failed (exit $rc)"; FAIL=$((FAIL+1)); tail -n 3 "$WORK/last-soc.log" | tee -a "$REPORT"; continue
  fi
  check_qpdf "gen-plain.pdf" "$kind" "$out"
  out_txt="$WORK/gen-$kind.txt"; oracle_text "$out" "$out_txt"
  check_recall "gen-plain.pdf" txt "$expected" "$out_txt" "$kind"
done

say "RESULT pass=$PASS fail=$FAIL xfail=$XFAIL xpass=$XPASS warn=$WARN"
[ "$KEEP_WORK" = 1 ] && say "work dir kept: $WORK"
if [ "$FAIL" -gt 0 ]; then say "ORACLE GATE: FAIL"; exit 1; fi
say "ORACLE GATE: PASS"
