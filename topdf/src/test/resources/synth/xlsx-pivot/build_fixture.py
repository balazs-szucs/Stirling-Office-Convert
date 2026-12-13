#!/usr/bin/env python3
"""Build input.xlsx for the FD464 pivot/sparkline probe (hand-built XML; openpyxl cannot write either).

Sheets: Data (pivot source), Report (pivot cache + definition parts beside the cached result
cells Excel wrote into sheetData), Trends (x14 sparkline groups: line, column, win/loss).
Usage: python3 build_fixture.py [output.xlsx]
"""
import sys
import zipfile

MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
NS = f'xmlns="{MAIN}" xmlns:r="{R}"'


def inline(ref, txt):
    return f'<c r="{ref}" t="inlineStr"><is><t>{txt}</t></is></c>'


def num(ref, v):
    return f'<c r="{ref}"><v>{v}</v></c>'


def xdecl(body):
    return '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' + body


def rels(items):
    body = "".join(f'<Relationship Id="{i}" Type="{R}/{t}" Target="{tg}"/>' for i, t, tg in items)
    return xdecl(f'<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
                 f'{body}</Relationships>')


ROWS = [("East", "Apple", 10), ("East", "Banana", 20), ("West", "Apple", 5), ("West", "Banana", 7)]

data = ("<sheetData><row r=\"1\">" + inline("A1", "Region") + inline("B1", "Product")
        + inline("C1", "Sales") + "</row>" + "".join(
            f'<row r="{i}">' + inline(f"A{i}", r) + inline(f"B{i}", p) + num(f"C{i}", s) + "</row>"
            for i, (r, p, s) in enumerate(ROWS, 2)) + "</sheetData>")
data_ws = f"<worksheet {NS}>{data}</worksheet>"

# Cached pivot result cells (East 10+20=30, West 5+7=12, grand total 42) plus the pivot part link.
report_ws = (f"<worksheet {NS}><sheetData>"
             "<row r=\"1\">" + inline("A1", "Sum of Sales") + inline("B1", "Sales") + "</row>"
             "<row r=\"2\">" + inline("A2", "East") + num("B2", 30) + "</row>"
             "<row r=\"3\">" + inline("A3", "West") + num("B3", 12) + "</row>"
             "<row r=\"4\">" + inline("A4", "Grand Total") + num("B4", 42) + "</row>"
             "</sheetData><pivotTableParts count=\"1\"><pivotTablePart r:id=\"rIdPT\"/></pivotTableParts>"
             "</worksheet>")


def group(kind, rgb, extra, color_extra, f, sqref):
    return (f'<x14:sparklineGroup type="{kind}" {extra}>'
            f'<x14:colorSeries><xm:color rgb="{rgb}"/></x14:colorSeries>{color_extra}'
            f'<x14:sparklines><x14:sparkline><xm:f>{f}</xm:f><xm:sqref>{sqref}</xm:sqref>'
            f'</x14:sparkline></x14:sparklines></x14:sparklineGroup>')


spark_ext = ('<extLst><ext uri="{05C60535-1F79-4E73-B960-9F3072372D36}" '
             'xmlns:x14="http://schemas.microsoft.com/office/spreadsheetml/2009/9/main">'
             '<x14:sparklineGroups xmlns:xm="http://schemas.microsoft.com/office/excel/2006/main">'
             + group("line", "FFFF0000", 'lineWeight="1.5" displayEmptyCellsAs="gap" markers="1" high="1"',
                     '<x14:colorHigh><xm:color rgb="FFFF00FF"/></x14:colorHigh>', "Trends!$B$2:$F$2", "G2")
             + group("column", "FF0000FF", 'displayEmptyCellsAs="gap" minAxisType="group" maxAxisType="group"', "", "Trends!$B$3:$F$3", "G3")
             + group("stacked", "FF00B050", 'displayEmptyCellsAs="gap"',
                     '<x14:colorNegative><xm:color rgb="FFFF0000"/></x14:colorNegative>',
                     "Trends!$B$4:$F$4", "G4")
             + '</x14:sparklineGroups></ext></extLst>')

cols = ('<cols><col min="1" max="1" width="12" customWidth="1"/>'
        '<col min="2" max="7" width="10" customWidth="1"/></cols>')
trends = ("<sheetData><row r=\"1\">" + inline("A1", "Series") + inline("B1", "M1") + inline("C1", "M2")
          + inline("D1", "M3") + inline("E1", "M4") + inline("F1", "M5") + inline("G1", "SparkTarget")
          + "</row>"
          "<row r=\"2\">" + inline("A2", "LineRow") + num("B2", 2) + num("C2", 8) + num("D2", 4)
          + num("E2", 9) + num("F2", 5) + "</row>"
          "<row r=\"3\">" + inline("A3", "ColumnRow") + num("B3", 10) + num("C3", 3) + num("D3", 6)
          + num("E3", 2) + num("F3", 7) + "</row>"
          "<row r=\"4\">" + inline("A4", "WinLossRow") + num("B4", 3) + num("C4", -2) + num("D4", 0)
          + num("E4", 5) + num("F4", -1) + "</row></sheetData>")
trends_ws = f"<worksheet {NS}>{cols}{trends}{spark_ext}</worksheet>"

cache_def = (f'<pivotCacheDefinition {NS} r:id="rIdRec" dataCaption="Values" recordCount="4">'
             '<cacheSource type="worksheet"><worksheetSource ref="A1:C5" sheet="Data"/></cacheSource>'
             '<cacheFields count="3">'
             '<cacheField name="Region" numFmtId="0"><sharedItems containsSemiMixedTypes="0" '
             'containsString="1" containsNumber="0" containsInteger="0"><s v="East"/><s v="West"/>'
             '</sharedItems></cacheField>'
             '<cacheField name="Product" numFmtId="0"><sharedItems containsSemiMixedTypes="0" '
             'containsString="1" containsNumber="0" containsInteger="0"><s v="Apple"/><s v="Banana"/>'
             '</sharedItems></cacheField>'
             '<cacheField name="Sales" numFmtId="0"><sharedItems containsSemiMixedTypes="0" '
             'containsString="0" containsNumber="1" containsInteger="1">'
             '<n v="10"/><n v="20"/><n v="5"/><n v="7"/></sharedItems></cacheField>'
             '</cacheFields></pivotCacheDefinition>')

records = (f'<pivotCacheRecords {NS} count="4">' + "".join(
    f'<r><x v="{[0, 0, 1, 1][i]}"/><x v="{[0, 1, 0, 1][i]}"/><n v="{s}"/></r>'
    for i, (_, _, s) in enumerate(ROWS)) + '</pivotCacheRecords>')

pivot_table = (f'<pivotTableDefinition {NS} name="PivotTable1" cacheId="0" dataCaption="Values" '
               'rowGrandTotals="1" colGrandTotals="0" showDrill="1">'
               '<location ref="A1:B4" firstHeaderRow="1" firstDataRow="2" firstDataCol="1"/>'
               '<pivotFields count="3">'
               '<pivotField axis="axisRow" showAll="0"><items count="3"><item x="0"/><item x="1"/>'
               '<item h="1" t="default"/></items></pivotField>'
               '<pivotField showAll="0"><items count="1"><item h="1" t="default"/></items></pivotField>'
               '<pivotField dataField="1" showAll="0"><items count="1">'
               '<item h="1" t="default"/></items></pivotField></pivotFields>'
               '<rowFields count="1"><field x="0"/></rowFields>'
               '<dataFields count="1"><dataField name="Sum of Sales" fldGroup="2" baseField="0" '
               'baseItem="0"/></dataFields>'
               '<styleInfo name="PivotStyleLight9" showRowHeaders="1" showColHeaders="1" '
               'showRowStripes="0" showColStripes="0"/></pivotTableDefinition>')

parts = {
    "[Content_Types].xml": xdecl(
        '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
        '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.'
        'relationships+xml"/><Default Extension="xml" ContentType="application/xml"/>'
        '<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-'
        'officedocument.spreadsheetml.sheet.main+xml"/>'
        + "".join(f'<Override PartName="/xl/worksheets/sheet{n}.xml" ContentType="application/vnd.'
                  f'openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>' for n in (1, 2, 3))
        + '<Override PartName="/xl/pivotCache/pivotCacheDefinition1.xml" ContentType="application/'
          'vnd.openxmlformats-officedocument.spreadsheetml.pivotCacheDefinition+xml"/>'
          '<Override PartName="/xl/pivotCache/pivotCacheRecords1.xml" ContentType="application/vnd.'
          'openxmlformats-officedocument.spreadsheetml.pivotCacheRecords+xml"/>'
          '<Override PartName="/xl/pivotTables/pivotTable1.xml" ContentType="application/vnd.'
          'openxmlformats-officedocument.spreadsheetml.pivotTable+xml"/></Types>'),
    "_rels/.rels": rels([("rId1", "officeDocument", "xl/workbook.xml")]),
    "xl/_rels/workbook.xml.rels": rels([
        ("rIdS1", "worksheet", "worksheets/sheet1.xml"),
        ("rIdS2", "worksheet", "worksheets/sheet2.xml"),
        ("rIdS3", "worksheet", "worksheets/sheet3.xml"),
        ("rIdPC", "pivotCacheDefinition", "pivotCache/pivotCacheDefinition1.xml")]),
    "xl/workbook.xml": xdecl(
        f'<workbook {NS}><sheets>'
        '<sheet name="Data" sheetId="1" r:id="rIdS1"/>'
        '<sheet name="Report" sheetId="2" r:id="rIdS2"/>'
        '<sheet name="Trends" sheetId="3" r:id="rIdS3"/></sheets>'
        '<pivotCaches><pivotCache cacheId="0" r:id="rIdPC"/></pivotCaches></workbook>'),
    "xl/worksheets/sheet1.xml": xdecl(data_ws),
    "xl/worksheets/sheet2.xml": xdecl(report_ws),
    "xl/worksheets/_rels/sheet2.xml.rels": rels([("rIdPT", "pivotTable", "../pivotTables/pivotTable1.xml")]),
    "xl/worksheets/sheet3.xml": xdecl(trends_ws),
    "xl/pivotCache/pivotCacheDefinition1.xml": xdecl(cache_def),
    "xl/pivotCache/_rels/pivotCacheDefinition1.xml.rels": rels(
        [("rIdRec", "pivotCacheRecords", "pivotCacheRecords1.xml")]),
    "xl/pivotCache/pivotCacheRecords1.xml": xdecl(records),
    "xl/pivotTables/pivotTable1.xml": xdecl(pivot_table),
}

out = sys.argv[1] if len(sys.argv) > 1 else "input.xlsx"
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
    for name, body in parts.items():
        z.writestr(name, body)
print(out)
