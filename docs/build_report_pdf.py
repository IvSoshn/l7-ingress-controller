#!/usr/bin/env python3
"""Render REPORT.md to a print-ready HTML/PDF using Edge/Chrome headless."""
import subprocess
import sys
from pathlib import Path

import markdown

ROOT = Path(__file__).resolve().parent.parent
REPORT = ROOT / "REPORT.md"
DIST = ROOT / "dist"
DIST.mkdir(exist_ok=True)
HTML = DIST / "technical-report.html"
PDF = DIST / "Safe-Deploy-Gateway-Technical-Report.pdf"

CSS = """
@page { size: A4; margin: 16.5mm 14.5mm 15.5mm 14.5mm; }
html { -webkit-print-color-adjust: exact; print-color-adjust: exact; }
body { font-family: "Segoe UI", "Liberation Sans", Arial, sans-serif; font-size: 10.3pt;
       line-height: 1.43; color: #1d2733; margin: 0; }
h1 { font-size: 21pt; line-height: 1.2; margin: 0 0 6pt 0; color: #123a5a;
     border-bottom: 3px solid #2f6f9f; padding-bottom: 6pt; }
h2 { font-size: 14.2pt; margin: 15pt 0 5pt 0; color: #123a5a;
     border-bottom: 1px solid #b9cfe0; padding-bottom: 2pt; page-break-after: avoid; }
h3 { font-size: 11.8pt; margin: 11pt 0 4pt 0; color: #1d4f73; page-break-after: avoid; }
p { margin: 0 0 5.5pt 0; text-align: justify; }
ul, ol { margin: 0 0 7pt 18pt; padding: 0; }
li { margin-bottom: 2pt; }
code { font-family: "Cascadia Mono", Consolas, monospace; font-size: 9pt;
       background: #eef3f7; padding: 1px 3px; border-radius: 3px; }
pre { background: #f4f7fa; border: 1px solid #d5e0e8; border-radius: 5px;
      padding: 7pt 9pt; font-size: 8.4pt; line-height: 1.35; white-space: pre-wrap;
      page-break-inside: avoid; }
pre code { background: none; padding: 0; }
table { border-collapse: collapse; width: 100%; margin: 6.5pt 0 9pt 0;
        font-size: 8.9pt; page-break-inside: avoid; }
th { background: #dce9f3; color: #123a5a; text-align: left; }
th, td { border: 1px solid #b9cfe0; padding: 3.2pt 5pt; vertical-align: top; }
tr:nth-child(even) td { background: #f7fafc; }
img { max-width: 98%; height: auto; display: block; margin: 7pt auto 9pt auto;
      page-break-inside: avoid; }
blockquote { border-left: 3px solid #2f6f9f; margin: 8pt 0; padding: 2pt 0 2pt 10pt;
             color: #345; background: #f4f8fb; }
hr { border: none; border-top: 1px solid #c9d8e4; margin: 12pt 0; }
a { color: #1d5f8a; text-decoration: none; }
.small { font-size: 8.6pt; color: #5a6b7b; }
"""


def build() -> Path:
    text = REPORT.read_text(encoding="utf-8")
    body = markdown.markdown(
        text,
        extensions=["tables", "fenced_code", "sane_lists", "toc"],
        output_format="html5",
    )
    base = ROOT.as_uri() + "/"
    html = f"""<!doctype html>
<html lang="ru">
<head>
<meta charset="utf-8">
<base href="{base}">
<title>Safe-Deploy Gateway — Technical Report</title>
<style>{CSS}</style>
</head>
<body>
{body}
</body>
</html>
"""
    HTML.write_text(html, encoding="utf-8")
    return HTML


def render_pdf() -> Path:
    candidates = [
        Path(r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe"),
        Path(r"C:\Program Files\Microsoft\Edge\Application\msedge.exe"),
        Path(r"C:\Program Files\Google\Chrome\Application\chrome.exe"),
    ]
    browser = next((path for path in candidates if path.exists()), None)
    if browser is None:
        raise SystemExit("No Edge/Chrome found for PDF rendering")
    subprocess.run([
        str(browser),
        "--headless=new",
        "--disable-gpu",
        "--no-pdf-header-footer",
        "--allow-file-access-from-files",
        "--virtual-time-budget=8000",
        f"--print-to-pdf={PDF}",
        HTML.as_uri(),
    ], check=True, timeout=120)
    return PDF


if __name__ == "__main__":
    build()
    pdf = render_pdf()
    print(f"HTML: {HTML}")
    print(f"PDF:  {pdf}")
    print(f"PDF size: {pdf.stat().st_size / 1024:.1f} KiB")
