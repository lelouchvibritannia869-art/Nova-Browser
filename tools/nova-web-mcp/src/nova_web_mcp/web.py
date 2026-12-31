"""Public-web search, scraping, and same-origin crawling."""

from urllib.parse import parse_qs, urljoin, urlsplit
import httpx
from bs4 import BeautifulSoup
from .extract import extract_document
from .security import validate_public_url

USER_AGENT = "NovaWebMCP/0.1"
MAX_RESPONSE_BYTES = 2 * 1024 * 1024
MAX_REDIRECTS = 5
TIMEOUT = httpx.Timeout(20.0, connect=8.0)


async def _fetch_html(url: str) -> tuple[str, str]:
    current = url
    async with httpx.AsyncClient(timeout=TIMEOUT, follow_redirects=False,
                                 headers={"User-Agent": USER_AGENT, "Accept": "text/html,text/plain;q=0.9"}) as client:
        for _ in range(MAX_REDIRECTS + 1):
            validate_public_url(current)
            async with client.stream("GET", current) as response:
                if response.status_code in {301, 302, 303, 307, 308}:
                    location = response.headers.get("location")
                    if not location:
                        raise ValueError("Redirect omitted its destination")
                    current = urljoin(current, location)
                    continue
                response.raise_for_status()
                media_type = response.headers.get("content-type", "").split(";", 1)[0].lower()
                if media_type not in {"text/html", "application/xhtml+xml", "text/plain"}:
                    raise ValueError("Only HTML and plain-text pages can be extracted")
                chunks: list[bytes] = []
                total = 0
                async for chunk in response.aiter_bytes():
                    total += len(chunk)
                    if total > MAX_RESPONSE_BYTES:
                        raise ValueError("Page exceeds the 2 MiB extraction limit")
                    chunks.append(chunk)
                return b"".join(chunks).decode(response.encoding or "utf-8", errors="replace"), str(response.url)
    raise ValueError("Too many redirects")


async def scrape_url(url: str) -> dict:
    html, final_url = await _fetch_html(url)
    return extract_document(html, final_url)


async def web_search(query: str, limit: int = 8) -> list[dict[str, str]]:
    query = query.strip()
    if not query or len(query) > 300:
        raise ValueError("Search query must contain 1–300 characters")
    limit = max(1, min(int(limit), 10))
    endpoint = "https://html.duckduckgo.com/html/"
    validate_public_url(endpoint)
    async with httpx.AsyncClient(timeout=TIMEOUT, follow_redirects=False,
                                 headers={"User-Agent": USER_AGENT}) as client:
        response = await client.get(endpoint, params={"q": query})
        response.raise_for_status()
    soup = BeautifulSoup(response.text, "html.parser")
    results: list[dict[str, str]] = []
    for item in soup.select(".result"):
        anchor = item.select_one("a.result__a")
        if not anchor or not anchor.get("href"):
            continue
        href = str(anchor["href"])
        parsed = urlsplit(href)
        if parsed.hostname and parsed.hostname.endswith("duckduckgo.com"):
            href = parse_qs(parsed.query).get("uddg", [href])[0]
        try:
            validate_public_url(href)
        except ValueError:
            continue
        snippet = item.select_one(".result__snippet")
        results.append({"title": anchor.get_text(" ", strip=True)[:500], "url": href,
                        "snippet": snippet.get_text(" ", strip=True)[:1_000] if snippet else ""})
        if len(results) >= limit:
            break
    return results


async def crawl_site(start_url: str, max_pages: int = 5) -> list[dict]:
    validate_public_url(start_url)
    max_pages = max(1, min(int(max_pages), 10))
    start = urlsplit(start_url)
    origin = (start.scheme, start.hostname, start.port)
    queue = [start_url]
    seen: set[str] = set()
    pages: list[dict] = []
    while queue and len(pages) < max_pages:
        url = queue.pop(0)
        if url in seen:
            continue
        seen.add(url)
        try:
            page = await scrape_url(url)
        except (httpx.HTTPError, ValueError):
            continue
        pages.append({key: page[key] for key in ("url", "title", "description", "text")})
        for link in page["links"]:
            parsed = urlsplit(link)
            if (parsed.scheme, parsed.hostname, parsed.port) == origin and link not in seen:
                queue.append(link)
    return pages
