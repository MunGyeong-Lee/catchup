"""Check the shared renderer fixture using the Python standard library."""

import json
import re
import struct
from pathlib import Path


def require(condition, message):
    if not condition:
        raise ValueError(message)


def verify_fixture(fixture_dir):
    fixture = json.loads((fixture_dir / "two-page-ko.json").read_text(encoding="utf-8"))
    require(re.search("[가-힣]", fixture["title"]), "Expected a Korean document title")

    pages = fixture["pages"]
    require([page["number"] for page in pages] == [1, 2], "Expected pages 1 and 2 in order")
    first_page, second_page = [page["elements"] for page in pages]
    require([element["kind"] for element in first_page] == ["text", "text", "table", "text"],
            "Page 1 needs a heading, body, table and end marker")
    require([element["kind"] for element in second_page] == ["text", "image", "text", "text"],
            "Page 2 needs a heading, image, caption and end marker")

    for elements, page_marker in [(first_page, "첫째"), (second_page, "둘째")]:
        require(elements[0]["text"].startswith(page_marker)
                and elements[-1]["text"] == f"{page_marker} 페이지 끝",
                f"Invalid page markers for {page_marker}")
        for element in elements:
            if element["kind"] == "text":
                require(re.search("[가-힣]", element["text"]), "Expected Korean text")

    body_lines = first_page[1]["text"].splitlines()
    require(len(body_lines) == 2 and all(re.search("[가-힣]", line) for line in body_lines),
            "Expected two Korean body lines")
    table = first_page[2]
    require(len(table["header"]) == 2 and len(table["rows"]) == 2
            and all(len(row) == 2 for row in table["rows"]),
            "Expected a two-column table with a header and two data rows")
    for row in [table["header"], *table["rows"]]:
        require(all(re.search("[가-힣]", cell) for cell in row), "Expected Korean table cells")
    require(len(table["rows"][-1][-1]) >= 40, "Expected a long cell to check wrapping")

    image = second_page[1]
    require(image["file"] == "workflow.png" and re.search("[가-힣]", image["alt"]),
            "Expected the shared image and Korean alternative text")
    png = (fixture_dir / image["file"]).read_bytes()
    require(png.startswith(b"\x89PNG\r\n\x1a\n\x00\x00\x00\x0dIHDR") and len(png) >= 33,
            "Expected a PNG signature and IHDR")
    require(struct.unpack(">II", png[16:24]) == (image["width"], image["height"]) == (240, 120),
            "Expected the 240 x 120 pixel source image")


if __name__ == "__main__":
    verify_fixture(Path(__file__).resolve().parent)
    print("Verified two Korean pages, element order, table and PNG metadata")
