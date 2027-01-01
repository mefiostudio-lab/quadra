"""Joins src/ into the two finished pages. Run: python3 tools/build.py"""
from pathlib import Path
R = Path(__file__).resolve().parent.parent
page = "".join((R / "src" / f).read_text("utf-8") for f in ("head.html", "ind.js", "strat.js", "draw.js", "core.js", "app.js"))
(R / "app/src/main/assets/index.html").write_text(page.replace("<!--WEB-->\n", ""), "utf-8")
(R / "app/src/main/assets/engine.js").write_text("".join((R / "src" / f).read_text("utf-8") for f in ("ind.js", "strat.js")), "utf-8")
(R / "web/index.html").write_text(page.replace("<!--WEB-->", '<link rel="manifest" href="manifest.webmanifest"><link rel="apple-touch-icon" href="icon-192.png">'), "utf-8")
