HTML metadata fixture (branch fix/exp-struct-html-metadata).

input.html  HTML page whose head carries <title>Html Meta Title</title>,
            meta author "Html Author Person", meta description
            "A described page" and meta keywords "alpha, beta".
output.pdf  The same page converted to PDF by the fixed converter.

Open output.pdf in a PDF viewer and read its document properties
(or run `mutool show output.pdf trailer`): Title, Author, Subject and
Keywords are all present. Before the fix the description and keywords
were dropped because the HTML layout passes through a rewritten Word
package that only carries title and author; the fix applies the page's
own meta values to the PDF document info at render time.

Survival table (HTML head -> PDF info):

  <title>                  /Title      already crossed
  meta[name=author]        /Author     already crossed
  meta[name=description]   /Subject    new
  meta[name=keywords]      /Keywords   new

The in-code check is HtmlMetadataTest (topdf module, html package).
