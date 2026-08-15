# Synthetic UI-ADOAAA-010R fixture

`ui-adoaaa-010r-synthetic.tsv.txt` is synthetic test data, not an actual G2B export.

It is based only on the approved evidence: UTF-16 BOM, tab-separated records, and the exact nine production headers. Tests encode this UTF-8 source as UTF-16LE or UTF-16BE and prepend the matching BOM.

The extra `국내실적금액` column proves that report ingestion ignores it. Preamble labels, date formats, real value aliases, header order, and quoting habits are not claimed as actual export evidence.
