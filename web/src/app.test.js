import test from "node:test";
import assert from "node:assert/strict";
import { resolveInput } from "./navigation.js";
test("plain terms become search URLs", () => assert.match(resolveInput("nova browser"), /search\?q=nova%20browser$/));
test("domains use HTTPS", () => assert.equal(resolveInput("example.com"), "https://example.com"));
test("unsafe schemes are rejected", () => assert.equal(resolveInput("javascript:alert(1)"), null));
test("empty input is ignored", () => assert.equal(resolveInput("  "), null));
