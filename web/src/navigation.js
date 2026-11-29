export function resolveInput(raw) {
  const value = raw.trim();
  if (!value) return null;
  if (/^(javascript|data|file|content):/i.test(value)) return null;
  if (/^https?:\/\//i.test(value)) return value;
  if (/^[^\s.]+\.[^\s]+$/.test(value)) return "https://" + value;
  return "https://www.google.com/search?q=" + encodeURIComponent(value);
}
