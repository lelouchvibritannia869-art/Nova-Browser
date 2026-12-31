"""Fail-closed URL and network destination validation."""

from __future__ import annotations

import ipaddress
import socket
from urllib.parse import urlsplit


class UnsafeDestination(ValueError):
    """Raised when a URL could reach a local or non-public destination."""


_BLOCKED_SUFFIXES = (".localhost", ".local", ".internal", ".lan")
_BLOCKED_HOSTS = {"localhost", "metadata", "metadata.google.internal"}


def validate_public_url(value: str) -> str:
    """Allow only public HTTP(S) destinations, checking every resolved address."""
    if not isinstance(value, str) or not value or len(value) > 8_192:
        raise UnsafeDestination("URL is empty or too long")
    try:
        parsed = urlsplit(value)
        host = (parsed.hostname or "").rstrip(".").lower()
        port = parsed.port
    except ValueError as exc:
        raise UnsafeDestination("Malformed URL") from exc
    if parsed.scheme.lower() not in {"http", "https"}:
        raise UnsafeDestination("Only http and https URLs are allowed")
    if not host or parsed.username is not None or parsed.password is not None:
        raise UnsafeDestination("URL must have a host and must not contain credentials")
    if host in _BLOCKED_HOSTS or host.endswith(_BLOCKED_SUFFIXES):
        raise UnsafeDestination("Local and internal hostnames are blocked")
    try:
        addresses = {ipaddress.ip_address(host)}
    except ValueError:
        try:
            records = socket.getaddrinfo(
                host, port or (443 if parsed.scheme.lower() == "https" else 80),
                type=socket.SOCK_STREAM,
            )
        except OSError as exc:
            raise UnsafeDestination("Host could not be resolved safely") from exc
        addresses = {ipaddress.ip_address(record[4][0].split("%", 1)[0]) for record in records}
    if not addresses or any(not address.is_global for address in addresses):
        raise UnsafeDestination("Private, loopback, link-local, or reserved IPs are blocked")
    return value
