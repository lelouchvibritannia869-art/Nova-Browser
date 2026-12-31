"""stdio MCP entry point. No HTTP listener or Nova session bridge is exposed."""

import argparse
from mcp.server.fastmcp import FastMCP
from .browser import BrowserRuntime
from .web import crawl_site, scrape_url, web_search

mcp = FastMCP("Nova Web")
_browser = BrowserRuntime(headless=True)


@mcp.tool()
async def search_web(query: str, limit: int = 8) -> list[dict[str, str]]:
    """Search the public web and return titles, URLs, and snippets."""
    return await web_search(query, limit)


@mcp.tool()
async def scrape_page(url: str) -> dict:
    """Extract readable text and metadata from one public HTTP(S) page."""
    return await scrape_url(url)


@mcp.tool()
async def crawl_public_site(url: str, max_pages: int = 5) -> list[dict]:
    """Crawl up to ten pages on the same public origin as the supplied URL."""
    return await crawl_site(url, max_pages)


@mcp.tool()
async def open_page(url: str) -> dict[str, str]:
    """Open a public page in the server's isolated browser context."""
    return await _browser.navigate(url)


@mcp.tool()
async def read_open_page(max_chars: int = 20_000) -> dict[str, str]:
    """Extract text from the currently open browser page."""
    return await _browser.extract(max_chars)


@mcp.tool()
async def close_browser() -> dict[str, str]:
    """Close the ephemeral browser context and discard its session data."""
    await _browser.close()
    return {"status": "closed", "session_data": "discarded"}


def main() -> None:
    global _browser
    parser = argparse.ArgumentParser(description="Nova public-web MCP server")
    parser.add_argument("--headed", action="store_true",
                        help="Launch a visible Chromium window for direct human use; default is headless.")
    args = parser.parse_args()
    _browser = BrowserRuntime(headless=not args.headed)
    mcp.run(transport="stdio")


if __name__ == "__main__":
    main()
