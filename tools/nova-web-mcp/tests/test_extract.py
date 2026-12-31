from nova_web_mcp.extract import extract_document


def test_extracts_readable_text_and_same_origin_links():
    html = """
    <html><head><title>Example title</title>
    <meta name="description" content="A useful page"></head>
    <body><nav>navigation noise</nav><main><h1>Hello</h1>
    <p>Readable content.</p><a href="/next">Next</a>
    <a href="https://other.example/secret">Other origin</a>
    <script>ignoreThis()</script></main></body></html>
    """
    result = extract_document(html, "https://example.com/start")
    assert result["title"] == "Example title"
    assert result["description"] == "A useful page"
    assert "Readable content." in result["text"]
    assert "navigation noise" not in result["text"]
    assert "ignoreThis" not in result["text"]
    assert result["links"] == ["https://example.com/next"]
