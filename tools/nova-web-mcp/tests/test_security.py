import socket
import pytest
from nova_web_mcp.security import UnsafeDestination, validate_public_url


def test_rejects_non_http_schemes():
    with pytest.raises(UnsafeDestination):
        validate_public_url("file:///etc/passwd")


@pytest.mark.parametrize("url", [
    "http://localhost/", "http://127.0.0.1/", "http://[::1]/",
    "http://router.local/", "http://user:password@example.com/",
])
def test_rejects_local_and_credential_urls(url):
    with pytest.raises(UnsafeDestination):
        validate_public_url(url)


def test_rejects_public_name_resolving_to_private_address(monkeypatch):
    def fake_getaddrinfo(*args, **kwargs):
        return [(socket.AF_INET, socket.SOCK_STREAM, 6, "", ("10.0.0.8", 80))]
    monkeypatch.setattr(socket, "getaddrinfo", fake_getaddrinfo)
    with pytest.raises(UnsafeDestination):
        validate_public_url("https://example.test/")


def test_accepts_public_ip():
    assert validate_public_url("https://1.1.1.1/dns-query") == "https://1.1.1.1/dns-query"
