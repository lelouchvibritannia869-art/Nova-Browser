"""Bounded HTML extraction helpers."""

from urllib.parse import urljoin, urlsplit
from bs4 import BeautifulSoup

MAX_TEXT_CHARS = 20_000
MAX_LINKS = 100


def extract_document(html: str, source_url: str) -> dict:
    soup = BeautifulSoup(html, "html.parser")
    for node in soup(["script", "style", "noscript", "svg", "canvas", "form", "nav", "footer"]):
        node.decompose()
    title = soup.title.get_text(" ", strip=True) if soup.title else ""
    description = ""
    meta = soup.find("meta", attrs={"name": "description"})
    if meta and meta.get("content"):
        description = str(meta["content"]).strip()[:1_000]
    root = soup.find("main") or soup.find("article") or soup.body or soup
    text = " ".join(root.stripped_strings)
    links: list[str] = []
    origin = urlsplit(source_url)
    seen: set[str] = set()
    for anchor in soup.find_all("a", href=True):
        parsed = urlsplit(urljoin(source_url, str(anchor["href"])))
        if parsed.scheme not in {"http", "https"} or not parsed.hostname:
            continue
        if (parsed.scheme, parsed.hostname, parsed.port) != (origin.scheme, origin.hostname, origin.port):
            continue
        normalized = parsed._replace(fragment="").geturl()
        if normalized not in seen:
            seen.add(normalized)
            links.append(normalized)
        if len(links) >= MAX_LINKS:
            break
    return {"url": source_url, "title": title[:500], "description": description,
            "text": text[:MAX_TEXT_CHARS], "links": links}
