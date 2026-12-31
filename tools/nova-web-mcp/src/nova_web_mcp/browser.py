"""Ephemeral Playwright browser for headless AI or visible human operation."""

import asyncio
from typing import Any
from playwright.async_api import Browser, BrowserContext, Page, async_playwright
from .security import validate_public_url


class BrowserRuntime:
    def __init__(self, *, headless: bool = True) -> None:
        self.headless = headless
        self._playwright: Any = None
        self._browser: Browser | None = None
        self._context: BrowserContext | None = None
        self._page: Page | None = None
        self._lock = asyncio.Lock()

    async def _ensure_page(self) -> Page:
        async with self._lock:
            if self._page and not self._page.is_closed():
                return self._page
            self._playwright = await async_playwright().start()
            self._browser = await self._playwright.chromium.launch(headless=self.headless)
            self._context = await self._browser.new_context()
            await self._context.route("**/*", self._guard_request)
            self._page = await self._context.new_page()
            return self._page

    async def _guard_request(self, route: Any) -> None:
        try:
            await asyncio.to_thread(validate_public_url, route.request.url)
        except (ValueError, OSError):
            await route.abort("blockedbyclient")
            return
        await route.continue_()

    async def navigate(self, url: str) -> dict[str, str]:
        validate_public_url(url)
        page = await self._ensure_page()
        response = await page.goto(url, wait_until="domcontentloaded", timeout=25_000)
        return {"url": page.url, "title": (await page.title())[:500],
                "http_status": str(response.status if response else "unknown"),
                "mode": "headless" if self.headless else "visible"}

    async def extract(self, max_chars: int = 20_000) -> dict[str, str]:
        page = await self._ensure_page()
        max_chars = max(1, min(int(max_chars), 20_000))
        text = await page.locator("body").inner_text(timeout=10_000)
        return {"url": page.url, "title": (await page.title())[:500], "text": text[:max_chars]}

    async def close(self) -> None:
        async with self._lock:
            if self._context:
                await self._context.close()
            if self._browser:
                await self._browser.close()
            if self._playwright:
                await self._playwright.stop()
            self._page = self._context = self._browser = self._playwright = None
