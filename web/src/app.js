import { resolveInput } from "./navigation.js";

const address = document.querySelector("#address");
const home = document.querySelector("#home");
const form = document.querySelector("#navigate-form");
const homeForm = document.querySelector("#home-form");

function navigate(raw) {
  const target = resolveInput(raw);
  if (!target) return;
  address.value = target;
  home.hidden = true;
  window.dispatchEvent(new CustomEvent("nova:navigate", { detail: { url: target, method: "GET" } }));
}
form.addEventListener("submit", event => { event.preventDefault(); navigate(address.value); });
homeForm.addEventListener("submit", event => { event.preventDefault(); navigate(document.querySelector("#home-search").value); });
document.querySelector("#reload").addEventListener("click", () => window.dispatchEvent(new Event("nova:reload")));
document.querySelector("#back").addEventListener("click", () => window.dispatchEvent(new Event("nova:back")));
document.querySelector("#forward").addEventListener("click", () => window.dispatchEvent(new Event("nova:forward")));
