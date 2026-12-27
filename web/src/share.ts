import "./share.css";
import { sharePage } from "./sharePage";

const reader = sharePage(document, location.pathname, fetch);
void reader.load();
window.addEventListener("pagehide", reader.clear);
window.addEventListener("pageshow", e => { if (e.persisted) void reader.load(); });
window.addEventListener("scroll", () => {
  const button = document.querySelector("footer button");
  if (button?.textContent === "继续阅读" && button.getBoundingClientRect().top < innerHeight + 300) void reader.load();
}, { passive:true });
